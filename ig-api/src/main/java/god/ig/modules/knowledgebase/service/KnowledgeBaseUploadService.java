package god.ig.modules.knowledgebase.service;

import god.ig.infrastructure.file.FileHashService;
import god.ig.infrastructure.file.FileStorageService;
import god.ig.infrastructure.file.FileValidationService;
import god.ig.infrastructure.file.KnowledgeBaseUploadLimiter;
import god.ig.modules.knowledgebase.enums.VectorStatus;
import god.ig.modules.knowledgebase.listener.VectorizeStreamProducer;
import god.ig.modules.knowledgebase.model.KnowledgeBaseEntity;
import god.ig.modules.knowledgebase.repository.KnowledgeBaseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;
import java.util.Optional;

/**
 * 知识库上传服务
 * 处理知识库上传、解析的业务逻辑
 * 向量化改为异步处理，通过 Redis Stream 实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeBaseUploadService {

    private final KnowledgeBaseUploadLimiter uploadLimiter;
    private final VectorizeStreamProducer vectorizeStreamProducer;

    private final KnowledgeBasePersistenceService persistenceService;
    private final FileHashService fileHashService;
    private final FileStorageService storageService;
    private final FileValidationService fileValidationService;
    private final KnowledgeBaseParseService parseService;

    private final KnowledgeBaseRepository knowledgeBaseRepository;

    private static final long MAX_FILE_SIZE = 50 * 1024 * 1024; // 50MB

    /**
     * 上传知识库文件
     *
     * @param file 知识库文件
     * @param name 知识库名称（可选，如果为空则从文件名提取）
     * @param category 分类（可选）
     * @return 上传结果和存储信息（包含duplicate字段，表示是否为重复上传）
     */
    public Map<String, Object> uploadKnowledgeBase(MultipartFile file, String name, String category) {
        return uploadLimiter.execute(() -> doUploadKnowledgeBase(file, name, category));
    }

    private Map<String, Object> doUploadKnowledgeBase(
            MultipartFile file, String name, String category) {

        // 1. 验证文件
        fileValidationService.validateFile(file, MAX_FILE_SIZE, "知识库");

        String fileName = file.getOriginalFilename();
        log.info("收到知识库上传请求: {}, 大小: {} bytes, category: {}", fileName, file.getSize(), category);

        // 2. 验证文件类型
        String contentType = parseService.detectContentType(file);
        validateContentType(contentType, fileName);

        // 3. 检查知识库是否已存在（去重）
        String fileHash = fileHashService.calculateHash(file);
        Optional<KnowledgeBaseEntity> existingKb = knowledgeBaseRepository.findByFileHash(fileHash);
        if (existingKb.isPresent()) {
            log.info("检测到重复知识库: hash={}", fileHash);
            // 处理重复知识库
            return persistenceService.handleDuplicateKnowledgeBase(existingKb.get());
        }

        // 4. 保存文件到MinIO
        String fileKey = storageService.uploadKnowledgeBase(file);
        String fileUrl = storageService.getFileUrl(fileKey);

        // 5. 保存知识库元数据到数据库（状态为 PENDING）；失败时补偿删除孤儿对象（按 fileKey，不删实体——此时还没有实体）
        KnowledgeBaseEntity savedKb;
        try {
            savedKb = persistenceService.saveKnowledgeBase(file, name, category, fileKey, fileUrl, fileHash);
        } catch (Exception dbError) {
            // 删除孤儿对象
            compensateOrphanObject(fileKey);
            throw dbError;
        }

        // 6. 发送向量化任务到 Redis Stream（异步处理，正文由消费者从 MinIO 下载解析）。
        //    投递失败时文件与实体已保存（是手动重试与自动恢复的依据），只返回真实 FAILED 状态
        boolean enqueueAccepted = vectorizeStreamProducer.sendVectorizeTask(savedKb.getId());

        // 7. 返回结果：状态与数据库真实状态一致，投递失败不伪装成 PENDING
        return Map.of(
                "knowledgeBase", Map.of(
                        "id", savedKb.getId(),
                        "name", savedKb.getName(),
                        "category", savedKb.getCategory() != null ? savedKb.getCategory() : "",
                        "fileSize", savedKb.getFileSize(),
                        "vectorStatus", enqueueAccepted ? VectorStatus.PENDING.name() : VectorStatus.FAILED.name()
                ),
                "storage", Map.of(
                        "fileKey", fileKey,
                        "fileUrl", fileUrl
                ),
                "enqueueAccepted", enqueueAccepted,
                "message", enqueueAccepted ? "" : "文件已保存，但任务投递失败，可在管理页重试",
                "duplicate", false
        );
    }


    /**
     * S3 已成功、数据库保存失败的补偿：按 fileKey 删除孤儿对象。
     * 补偿失败只记录，不覆盖原始业务异常。
     */
    private void compensateOrphanObject(String fileKey) {
        try {
            storageService.deleteKnowledgeBase(fileKey);
            log.warn("数据库保存失败已补偿删除孤儿对象: fileKey={}", fileKey);
        } catch (Exception cleanupError) {
            log.error("补偿删除孤儿对象失败，需人工清理: fileKey={}, error={}",
                    fileKey, cleanupError.getMessage(), cleanupError);
        }
    }

    /**
     * 验证文件类型
     */
    private void validateContentType(String contentType, String fileName) {
        fileValidationService.validateContentType(
                contentType,
                fileName,
                fileValidationService::isKnowledgeBaseMimeType,
                fileValidationService::isMarkdownExtension,
                "不支持的文件类型: " + contentType + "，支持的类型：PDF、DOCX、DOC、TXT、MD等"
        );
    }
}
