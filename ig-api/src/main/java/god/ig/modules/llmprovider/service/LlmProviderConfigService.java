package god.ig.modules.llmprovider.service;

import god.ig.common.ai.ApiPathResolver;
import god.ig.common.ai.LlmProviderRegistry;
import god.ig.common.config.LlmProviderProperties;
import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import god.ig.modules.llmprovider.dto.CreateProviderRequest;
import god.ig.modules.llmprovider.dto.DefaultProviderDTO;
import god.ig.modules.llmprovider.vo.ProviderTestResult;
import god.ig.modules.llmprovider.model.LlmGlobalSettingEntity;
import god.ig.modules.llmprovider.repository.LlmGlobalSettingRepository;
import god.ig.modules.llmprovider.vo.DefaultProviderVO;
import god.ig.modules.llmprovider.vo.ProviderVO;
import god.ig.modules.llmprovider.dto.UpdateProviderRequest;
import god.ig.modules.llmprovider.model.LlmProviderEntity;
import god.ig.modules.llmprovider.repository.LlmProviderRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.InetAddressFilter;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

@Slf4j
@Service
@RequiredArgsConstructor
public class LlmProviderConfigService {

    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();

    private final LlmProviderRepository llmProviderRepository;
    private final LlmProviderRegistry llmProviderRegistry;
    private final LlmGlobalSettingRepository llmGlobalSettingRepository;

    private final ApiKeyEncryptionService encryptionService;

    private final LlmProviderProperties properties;

    // ===== Read operations (read lock) =====

