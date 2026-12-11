package com.testforge.backend.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.testforge.backend.ingest.IngestionService;
import com.testforge.backend.retrieval.SearchService;
import com.testforge.backend.retrieval.SearchService.SearchResponse;
import com.testforge.backend.retrieval.SearchService.SearchResult;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

/**
 * Golden retrieval check (B-032, SC-004). Opt-in: runs only with {@code TESTFORGE_LIVE=1} and
 * {@code OPENROUTER_API_KEY}, because it calls the real embedding model. Excluded from the offline
 * build (C-38).
 *
 * <p>Ingests the six documents in {@code golden/corpus/} through the real ingest path, then asks each
 * of the 30 questions in {@code golden/retrieval.jsonl} at top 5. A question is a hit when any result
 * has the expected source. Hit rate must be at least 0.90. The report is written to
 * {@code target/rag-eval/retrieval-report.json} before the assertion, so a miss is visible even when
 * the test fails. Chroma runs in Testcontainers, so Docker is needed too.
 *
 * <p>Run: {@code TESTFORGE_LIVE=1 mvn -Dtest=RetrievalGoldenLiveIT test}
 */
@Testcontainers
@SpringBootTest(properties = {
        "spring.ai.vectorstore.chroma.initialize-schema=true"
})
@EnabledIfEnvironmentVariable(named = "TESTFORGE_LIVE", matches = "1")
class RetrievalGoldenLiveIT {

    private static final String CHROMA_IMAGE = "chromadb/chroma:1.5.10.dev326";
    private static final double TARGET_HIT_RATE = 0.90;
    private static final int TOP_K = 5;
    private static final List<String> CORPUS = List.of(
            "login-spec.md", "password-reset-spec.md", "cart-spec.md",
            "checkout-spec.md", "orders-api.md", "wishlist-spec.md");
    private static final Path REPORT = Path.of("target", "rag-eval", "retrieval-report.json");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Container
    static final GenericContainer<?> CHROMA = new GenericContainer<>(DockerImageName.parse(CHROMA_IMAGE))
            .withExposedPorts(8000);

    private static final Path DATA_DIR = createDataDir();
    private static final String COLLECTION = "golden-" + UUID.randomUUID();

    @Autowired
    private IngestionService ingestion;

    @Autowired
    private SearchService search;

    @Value("${testforge.knowledge.similarity-floor}")
    private double floor;

    @Test
    void hitRateAtTopFiveMeetsTarget() throws IOException {
        for (String name : CORPUS) {
            byte[] bytes = new ClassPathResource("golden/corpus/" + name).getContentAsByteArray();
            ingestion.ingest(name, bytes, name, "OTHER");
        }

        List<Question> questions = readQuestions();
        List<Item> items = new ArrayList<>();
        for (Question q : questions) {
            SearchResponse response = search.search(q.question(), TOP_K);
            List<SearchResult> results = response.results();
            boolean hit = results.stream().anyMatch(r -> q.expectedSource().equals(r.source()));
            items.add(new Item(q.question(), q.expectedSource(), hit,
                    results.stream().map(SearchResult::source).toList(),
                    results.stream().map(SearchResult::score).toList()));
        }

        long hits = items.stream().filter(Item::hit).count();
        double hitRate = (double) hits / items.size();
        writeReport(items, hits, hitRate);

        assertThat(items).hasSize(30);
        assertThat(hitRate).as("hit rate at top %d (target %.2f)", TOP_K, TARGET_HIT_RATE)
                .isGreaterThanOrEqualTo(TARGET_HIT_RATE);
    }

    private static List<Question> readQuestions() throws IOException {
        String text = new ClassPathResource("golden/retrieval.jsonl").getContentAsString(StandardCharsets.UTF_8);
        List<Question> questions = new ArrayList<>();
        for (String line : text.lines().toList()) {
            if (!line.isBlank()) {
                questions.add(JSON.readValue(line, Question.class));
            }
        }
        return questions;
    }

    private void writeReport(List<Item> items, long hits, double hitRate) {
        try {
            Files.createDirectories(REPORT.getParent());
            Report report = new Report(Instant.now().toString(), TOP_K, floor, items.size(), hits,
                    hitRate, TARGET_HIT_RATE, items);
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
            return Files.createTempDirectory("testforge-golden-");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One line of golden/retrieval.jsonl. */
    public record Question(String question, String expectedSource) {}

    public record Item(String question, String expectedSource, boolean hit, List<String> topSources, List<Double> topScores) {}

    public record Report(String generatedAt, int k, double similarityFloor, int questions, long hits,
                  double hitRate, double targetHitRate, List<Item> items) {}
}
