package com.testforge.backend.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testforge.backend.ingest.Ledger;
import com.testforge.backend.ingest.Ledger.KnowledgeBaseHeader;
import com.testforge.backend.ingest.Ledger.SourceRecord;
import com.testforge.backend.support.DeterministicEmbeddingModel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * HTTP check for the {@code KB_MODEL_MISMATCH} path of {@code GET /api/search} (B-031, FR-012).
 *
 * <p>Kept apart from {@link SearchControllerTest} because it writes a ledger header that records a
 * different embedding model. That header would break the other search tests if it shared their data
 * directory. Offline (C-38): the embedding model is the deterministic fake.
 */
@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.ai.vectorstore.chroma.autoconfigure.ChromaVectorStoreAutoConfiguration",
        "spring.ai.openai.api-key="
})
@AutoConfigureMockMvc
class SearchMismatchControllerTest {

    private static final Path DATA_DIR = createDataDir();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private Ledger ledger;

    @Test
    void recordedDifferentModelReturns409KbModelMismatch() throws Exception {
        ledger.commit(new KnowledgeBaseHeader("openrouter", "some/other-model", 768, 500, 100),
                "seed.md",
                new SourceRecord("seed.md", "OTHER", "MARKDOWN", "0".repeat(64), 1, List.of(), Instant.now()));

        mvc.perform(get("/api/search").param("q", "any question at all"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("KB_MODEL_MISMATCH"));
    }

    @DynamicPropertySource
    static void dataDir(DynamicPropertyRegistry registry) {
        registry.add("testforge.knowledge.data-dir", () -> DATA_DIR.toString());
    }

    private static Path createDataDir() {
        try {
            return Files.createTempDirectory("testforge-search-mismatch-");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeInfrastructure {

        @Bean
        @Primary
        DeterministicEmbeddingModel embeddingModel() {
            return new DeterministicEmbeddingModel(1536);
        }

        @Bean
        @Primary
        VectorStore vectorStore(EmbeddingModel embeddingModel) {
            return SimpleVectorStore.builder(embeddingModel).build();
        }
    }
}
