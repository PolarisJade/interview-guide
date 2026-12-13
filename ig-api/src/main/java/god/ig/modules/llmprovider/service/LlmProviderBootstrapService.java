package god.ig.modules.llmprovider.service;

import god.ig.common.config.LlmProviderProperties;
import god.ig.common.transaction.TransactionalExecutor;
import god.ig.modules.llmprovider.model.LlmGlobalSettingEntity;
import god.ig.modules.llmprovider.model.LlmProviderEntity;
import god.ig.modules.llmprovider.repository.LlmGlobalSettingRepository;
import god.ig.modules.llmprovider.repository.LlmProviderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class LlmProviderBootstrapService implements ApplicationRunner {

    private final LlmProviderProperties properties;
    private final TransactionalExecutor transactionalExecutor;

    private final LlmProviderRepository providerRepository;
    private final LlmGlobalSettingRepository globalSettingRepository;

    private final ApiKeyEncryptionService encryptionService;

    @Override
    public void run(@NonNull ApplicationArguments args) {
        transactionalExecutor.run(this::seedProvidersIfNecessary);
    }

    public void seedProvidersIfNecessary() {
        if (providerRepository.count() == 0) {
            seedProvider();
        }
        ensureGlobalSetting();
    }


    private void seedProvider() {
        Map<String, LlmProviderProperties.ProviderConfig> providers = properties.getProviders();
        if (providers == null || providers.isEmpty()) {
            log.warn("未找到 app.ai.providers 的 seed 配置");
            return;
        }

        List<LlmProviderEntity> entityList = new ArrayList<>(providers.size());

        providers.forEach((id, config) -> {
            if (isBlank(id) || config == null || isBlank(config.getBaseUrl()) || isBlank(config.getModel())) {
                log.warn("Skip invalid provider seed: id={}", id);
                return;
            }

            ApiKeyEncryptionService.EncryptedValue encrypted = encryptionService.encrypt(config.getApiKey() != null ? config.getApiKey() : "");
            boolean supportsEmbedding = Boolean.TRUE.equals(config.getSupportsEmbedding()) || !isBlank(config.getEmbeddingModel());

            LlmProviderEntity entity = LlmProviderEntity.builder()
                    .id(id)
                    .baseUrl(config.getBaseUrl())
                    .apiKeyNonce(encrypted.nonce())
                    .apiKeyCiphertext(encrypted.ciphertext())
                    .model(config.getModel())
                    .embeddingModel(config.getEmbeddingModel())
                    .embeddingDimensions(resolveEmbeddingDimensions(config.getEmbeddingDimensions()))
                    .supportsEmbedding(supportsEmbedding)
                    .temperature(config.getTemperature())
                    .enabled(true)
                    .builtin(true)
                    .build();
            entityList.add(entity);
        });
        providerRepository.saveAll(entityList);

        log.info("已成功将{} LLM providers 进行落库", providerRepository.count());
    }

    private void ensureGlobalSetting() {
        if (globalSettingRepository.existsById(LlmGlobalSettingEntity.SINGLETON_ID)) {
            return;
        }

        String defaultChatProvider = resolveExistingProvider(
                properties.getDefaultProvider(),
                providerRepository.findAll().stream().findFirst().map(LlmProviderEntity::getId).orElse("dashscope")
        );

        // 判断是否指定了 embeddingProvider，没有则使用defaultChatProvider
        String configuredEmbeddingProvider = !isBlank(properties.getDefaultEmbeddingProvider())
                ? properties.getDefaultEmbeddingProvider()
                : defaultChatProvider;

        // 判断 configuredEmbeddingProvider 在数据库中是否存在
        String defaultEmbeddingProvider = resolveExistingEmbeddingProvider(configuredEmbeddingProvider, defaultChatProvider);

        globalSettingRepository.save(LlmGlobalSettingEntity.builder()
                .id(LlmGlobalSettingEntity.SINGLETON_ID)
                .defaultChatProviderId(defaultChatProvider)
                .defaultEmbeddingProviderId(defaultEmbeddingProvider)
                .build());
        log.info(" LLM 全局设置初始化完成: chatProvider={}, embeddingProvider={}",
                defaultChatProvider, defaultEmbeddingProvider);
    }

    private Integer resolveEmbeddingDimensions(Integer configuredDimensions) {
        if (configuredDimensions != null && configuredDimensions > 0) {
            return configuredDimensions;
        }
        return properties.getEmbeddingDimensions();
    }

    private String resolveExistingEmbeddingProvider(String preferredProvider, String fallbackProvider) {
        return providerRepository.findById(preferredProvider)
                .filter(this::canProvideEmbedding)
                .map(LlmProviderEntity::getId)
                .orElseGet(() -> providerRepository.findAll().stream()
                        .filter(this::canProvideEmbedding)
                        .findFirst()
                        .map(LlmProviderEntity::getId)
                        .orElse(fallbackProvider));
    }

    private String resolveExistingProvider(String preferredProvider, String fallbackProvider) {
        if (!isBlank(preferredProvider)) {
            return providerRepository.findById(preferredProvider)
                    .filter(LlmProviderEntity::isEnabled)
                    .map(LlmProviderEntity::getId)
                    .orElse(fallbackProvider);
        }
        return fallbackProvider;
    }

    private boolean canProvideEmbedding(LlmProviderEntity provider) {
        return provider.isEnabled()
                && provider.isSupportsEmbedding()
                && !isBlank(provider.getEmbeddingModel());
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
