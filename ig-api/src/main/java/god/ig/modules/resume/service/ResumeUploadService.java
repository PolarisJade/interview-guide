package god.ig.modules.resume.service;

import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import god.ig.common.model.AsyncTaskStatus;
import god.ig.common.transaction.TransactionalExecutor;
import god.ig.infrastructure.file.FileStorageService;
import god.ig.modules.resume.listener.AnalyzeStreamProducer;
import god.ig.modules.resume.model.ResumeEntity;
import god.ig.modules.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 简历上传服务
 * 处理简历上传、解析的业务逻辑
 * AI 分析改为异步处理，通过 Redis Stream 实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResumeUploadService {

    private final ResumeRepository resumeRepository;
    
    private final ResumeParseService resumeParseService;
    private final FileStorageService fileStorageService;
    private final ResumePersistenceService resumePersistenceService;

    private final AnalyzeStreamProducer analyzeStreamProducer;
    private final TransactionalExecutor transactionalExecutor;


    /**
     * 上传并分析简历（异步）
     *
     * @param file 简历文件
     * @return 上传结果（分析将异步进行）
     */
    public Map<String, Object> uploadAndAnalyze(MultipartFile file) throws NoSuchAlgorithmException, IOException {
        long startTime = System.currentTimeMillis();

        String originalFilename = file.getOriginalFilename();
        long fileSize = file.getSize();
        log.info("收到简历上传请求: {}, 大小: {} bytes ({}), 上传开始处理",
                originalFilename, fileSize, formatFileSize(fileSize));

        //验证文件类型
        String contentType = file.getContentType();

        //解析简历文本
        long parseStart = System.currentTimeMillis();
        String resumeText = resumeParseService.parseResume(file);
        if (resumeText == null || resumeText.trim().isEmpty()){
            throw new BusinessException(ErrorCode.RESUME_PARSE_FAILED, "无法从文件中提取文本内容，请确保文件不是扫描版PDF");
        }
        log.info("简历文本解析完成: {} - 解析耗时: {}ms, 文本长度: {} 字符",
                originalFilename, System.currentTimeMillis() - parseStart, resumeText.length());



        byte[] digest = MessageDigest.getInstance("SHA-256").digest(file.getBytes());
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) {
            sb.append(String.format("%02x", b));  // 每个字节转两位十六进制
        }
        String fileHash = sb.toString();

        String storageKey = fileStorageService.uploadResume(file);
        String storageUrl = fileStorageService.getFileUrl(storageKey);

        ResumeEntity entity = new ResumeEntity();
        entity.setFileHash(fileHash);
        entity.setOriginalFilename(originalFilename);
        entity.setFileSize(fileSize);
        entity.setContentType(contentType);
        entity.setResumeText(resumeText);
        entity.setStorageKey(storageKey);
        entity.setStorageUrl(storageUrl);
        entity.setAnalyzeStatus(AsyncTaskStatus.PENDING);
        entity.setUploadedAt(LocalDateTime.now());
        entity = resumeRepository.save(entity);

        // 把分析任务发送到 redis stream 进行AI异步分析
        boolean enqueueAccepted = analyzeStreamProducer.sendAnalyzeTask(entity.getId());

        long totalTime = System.currentTimeMillis() - startTime;
        log.info("简历上传处理完成：{}， resumeId={} - 总耗时：{}ms (解析+存储+入库)", originalFilename, entity.getId(), totalTime);

        // 返回结果：状态与数据库真实状态一致，投递失败不伪装成 PENDING
        return Map.of(
                "resume", Map.of(
                        "id", entity.getId(),
                        "filename", entity.getOriginalFilename(),
                        "analyzeStatus", enqueueAccepted ? AsyncTaskStatus.PENDING.name() : AsyncTaskStatus.FAILED.name()
                ),
                "storage", Map.of(
                        "fileKey", storageKey,
                        "fileUrl", storageUrl,
                        "resumeId", entity.getId()
                ),
                "enqueueAccepted", enqueueAccepted,
                "message", enqueueAccepted ? "" : "简历已保存，但分析任务投递失败，请稍后重试",
                "duplicate", false
        );
    }

    /**
     * 重新分析简历（手动重试）
     * 只投递简历 ID，正文以数据库实体为事实来源；
     * 历史正文为空时由消费者从 MinIO 恢复并回填
     *
     * @param resumeId 简历ID
     */
    public void reanalyze(Long resumeId) {
        log.info("开始重新分析简历：resumeId={}", resumeId);

        // 开启事务重置简历状态
        transactionalExecutor.run(() -> {
            ResumeEntity resume = resumeRepository.findById(resumeId).orElseThrow(() -> new BusinessException(ErrorCode.RESUME_NOT_FOUND, "简历不存在"));
            resume.setAnalyzeStatus(AsyncTaskStatus.PENDING);
            resume.setAnalyzeError(null);
            resume.setAnalyzeAttemptId(null);
            resume.setAnalyzeUpdatedAt(LocalDateTime.now());
            resumeRepository.save(resume);
        });

        // 手动重试清零自动恢复计数
        resumeRepository.resetAnalyzeRecoveryCount(resumeId);

        // 事务提交后再发送分析任务到Stream；投递失败必须让调用方感知
        if (!analyzeStreamProducer.sendAnalyzeTask(resumeId)) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "任务投递失败，请稍后重试");
        }

        log.info("重新分析任务已经发送：resumeId={}", resumeId);
    }

    /**
     * 格式化文件大小为可读字符串
     */
    private String formatFileSize(long bytes) {
        if (bytes < 1024) return bytes + "B";
        if (bytes < 1024 * 1024) return String.format("%.1fKB", bytes/1024.0);
        return String.format("%.1fMB", bytes / (1024 * 1024.0));
    }
}
