package god.ig.modules.interview.repository;

import god.ig.modules.interview.model.InterviewSessionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface InterviewSessionRepository extends JpaRepository<InterviewSessionEntity, Long> {

    /** 根据会话ID查找 */
    Optional<InterviewSessionEntity> findBySessionId(String sessionId);

    Optional<InterviewSessionEntity> findByRequestId(String requestId);

    /** 查找简历的未完成面试（CREATED或IN_PROGRESS状态） */
    Optional<InterviewSessionEntity> findFirstByResumeIdAndStatusInOrderByCreatedAtDesc(Long resumeId, List<InterviewSessionEntity.SessionStatus> unfinishedStatuses);
}
