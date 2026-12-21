package god.ig.modules.interview.vo;

import god.ig.common.model.AsyncTaskStatus;
import god.ig.modules.interview.model.InterviewSessionEntity;

import java.time.LocalDateTime;

/**
 * 面试会话列表项 DTO（轻量，不含题目/答案等大字段）
 */
public record SessionListItemVO(
    String sessionId,
    String skillId,
    String difficulty,
    Long resumeId,
    int totalQuestions,
    InterviewSessionEntity.SessionStatus status,
    AsyncTaskStatus evaluateStatus,
    String evaluateError,
    Integer overallScore,
    String sourceType,
    Long knowledgeBaseId,
    String interviewCategory,
    LocalDateTime createdAt,
    LocalDateTime completedAt
) {
    public static SessionListItemVO from(InterviewSessionEntity e) {
        return new SessionListItemVO(
            e.getSessionId(),
            e.getSkillId(),
            e.getDifficulty(),
            e.getResumeId(),
            e.getTotalQuestions() != null ? e.getTotalQuestions() : 0,
            e.getStatus(),
            e.getEvaluateStatus(),
            e.getEvaluateError(),
            e.getOverallScore(),
            e.getSourceType(),
            e.getKnowledgeBaseId(),
            e.getInterviewCategory(),
            e.getCreatedAt(),
            e.getCompletedAt()
        );
    }
}