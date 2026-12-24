package god.ig.modules.knowledgebase.vo;

import god.ig.modules.knowledgebase.enums.QuestionGenStatus;
import god.ig.modules.knowledgebase.enums.VectorStatus;

import java.time.LocalDateTime;

/**
 * 知识库列表项VO
 * 使用MapStruct进行转换，见KnowledgeBaseMapper
 */
public record KnowledgeBaseListItemVO(
    Long id,
    String name,
    String category,
    String originalFilename,
    Long fileSize,
    String contentType,
    LocalDateTime uploadedAt,
    LocalDateTime lastAccessedAt,
    Integer accessCount,
    Integer questionCount,
    VectorStatus vectorStatus,
    String vectorError,
    Integer chunkCount,
    QuestionGenStatus questionGenStatus,
    String questionGenError
) {}