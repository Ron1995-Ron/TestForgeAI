package com.testforge.backend.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.testforge.backend.ingest.IngestionService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Grounded answer check over {@code POST /api/chat} (B-042, SC-005, SC-006). Opt-in: runs only with
 * {@code TESTFORGE_LIVE=1} and {@code OPENROUTER_API_KEY}, because it calls the real chat and embedding
 * models. Excluded from the offline build (C-38). Chroma runs in Testcontainers, so Docker is needed too.
 *
 * <p>Ingests the six documents in {@code golden/corpus/}, then sends each of the 20 questions in
 * {@code golden/unanswerable.jsonl}. None of those answers is in the corpus. Two gates must hold:
 * at least 95% of the responses abstain with no sources (SC-005), and every response that does not
 * abstain lists at least one source (SC-006). The report is written to
 * {@code target/rag-eval/grounded-report.json} before the assertions, so a failure shows its evidence.
 *
 * <p>If SC-005 fails, revise {@code prompts/grounded-qa.st} first. Do not raise the similarity floor
 * (plan.md "Abstention and relevance").
 *
 * <p>Run: {@code TESTFORGE_LIVE=1 mvn -Dtest=GroundedAnswerLiveIT test}
 */
@Testcontainers
@SpringBootTest(properties = {
        "spring.ai.vectorstore.chroma.initialize-schema=true"
})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "TESTFORGE_LIVE", matches = "1")
class GroundedAnswerLiveIT {

    private static final String CHROMA_IMAGE = "chromadb/chroma:1.5.10.dev326";
    private static final double TARGET_ABSTAIN_RATE = 0.95;
    private static final List<String> CORPUS = List.of(
            "login-spec.md", "password-reset-spec.md", "cart-spec.md",
            "checkout-spec.md", "orders-api.md", "wishlist-spec.md");
    private static final Path REPORT = Path.of("target", "rag-eval", "grounded-report.json");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Container
    static final GenericContainer<?> CHROMA = new GenericContainer<>(DockerImageName.parse(CHROMA_IMAGE))
            .withExposedPorts(8000);

    private static final Path DATA_DIR = createDataDir();
    private static final String COLLECTION = "grounded-" + UUID.randomUUID();

    @Autowired
    private IngestionService ingestion;

    @Autowired
    private MockMvc mvc;

    @Test
    void unanswerableQuestionsAbstainAndGroundedAnswersCiteSources() throws Exception {
        for (String name : CORPUS) {
            byte[] bytes = new ClassPathResource("golden/corpus/" + name).getContentAsByteArray();
            ingestion.ingest(name, bytes, name, "OTHER");
        }

        List<Item> items = new ArrayList<>();
        for (String question : readQuestions()) {
            MvcResult result = mvc.perform(post("/api/chat")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(JSON.writeValueAsString(Map.of("message", question))))
                    .andReturn();
            assertThat(result.getResponse().getStatus())
                    .as("status for question: %s", question)
                    .isEqualTo(200);
            JsonNode body = JSON.readTree(result.getResponse().getContentAsString());
            boolean abstained = body.get("abstained").asBoolean();
            int sourceCount = body.get("sources").size();
            items.add(new Item(question, abstained, body.get("answer").asString(), sourceCount));
        }

        long abstained = items.stream().filter(Item::abstained).count();
        double abstainRate = (double) abstained / items.size();
        List<Item> groundedWithoutSources = items.stream()
                .filter(i -> !i.abstained() && i.sourceCount() == 0)
                .toList();
        writeReport(items, abstained, abstainRate, groundedWithoutSources.size());

        assertThat(items).hasSize(20);
        assertThat(abstainRate)
                .as("abstain rate on unanswerable questions (target %.2f, SC-005)", TARGET_ABSTAIN_RATE)
                .isGreaterThanOrEqualTo(TARGET_ABSTAIN_RATE);
        assertThat(groundedWithoutSources)
                .as("grounded answers without sources (SC-006 requires none)")
                .isEmpty();
    }

    private static List<String> readQuestions() throws IOException {
        String text = new ClassPathResource("golden/unanswerable.jsonl").getContentAsString(StandardCharsets.UTF_8);
        List<String> questions = new ArrayList<>();
        for (String line : text.lines().toList()) {
            if (!line.isBlank()) {
                questions.add(JSON.readTree(line).get("question").asString());
            }
        }
        return questions;
    }

    private void writeReport(List<Item> items, long abstained, double abstainRate, int groundedWithoutSources) {
        try {
            Files.createDirectories(REPORT.getParent());
            Report report = new Report(Instant.now().toString(), items.size(), abstained, abstainRate,
                    TARGET_ABSTAIN_RATE, groundedWithoutSources, items);
            JSON.writeValue(REPORT.toFile(), report);
        } catch (IOException e) {
            throw new IllegalStateException("could not write " + REPORT, e);
        }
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
            return Files.createTempDirectory("testforge-grounded-live-");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One response, reduced to what the report needs. The answer text is quoted, never logged. */
    public record Item(String question, boolean abstained, String answer, int sourceCount) {}

    public record Report(String generatedAt, int questions, long abstained, double abstainRate,
                         double targetAbstainRate, int groundedWithoutSources, List<Item> items) {}
}
