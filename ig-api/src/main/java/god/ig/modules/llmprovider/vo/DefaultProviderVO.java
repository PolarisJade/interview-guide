package god.ig.modules.llmprovider.vo;

public record DefaultProviderVO(
    String defaultProvider,
    String defaultEmbeddingProvider
) {
    public DefaultProviderVO(String defaultProvider) {
        this(defaultProvider, null);
    }
}