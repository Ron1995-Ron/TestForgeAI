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
import java.util.Set;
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
 * Agentic test generation over {@code POST /api/chat} with {@code mode=TEST_GENERATION} against ten loopback pages
 * (B-049, FR-021, FR-024, SC-007). Opt-in: runs only with {@code TESTFORGE_LIVE=1} and {@code OPENROUTER_API_KEY},
 * because it calls the real chat model, which then drives headless Chromium and Maven. Chroma runs in
 * Testcontainers, so Docker is needed too.
 *
 * <p>Gates:
 * <ul>
 *   <li>Every response is 200 with a validated Page and Test, or a defined error code. Every 200 response has a
 *       successful {@code inspectDom} call and a run outcome from the defined set (data-model: TestRun.outcome).</li>
 *   <li>SC-007: at least 80% of the 10 pages compile and run to completion (outcome PASSED or FAILED, not ERROR or
 *       TIMED_OUT).</li>
 * </ul>
 * The report is written to {@code target/live-evidence/agent-test-generation.json} before the assertions. The
 * generated sources go to {@code target/live-evidence/generated/}.
 *
 * <p>Run: {@code TESTFORGE_LIVE=1 mvn -Dtest=AgentTestGenerationLiveIT test}
 */
@Testcontainers
@SpringBootTest(properties = {
        "spring.ai.vectorstore.chroma.initialize-schema=true"
})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "TESTFORGE_LIVE", matches = "1")
class AgentTestGenerationLiveIT {

    private static final String CHROMA_IMAGE = "chromadb/chroma:1.5.10.dev326";
    private static final double SC007_TARGET = 0.80;
    private static final Set<String> RUN_OUTCOMES = Set.of("PASSED", "FAILED", "ERROR", "TIMED_OUT", "TOOLCHAIN_MISSING");
    private static final Path REPORT = Path.of("target", "live-evidence", "agent-test-generation.json");
    private static final Path GENERATED = Path.of("target", "live-evidence", "generated");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** A host, IP address, port, or scheme written into a source. Prompt rule 8 forbids all of them. */
    private static final java.util.regex.Pattern LITERAL_ADDRESS = java.util.regex.Pattern.compile(
            "https?://|\\b127\\.0\\.0\\.1\\b|\\blocalhost\\b|:\\d{4,5}\\b");

    /** One benchmark page: file name under golden/pages/, the feature name, and the request wording. */
    record Page(String file, String feature, String request) {
    }

    static final List<Page> PAGES = List.of(
            new Page("login.html", "login", "Write a test that signs in with a valid account and checks the status message."),
            new Page("signup.html", "signup", "Write a test that fills in the sign-up form and checks the status message."),
            new Page("password-reset.html", "password reset", "Write a test that requests a password reset and checks the status message."),
            new Page("contact.html", "contact", "Write a test that sends the contact form and checks the status message."),
            new Page("search.html", "search", "Write a test that searches for a product term and checks the status message."),
            new Page("newsletter.html", "newsletter", "Write a test that subscribes to the newsletter and checks the status message."),
            new Page("profile.html", "profile", "Write a test that saves the profile form and checks the status message."),
            new Page("checkout-address.html", "checkout address", "Write a test that enters a shipping address and checks the status message."),
            new Page("feedback.html", "feedback", "Write a test that submits feedback and checks the status message."),
            new Page("add-to-cart.html", "add to cart", "Write a test that adds the product to the cart and checks the status message."));

    @Container
    static final GenericContainer<?> CHROMA = new GenericContainer<>(DockerImageName.parse(CHROMA_IMAGE))
            .withExposedPorts(8000);

    private static final Path DATA_DIR = createDataDir();
    private static final String COLLECTION = "agent-" + java.util.UUID.randomUUID();

    @Autowired
    private IngestionService ingestion;

    @Autowired
    private MockMvc mvc;

    /** One page's outcome, reduced to what the report needs. Generated sources are written to disk, not kept here. */
    record Item(String page, String framework, int status, String errorCode, String outcome, String reason,
            int testCases, List<String> toolOutcomes, boolean sourcesPresent, boolean readsBaseUrl,
            boolean literalAddress, long durationMs) {

        boolean ranToCompletion() {
            return status == 200 && ("PASSED".equals(outcome) || "FAILED".equals(outcome));
        }
    }

