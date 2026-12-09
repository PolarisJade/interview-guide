package god.ig.modules.resume.service;

import god.ig.common.ai.LlmProviderRegistry;
import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import god.ig.modules.interview.model.ResumeAnalysisResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * 简历评分服务
 * 使用Spring AI调用LLM对简历进行评分和建议
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResumeGradingService {

    private final LlmProviderRegistry llmProviderRegistry;          // 你的 ChatModel Bean
    private final ObjectMapper objectMapper;          // Jackson，Spring Boot 自动提供

    // 中间DTO用于接收AI响应
    private record ResumeAnalysisResponseDTO(
            int overallScore,
            ResumeAnalysisResponse.ScoreDetail scoreDetail,
            String summary,
            List<String> strengths,
            List<ResumeAnalysisResponse.Suggestion> suggestions
    ) {}


    /**
     * 分析简历并返回评分和建议
     *
     * @param resumeText 简历文本内容
     * @return 分析结果
     */
    public ResumeAnalysisResponse analyzeResume(String resumeText) {
        log.info("开始分析简历，文本长度: {} 字符", resumeText.length());

        try {
            String prompt = buildPrompt(resumeText);
            ChatClient chatClient = llmProviderRegistry.getDefaultChatClient();
            String aiResponse = chatClient.prompt().messages(new UserMessage(prompt)).call().content();
            log.debug("AI 原始返回: {}", aiResponse);

            String json = extractJson(aiResponse);
            ResumeAnalysisResponseDTO dto = objectMapper.readValue(json, ResumeAnalysisResponseDTO.class);

            ResumeAnalysisResponse result = convertToResponse(dto, resumeText);
            log.info("简历分析完成，总分: {}", result.overallScore());
            return result;

        } catch (BusinessException e) {
            throw e;   // 业务异常直接抛，让全局异常处理器兜底
        } catch (Exception e) {
            log.error("简历分析失败", e);
            throw new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "简历分析失败");
        }
    }


    private ResumeAnalysisResponse convertToResponse(ResumeAnalysisResponseDTO dto, String originalText) {
        return new ResumeAnalysisResponse(
                dto.overallScore(),
                dto.scoreDetail,
                dto.summary(),
                dto.strengths(),
                dto.suggestions,
                originalText
        );
    }

    private String buildPrompt(String resumeText) {
        return """
            你是一位资深的 HR 和简历评审专家，请对下面这份简历进行专业评分和分析。

            ## 评分规则
            总分 100 分，由以下五个维度组成：
            - contentScore：内容完整性（0-25 分）
            - structureScore：结构清晰度（0-20 分）
            - skillMatchScore：技能匹配度（0-25 分）
            - expressionScore：表达专业性（0-15 分）
            - projectScore：项目经验（0-15 分）
            overallScore 为以上五项之和。

            ## 输出要求
            只输出一个 JSON 对象，不要输出任何解释文字、不要用 markdown 代码块包裹。
            JSON 字段结构如下：
            {
              "overallScore": 数字,
              "scoreDetail": {
                "contentScore": 数字,
                "structureScore": 数字,
                "skillMatchScore": 数字,
                "expressionScore": 数字,
                "projectScore": 数字
              },
              "summary": "整体评价的摘要文字",
              "strengths": ["优点1", "优点2", "优点3"],
              "suggestions": [
                {
                  "category": "类别",
                  "priority": "高/中/低",
                  "issue": "问题描述",
                  "recommendation": "具体建议"
                }
              ]
            }

            ## 简历内容
            %s
            """.formatted(resumeText);
    }

    private String extractJson(String aiResponse) {
        if (aiResponse == null || aiResponse.isBlank()) {
            throw new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "AI 返回内容为空");
        }

        String content = aiResponse.trim();

        // 去掉 ```json ... ``` 代码块标记
        content = content.replaceAll("(?s)```json\\s*", "");
        content = content.replaceAll("(?s)```", "");

        // 截取第一个 { 到最后一个 } 之间的内容
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        if (start < 0 || end < 0 || end <= start) {
            log.error("AI 返回内容中找不到 JSON: {}", aiResponse);
            throw new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "AI 返回内容不是有效的 JSON");
        }

        return content.substring(start, end + 1);
    }

}
