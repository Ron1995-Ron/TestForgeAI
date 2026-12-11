package com.testforge.backend.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Startup checks for the embedding model (B-010, C-31, FR-012, FR-032).
 *
 * <p>The embedding beans themselves come from Spring AI autoconfiguration: the OpenAI-compatible
 * starter for OpenRouter (primary), or the transformers starter for the ONNX fallback, which is
 * active only with the {@code fallback} profile and {@code -Pfallback}. This class makes sure the
 * two settings agree, so a mismatch stops startup instead of producing vectors of the wrong size.
 *
 * <p>A missing key does not stop startup (FR-032). It is logged, and calls return {@code KEY_MISSING}.
 * The key value is never logged.
 */
@Configuration(proxyBeanMethods = false)
public class EmbeddingModelConfig {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingModelConfig.class);

    @Bean
    InitializingBean embeddingStartupCheck(EmbeddingProperties props, Environment env) {
        return () -> {
            String provider = props.provider();
            String expectedBackend = "onnx".equals(provider) ? "transformers" : "openai";
            String actualBackend = env.getProperty("spring.ai.model.embedding", "openai");
            if (!expectedBackend.equals(actualBackend)) {
                throw new IllegalStateException("testforge.embedding.provider=" + provider
                        + " requires spring.ai.model.embedding=" + expectedBackend
                        + " (found " + actualBackend + ")");
            }
            if ("openrouter".equals(provider) && isBlank(env.getProperty("spring.ai.openai.api-key"))) {
                log.warn("OPENROUTER_API_KEY is not set. Chat, embedding, and ingest calls will return KEY_MISSING until it is set (FR-032).");
            }
            log.info("Embedding provider={} model={} dimensions={} chunkProfile={}",
                    provider, props.model(), props.expectedDimensions(), props.profileName());
        };
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
