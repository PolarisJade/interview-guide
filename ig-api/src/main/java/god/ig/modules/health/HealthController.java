package god.ig.modules.health;

import god.ig.common.ai.LlmProviderRegistry;
import god.ig.common.result.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/health")
@RequiredArgsConstructor
public class HealthController {

    private final LlmProviderRegistry llmProviderRegistry;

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

}
