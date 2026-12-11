package com.testforge.backend.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testforge.backend.support.DeterministicEmbeddingModel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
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
 * Offline endpoint test for {@code GET /api/search} (B-031, FR-013, contracts/backend-api.yaml).
 * Same wiring as {@code IngestControllerTest}: Chroma autoconfig excluded, an in-memory store, a
 * deterministic embedding model, and a blank key (C-38).
 */
@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.ai.vectorstore.chroma.autoconfigure.ChromaVectorStoreAutoConfiguration",
        "spring.ai.openai.api-key="
})
@AutoConfigureMockMvc
class SearchControllerTest {

    private static final Path DATA_DIR = createDataDir();
    private static final String QUERY = "search controller fixture: login error on wrong password";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private VectorStore vectorStore;

    @Test
    void exactMatchIsReturnedWithContractFields() throws Exception {
        vectorStore.add(List.of(new Document(UUID.randomUUID().toString(), QUERY, Map.of(
                "source", "search-fixture.md",
                "title", "Search fixture",
                "docType", "OTHER",
                "position", 3,
                "tokenCount", 9))));

        mvc.perform(get("/api/search").param("q", QUERY).param("k", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.query").value(QUERY))
                .andExpect(jsonPath("$.k").value(3))
                .andExpect(jsonPath("$.results[0].text").value(QUERY))
                .andExpect(jsonPath("$.results[0].source").value("search-fixture.md"))
                .andExpect(jsonPath("$.results[0].title").value("Search fixture"))
                .andExpect(jsonPath("$.results[0].position").value(3))
                .andExpect(jsonPath("$.results[0].score").value(org.hamcrest.Matchers.closeTo(1.0, 1e-4)))
                .andExpect(jsonPath("$.results[0].pieceId").isString());
    }

    @Test
    void missingKUsesDefaultFive() throws Exception {
        mvc.perform(get("/api/search").param("q", QUERY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.k").value(5));
    }

    @Test
    void kOutOfRangeIsInvalidRequest() throws Exception {
        mvc.perform(get("/api/search").param("q", QUERY).param("k", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(get("/api/search").param("q", QUERY).param("k", "21"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void nonNumericKIsInvalidRequestNotInternalError() throws Exception {
        mvc.perform(get("/api/search").param("q", QUERY).param("k", "five"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void missingQIsInvalidRequest() throws Exception {
        mvc.perform(get("/api/search"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void blankQIsInvalidRequest() throws Exception {
        mvc.perform(get("/api/search").param("q", "   "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @DynamicPropertySource
    static void dataDir(DynamicPropertyRegistry registry) {
        registry.add("testforge.knowledge.data-dir", () -> DATA_DIR.toString());
    }

    private static Path createDataDir() {
        try {
            return Files.createTempDirectory("testforge-search-web-");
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