    public List<ProviderVO> listProviders() {
        rwLock.readLock().lock();
        try{
            if (isDatabaseBacked()) {
                Map<String, LlmProviderProperties.ProviderConfig> providers = properties.getProviders();
                if (providers == null) return List.of();
                return providers.entrySet().stream()
                        .map(e -> ProviderVO.builder()
                                .id(e.getKey())
                                .baseUrl(e.getValue().getBaseUrl())
                                .maskedApiKey(maskApiKey(e.getValue().getApiKey()))
                                .model(e.getValue().getModel())
                                .embeddingModel(e.getValue().getEmbeddingModel())
                                .embeddingDimensions(resolveEmbeddingDimensions(e.getValue().getEmbeddingDimensions()))
                                .supportsEmbedding(Boolean.TRUE.equals(e.getValue().getSupportsEmbedding()) || trimOrNull(e.getValue().getEmbeddingModel()) != null)
                                .temperature(e.getValue().getTemperature())
                                .defaultChatProvider(e.getKey().equals(properties.getDefaultProvider()))
                                .defaultEmbeddingProvider(e.getKey().equals(properties.getDefaultEmbeddingProvider()))
                                .build()
                        ).toList();
            }

            LlmGlobalSettingEntity setting = getGlobalSettingOrThrow();
            return llmProviderRepository.findAll().stream()
                    .map(provider -> ProviderVO.builder()
                            .id(provider.getId())
                            .baseUrl(provider.getBaseUrl())
                            .maskedApiKey(maskApiKey(decryptApiKey(provider)))
                            .model(provider.getModel())
                            .embeddingModel(provider.getEmbeddingModel())
                            .embeddingDimensions(resolveEmbeddingDimensions(provider.getEmbeddingDimensions()))
                            .supportsEmbedding(provider.isSupportsEmbedding())
                            .temperature(provider.getTemperature())
                            .defaultChatProvider(provider.getId().equals(setting.getDefaultChatProviderId()))
                            .defaultEmbeddingProvider(provider.getId().equals(setting.getDefaultEmbeddingProviderId()))
                            .build())
                    .toList();
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public ProviderVO getProvider(String id) {
        rwLock.readLock().lock();
        try {
            LlmGlobalSettingEntity setting = getGlobalSettingOrThrow();
            LlmProviderEntity provider = getProviderEntityOrThrow(id);
            return ProviderVO.builder()
                    .id(id)
                    .baseUrl(provider.getBaseUrl())
                    .maskedApiKey(maskApiKey(decryptApiKey(provider)))
                    .model(provider.getModel())
                    .embeddingModel(provider.getEmbeddingModel())
                    .embeddingDimensions(resolveEmbeddingDimensions(provider.getEmbeddingDimensions()))
                    .supportsEmbedding(provider.isSupportsEmbedding())
                    .temperature(provider.getTemperature())
                    .defaultChatProvider(id.equals(setting.getDefaultChatProviderId()))
                    .defaultEmbeddingProvider(id.equals(setting.getDefaultEmbeddingProviderId()))
                    .build();
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public DefaultProviderVO getDefaultProvider() {
        rwLock.readLock().lock();
        try {
            if (isDatabaseBacked()) {
                return new DefaultProviderVO(properties.getDefaultProvider(), properties.getDefaultEmbeddingProvider());
            }
            LlmGlobalSettingEntity setting = getGlobalSettingOrThrow();
            return new DefaultProviderVO(
                    setting.getDefaultChatProviderId(),
                    setting.getDefaultEmbeddingProviderId()
            );
        } finally {
            rwLock.readLock().unlock();
        }
    }

    // ===== Write operations (write lock) =====

    @Transactional
    public void createProvider(CreateProviderRequest request) {
        rwLock.writeLock().lock();
        try {
            String providerId = trimOrNull(request.id());
            if (llmProviderRepository.existsById(providerId)) {
                throw new BusinessException(ErrorCode.PROVIDER_ALREADY_EXISTS,
                        "Provider '" + request.id() + "' 已存在");
            }

            String baseUrl = requireNonBlank(request.baseUrl(), "baseUrl");
            String model = requireNonBlank(request.model(), "model");
            String apiKey = requireNonBlank(request.apiKey(), "apiKey");
            String embeddingModel = trimOrNull(request.embeddingModel());
            Integer embeddingDimensions = resolveEmbeddingDimensions(request.embeddingDimensions());
            boolean supportsEmbedding = request.supportsEmbedding() != null
                    ? request.supportsEmbedding()
                    : embeddingModel != null;

            validateEmbeddingConfig(supportsEmbedding, embeddingModel, embeddingDimensions);

            ApiKeyEncryptionService.EncryptedValue encrypted = encryptionService.encrypt(apiKey);
            llmProviderRepository.save(LlmProviderEntity.builder()
                    .id(providerId)
                    .baseUrl(baseUrl)
                    .apiKeyNonce(encrypted.nonce())
                    .apiKeyCiphertext(encrypted.ciphertext())
                    .model(model)
                    .embeddingDimensions(embeddingDimensions)
                    .embeddingModel(embeddingModel)
                    .supportsEmbedding(supportsEmbedding)
                    .temperature(request.temperature())
                    .enabled(true)
                    .builtin(false)
                    .build()
            );
            llmProviderRegistry.reload();
            log.info("模型服务创建成功：id={}, baseUrl={}, model={}", providerId, baseUrl, model);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    @Transactional
    public void updateProvider(String id, UpdateProviderRequest request) {
        rwLock.writeLock().lock();
        try {
            LlmProviderEntity provider = getProviderEntityOrThrow(id);

            String trimmedBaseUrl = trimOrNull(request.baseUrl());
            if (request.baseUrl() != null && trimmedBaseUrl == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "baseUrl 不能为空字符串");
            }
            String trimmedModel = trimOrNull(request.model());
            if (request.model() != null && trimmedModel == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "model 不能为空字符串");
            }
            String trimmedApiKey = trimOrNull(request.apiKey());
            if (request.apiKey() != null && trimmedApiKey == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "apiKey 不能为空字符串");
            }

            if (trimmedBaseUrl != null) provider.setBaseUrl(trimmedBaseUrl);
            if (trimmedModel != null) provider.setModel(trimmedModel);
            if (request.embeddingModel() != null) provider.setEmbeddingModel(trimOrNull(request.embeddingModel()));
            if (request.embeddingDimensions() != null) provider.setEmbeddingDimensions(resolveEmbeddingDimensions(request.embeddingDimensions()));
            if (request.supportsEmbedding() != null) provider.setSupportsEmbedding(request.supportsEmbedding());
            validateEmbeddingConfig(
                    provider.isSupportsEmbedding(),
                    provider.getEmbeddingModel(),
                    resolveEmbeddingDimensions(provider.getEmbeddingDimensions())
                    );

            if (request.temperature() != null) provider.setTemperature(request.temperature());
            if (trimmedApiKey != null) {
                ApiKeyEncryptionService.EncryptedValue encrypted = encryptionService.encrypt(trimmedApiKey);
                provider.setApiKeyNonce(encrypted.nonce());
                provider.setApiKeyCiphertext(encrypted.ciphertext());
            }

            llmProviderRepository.save(provider);
            llmProviderRegistry.reload();
            log.info("provider 更新成功: id={}", id);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    @Transactional
    public void updateDefaultProvider(DefaultProviderVO request) {
        rwLock.writeLock().lock();
        try {
            String providerId = trimOrNull(request.defaultProvider());
            if (providerId == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "defaultProvider 不能为空");
            }
            LlmProviderEntity providerEntity = getProviderEntityOrThrow(providerId);
            LlmGlobalSettingEntity setting = getGlobalSettingOrThrow();
            setting.setDefaultChatProviderId(providerId);
            llmGlobalSettingRepository.save(setting);
            llmProviderRegistry.reload();
            log.info("默认模型服务更新完成：{}", providerEntity.getId());
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    @Transactional
    public void deleteProvider(String id) {
        rwLock.writeLock().lock();
        try {
            LlmGlobalSettingEntity setting = getGlobalSettingOrThrow();
            if (id.equals(setting.getDefaultChatProviderId()) || id.equals(setting.getDefaultEmbeddingProviderId())) {
                throw new BusinessException(ErrorCode.PROVIDER_DEFAULT_CANNOT_DELETE, "默认 Provider '" + id + "' 不可删除，请先切换默认 Provider");
            }
            LlmProviderEntity providerEntity = getProviderEntityOrThrow(id);
            llmProviderRepository.deleteById(providerEntity.getId());
            llmProviderRegistry.reload();
            log.info("模型服务删除成功：id={}", id);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    public ProviderTestResult testProvider(String id) {
        ProviderRuntimeConfig config;
        rwLock.readLock().lock();
        try {
            config = getProviderRuntimeConfigOrThrow(id);
        } finally {
            rwLock.readLock().unlock();
        }
        return doTestProvider(config, id);
    }

    @org.springframework.transaction.annotation.Transactional
    public void updateDefaultEmbeddingProvider(DefaultProviderDTO request) {
        rwLock.writeLock().lock();
        try {
            String providerId = trimOrNull(request.defaultEmbeddingProvider());
            if (providerId == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "defaultEmbeddingProvider 不能为空");
            }
            LlmProviderEntity provider = getProviderEntityOrThrow(providerId);
            String embeddingModel = trimOrNull(provider.getEmbeddingModel());
            if (!provider.isSupportsEmbedding() || embeddingModel == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "Provider '" + providerId + "' 不支持 Embedding，不能设为默认向量服务");
            }
            validateEmbeddingConfig(
                    true,
                    embeddingModel,
                    resolveEmbeddingDimensions(provider.getEmbeddingDimensions()));
            LlmGlobalSettingEntity setting = getGlobalSettingOrThrow();
            setting.setDefaultEmbeddingProviderId(providerId);
            llmGlobalSettingRepository.save(setting);
            llmProviderRegistry.reload();
            log.info("Updated default embedding provider: {}", providerId);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    public void reloadProviders() {
        llmProviderRegistry.reload();
        log.info("Manual provider reload triggered");
    }


    private boolean isDatabaseBacked() {
        return llmProviderRepository == null || llmGlobalSettingRepository == null || encryptionService == null;
    }

    /** 验证嵌入模型配置 */
    private void validateEmbeddingConfig(
            boolean supportsEmbedding,
            String embeddingModel,
            Integer embeddingDimensions) {
        String normalizedModel = trimOrNull(embeddingModel);
        if (!supportsEmbedding) {
            return;
        }
        if (normalizedModel == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "支持 Embedding 的 Provider 必须填写 embeddingModel");
        }
        // 模型名和自定义别名不能证明能力；实际支持情况由 Embedding 接口确认。
        if (embeddingDimensions == null || embeddingDimensions <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "向量维度必须为正整数");
        }
    }

    String maskApiKey(String apiKey) {
        if (apiKey == null || apiKey.length() <= 6) {
            return "***";
        }
        return apiKey.substring(0, 3) + "***" + apiKey.substring(apiKey.length() - 3);
    }

    private Integer resolveEmbeddingDimensions(Integer configuredDimensions) {
        if (configuredDimensions != null && configuredDimensions > 0) {
            return configuredDimensions;
        }
        //使用默认的嵌入维度
        return properties.getEmbeddingDimensions();
    }

    /*去掉字符串两边的空格，同时检查字符串为null和空格的情况*/
    private String trimOrNull(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }

    private LlmGlobalSettingEntity getGlobalSettingOrThrow() {
        return llmGlobalSettingRepository.findById(LlmGlobalSettingEntity.SINGLETON_ID)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROVIDER_CONFIG_READ_FAILED,
                        "默认 Provider 配置未初始化"));
    }

    private String decryptApiKey(LlmProviderEntity provider) {
        return encryptionService.decrypt(provider.getApiKeyNonce(), provider.getApiKeyCiphertext());
    }

    private String requireNonBlank(String value, String name) {
        String normalized = trimOrNull(value);
        if (normalized == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, name + " 不能为空");
        }
        return normalized;
    }

    LlmProviderEntity getProviderEntityOrThrow(String id) {
        return llmProviderRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.PROVIDER_NOT_FOUND,
                        "Provider '" + id + "' 不存在"));
    }

    private ProviderRuntimeConfig getProviderRuntimeConfigOrThrow(String id) {
        LlmProviderEntity provider = getProviderEntityOrThrow(id);
        return new ProviderRuntimeConfig(
                provider.getBaseUrl(),
                decryptApiKey(provider),
                provider.getModel(),
                provider.getEmbeddingModel(),
                resolveEmbeddingDimensions(provider.getEmbeddingDimensions()),
                provider.isSupportsEmbedding(),
                provider.getTemperature()
        );
    }

    private ProviderTestResult doTestProvider(ProviderRuntimeConfig config, String id) {
        try {
            HttpClientSettings settings = HttpClientSettings.defaults()
                    .withConnectTimeout(Duration.ofSeconds(5))
                    .withReadTimeout(Duration.ofSeconds(10))
                    .withInetAddressFilter(
                            InetAddressFilter.externalAddresses()
                                    .or(InetAddressFilter.adapt(inetAddress -> inetAddress != null && inetAddress.isLoopbackAddress()))
                                    .or("198.18.0.0/15")
                    );

            RestClient restClient = RestClient.builder()
                    .defaultHeader("Authorization", "Bearer " + config.apiKey())
                    .requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(settings))
                    .build();

            Map<String, Object> requestBody = buildConnectivityTestRequestBody(config.model());
            List<String> candidateUrls = buildConnectivityTestUrls(config.baseUrl());
            String lastFailureMessage = "Unknown error";

            for (String targetUrl : candidateUrls) {
                try {
                    restClient.post()
                            .uri(URI.create(targetUrl))
                            .body(requestBody)
                            .retrieve()
                            .toEntity(String.class);
                    log.info("模型服务连接测试成功：providerId={}, baseUrl={}, targetUrl={} model={}", id, config.baseUrl(), targetUrl, config.model());
                    return ProviderTestResult.builder()
                            .success(true)
                            .message("连接成功")
                            .model(config.model())
                            .build();
                } catch (RestClientResponseException e) {
                    String responseBody = abbreviate(e.getResponseBodyAsString());
                    lastFailureMessage = String.format(
                            "HTTP %s on %s, body=%s", e.getStatusCode().value(), targetUrl, responseBody
                    );
                    log.warn(
                            "模型服务连接测试失败，返回结果: providerId={}, baseUrl={}, targetUrl={}, model={}, status={}, body={}",
                            id,
                            config.baseUrl(),
                            targetUrl,
                            config.model(),
                            e.getStatusCode().value(),
                            responseBody,
                            e
                    );
                } catch (Exception e) {
                    lastFailureMessage = String.format(
                            "%s on %s: %s",
                            e.getClass().getSimpleName(),
                            targetUrl,
                            e.getMessage()
                    );
                    log.warn(
                            "模型服务连接测试失败: providerId={}, baseUrl={}, targetUrl={}, model={}, error={}",
                            id,
                            config.baseUrl(),
                            targetUrl,
                            config.model(),
                            e.getMessage(),
                            e
                    );
                }
            }
            return ProviderTestResult.builder()
                    .success(false)
                    .message("连接失败: " + lastFailureMessage)
                    .model(config.model())
                    .build();
        }  catch (Exception e) {
            log.warn("Provider connectivity test setup failed: providerId={}, baseUrl={}, model={}, error={}",
                    id, config.baseUrl(), config.model(), e.getMessage(), e);
            return ProviderTestResult.builder()
                    .success(false)
                    .message("连接失败: " + e.getMessage())
                    .model(config.model())
                    .build();
        }
    }

