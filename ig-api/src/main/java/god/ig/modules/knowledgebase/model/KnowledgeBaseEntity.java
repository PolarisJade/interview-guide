package god.ig.modules.knowledgebase.model;

import god.ig.modules.knowledgebase.enums.QuestionGenStatus;
import god.ig.modules.knowledgebase.enums.VectorStatus;
import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识库实体
 */
@Data
@Entity
@Table(name = "knowledge_bases", indexes = {
        @Index(name = "idx_kb_hash", columnList = "fileHash", unique = true),
        @Index(name = "idx_kb_category", columnList = "category")
})
public class KnowledgeBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 文件内容的SHA-256哈希值，用于去重
    @Column(nullable = false, unique = true, length = 64)
    private String fileHash;

    // 知识库名称（用户自定义或从文件名提取）
    @Column(nullable = false)
    private String name;

    // 分类/分组（如"Java面试"、"项目文档"等）
    @Column(length = 100)
    private String category;

    // 原始文件名
    @Column(nullable = false)
    private String originalFilename;

    // 文件大小（字节）
    private Long fileSize;

    // 文件类型
    private String contentType;

    // MinIO 存储的文件Key
    @Column(length = 500)
    private String storageKey;

    // MinIO 存储的文件URL
    @Column(length = 1000)
    private String storageUrl;

    // 上传时间
    @Column(nullable = false)
    private LocalDateTime uploadedAt;

    // 最后访问时间
    private LocalDateTime lastAccessedAt;

    // 访问次数
    private Integer accessCount = 0;

    // 问题数量（用户针对此知识库提问的次数）
    private Integer questionCount = 0;

    // 向量化状态（新上传时为 PENDING，异步处理完成后变为 COMPLETED）
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private VectorStatus vectorStatus = VectorStatus.PENDING;

    // 向量化错误信息（失败时记录）
    @Column(length = 500)
    private String vectorError;

    // 向量分块数量
    private Integer chunkCount = 0;

    /**
     * 本次向量化使用的 Chunk 策略快照（无密钥 JSON）；null 表示旧版默认 800。
     */
    @Column(name = "vector_config")
    private String vectorConfig;

    /**
     * 最近一次向量化完成时间。
     */
    @Column(name = "vectorized_at")
    private LocalDateTime vectorizedAt;

    /**
     * 最后一次有效进展时间（状态变化与心跳都推进），用于卡住任务恢复判定。
     */
    @Column(name = "vector_updated_at")
    private LocalDateTime vectorUpdatedAt;

    /**
     * 恢复调度器自动补投次数（手动重试清零），与 Stream retryCount 独立。
     */
    @Column(name = "vector_recovery_count", nullable = false)
    private int vectorRecoveryCount = 0;

    /**
     * 当前 PROCESSING 执行代次；条件心跳和终态写入必须同时匹配该值。
     */
    @Column(name = "vector_attempt_id", length = 36)
    private String vectorAttemptId;

    // 问题生成状态
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private QuestionGenStatus questionGenStatus = QuestionGenStatus.NONE;

    // 问题生成错误信息（失败时记录）
    @Column(length = 500)
    private String questionGenError;

    // 问题生成任务ID（用于幂等判断，防止旧任务覆盖新任务）
    @Column(length = 36)
    private String questionGenTaskId;

    // 问题生成参数快照（不包含 Prompt、上下文或密钥）
    @Column(columnDefinition = "TEXT")
    private String questionGenConfig;

    // 问题生成结果摘要
    @Column(length = 500)
    private String questionGenMessage;

    private Integer questionGenSavedCount = 0;

    private Integer questionGenSkippedCount = 0;

    private LocalDateTime questionGenUpdatedAt;

    @PrePersist
    protected void onCreate() {
        uploadedAt = LocalDateTime.now();
        lastAccessedAt = LocalDateTime.now();
        accessCount = 1;
    }

    public void incrementAccessCount() {
        this.accessCount++;
        this.lastAccessedAt = LocalDateTime.now();
    }
}
