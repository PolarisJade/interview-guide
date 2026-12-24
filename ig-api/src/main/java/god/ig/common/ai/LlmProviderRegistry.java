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
import io.micrometer.observation.ObservationRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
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

    private final ObservationRegistry observationRegistry;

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

    public EmbeddingModel getDefaultEmbeddingModel() {
        return getEmbeddingModel(resolveDefaultEmbeddingProviderId());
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

    public EmbeddingModel getEmbeddingModel(String providerId) {
        return embeddingModelCache.computeIfAbsent(providerId, id -> {
            log.info("[LlmProviderRegistry] Creating new embedding model for provider: {}", id);
            return createEmbeddingModel(id);
        });
    }

    private String resolveProviderId(String providerId) {
        if (providerId == null || providerId.isBlank() || "default".equalsIgnoreCase(providerId.trim())) {
            return resolveDefaultChatProviderId();
        }
        return providerId;
    }

    private String resolveDefaultEmbeddingProviderId() {
        if (globalSettingRepository == null) {
            return !isBlank(properties.getDefaultEmbeddingProvider())
                    ? properties.getDefaultEmbeddingProvider()
                    : properties.getDefaultProvider();
        }
        return globalSettingRepository.findById(LlmGlobalSettingEntity.SINGLETON_ID)
                .map(LlmGlobalSettingEntity::getDefaultEmbeddingProviderId)
                .filter(id -> !isBlank(id))
                .orElseGet(() -> !isBlank(properties.getDefaultEmbeddingProvider())
                        ? properties.getDefaultEmbeddingProvider()
                        : properties.getDefaultProvider());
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

    private EmbeddingModel createEmbeddingModel(String providerId) {
        ProviderSnapshot config = loadProviderOrThrow(providerId);
        if (!config.supportsEmbedding() || isBlank(config.embeddingModel())) {
            throw new BusinessException(ErrorCode.PROVIDER_CONFIG_READ_FAILED,
                    "Provider '" + providerId + "' 未配置可用的 Embedding 模型，无法执行知识库向量化");
        }

        // 模型名和自定义别名不能证明能力；实际支持情况由 Embedding 接口确认。
        log.info("[LlmProviderRegistry] Building EmbeddingModel - Provider: {}, BaseUrl: {}, Model: {}",
                providerId, config.baseUrl(), config.embeddingModel());

        OpenAIClient openAiClient = ApiPathResolver.buildOpenAiClient(config.baseUrl(), config.apiKey());
        OpenAiEmbeddingOptions options = OpenAiEmbeddingOptions.builder()
                .model(config.embeddingModel())
                .dimensions(resolveEmbeddingDimensions(config.embeddingDimensions()))
                .build();

        return OpenAiEmbeddingModel.builder()
                .openAiClient(openAiClient)
                .metadataMode(MetadataMode.EMBED)
                .options(options)
                .observationRegistry(observationRegistry != null ? observationRegistry : ObservationRegistry.NOOP)
                .build();
    }

    private Integer resolveEmbeddingDimensions(Integer configuredDimensions) {
        if (configuredDimensions != null && configuredDimensions > 0) {
            return configuredDimensions;
        }
        return properties.getEmbeddingDimensions();
    }

    private ProviderSnapshot loadProviderOrThrow(String providerId) {
        if (llmProviderRepository == null) {
            return loadProviderFromPropertiesOrThrow(providerId);
        }

        LlmProviderEntity entity = llmProviderRepository.findById(providerId)
                .filter(LlmProviderEntity::isEnabled)
                .orElseThrow(() -> new IllegalArgumentException("Unknown LLM provider: " + providerId));

        return new ProviderSnapshot(
                entity.getId(),
                entity.getBaseUrl(),
                encryptionService.decrypt(entity.getApiKeyNonce(), entity.getApiKeyCiphertext()),
                entity.getModel(),
                entity.getEmbeddingModel(),
                entity.getEmbeddingDimensions(),
                entity.isSupportsEmbedding(),
                entity.getTemperature()
        );
    }

    private ProviderSnapshot loadProviderFromPropertiesOrThrow(String providerId) {
        LlmProviderProperties.ProviderConfig config = properties.getProviders().get(providerId);
        if (config == null) {
            log.error("[LlmProviderRegistry] Provider config not found: {}", providerId);
            throw new IllegalArgumentException("Unknown LLM provider: " + providerId);
        }
        boolean supportsEmbedding = Boolean.TRUE.equals(config.getSupportsEmbedding())
                || !isBlank(config.getEmbeddingModel());
        return new ProviderSnapshot(
                providerId,
                config.getBaseUrl(),
                config.getApiKey(),
                config.getModel(),
                config.getEmbeddingModel(),
                config.getEmbeddingDimensions(),
                supportsEmbedding,
                config.getTemperature()
        );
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

    private record ProviderSnapshot(
            String id,
            String baseUrl,
            String apiKey,
            String model,
            String embeddingModel,
            Integer embeddingDimensions,
            boolean supportsEmbedding,
            Double temperature
    ) {}
}
