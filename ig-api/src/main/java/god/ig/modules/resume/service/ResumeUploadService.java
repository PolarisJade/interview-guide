package god.ig.modules.resume.service;

import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import god.ig.common.model.AsyncTaskStatus;
import god.ig.infrastructure.file.FileStorageService;
import god.ig.modules.interview.model.ResumeAnalysisResponse;
import god.ig.modules.resume.model.ResumeAnalysisEntity;
import god.ig.modules.resume.model.ResumeEntity;
import god.ig.modules.resume.repository.ResumeAnalysisRepository;
import god.ig.modules.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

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
    private final ResumeAnalysisRepository resumeAnalysisRepository;
    
    private final ResumeParseService resumeParseService;
    private final FileStorageService fileStorageService;
    private final ResumeGradingService resumeGradingService;
    
    private final ObjectMapper objectMapper;

    /**
     * 上传并分析简历（异步）
     *
     * @param file 简历文件
     * @return 上传结果（分析将异步进行）
     */
    public ResumeEntity uploadAndAnalyze(MultipartFile file) throws NoSuchAlgorithmException, IOException {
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

        entity = resumeRepository.save(entity);

        // 2. 同步调用 AI 分析
        ResumeAnalysisResponse analysis = resumeGradingService.analyzeResume(resumeText);

// 3. 把分析结果写入 resume_analyses 表
        ResumeAnalysisEntity analysisEntity = new ResumeAnalysisEntity();
        analysisEntity.setResume(entity);                 // 关联简历
        analysisEntity.setOverallScore(analysis.overallScore());
        analysisEntity.setContentScore(analysis.scoreDetail().contentScore());
        analysisEntity.setStructureScore(analysis.scoreDetail().structureScore());
        analysisEntity.setSkillMatchScore(analysis.scoreDetail().skillMatchScore());
        analysisEntity.setExpressionScore(analysis.scoreDetail().expressionScore());
        analysisEntity.setProjectScore(analysis.scoreDetail().projectScore());
        analysisEntity.setSummary(analysis.summary());
        analysisEntity.setStrengthsJson(objectMapper.writeValueAsString(analysis.strengths()));
        analysisEntity.setSuggestionsJson(objectMapper.writeValueAsString(analysis.suggestions()));
        resumeAnalysisRepository.save(analysisEntity);

// 4. 更新简历状态为 COMPLETED
        entity.setAnalyzeStatus(AsyncTaskStatus.COMPLETED);
        resumeRepository.save(entity);

        return entity;
        //1. 验证文件

        //2. 验证文件类型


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
