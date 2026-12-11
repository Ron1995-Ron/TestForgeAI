package com.testforge.backend.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testforge.backend.support.DeterministicEmbeddingModel;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * {@code POST /api/chat} with {@code mode=TEST_GENERATION}, refusals that happen before any model call (B-058,
 * FR-022, C-37). The key is blank, so a valid request stops at KEY_MISSING without a provider call.
 */
@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.ai.vectorstore.chroma.autoconfigure.ChromaVectorStoreAutoConfiguration",
        "spring.ai.openai.api-key="
})
@AutoConfigureMockMvc
class ChatControllerTestGenerationTest {

    private static final String LOCAL = "http://127.0.0.1:9/login.html";

    @Autowired
    private MockMvc mvc;

    @Test
    void refusedHostIsForbiddenWithAllowedHosts() throws Exception {
        post1("{\"mode\":\"TEST_GENERATION\",\"message\":\"login\",\"targetUrl\":\"http://example.com/login.html\","
                + "\"featureName\":\"login\",\"framework\":\"JUNIT5\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("HOST_NOT_ALLOWED"))
                .andExpect(jsonPath("$.allowedHosts[0]").value("localhost"))
                .andExpect(jsonPath("$.allowedHosts[1]").value("127.0.0.1"));
    }

    @Test
    void unknownFrameworkIsInvalidRequest() throws Exception {
        post1("{\"mode\":\"TEST_GENERATION\",\"message\":\"login\",\"targetUrl\":\"" + LOCAL + "\","
                + "\"featureName\":\"login\",\"framework\":\"CUCUMBER\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void missingTargetUrlIsInvalidRequest() throws Exception {
        post1("{\"mode\":\"TEST_GENERATION\",\"message\":\"login\",\"featureName\":\"login\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void validRequestWithoutKeyIsKeyMissingAndNeverCallsTheModel() throws Exception {
        post1("{\"mode\":\"TEST_GENERATION\",\"message\":\"login\",\"targetUrl\":\"" + LOCAL + "\","
                + "\"featureName\":\"login\",\"framework\":\"JUNIT5\"}")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("KEY_MISSING"));
    }

    private ResultActions post1(String body) throws Exception {
        return mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content(body));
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
