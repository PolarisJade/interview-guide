package god.ig.common.ai;

import com.openai.client.OpenAIClient;
import god.ig.common.config.LlmProviderProperties;
import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import god.ig.modules.llmprovider.model.LlmGlobalSettingEntity;
import god.ig.modules.llmprovider.repository.LlmGlobalSettingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;


@Component
@Slf4j
@RequiredArgsConstructor
public class LlmProviderRegistry {

    private final LlmGlobalSettingRepository globalSettingRepository;

    private final LlmProviderProperties properties;
    private final Map<String, ChatClient> clientCache = new ConcurrentHashMap<>();
    private final Map<String, OpenAiChatModel> chatModelCache = new ConcurrentHashMap<>();


    public ChatClient getPlainChatClient() {
        return getPlainChatClient(resolveDefaultChatProviderId());
    }

    public ChatClient getDefaultChatClient() {
        return getChatClient(resolveDefaultChatProviderId());
    }

    public ChatClient getPlainChatClient(String providerId) {
        String id = resolveProviderId(providerId);
        return clientCache.computeIfAbsent(id + ":plain", _ -> createPlainChatClient(id));
    }

    public ChatClient getChatClient(String providerId) {
        return clientCache.computeIfAbsent(providerId, id -> {
            log.info("[LlmProviderRegistry] Creating new client for provider: {}", id);
            return createChatClient(id);
        });
    }

    private String resolveProviderId(String providerId) {
        if (providerId == null || providerId.isBlank() || "default".equalsIgnoreCase(providerId.trim())) {
            return resolveDefaultChatProviderId();
        }
        return providerId;
    }

    private String resolveDefaultChatProviderId() {
        if(globalSettingRepository == null) {
            return properties.getDefaultProvider();
        }
        return globalSettingRepository.findById(LlmGlobalSettingEntity.SINGLETON_ID)
                .map(LlmGlobalSettingEntity::getDefaultChatProviderId)
                .filter(id -> !isBlank(id))
                .orElse(properties.getDefaultProvider());
    }

    private ChatClient createPlainChatClient(String providerId) {
        OpenAiChatModel chatModel = getChatModel(providerId);
        ChatClient.Builder builder = ChatClient.builder(chatModel);

        // TODO 添加advisors

        log.info("[LlmProviderRegistry] Created plain ChatClient (no tools) for {}", providerId);
        return builder.build();
    }

    private ChatClient createChatClient(String providerId) {
        OpenAiChatModel chatModel = getChatModel(providerId);

        ChatClient.Builder builder = ChatClient.builder(chatModel);

        // TODO 添加interview skills

        // TODO 添加advisors

        return builder.build();
    }

    private OpenAiChatModel getChatModel(String providerId) {
        return chatModelCache.computeIfAbsent(providerId, id -> {
            log.info("[LlmProviderRegistry] Creating new ChatModel for provider: {}", id);
            return buildChatModel(id);
        });
    }

    private OpenAiChatModel buildChatModel(String providerId) {
        Map<String, LlmProviderProperties.ProviderConfig> providers = properties.getProviders();
        LlmProviderProperties.ProviderConfig config = providers == null ? null : providers.get(providerId);

        if (config == null) {
            throw new BusinessException(ErrorCode.PROVIDER_NOT_FOUND, "未知的 Chat Provider：" + providerId);
        }

        if (!StringUtils.hasText(config.getBaseUrl())
                || !StringUtils.hasText(config.getApiKey())
                || !StringUtils.hasText(config.getModel())) {
            throw new BusinessException(ErrorCode.PROVIDER_CONFIG_READ_FAILED,
                    "聊天 Provider 缺少 base-url、api-key 或 model：" + providerId);
        }

        OpenAIClient client = ApiPathResolver.buildOpenAiClient(
                config.getBaseUrl(), config.getApiKey());

        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(config.getModel())
                .temperature(config.getTemperature() == null ? 0.2 : config.getTemperature())
                .build();

        return OpenAiChatModel.builder()
                .openAiClient(client)
                .openAiClientAsync(client.async())
                .options(options)
                .build();
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
