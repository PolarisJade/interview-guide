package god.ig.modules.llmprovider.vo;

import lombok.Builder;

@Builder
public record ProviderVO(
    String id,
    String baseUrl,
    String maskedApiKey,
    String model,
    String embeddingModel,
    Integer embeddingDimensions,
    boolean supportsEmbedding,
    Double temperature,
    boolean defaultChatProvider,
    boolean defaultEmbeddingProvider
) {}