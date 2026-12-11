package com.testforge.backend.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testforge.backend.support.DeterministicEmbeddingModel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Offline tests for {@code POST /api/chat} validation and the key check (B-041, C-38). The key is blank,
 * so every valid question must stop at KEY_MISSING before any provider call. Answer paths are covered by
 * {@link ChatControllerAnswerTest}.
 */
@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.ai.vectorstore.chroma.autoconfigure.ChromaVectorStoreAutoConfiguration",
        "spring.ai.openai.api-key="
})
@AutoConfigureMockMvc
class ChatControllerTest {

    private static final Path DATA_DIR = createDataDir();

    @Autowired
    private MockMvc mvc;

    @Test
    void blankMessageIsInvalidRequest() throws Exception {
        postChat("{\"message\":\"   \"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void missingMessageIsInvalidRequest() throws Exception {
        postChat("{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void unknownModeIsInvalidRequest() throws Exception {
        postChat("{\"message\":\"what locks an account\",\"mode\":\"BOGUS\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void testGenerationIsNotAvailableYetSoItIsInvalidRequest() throws Exception {
        postChat("{\"message\":\"what locks an account\",\"mode\":\"TEST_GENERATION\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void historyRoleOtherThanUserOrAssistantIsInvalidRequest() throws Exception {
        postChat("{\"message\":\"what locks an account\",\"history\":[{\"role\":\"system\",\"content\":\"x\"}]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void historyOverTwentyTurnsIsInvalidRequest() throws Exception {
        StringBuilder history = new StringBuilder();
        for (int i = 0; i < 21; i++) {
            if (i > 0) {
                history.append(',');
            }
            history.append("{\"role\":\"user\",\"content\":\"turn ").append(i).append("\"}");
        }
        postChat("{\"message\":\"what locks an account\",\"history\":[" + history + "]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void malformedJsonIsInvalidRequestNotInternalError() throws Exception {
        postChat("{")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void blankKeyGivesKeyMissingAndNoProviderCall() throws Exception {
        postChat("{\"message\":\"what locks an account\"}")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("KEY_MISSING"));
    }

    @Test
    void modelFieldInTheBodyIsIgnoredSoTheRequestStillReachesTheKeyCheck() throws Exception {
        postChat("{\"message\":\"what locks an account\",\"model\":\"openai/gpt-4o\"}")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("KEY_MISSING"));
    }

    private ResultActions postChat(String json) throws Exception {
        return mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @DynamicPropertySource
    static void dataDir(DynamicPropertyRegistry registry) {
        registry.add("testforge.knowledge.data-dir", () -> DATA_DIR.toString());
    }

    private static Path createDataDir() {
        try {
            return Files.createTempDirectory("testforge-chat-web-");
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