    @Test
    void generatesRunsAndMeetsSc007OnTenPages() throws Exception {
        for (String name : List.of("cart-spec.md", "checkout-spec.md", "login-spec.md",
                "orders-api.md", "password-reset-spec.md", "wishlist-spec.md")) {
            byte[] bytes = new ClassPathResource("golden/corpus/" + name).getContentAsByteArray();
            ingestion.ingest(name, bytes, name, "OTHER");
        }

        List<Item> items = new ArrayList<>();
        try (LoopbackPages pages = LoopbackPages.start()) {
            for (int i = 0; i < PAGES.size(); i++) {
                items.add(runPage(pages, PAGES.get(i), i % 2 == 0 ? "JUNIT5" : "TESTNG"));
            }
        }

        long ran = items.stream().filter(Item::ranToCompletion).count();
        double rate = (double) ran / items.size();
        writeReport(items, ran, rate);

        assertThat(items).hasSize(10);
        for (Item item : items) {
            if (item.status() == 200) {
                assertThat(item.sourcesPresent()).as("sources for %s", item.page()).isTrue();
                assertThat(item.toolOutcomes()).as("inspectDom for %s", item.page()).contains("OK");
                assertThat(item.readsBaseUrl())
                        .as("Test reads testforge.baseUrl for %s", item.page()).isTrue();
                assertThat(item.literalAddress())
                        .as("no literal address in sources for %s", item.page()).isFalse();
                assertThat(item.outcome()).as("run outcome for %s", item.page()).isIn(RUN_OUTCOMES);
                if (item.ranToCompletion()) {
                    assertThat(item.testCases()).as("test cases for %s", item.page()).isPositive();
                }
            } else {
                assertThat(item.errorCode()).as("error code for %s", item.page())
                        .isIn("VALIDATION_FAILED", "RUN_TIMEOUT", "MODEL_UNAVAILABLE", "INTERNAL_ERROR");
            }
        }
        assertThat(rate)
                .as("SC-007: share of pages that compile and run to completion (target %.2f, %d of 10 ran)",
                        SC007_TARGET, ran)
                .isGreaterThanOrEqualTo(SC007_TARGET);
    }

    private Item runPage(LoopbackPages pages, Page page, String framework) throws Exception {
        String body = JSON.writeValueAsString(Map.of(
                "mode", "TEST_GENERATION",
                "message", page.request(),
                "targetUrl", pages.url(page.file()),
                "framework", framework,
                "featureName", page.feature(),
                "javaPackage", "com.testforge.automation"));
        long started = System.nanoTime();
        MvcResult result = mvc.perform(post("/api/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
        long durationMs = (System.nanoTime() - started) / 1_000_000;
        int status = result.getResponse().getStatus();
        JsonNode json = JSON.readTree(result.getResponse().getContentAsString());

        String errorCode = status == 200 ? null : json.path("code").asString(null);
        String outcome = null;
        String reason = null;
        List<String> toolOutcomes = new ArrayList<>();
        int testCases = 0;
        boolean sourcesPresent = false;
        boolean readsBaseUrl = false;
        boolean literalAddress = false;
        if (status == 200) {
            JsonNode run = json.path("testRun");
            outcome = run.path("outcome").asString(null);
            reason = run.path("reason").isNull() || run.path("reason").isMissingNode() ? null
                    : run.path("reason").asString();
            testCases = run.path("tests").size();
            for (JsonNode call : json.path("toolCalls")) {
                toolOutcomes.add(call.path("outcome").asString());
            }
            JsonNode tests = json.path("generatedTests");
            sourcesPresent = !tests.path("pageSource").asString("").isBlank()
                    && !tests.path("testSource").asString("").isBlank();
            if (sourcesPresent) {
                String pageSource = tests.path("pageSource").asString();
                String testSource = tests.path("testSource").asString();
                readsBaseUrl = testSource.contains("System.getProperty(\"testforge.baseUrl\")");
                literalAddress = LITERAL_ADDRESS.matcher(pageSource + testSource).find();
                writeGenerated(page, framework, tests);
            }
        }
        return new Item(page.file(), framework, status, errorCode, outcome, reason, testCases, toolOutcomes,
                sourcesPresent, readsBaseUrl, literalAddress, durationMs);
    }

    private static void writeGenerated(Page page, String framework, JsonNode tests) throws IOException {
        Path dir = GENERATED.resolve(page.file().replace(".html", "")).resolve(framework);
        Files.createDirectories(dir);
        String feature = tests.path("featureName").asString();
        Files.writeString(dir.resolve(feature + "Page.java"), tests.path("pageSource").asString(), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve(feature + "Test.java"), tests.path("testSource").asString(), StandardCharsets.UTF_8);
    }

    private static void writeReport(List<Item> items, long ran, double rate) throws IOException {
        Files.createDirectories(REPORT.getParent());
        Map<String, Object> report = new java.util.LinkedHashMap<>();
        report.put("generatedAt", Instant.now().toString());
        report.put("pages", items.size());
        report.put("ranToCompletion", ran);
        report.put("rate", rate);
        report.put("target", SC007_TARGET);
        report.put("items", items);
        JSON.writeValue(REPORT.toFile(), report);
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
            return Files.createTempDirectory("testforge-agent-live-");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
