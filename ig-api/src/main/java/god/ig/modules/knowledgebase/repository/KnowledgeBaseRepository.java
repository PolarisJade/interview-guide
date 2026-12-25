package god.ig.modules.knowledgebase.repository;

import god.ig.modules.knowledgebase.enums.VectorStatus;
import god.ig.modules.knowledgebase.model.KnowledgeBaseEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface KnowledgeBaseRepository extends JpaRepository<KnowledgeBaseEntity, Long> {

    /**
     * 根据文件哈希查找知识库（用于去重）
     */
    Optional<KnowledgeBaseEntity> findByFileHash(String fileHash);

    /**
     * 按向量化状态查找知识库（按上传时间倒序）
     */
    List<KnowledgeBaseEntity> findByVectorStatusOrderByUploadedAtDesc(VectorStatus vectorStatus);

    /**
     * 按上传时间倒序查找所有知识库
     */
    List<KnowledgeBaseEntity> findAllByOrderByUploadedAtDesc();

    /**
     * 查找未分类的知识库
     */
    List<KnowledgeBaseEntity> findByCategoryIsNullOrderByUploadedAtDesc();

    /**
     * 根据分类查找知识库
     */
    List<KnowledgeBaseEntity> findByCategoryOrderByUploadedAtDesc(String category);

    /**
     * 获取所有不同的分类
     */
    @Query("SELECT DISTINCT k.category FROM KnowledgeBaseEntity k WHERE k.category IS NOT NULL ORDER BY k.category")
    List<String> findAllCategories();

    /**
     * 按名称或文件名模糊搜索（不区分大小写）
     */
    @Query("SELECT k FROM KnowledgeBaseEntity k WHERE LOWER(k.name) LIKE LOWER(CONCAT('%', :keyword, '%')) OR LOWER(k.originalFilename) LIKE LOWER(CONCAT('%', :keyword, '%')) ORDER BY k.uploadedAt DESC")
    List<KnowledgeBaseEntity> searchByKeyword(@Param("keyword") String keyword);

    /** 尚未领取的 PENDING → FAILED，用于生产者或恢复补投失败。 */
    @Transactional
    @Modifying
    @Query("UPDATE KnowledgeBaseEntity kb SET kb.vectorStatus = 'FAILED', "
            + "kb.vectorError = :error, kb.vectorAttemptId = null, kb.vectorUpdatedAt = :now "
            + "WHERE kb.id = :id AND kb.vectorStatus = 'PENDING'")
    int failVectorIfPending(@Param("id") Long id,
                            @Param("error") String error,
                            @Param("now") LocalDateTime now);

    /**
     * 锁定知识库行，用于串行化同一知识库的题目生成状态迁移。
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT k FROM KnowledgeBaseEntity k WHERE k.id = :id")
    Optional<KnowledgeBaseEntity> findByIdForUpdate(@Param("id") Long id);


    // ========== P1-07 条件状态更新（终态不被覆盖，多实例安全） ==========

    /** PENDING → PROCESSING 条件领取，返回是否领取成功 */
    @Transactional
    @Modifying
    @Query("UPDATE KnowledgeBaseEntity kb SET kb.vectorStatus = 'PROCESSING', "
            + "kb.vectorAttemptId = :attemptId, kb.vectorUpdatedAt = :now "
            + "WHERE kb.id = :id AND kb.vectorStatus = 'PENDING'")
    int tryMarkVectorProcessing(@Param("id") Long id,
                                @Param("attemptId") String attemptId,
                                @Param("now") LocalDateTime now);

    /** 心跳：仍为 PROCESSING 才推进进展时间 */
    @Transactional
    @Modifying
    @Query("UPDATE KnowledgeBaseEntity kb SET kb.vectorUpdatedAt = :now "
            + "WHERE kb.id = :id AND kb.vectorStatus = 'PROCESSING' "
            + "AND kb.vectorAttemptId = :attemptId")
    int heartbeatVectorProcessing(@Param("id") Long id,
                                  @Param("attemptId") String attemptId,
                                  @Param("now") LocalDateTime now);

    /** PROCESSING → COMPLETED（非 PROCESSING 时 no-op） */
    @Transactional
    @Modifying
    @Query("UPDATE KnowledgeBaseEntity kb SET kb.vectorStatus = 'COMPLETED', "
            + "kb.vectorError = null, kb.vectorAttemptId = null, kb.vectorUpdatedAt = :now "
            + "WHERE kb.id = :id AND kb.vectorStatus = 'PROCESSING' "
            + "AND kb.vectorAttemptId = :attemptId")
    int completeVectorIfProcessing(@Param("id") Long id,
                                   @Param("attemptId") String attemptId,
                                   @Param("now") LocalDateTime now);

    /** 当前执行代次 PROCESSING → FAILED。 */
    @Transactional
    @Modifying
    @Query("UPDATE KnowledgeBaseEntity kb SET kb.vectorStatus = 'FAILED', "
            + "kb.vectorError = :error, kb.vectorAttemptId = null, kb.vectorUpdatedAt = :now "
            + "WHERE kb.id = :id AND kb.vectorStatus = 'PROCESSING' "
            + "AND kb.vectorAttemptId = :attemptId")
    int failVectorIfProcessing(@Param("id") Long id,
                               @Param("attemptId") String attemptId,
                               @Param("error") String error,
                               @Param("now") LocalDateTime now);

    /** PROCESSING → PENDING（重试重置） */
    @Transactional
    @Modifying
    @Query("UPDATE KnowledgeBaseEntity kb SET kb.vectorStatus = 'PENDING', "
            + "kb.vectorAttemptId = null, kb.vectorUpdatedAt = :now "
            + "WHERE kb.id = :id AND kb.vectorStatus = 'PROCESSING' "
            + "AND kb.vectorAttemptId = :attemptId")
    int resetVectorToPending(@Param("id") Long id,
                             @Param("attemptId") String attemptId,
                             @Param("now") LocalDateTime now);

    /** 手动重试清零恢复计数 */
    @Transactional
    @Modifying
    @Query("UPDATE KnowledgeBaseEntity kb SET kb.vectorRecoveryCount = 0 WHERE kb.id = :id")
    int resetVectorRecoveryCount(@Param("id") Long id);


    // ==================== 统计查询 ====================

    /**
     * 统计总提问次数
     */
    @Query("SELECT COALESCE(SUM(k.questionCount), 0) FROM KnowledgeBaseEntity k")
    long sumQuestionCount();

    /**
     * 统计总访问次数
     */
    @Query("SELECT COALESCE(SUM(k.accessCount), 0) FROM KnowledgeBaseEntity k")
    long sumAccessCount();

    /**
     * 按向量化状态统计数量
     */
    long countByVectorStatus(VectorStatus vectorStatus);
}
