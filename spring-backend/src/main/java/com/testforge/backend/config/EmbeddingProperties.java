package com.testforge.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Embedding settings bound from {@code testforge.embedding.*} (C-31, FR-012).
 *
 * <p>{@code model} is the single source of the embedding slug. It feeds
 * {@code spring.ai.openai.embedding.model} through placeholders in application.yml.
 */
@ConfigurationProperties("testforge.embedding")
public record EmbeddingProperties(
        @DefaultValue("openrouter") String provider,
        @DefaultValue("openai/text-embedding-3-small") String model,
        @DefaultValue("1536") int expectedDimensions) {

    public EmbeddingProperties {
        if (!"openrouter".equals(provider) && !"onnx".equals(provider)) {
            throw new IllegalArgumentException("testforge.embedding.provider must be 'openrouter' or 'onnx'");
        }
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("testforge.embedding.model must be set");
        }
        if (expectedDimensions <= 0) {
            throw new IllegalArgumentException("testforge.embedding.expected-dimensions must be positive");
        }
    }

    /** Chunk profile name bound to this provider (D-3). */
    public String profileName() {
        return "onnx".equals(provider) ? "fallback" : "primary";
    }
}
