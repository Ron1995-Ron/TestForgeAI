package com.testforge.backend.it;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Live probe of the OpenRouter embedding model (B-011, spike S4). Opt-in: runs only when
 * {@code TESTFORGE_LIVE=1} is set, and needs {@code OPENROUTER_API_KEY}. It is excluded from the
 * offline build (C-38). Chroma autoconfig is excluded so the probe needs no Docker, and an in-memory
 * {@code VectorStore} stands in for the ingest service's dependency.
 */
@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.ai.vectorstore.chroma.autoconfigure.ChromaVectorStoreAutoConfiguration"
})
@EnabledIfEnvironmentVariable(named = "TESTFORGE_LIVE", matches = "1")
class EmbeddingProbeLiveIT {

    @Autowired
    private EmbeddingModel embeddingModel;

    @Test
    void openRouterEmbeddingReturnsConfiguredDimensions() {
        float[] vector = embeddingModel.embed("TestForge embedding probe");

        assertThat(vector).hasSize(1536);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class InMemoryStore {

        @Bean
        VectorStore vectorStore(EmbeddingModel embeddingModel) {
            return SimpleVectorStore.builder(embeddingModel).build();
        }
    }
}
