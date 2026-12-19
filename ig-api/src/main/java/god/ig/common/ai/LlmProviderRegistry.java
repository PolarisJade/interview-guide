package god.ig.common.ai;

import com.openai.client.OpenAIClient;
import god.ig.common.config.LlmProviderProperties;
import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import god.ig.modules.llmprovider.model.LlmGlobalSettingEntity;
import god.ig.modules.llmprovider.model.LlmProviderEntity;
import god.ig.modules.llmprovider.repository.LlmGlobalSettingRepository;
import god.ig.modules.llmprovider.repository.LlmProviderRepository;
import god.ig.modules.llmprovider.service.ApiKeyEncryptionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.embedding.EmbeddingModel;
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
    private final LlmProviderRepository llmProviderRepository;

    private final ApiKeyEncryptionService encryptionService;

    private final LlmProviderProperties properties;
    private final Map<String, ChatClient> clientCache = new ConcurrentHashMap<>();
    private final Map<String, OpenAiChatModel> chatModelCache = new ConcurrentHashMap<>();
    private final Map<String, EmbeddingModel> embeddingModelCache = new ConcurrentHashMap<>();


    /**
     * 清空缓存，重新加载所有 provider。
     */
    public void reload() {
        int size = clientCache.size() + chatModelCache.size() + embeddingModelCache.size();
        clientCache.clear();
        chatModelCache.clear();
        embeddingModelCache.clear();
        log.info("[LlmProviderRegistry] Cache cleared ({} entries). Next access will re-create clients.", size);
    }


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

    /**
     * Get a ChatClient for the specified provider, falling back to the default if null, blank, or
     * the legacy "default" alias.
     */
    public ChatClient getChatClientOrDefault(String providerId) {
        return getChatClient(resolveProviderId(providerId));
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
        LlmProviderEntity provider = llmProviderRepository.findById(providerId)
                .filter(LlmProviderEntity::isEnabled)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROVIDER_NOT_FOUND,
                        "聊天 Provider 不存在或未启用：" + providerId));

        String apiKey = encryptionService.decrypt(
                provider.getApiKeyNonce(), provider.getApiKeyCiphertext());

        if (!StringUtils.hasText(provider.getBaseUrl())
                || !StringUtils.hasText(apiKey)
                || !StringUtils.hasText(provider.getModel())) {
            throw new BusinessException(ErrorCode.PROVIDER_CONFIG_READ_FAILED,
                    "聊天 Provider 缺少 base-url、api-key 或 model：" + providerId);
        }

        OpenAIClient client = ApiPathResolver.buildOpenAiClient(provider.getBaseUrl(), apiKey);
        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(provider.getModel())
                .temperature(provider.getTemperature() == null ? 0.2 : provider.getTemperature())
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
