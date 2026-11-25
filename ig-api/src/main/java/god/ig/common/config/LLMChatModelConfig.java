package god.ig.common.config;

import com.openai.client.OpenAIClientImpl;
import com.openai.core.ClientOptions;
import com.openai.core.Timeout;
import com.openai.credential.BearerTokenCredential;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.http.okhttp.SpringAiOpenAiHttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class LLMChatModelConfig {

    @Bean
    public OpenAiChatModel chatModel(
            @Value("${app.ai.base-url}") String baseUrl,
            @Value("${app.ai.api-key}") String apiKey,
            @Value("${app.ai.model}") String model
    ) {
        //超时配置
        Timeout timeout = Timeout.builder()
                .connect(Duration.ofMillis(10000))
                .read(Duration.ofMillis(300000))
                .build();

        //客户端选项
        ClientOptions options = ClientOptions.Companion.builder()
                .apiKey(apiKey)
                .credential(BearerTokenCredential.create(apiKey))
                .baseUrl(baseUrl)
                .timeout(timeout)
                .httpClient(SpringAiOpenAiHttpClient.builder().timeout(timeout).build()).build();

        //构建OpenAI客户端
        OpenAIClientImpl client = new OpenAIClientImpl(options);

        //聊天选项
        OpenAiChatOptions chatOptions = OpenAiChatOptions.builder()
                .model(model)
                .temperature(0.2)
                .build();

        //构建chatModel
        return OpenAiChatModel.builder()
                .openAiClient(client)
                .openAiClientAsync(client.async())
                .options(chatOptions)
                .build();
    }
}
