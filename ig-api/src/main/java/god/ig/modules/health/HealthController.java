package god.ig.modules.health;

import god.ig.common.ai.LlmProviderRegistry;
import god.ig.common.ai.StructuredOutputInvoker;
import god.ig.common.exception.ErrorCode;
import god.ig.common.result.Result;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Slf4j
@RestController
@RequestMapping("/api/health")
@RequiredArgsConstructor
public class HealthController {

    private final LlmProviderRegistry llmProviderRegistry;
    private final StructuredOutputInvoker structuredOutputInvoker;

    @GetMapping
    public Result<String> health() {
        return Result.success("OK");
    }

    // 临时测试接口
    @GetMapping("/ai-test")
    public Result<String> aiTest() {
        ChatClient chatClient = llmProviderRegistry.getPlainChatClient();
        String reply = chatClient.prompt("你好，你是谁").call().content();
        return Result.success(reply);
    }

    public record Question(String question) {}

    public record QuestionList(List<Question> questions) {}

    @GetMapping("/structured-test")
    public Result<QuestionList> structuredTest() {
        var converter = new BeanOutputConverter<>(QuestionList.class);

        QuestionList result = structuredOutputInvoker.invoke(
                llmProviderRegistry.getPlainChatClient(),
                "你负责生成 Java 面试题。\n\n" + converter.getFormat(),
                "生成一道 Spring 事务面试题。",
                converter,
                ErrorCode.INTERVIEW_QUESTION_GENERATION_FAILED,
                "面试题生成失败：",
                "structured_test",
                log
        );

        return Result.success(result);
    }

}
