package com.testforge.backend.it;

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
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Re-ingest idempotency against a real Chroma server (B-022, FR-006, FR-007, SC-002, SC-003).
 *
 * <p>Run explicitly: {@code mvn -Dtest=IngestIdempotencyIT test}. It needs Docker. The image tag must
 * match the pinned {@code chroma.image} property in pom.xml. The embedding model is the deterministic
 * fake, so no OpenRouter call is made (C-38).
 */
@Testcontainers
@SpringBootTest(properties = {
        "spring.ai.openai.api-key=",
        "spring.ai.vectorstore.chroma.initialize-schema=true"
})
@AutoConfigureMockMvc
class IngestIdempotencyIT {

    private static final String CHROMA_IMAGE = "chromadb/chroma:1.5.10.dev326";

    @Container
    static final GenericContainer<?> CHROMA = new GenericContainer<>(DockerImageName.parse(CHROMA_IMAGE))
            .withExposedPorts(8000);

    private static final Path DATA_DIR = createDataDir();
    private static final String COLLECTION = "it-" + UUID.randomUUID();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private VectorStore vectorStore;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void reingestAddsNothingAndEditReplacesOnlyThatSource() throws Exception {
        byte[] login = bytes(markdown("login", 4, 300));

        JsonNode first = ingest("login.md", login);
        int pieces = first.get("pieceCount").asInt();
        assertThat(first.get("added").asInt()).isEqualTo(pieces);
        assertThat(countForSource(vectorStore, "login.md")).isEqualTo(pieces);

        ingest("cart.md", bytes(markdown("cart", 2, 250)));
        int cartPieces = countForSource(vectorStore, "cart.md");

        JsonNode again = ingest("login.md", login);
        assertThat(again.get("added").asInt()).isZero();
        assertThat(again.get("unchanged").asInt()).isEqualTo(pieces);
        assertThat(countForSource(vectorStore, "login.md")).isEqualTo(pieces);

        JsonNode edited = ingest("login.md", bytes(markdown("login", 4, 300).replace("logins1w0 ", "rewritten ")));
        assertThat(edited.get("removed").asInt()).isPositive();
        assertThat(countForSource(vectorStore, "login.md")).isEqualTo(edited.get("pieceCount").asInt());
        assertThat(countForSource(vectorStore, "cart.md")).isEqualTo(cartPieces);
    }

    private JsonNode ingest(String name, byte[] content) throws Exception {
        ResultActions result = mvc.perform(multipart("/api/ingest")
                .file(new MockMultipartFile("file", name, "text/markdown", content))
                .param("sourceName", name));
        result.andExpect(status().isOk()).andExpect(jsonPath("$.source").value(name));
        return JSON.readTree(result.andReturn().getResponse().getContentAsString());
    }

    @DynamicPropertySource
    static void chroma(DynamicPropertyRegistry registry) {
        registry.add("spring.ai.vectorstore.chroma.client.host", () -> "http://" + CHROMA.getHost());
        registry.add("spring.ai.vectorstore.chroma.client.port", () -> CHROMA.getMappedPort(8000));
        registry.add("spring.ai.vectorstore.chroma.collection-name", () -> COLLECTION);
        registry.add("testforge.knowledge.data-dir", () -> DATA_DIR.toString());
    }

    private static Path createDataDir() {
        try {
            return Files.createTempDirectory("testforge-it-");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeEmbedding {

        @Bean
        @Primary
        EmbeddingModel embeddingModel() {
            return new DeterministicEmbeddingModel(1536);
        }
    }
}
