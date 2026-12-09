package god.ig.modules.llmprovider.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "llm_provider_config")
public class LlmProviderEntity {
    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "base_url", nullable = false, length = 512)
    private String baseUrl;

    // API Key 的密文
    @Column(name = "api_key_ciphertext", nullable = false, length = 4096)
    private String apiKeyCiphertext;

    // 加密时用的 12 字节随机数
    @Column(name = "api_key_nonce", nullable = false, length = 64)
    private String apiKeyNonce;

    @Column(nullable = false, length = 128)
    private String model;

    @Column(name = "embedding_model", length = 128)
    private String embeddingModel;

    @Column(name = "embedding_dimensions")
    private Integer embeddingDimensions;

    // 判断 provider 能不能做向量化
    @Column(name = "supports_embedding", nullable = false)
    private boolean supportsEmbedding;

    private Double temperature;

    @Column(nullable = false)
    private boolean enabled;

    @Column(nullable = false)
    private boolean builtin;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
