package com.testforge.backend.web;

import static com.testforge.backend.support.IngestFixtures.bytes;
import static com.testforge.backend.support.IngestFixtures.countForSource;
import static com.testforge.backend.support.IngestFixtures.markdown;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testforge.backend.support.DeterministicEmbeddingModel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Offline endpoint test for {@code POST /api/ingest} (B-027, FR-031, FR-032). It starts the whole
 * application context with Chroma autoconfig excluded, an in-memory store, a deterministic embedding
 * model, and a blank OpenRouter key. A successful start with a blank key is part of FR-032.
 */
@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.ai.vectorstore.chroma.autoconfigure.ChromaVectorStoreAutoConfiguration",
        "spring.ai.openai.api-key="
})
@AutoConfigureMockMvc
class IngestControllerTest {

    private static final Path DATA_DIR = createDataDir();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private VectorStore vectorStore;

    @Autowired
    private DeterministicEmbeddingModel embeddings;

    @AfterEach
    void restoreEmbeddings() {
        embeddings.setFailing(false);
    }

    @Test
    void uploadReturnsCountsAndStoresPieces() throws Exception {
        ResultActions result = upload("spec.md", bytes(markdown("login", 3, 250)), "login-spec.md", "QA_SPECIFICATION");

        result.andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("login-spec.md"))
                .andExpect(jsonPath("$.docType").value("QA_SPECIFICATION"))
                .andExpect(jsonPath("$.embeddingModel").value("openai/text-embedding-3-small"))
                .andExpect(jsonPath("$.added").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.unchanged").value(0))
                .andExpect(jsonPath("$.removed").value(0));
        assertThat(countForSource(vectorStore, "login-spec.md")).isPositive();
    }

    @Test
    void reuploadOfSameFileAddsNothing() throws Exception {
        byte[] file = bytes(markdown("checkout", 2, 200));
        upload("checkout.md", file, null, null).andExpect(status().isOk());

        upload("checkout.md", file, null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(0))
                .andExpect(jsonPath("$.removed").value(0))
                .andExpect(jsonPath("$.docType").value("OTHER"));
    }

    @Test
    void docxIsRejectedWithUnsupportedFile() throws Exception {
        upload("design.docx", bytes("not really a docx"), null, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_FILE"));
    }

    @Test
    void missingFileIsInvalidRequest() throws Exception {
        mvc.perform(multipart("/api/ingest").param("docType", "OTHER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void unknownDocTypeIsInvalidRequest() throws Exception {
        upload("spec.md", bytes(markdown("login", 1, 50)), null, "NOT_A_TYPE")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void uploadOverTenMegabytesIsFileTooLarge() throws Exception {
        upload("big.md", new byte[10 * 1024 * 1024 + 1], null, null)
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("FILE_TOO_LARGE"));
    }

    @Test
    void embeddingOutageReturns502AndStoresNothing() throws Exception {
        String source = "outage.md";
        embeddings.setFailing(true);

        upload(source, bytes(markdown("outage", 2, 200)), null, null)
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("EMBEDDING_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Exception"))));

        embeddings.setFailing(false);
        assertThat(countForSource(vectorStore, source)).isZero();
    }

    private ResultActions upload(String fileName, byte[] content, String sourceName, String docType) throws Exception {
        var request = multipart("/api/ingest")
                .file(new MockMultipartFile("file", fileName, "text/plain", content));
        if (sourceName != null) {
            request.param("sourceName", sourceName);
        }
        if (docType != null) {
            request.param("docType", docType);
        }
        return mvc.perform(request);
    }

    @DynamicPropertySource
    static void dataDir(DynamicPropertyRegistry registry) {
        registry.add("testforge.knowledge.data-dir", () -> DATA_DIR.toString());
    }

    private static Path createDataDir() {
        try {
            return Files.createTempDirectory("testforge-web-");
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
