package god.ig.modules.interview.service;

import god.ig.common.ai.LlmProviderRegistry;
import god.ig.common.ai.StructuredOutputInvoker;
import god.ig.common.constant.CommonConstants;
import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import god.ig.modules.interview.model.HistoricalQuestion;
import god.ig.modules.interview.skill.InterviewSkillService;
import god.ig.modules.interview.vo.InterviewQuestionVO;
import god.ig.modules.resume.model.ResumeEntity;
import god.ig.modules.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Service;
import god.ig.modules.interview.skill.InterviewSkillService.SkillDTO;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
@Service
@RequiredArgsConstructor
public class InterviewQuestionService {

    private final LlmProviderRegistry llmProviderRegistry;
    private final StructuredOutputInvoker structuredOutputInvoker;
    private final ResumeRepository resumeRepository;

    private final InterviewSkillService skillService;

    private static final Map<String, String> DIFFICULTY_DESCRIPTIONS = Map.of(
            "junior", "校招/0-1年经验。考察基础概念和简单应用。",
            "mid", "1-3年经验。考察原理理解和实战经验。",
            "senior", "3年+经验。考察架构设计和深度调优。"
    );

    private record QuestionListDTO(List<QuestionDTO> questions) {}

    public record QuestionDTO(String question,
                               String type,
                               String category,
                               String topicSummary,
                               List<String> followUps
    ) {}

    public List<InterviewQuestionVO> generateQuestions(Long resumeId) {
        ResumeEntity resume = resumeRepository.findById(resumeId)
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESUME_NOT_FOUND,
                        "简历不存在：" + resumeId
                ));

        var converter = new BeanOutputConverter<>(QuestionListDTO.class);

        String systemPrompt = """
            你是一名资深 Java 面试官。
            请根据用户提供的简历生成 3 道面试题。
            每道题必须包含题目、类型、分类、考察点和追问。
            只返回 JSON，不要返回 Markdown 或解释文字。

            %s
            """.formatted(converter.getFormat());

        String userPrompt = """
            以下是候选人的简历内容。
            <data-boundary>
            %s
            </data-boundary>

            请根据这份简历生成 3 道有针对性的 Java 面试题。
            """.formatted(resume.getResumeText());

        QuestionListDTO result = structuredOutputInvoker.invoke(
                llmProviderRegistry.getPlainChatClient(),
                systemPrompt,
                userPrompt,
                converter,
                ErrorCode.INTERVIEW_QUESTION_GENERATION_FAILED,
                "面试题生成失败：",
                "interview_question_generation",
                log
        );

        AtomicInteger index = new AtomicInteger();
        return result.questions.stream()
                .map(question -> InterviewQuestionVO.create(
                        index.getAndIncrement(),
                        question.question,
                        question.type,
                        question.category())
                )
                .toList();
    }

    public List<InterviewQuestionVO> generateQuestionsBySkill(
            String llmProvider,
            String skillId,
            String difficulty,
            String resumeText,
            int questionCount,
            List<HistoricalQuestion> historicalQuestions,
            List<InterviewSkillService.CategoryDTO> customCategories,
            String jdText) {

        InterviewSkillService.SkillDTO skill = resolveSkill(skillId, customCategories, jdText);
        String difficultyDesc = resolveDifficulty(difficulty);
        ChatClient questionChatClient =
                llmProviderRegistry.getPlainChatClient(llmProvider);

        boolean hasResume = resumeText != null && !resumeText.isBlank();
        // TODO 构建历史提问
        String historicalSection = buildHistoricalSection(historicalQuestions);

        // TODO
        return null;

    }


    private String resolveDifficulty(String difficulty) {
        return difficulty != null
                ? difficulty
                : DIFFICULTY_DESCRIPTIONS.get(CommonConstants.InterviewDefaults.DIFFICULTY);
    }

    /** 构建历史提问 */
    private String buildHistoricalSection(List<HistoricalQuestion> historicalQuestions) {
        return "暂无历史提问";
    }

    private SkillDTO resolveSkill(String skillId, List<InterviewSkillService.CategoryDTO> customCategories, String jdText) {
        if (InterviewSkillService.CUSTOM_SKILL_ID.equals(skillId)
                && customCategories != null && !customCategories.isEmpty()) {
            return skillService.buildCustomSkill(customCategories, jdText != null ? jdText : "");
        }
        return skillService.getSkill(skillId);
    }

    private List<InterviewQuestionVO> generateDirectionOnly(
            ChatClient questionClient, InterviewSkillService.SkillDTO skill, String difficultyDesc,
            int questionCount, String historicalSection) {
        // TODO
        return null;
    }
}
