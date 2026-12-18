package god.ig.modules.interview.service;

import god.ig.common.ai.LlmProviderRegistry;
import god.ig.common.evaluation.EvaluationReport;
import god.ig.common.evaluation.QaRecord;
import god.ig.common.evaluation.UnifiedEvaluationService;
import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import god.ig.common.log.ErrorLogSanitizer;
import god.ig.modules.interview.model.InterviewAnswerEntity;
import god.ig.modules.interview.model.InterviewSessionEntity;
import god.ig.modules.interview.repository.InterviewAnswerRepository;
import god.ig.modules.interview.skill.InterviewSkillService;
import god.ig.modules.interview.vo.InterviewQuestionVO;
import god.ig.modules.interview.vo.InterviewReportVO;
import god.ig.modules.resume.model.ResumeEntity;
import god.ig.modules.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 文字面试答案评估服务
 * 职责：DTO 适配器，将 InterviewQuestionDTO 转为通用 QaRecord，调用 UnifiedEvaluationService
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnswerEvaluationService {

    private final InterviewSkillService skillService;
    private final InterviewPersistenceService persistenceService;
    private final UnifiedEvaluationService unifiedEvaluationService;

    private final ObjectMapper objectMapper;
    private final InterviewAnswerRepository answerRepository;
    private final ResumeRepository resumeRepository;
    private final LlmProviderRegistry llmProviderRegistry;

    public InterviewReportVO evaluateInterview(String sessionId) {
        InterviewSessionEntity session = persistenceService.findBySessionId(sessionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INTERVIEW_SESSION_NOT_FOUND));

        if (session.getStatus() != InterviewSessionEntity.SessionStatus.COMPLETED) {
            throw new BusinessException(ErrorCode.INTERVIEW_NOT_COMPLETED);
        }

        if (!StringUtils.hasText(session.getQuestionsJson())) {
            throw new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED, "会话没有题目记录");
        }

        List<InterviewQuestionVO> questions;
        try {
            questions = objectMapper.readValue(
                    session.getQuestionsJson(),
                    new TypeReference<>() {}
            );
        } catch (JacksonException e) {
            throw new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED, "会话题目解析失败", e);
        }

        if (questions == null || questions.isEmpty()) {
            throw new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED, "会话没有题目记录");
        }

        Map<Integer, String> answersByIndex = new HashMap<>();
        for (InterviewAnswerEntity answer :
                answerRepository.findBySession_SessionIdOrderByQuestionIndex(sessionId)) {
            answersByIndex.put(answer.getQuestionIndex(), answer.getUserAnswer());
        }

        List<InterviewQuestionVO> answeredQuestions = new ArrayList<>(questions.size());
        for (InterviewQuestionVO question : questions) {
            String answer = answersByIndex.get(question.questionIndex());
            if (!StringUtils.hasText(answer)) {
                throw new BusinessException(ErrorCode.INTERVIEW_NOT_COMPLETED,
                        "题号 " + question.questionIndex() + " 缺少作答");
            }
            answeredQuestions.add(question.withAnswer(answer));
        }

        String resumeText = session.getResumeId() == null ? ""
                : resumeRepository.findById(session.getResumeId())
                .map(ResumeEntity::getResumeText)
                .orElse("");

        return evaluateInterview(
                llmProviderRegistry.getPlainChatClient(session.getLlmProvider()),
                sessionId, resumeText, answeredQuestions
        );
    }

    /**
     * 评估完整面试并生成报告
     */
    public InterviewReportVO evaluateInterview(
            ChatClient chatClient,
            String sessionId,
            String resumeText,
            List<InterviewQuestionVO> questions) {
        log.info("开始评估面试: {}, 共{}题", sessionId, questions.size());

        try {
            // 转为通用的问答记录
            List<QaRecord> qaRecords = questions.stream()
                    .map(q -> new QaRecord(
                            q.questionIndex(),
                            q.question(), q.category(),
                            q.userAnswer()
                    )).toList();

            // 获取参考上下文
            String referenceContext = buildQuestionReferenceContext(questions);
            if (referenceContext.isBlank()) {
                referenceContext = skillService.buildEvaluationReferenceSectionSafe(
                        persistenceService.findBySessionId(sessionId)
                                .map(InterviewSessionEntity::getSkillId).orElse(null)
                );
            }

            // 调用通用评估服务
            EvaluationReport report = unifiedEvaluationService.evaluate(chatClient, sessionId, qaRecords, resumeText, referenceContext);

            // 转为文字面试专用 DTO
            return withQuestionReferences(toInterviewReportDTO(report), questions);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("面试评估失败: {}", ErrorLogSanitizer.summarize(e), ErrorLogSanitizer.forLogging(e));
            throw new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED, "面试评估失败");
        }
    }

    private InterviewReportVO toInterviewReportDTO(EvaluationReport report) {
        return new InterviewReportVO(
                report.sessionId(),
                report.totalQuestions(),
                report.overallScore(),
                report.categoryScores().stream()
                        .map(cs -> new InterviewReportVO.CategoryScore(cs.category(), cs.score(), cs.questionCount()))
                        .toList(),
                report.questionDetails().stream()
                        .map(qe -> new InterviewReportVO.QuestionEvaluation(qe.questionIndex(), qe.question(), qe.category(),
                                qe.userAnswer(), qe.score(), qe.feedback()))
                        .toList(),
                report.overallFeedback(),
                report.strengths(),
                report.improvements(),
                report.referenceAnswers().stream()
                        .map(ra -> new InterviewReportVO.ReferenceAnswer(ra.questionIndex(), ra.question(),
                                ra.referenceAnswer(), ra.keyPoints()))
                        .toList()
        );
    }

    private InterviewReportVO withQuestionReferences(InterviewReportVO report,
                                                      List<InterviewQuestionVO> questions) {
        List<InterviewReportVO.ReferenceAnswer> references = report.referenceAnswers().stream()
                .map(reference -> {
                    InterviewQuestionVO question = questions.stream()
                            .filter(item -> item.questionIndex() == reference.questionIndex())
                            .findFirst()
                            .orElse(null);
                    if (question == null || question.referenceAnswer() == null
                            || question.referenceAnswer().isBlank()) {
                        return reference;
                    }
                    return new InterviewReportVO.ReferenceAnswer(
                            reference.questionIndex(),
                            reference.question(),
                            question.referenceAnswer(),
                            question.keyPoints() != null ? question.keyPoints() : List.of()
                    );
                })
                .toList();
        return new InterviewReportVO(
                report.sessionId(),
                report.totalQuestions(),
                report.overallScore(),
                report.categoryScores(),
                report.questionDetails(),
                report.overallFeedback(),
                report.strengths(),
                report.improvements(),
                references
        );
    }

    /** 构建问题参考上下文 */
    private String buildQuestionReferenceContext(List<InterviewQuestionVO> questions) {
        StringBuilder sb = new StringBuilder();
        for (InterviewQuestionVO question : questions) {
            if (!hasQuestionReference(question)) {
                continue;
            }
            sb.append("问题").append(question.questionIndex() + 1).append(": ").append(question.question()).append("\n");
            appendIfPresent(sb, "参考答案", question.referenceAnswer());
            if (question.keyPoints() != null && !question.keyPoints().isEmpty()) {
                sb.append("评分要点: ").append(String.join(": ", question.keyPoints())).append('\n');
            }

            appendIfPresent(sb, "评分规则", question.scoringRubric());
            sb.append('\n');
        }
        return sb.toString();
    }

    /** 如果存在则追加 */
    private void appendIfPresent(StringBuilder sb, String label, String value) {
        if (hasText(value)) {
            sb.append(label).append(": ").append(value.trim()).append('\n');
        }
    }

    private boolean hasQuestionReference(InterviewQuestionVO question) {
        return hasText(question.referenceAnswer())
                || hasText(question.scoringRubric())
                || (question.keyPoints() != null && !question.keyPoints().isEmpty());
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
