package god.ig.modules.interview.service;

import god.ig.common.constant.CommonConstants;
import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import god.ig.infrastructure.redis.InterviewSessionCacheService.CachedSession;
import god.ig.modules.interview.dto.CreateInterviewRequest;
import god.ig.modules.interview.dto.SubmitAnswerRequest;
import god.ig.modules.interview.model.InterviewAnswerEntity;
import god.ig.modules.interview.model.InterviewSessionEntity;
import god.ig.modules.interview.vo.InterviewQuestionVO;
import god.ig.modules.interview.vo.InterviewSessionVO;
import god.ig.modules.interview.vo.InterviewSessionVO.SessionStatus;
import god.ig.modules.interview.vo.SubmitAnswerResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 面试会话管理服务
 * 管理面试会话的生命周期，使用 Redis 缓存会话状态
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InterviewSessionService {

    private final ObjectMapper objectMapper;

    private final InterviewQuestionService interviewQuestionService;
    private final InterviewPersistenceService interviewPersistenceService;


    /**
     * 创建新的面试会话
     * 注意：如果已有未完成的会话，不会创建新的，而是返回现有会话
     * 前端应该先调用 findUnfinishedSession 检查，或者使用 forceCreate 参数强制创建
     */
    public InterviewSessionVO createSession(CreateInterviewRequest request) {
        String requestId = normalizeRequestId(request.requestId());

        if (requestId == null) {
            // 表明首次创建面试会话
            return createSessionInternal(request);
        }

        // TODO 从缓存中获取
        return null;
    }

    /** 获取当前问题的响应（包含完成状态）*/
    public Map<String, Object> getCurrentQuestionResponse(String sessionId) {
        InterviewQuestionVO question = getCurrentQuestion(sessionId);
        if (question == null) {
            return Map.of(
                    "completed", true,
                    "message", "所有问题已回答完毕"
            );
        }
        return Map.of(
                "completed", false,
                "question", question
        );
    }

    /** 获取当前问题 */
    public InterviewQuestionVO getCurrentQuestion(String sessionId) {
        CachedSession session = getOrRestoreSession(sessionId);
        List<InterviewQuestionVO> questions = session.getQuestions(objectMapper);

        if (session.getCurrentIndex() >= questions.size()) {
            return null;        // 所有问题已回答完
        }

        // 更新状态为进行中
        if (session.getStatus() == SessionStatus.CREATED) {
            session.setStatus(SessionStatus.IN_PROGRESS);
            // TODO 更新缓存中的状态

            // 同步到数据库
            try {
                interviewPersistenceService.updateSessionStatus(sessionId, InterviewSessionEntity.SessionStatus.IN_PROGRESS);
            } catch (Exception e) {
                log.warn("更新会话状态失败：{}", e.getMessage());
            }
        }
        return questions.get(session.getCurrentIndex());
    }

    /**
     * 提交答案（并进入下一题）
     * 如果是最后一题，自动触发异步评估
     */
    public SubmitAnswerResponse submitAnswer(SubmitAnswerRequest request) {
        CachedSession session = getOrRestoreSession(request.sessionId());
        List<InterviewQuestionVO> questions = session.getQuestions(objectMapper);

        int index = request.questionIndex();
        if (index < 0 || index >= questions.size()) {
            throw new BusinessException(ErrorCode.INTERVIEW_QUESTION_NOT_FOUND, "无效的问题索引: " + index);
        }

        // 更新问题答案
        InterviewQuestionVO question = questions.get(index);
        InterviewQuestionVO answeredQuestion = question.withAnswer(request.answer());
        questions.set(index, answeredQuestion);

        // 移动到下一题
        int newIndex = index + 1;

        // 检查是否全部完成
        boolean hasNextQuestion = newIndex < questions.size();
        InterviewQuestionVO nextQuestion = hasNextQuestion ? questions.get(newIndex) : null;

        SessionStatus newStatus = hasNextQuestion ? SessionStatus.IN_PROGRESS : SessionStatus.COMPLETED;

        persistSubmittedAnswer(request, index, question, newIndex, newStatus);

        // TODO 更新 Redis 缓存。DB 已经持久化成功，缓存失败时可由后续读取从数据库恢复。

        log.info("会话 {} 提交答案: 问题{}, 剩余{}题",
                request.sessionId(), index, questions.size() - newIndex);

        return new SubmitAnswerResponse(
                hasNextQuestion,
                nextQuestion,
                newIndex,
                questions.size()
        );
    }

    private void persistSubmittedAnswer(SubmitAnswerRequest request, int index,
                                        InterviewQuestionVO question, int newIndex,
                                        SessionStatus newStatus) {
        try {
            InterviewAnswerEntity answerEntity = interviewPersistenceService.saveAnswer(
                    request.sessionId(),
                    index,
                    question.question(),
                    question.category(),
                    request.answer(),
                    0,
                    null        //分数在报告生成时更新
            );
            if (answerEntity == null) {
                log.error("面试答案保存失败：sessionId={}, questionIndex={}", request.sessionId(), request.questionIndex());
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "面试答案保存失败");
            }
            interviewPersistenceService.updateCurrentQuestionIndex(request.sessionId(), newIndex);
            interviewPersistenceService.updateSessionStatus(
                    request.sessionId(),
                    newStatus == SessionStatus.COMPLETED
                    ? InterviewSessionEntity.SessionStatus.COMPLETED
                    : InterviewSessionEntity.SessionStatus.IN_PROGRESS
            );
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("保存答案到数据库失败：sessionId={}, questionIndex={}", request.sessionId(), index, e);
            throw new BusinessException(ErrorCode.INTERVIEW_ANSWER_SAVE_FAILED, "保存答案失败，请稍后重试");
        }
    }


    /** 规范化请求id */
    private String normalizeRequestId(String requestId) {
        if (requestId == null || requestId.isBlank()) {
            return null;
        }
        String normalized = requestId.trim();
        if (!normalized.matches("[A-Za-z0-9_-]{8,64}")) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "requestId 格式不正确");
        }
        return normalized;
    }

    private InterviewSessionVO createSessionInternal(CreateInterviewRequest request) {
        return createSessionInternal(request, null);
    }

    private InterviewSessionVO createSessionInternal(CreateInterviewRequest request, String requestId) {
        // 如果指定了resumeId且未强制创建，检查是否有未完成的会话
        if (request.resumeId() != null && !Boolean.TRUE.equals(request.forceCreate())) {
            Optional<InterviewSessionVO> unfinishedOpt = findUnfinishedSession(request.resumeId());
            if (unfinishedOpt.isPresent()) {
                log.info("检测到未完成的面试会话，返回现有会话: resumeId={}, sessionId={}",
                        request.resumeId(), unfinishedOpt.get().sessionId());
                return unfinishedOpt.get();
            }
        }

        String sessionId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String skillId = request.skillId() != null ? request.skillId() : CommonConstants.InterviewDefaults.SKILL_ID;
        String difficulty = request.difficulty() != null ? request.difficulty() : CommonConstants.InterviewDefaults.DIFFICULTY;
        log.info("创建新面试会话: {}, skill: {}, difficulty: {}, questionCount: {}, resumeId: {}",
                sessionId, skillId, difficulty, request.questionCount(), request.resumeId());

        // TODO 获取历史问题（通用模式按 skillId 查询，有简历时按 resumeId + skillId 精确匹配）

        // TODO 基于 Skill 生成面试问题
        List<InterviewQuestionVO> questions = interviewQuestionService.generateQuestions(
                request.resumeId()
        );

        if (requestId != null) {
            // TODO 保存幂等会话
        } else {
            try {
                InterviewSessionEntity sessionEntity = interviewPersistenceService.saveSession(
                        sessionId, request.resumeId(), questions.size(),
                        questions, request.llmProvider(), skillId, difficulty);
                if (sessionEntity == null) {
                    throw new BusinessException(ErrorCode.INTERNAL_ERROR, "面试会话保存失败");
                }
            } catch (Exception e) {
                log.warn("保存面试会话到数据库失败: {}", e.getMessage());
            }

        }

        // TODO 写入缓存

        return new InterviewSessionVO(
                sessionId,
                request.resumeText() != null ? request.resumeText() : "",
                questions.size(),
                0,
                questions,
                InterviewSessionVO.SessionStatus.CREATED,
                null,
                null
        );
    }

    /** 查找并恢复未完成的面试会话 */
    public Optional<InterviewSessionVO> findUnfinishedSession(Long resumeId) {
        // TODO 查找 redis 缓存
        return Optional.empty();
    }

    /** 获取或恢复会话（优先从缓存获取） */
    private CachedSession getOrRestoreSession(String sessionId) {
        // TODO 1. 尝试从 Redis 缓存获取

        // 2. 缓存未命中，从数据库恢复
        CachedSession restoredSession = restoreSessionFromDatabase(sessionId);
        if (restoredSession == null) {
            throw new BusinessException(ErrorCode.INTERVIEW_SESSION_NOT_FOUND);
        }

        return restoredSession;
    }

    /** 从数据库恢复会话并缓存到 Redis */
    private CachedSession restoreSessionFromDatabase(String sessionId) {
        try {
            Optional<InterviewSessionEntity> entityOpt = interviewPersistenceService.findBySessionId(sessionId);
            return entityOpt.map(this::restoreSessionFromEntity).orElse(null);
        } catch (Exception e) {
            log.error("从数据库恢复会话失败: {}", e.getMessage(), e);
            return null;
        }
    }

    /** 从实体恢复会话并缓存到 Redis */
    private CachedSession restoreSessionFromEntity(InterviewSessionEntity entity) {
        try {
            List<InterviewQuestionVO> questions = objectMapper.readValue(
                    entity.getQuestionsJson(),
                    new TypeReference<>() {
                    }
            );

            // TODO 恢复已保存的答案

            InterviewSessionVO.SessionStatus status = convertStatus(entity.getStatus());

            // TODO 保存到 Redis

            log.info("从数据库恢复会话到 Redis: sessionId={}, currentIndex={}, status={}",
                    entity.getSessionId(), entity.getCurrentQuestionIndex(), entity.getStatus());

            // TODO 返回缓存的会话
            //return sessionCache.getSession(entity.getSessionId()).orElse(null);

            return new CachedSession(
                    entity.getSessionId(),
                    entity.getResume() != null ? entity.getResume().getResumeText() : "",
                    entity.getResume() != null ? entity.getResume().getId() : null,
                    entity.getKnowledgeBaseId(),
                    entity.getInterviewCategory(),
                    questions,
                    entity.getCurrentQuestionIndex(),
                    status,
                    objectMapper
            );
        } catch (Exception e) {
            log.error("恢复会话失败: {}", e.getMessage(), e);
            return null;
        }
    }

    private InterviewSessionVO.SessionStatus convertStatus(InterviewSessionEntity.SessionStatus status) {
        return switch (status) {
            case CREATED -> InterviewSessionVO.SessionStatus.CREATED;
            case IN_PROGRESS -> InterviewSessionVO.SessionStatus.IN_PROGRESS;
            case COMPLETED -> InterviewSessionVO.SessionStatus.COMPLETED;
            case EVALUATED -> InterviewSessionVO.SessionStatus.EVALUATED;
        };
    }
}