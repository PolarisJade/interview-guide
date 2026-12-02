package god.ig.modules.resume.service;

import god.ig.common.config.AppConfigProperties;
import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import god.ig.common.model.AsyncTaskStatus;
import god.ig.common.transaction.TransactionalExecutor;
import god.ig.infrastructure.file.FileStorageService;
import god.ig.infrastructure.file.FileValidationService;
import god.ig.modules.interview.model.ResumeAnalysisResponse;
import god.ig.modules.resume.listener.AnalyzeStreamProducer;
import god.ig.modules.resume.model.ResumeEntity;
import god.ig.modules.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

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
    private final FileValidationService fileValidationService;
    private final ResumePersistenceService resumePersistenceService;

    private final AnalyzeStreamProducer analyzeStreamProducer;
    private final TransactionalExecutor transactionalExecutor;

    private final AppConfigProperties appConfigProperties;

    private static final long MAX_FILE_SIZE = 10 * 1024 * 1024; // 10MB

    /**
     * 上传并分析简历（异步）
     *
     * @param file 简历文件
     * @return 上传结果（分析将异步进行）
     */
    public Map<String, Object> uploadAndAnalyze(MultipartFile file) {
        long startTime = System.currentTimeMillis();

        // 1. 验证文件
        fileValidationService.validateFile(file, MAX_FILE_SIZE, "简历");

        String originalFilename = file.getOriginalFilename();
        long fileSize = file.getSize();
        log.info("收到简历上传请求: {}, 大小: {} bytes ({}), 上传开始处理",
                originalFilename, fileSize, formatFileSize(fileSize));

        // 2. 验证文件类型
        String contentType = resumeParseService.detectContentType(file);        // 解析文件类型
        validateContentType(contentType);

        // 3. 检查简历是否已存在（去重）
        Optional<ResumeEntity> existingResume = resumePersistenceService.findExistingResume(file);
        if (existingResume.isPresent()) {
            log.info("简历上传处理完成（重复）：{} - 耗时：{}ms", originalFilename, System.currentTimeMillis() - startTime);
            return handleDuplicationResume(existingResume.get());
        }

        // 4. 解析简历文本
        long parseStart = System.currentTimeMillis();
        String resumeText = resumeParseService.parseResume(file);
        if (resumeText == null || resumeText.trim().isEmpty()){
            throw new BusinessException(ErrorCode.RESUME_PARSE_FAILED, "无法从文件中提取文本内容，请确保文件不是扫描版PDF");
        }
        log.info("简历文本解析完成: {} - 解析耗时: {}ms, 文本长度: {} 字符",
                originalFilename, System.currentTimeMillis() - parseStart, resumeText.length());

        // 5. 保存简历到 MinIO
        long storageStart = System.currentTimeMillis();
        String fileKey = fileStorageService.uploadResume(file);
        String fileUrl = fileStorageService.getFileUrl(fileKey);
        log.info("简历已存储到 MinIO：{} - 存储耗时：{}ms", fileKey, System.currentTimeMillis() - storageStart);

        // 6. 保存简历到数据库（状态为PENDING）：失败时按fileKey 补偿删除孤儿对象（简历是先解析再上传，补偿只包在 S3 成功之后）
        ResumeEntity saveResume;
        try {
            saveResume = resumePersistenceService.saveResume(file, resumeText, fileKey, fileUrl);
        } catch (Exception dbError) {
            try {
                fileStorageService.deleteResume(fileKey);
                log.warn("数据库保存失败已补偿删除孤儿对象：fileKey={}", fileKey);
            } catch (Exception cleanError) {
                log.error("补偿删除孤儿对象失败，需人工处理：fileKey={}, error={}", fileKey, cleanError.getMessage(), cleanError);
            }
            throw dbError;
        }

        // 7. 把分析任务发送到 redis stream 进行AI异步分析
        boolean enqueueAccepted = analyzeStreamProducer.sendAnalyzeTask(saveResume.getId());

        long totalTime = System.currentTimeMillis() - startTime;
        log.info("简历上传处理完成：{}， resumeId={} - 总耗时：{}ms (解析+存储+入库)", originalFilename, saveResume.getId(), totalTime);

        // 8. 返回结果：状态与数据库真实状态一致，投递失败不伪装成 PENDING
        return Map.of(
                "resume", Map.of(
                        "id", saveResume.getId(),
                        "filename", saveResume.getOriginalFilename(),
                        "analyzeStatus", enqueueAccepted ? AsyncTaskStatus.PENDING.name() : AsyncTaskStatus.FAILED.name()
                ),
                "storage", Map.of(
                        "fileKey", fileKey,
                        "fileUrl", fileUrl,
                        "resumeId", saveResume.getId()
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

    /**
     * 验证文件类型
     */
    private void validateContentType(String contentType) {
        fileValidationService.validateContentTypeByList(contentType, appConfigProperties.getAllowedTypes(), "不支持的文件类型：" + contentType);
    }

    /**
     * 处理重复简历
     */
    private Map<String, Object> handleDuplicationResume(ResumeEntity resume) {
        log.info("检测到重复简历，返回历史分析结果：resumeId={}", resume.getId());

        // 获取历史分析结果
        Optional<ResumeAnalysisResponse> analysisOpt = resumePersistenceService.getLatestAnalysisAsVO(resume.getId());

        // 已有分析结果，直接返回
        // 没有分析结果（可能之前分析失败），返回当前状态
        return analysisOpt.map(resumeAnalysisResponse -> Map.of(
                "analysis", resumeAnalysisResponse,
                "storage", Map.of(
                        "fileKey", resume.getStorageKey() != null ? resume.getStorageKey() : "",
                        "fileUrl", resume.getStorageUrl() != null ? resume.getStorageUrl() : "",
                        "resumeId", resume.getId()
                ),
                "enqueueAccepted", true,
                "message", "检测到重复文件，已返回现有分析结果",
                "duplicate", true
        )).orElseGet(() -> Map.of(
                "resume", Map.of(
                        "id", resume.getId(),
                        "filename", resume.getOriginalFilename(),
                        "analyzeStatus", resume.getAnalyzeStatus() != null ? resume.getAnalyzeStatus().name() : AsyncTaskStatus.PENDING.name()
                ),
                "storage", Map.of(
                        "fileKey", resume.getStorageKey() != null ? resume.getStorageKey() : "",
                        "fileUrl", resume.getStorageUrl() != null ? resume.getStorageUrl() : "",
                        "resumeId", resume.getId()
                ),
                "enqueueAccepted", true,
                "message", "检测到重复文件，已返回现有简历",
                "duplicate", true
        ));
    }
}
