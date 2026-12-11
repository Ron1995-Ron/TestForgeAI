package com.testforge.backend.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testforge.backend.support.FakeChatModel;
import com.testforge.backend.support.FixedEmbeddingModel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * {@code POST /api/chat} answer paths with a scripted chat model and fixed vectors (B-041, B-042 offline
 * half, C-38). Each question has its own axis in the 3-dimensional space, so pieces added for one test do
 * not match another test's question.
 *
 * <ul>
 *   <li>Answerable: the model reports answerable and sources come from the retrieved pieces.</li>
 *   <li>Model abstains: the model reports answerable false, so the response is the fixed sentence with no sources.</li>
 *   <li>No piece above the floor: the response abstains and the model is never called.</li>
 *   <li>History: prior turns are accepted and the answer path still runs.</li>
 * </ul>
 */
@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.ai.vectorstore.chroma.autoconfigure.ChromaVectorStoreAutoConfiguration",
        "spring.ai.openai.api-key=" + ChatControllerAnswerTest.FAKE_KEY
})
@AutoConfigureMockMvc
class ChatControllerAnswerTest {

    /** A value that is not a real key. The response must never contain it (C-30). */
    static final String FAKE_KEY = "test-key-not-real";

    private static final Path DATA_DIR = createDataDir();

    private static final String LOCK_PIECE = "Five failed attempts lock the account for thirty minutes.";
    private static final String SHIP_PIECE = "Orders ship within two business days.";
    private static final String LOCK_QUESTION = "what locks an account";
    private static final String SHIP_QUESTION = "how fast do orders ship";
    private static final String UNRELATED_QUESTION = "what is the capital of france";

    private static final Map<String, float[]> VECTORS = Map.of(
            LOCK_PIECE, new float[] {1f, 0f, 0f},
            LOCK_QUESTION, new float[] {1f, 0f, 0f},
            SHIP_PIECE, new float[] {0f, 1f, 0f},
            SHIP_QUESTION, new float[] {0f, 1f, 0f},
            UNRELATED_QUESTION, new float[] {0f, 0f, 1f});

    private static final String NOT_IN_KB = "The knowledge base does not contain this information.";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private VectorStore vectorStore;

    @Autowired
    private FakeChatModel chatModel;

    @Test
    void answerableQuestionReturnsAnswerWithSourcesAndNoKeyInTheResponse() throws Exception {
        addPiece(LOCK_PIECE, "login-spec.md", 0);
        chatModel.enqueue("{\"answerable\": true, \"answer\": \"Thirty minutes.\"}");

        mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"" + LOCK_QUESTION + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("ANSWER"))
                .andExpect(jsonPath("$.answer").value("Thirty minutes."))
                .andExpect(jsonPath("$.abstained").value(false))
                .andExpect(jsonPath("$.sources[0].source").value("login-spec.md"))
                .andExpect(jsonPath("$.sources[0].position").value(0))
                .andExpect(jsonPath("$.sources[0].pieceId").isString())
                .andExpect(jsonPath("$.toolCalls").isEmpty())
                .andExpect(content().string(not(containsString(FAKE_KEY))));
    }

    @Test
    void modelReportingNoAnswerInTheRetrievedTextAbstainsWithNoSources() throws Exception {
        addPiece(SHIP_PIECE, "orders-api.md", 0);
        chatModel.enqueue("{\"answerable\": false, \"answer\": \"" + NOT_IN_KB + "\"}");

        mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"" + SHIP_QUESTION + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.abstained").value(true))
                .andExpect(jsonPath("$.answer").value(NOT_IN_KB))
                .andExpect(jsonPath("$.sources").isEmpty());
    }

    @Test
    void noPieceAboveTheFloorAbstainsWithoutCallingTheModel() throws Exception {
        addPiece(LOCK_PIECE, "login-spec.md", 0);
        int callsBefore = chatModel.receivedPrompts().size();

        mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"" + UNRELATED_QUESTION + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.abstained").value(true))
                .andExpect(jsonPath("$.answer").value(NOT_IN_KB))
                .andExpect(jsonPath("$.sources").isEmpty());

        assertThat(chatModel.receivedPrompts()).hasSize(callsBefore);
    }

    @Test
    void priorTurnsAreAcceptedAndTheAnswerPathStillRuns() throws Exception {
        addPiece(LOCK_PIECE, "login-spec.md", 0);
        chatModel.enqueue("{\"answerable\": true, \"answer\": \"Thirty minutes.\"}");

        mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"" + LOCK_QUESTION + "\",\"history\":["
                                + "{\"role\":\"user\",\"content\":\"hello\"},"
                                + "{\"role\":\"assistant\",\"content\":\"hi\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value("Thirty minutes."))
                .andExpect(jsonPath("$.abstained").value(false));
    }

    private void addPiece(String text, String source, int position) {
        vectorStore.add(List.of(new Document("piece-" + source + "-" + position, text, Map.of(
                "source", source,
                "title", source,
                "docType", "OTHER",
                "position", position,
                "tokenCount", 9))));
    }

    @DynamicPropertySource
    static void dataDir(DynamicPropertyRegistry registry) {
        registry.add("testforge.knowledge.data-dir", () -> DATA_DIR.toString());
    }

    private static Path createDataDir() {
        try {
            return Files.createTempDirectory("testforge-chat-answer-");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ScriptedInfrastructure {

        @Bean
        @Primary
        FixedEmbeddingModel embeddingModel() {
            return new FixedEmbeddingModel(3, VECTORS);
        }

        @Bean
        @Primary
        VectorStore vectorStore(EmbeddingModel embeddingModel) {
            return SimpleVectorStore.builder(embeddingModel).build();
        }

        @Bean
        @Primary
        FakeChatModel chatModel() {
            return new FakeChatModel();
        }
    }
}
