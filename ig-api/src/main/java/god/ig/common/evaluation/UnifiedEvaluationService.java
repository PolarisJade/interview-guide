package god.ig.common.evaluation;

import god.ig.common.ai.StructuredOutputInvoker;
import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.*;

/**
 * 统一面试评估服务
 * 文字面试和语音面试共用的评估逻辑：分批评估 + 结构化输出 + 二次汇总 + 降级兜底
 */
@Slf4j
@Service
public class UnifiedEvaluationService {

    public final StructuredOutputInvoker invoker;
    private final BeanOutputConverter<BatchReportDTO> converter = new BeanOutputConverter<>(BatchReportDTO.class);

    private static final int MAX_REFERENCE_CONTEXT_CHARS = 6000;

    //private final int fallbackMaxExtraCalls;

    public UnifiedEvaluationService(
            StructuredOutputInvoker invoker
            //InterviewEvaluationProperties evaluationProperties
    ) {
        this.invoker = invoker;
        //this.fallbackMaxExtraCalls = Math.max(0, evaluationProperties.getFallbackMaxExtraCalls());
    }

    /**
     * 评估面试问答（文字和语音通用）
     *
     * @param chatClient  LLM 客户端
     * @param sessionId   会话ID（用于日志）
     * @param qaRecords   问答记录列表
     * @param resumeText  简历摘要（可选，可为 null）
     * @return 评估报告
     */
    public EvaluationReport evaluate(ChatClient chatClient,
                                     String sessionId,
                                     List<QaRecord> qaRecords,
                                     String resumeText) {
        return evaluate(chatClient, sessionId, qaRecords, resumeText, null);
    }

    public EvaluationReport evaluate(ChatClient chatClient,
                                     String sessionId,
                                     List<QaRecord> qaRecords,
                                     String resumeText,
                                     String referenceContext) {
        if (qaRecords == null || qaRecords.isEmpty()) {
            throw new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED, "没有可评估的问答");
        }

        Set<Integer> expectedIndexes = new HashSet<>();
        StringBuilder qaText = new StringBuilder();
        for (QaRecord qa : qaRecords) {
            if (!expectedIndexes.add(qa.questionIndex())) {
                throw new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED, "输入中有重复题号");
            }
            qaText.append("题号：").append(qa.questionIndex()).append('\n')
                    .append("题干：").append(qa.question()).append('\n')
                    .append("分类：").append(qa.category()).append('\n')
                    .append("作答：").append(qa.userAnswer()).append("\n\n");
        }

        String systemPrompt = """
                你是面试评估员。根据题干和候选人的实际作答逐题评分。
                每题给出 0 到 100 的整数分数、反馈、参考答案和评分要点。
                每个 questionIndex 必须原样返回且只出现一次。
                另外给出总体评价、优势和改进建议。

                """ + converter.getFormat();

        String userPrompt = """
                <data-boundary>
                简历：
                %s

                评分参考：
                %s

                问答记录：
                %s
                </data-boundary>
                """.formatted(limit(resumeText, 3000), limit(referenceContext, 6000), qaText);

        BatchReportDTO batch = invoker.invoke(
                chatClient, systemPrompt, userPrompt, converter,
                ErrorCode.INTERVIEW_EVALUATION_FAILED,
                "面试评估失败：", "interview_evaluation", log
        );

        if (batch == null || batch.questionEvaluations() == null
                || !StringUtils.hasText(batch.overallFeedback())) {
            throw new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED, "模型返回的评估报告不完整");
        }

        Map<Integer, QuestionEvalDTO> byIndex = new HashMap<>();
        for (QuestionEvalDTO item : batch.questionEvaluations()) {
            if (item == null || item.score() < 0 || item.score() > 100
                    || !StringUtils.hasText(item.feedback())) {
                throw new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED, "模型返回的逐题评分无效");
            }
            if (byIndex.putIfAbsent(item.questionIndex(), item) != null) {
                throw new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED, "模型返回了重复题号");
            }
        }

        if (!byIndex.keySet().equals(expectedIndexes)) {
            throw new BusinessException(ErrorCode.INTERVIEW_EVALUATION_FAILED, "评估结果与原题号不匹配");
        }

        List<EvaluationReport.QuestionEvaluation> details = new ArrayList<>();
        List<EvaluationReport.ReferenceAnswer> references = new ArrayList<>();
        Map<String, IntSummaryStatistics> scoresByCategory = new LinkedHashMap<>();

        for (QaRecord qa : qaRecords) {
            QuestionEvalDTO item = byIndex.get(qa.questionIndex());
            String category = StringUtils.hasText(qa.category()) ? qa.category() : "未分类";

            details.add(new EvaluationReport.QuestionEvaluation(
                    qa.questionIndex(), qa.question(), category, qa.userAnswer(),
                    item.score(), item.feedback()
            ));
            references.add(new EvaluationReport.ReferenceAnswer(
                    qa.questionIndex(), qa.question(),
                    item.referenceAnswer() == null ? "" : item.referenceAnswer(),
                    textItems(item.keyPoints())
            ));
            scoresByCategory.computeIfAbsent(category, key -> new IntSummaryStatistics())
                    .accept(item.score());
        }

        List<EvaluationReport.CategoryScore> categoryScores = scoresByCategory.entrySet().stream()
                .map(entry -> new EvaluationReport.CategoryScore(
                        entry.getKey(), (int) entry.getValue().getAverage(),
                        (int) entry.getValue().getCount()
                ))
                .toList();

        int overallScore = (int) details.stream()
                .mapToInt(EvaluationReport.QuestionEvaluation::score)
                .average().orElse(0);

        return new EvaluationReport(
                sessionId, details.size(), overallScore, categoryScores, details,
                batch.overallFeedback(), textItems(batch.strengths()),
                textItems(batch.improvements()), references
        );
    }

    private List<BatchResult> evaluateInBatches(ChatClient chatClient, String sessionId,
                                                String resumeContext, List<QaRecord> qaRecords,
                                                String referenceContext) {
        List<BatchResult> results = new ArrayList<>();
        // int[] extraBudget = {fallbackMaxExtraCalls};

        // TODO
        return null;
    }

    private String limit(String text, int maxLength) {
        return text == null ? "" : text.substring(0, Math.min(text.length(), maxLength));
    }

    private List<String> textItems(List<String> items) {
        return items == null ? List.of() : items.stream().filter(StringUtils::hasText).toList();
    }

    record QuestionEvalDTO(
            int questionIndex,
            int score,
            String feedback,
            String referenceAnswer,
            List<String> keyPoints
    ) {}

    // 批次评估结果
    record BatchReportDTO(
            int overallScore,
            String overallFeedback,
            List<String> strengths,
            List<String> improvements,
            List<QuestionEvalDTO> questionEvaluations
    ) {}

    private record BatchResult(
            List<Integer> questionIndexes,
            BatchReportDTO report
    ) {}
}