    private Map<String, Object> buildConnectivityTestRequestBody(String model) {
        Map<String, Object> requestBody = new LinkedHashMap<>();
        requestBody.put("model", model);
        requestBody.put("messages", List.of(Map.of(
                "role", "user",
                "content", "Reply with OK only."
        )));
        requestBody.put("max_tokens", 1);
        return requestBody;
    }

    private List<String> buildConnectivityTestUrls(String baseUrl) {
        String normalizedBaseUrl = ApiPathResolver.stripTrailingSlashes(baseUrl);
        LinkedHashSet<String> candidateUrls = new LinkedHashSet<>();

        candidateUrls.add(normalizedBaseUrl + "/chat/completions");
        if (!ApiPathResolver.baseUrlContainsVersion(normalizedBaseUrl)) {
            candidateUrls.add(normalizedBaseUrl + "/v1/chat/completions");
        }

        return List.copyOf(candidateUrls);
    }

    /** 简化异常提示 */
    private String abbreviate(String text) {
        if (text == null || text.isBlank()) {
            return "[no body]";
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        if (normalized.length() <= 200) {
            return normalized;
        }
        return normalized.substring(0, 200) + "...";
    }

    private record ProviderRuntimeConfig(
            String baseUrl,
            String apiKey,
            String model,
            String embeddingModel,
            Integer embeddingDimensions,
            boolean supportsEmbedding,
            Double temperature
    ) {}
}
