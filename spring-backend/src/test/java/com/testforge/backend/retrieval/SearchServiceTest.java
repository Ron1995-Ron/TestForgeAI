package com.testforge.backend.retrieval;

import static com.testforge.backend.support.IngestFixtures.FALLBACK;
import static com.testforge.backend.support.IngestFixtures.PRIMARY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.testforge.backend.config.EmbeddingProperties;
import com.testforge.backend.config.KnowledgeProperties;
import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import com.testforge.backend.ingest.KnowledgeBaseGuard;
import com.testforge.backend.ingest.Ledger;
import com.testforge.backend.ingest.Ledger.KnowledgeBaseHeader;
import com.testforge.backend.ingest.Ledger.SourceRecord;
import com.testforge.backend.retrieval.SearchService.SearchResponse;
import com.testforge.backend.support.DeterministicEmbeddingModel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import tools.jackson.databind.json.JsonMapper;

/**
 * Offline unit tests for {@link SearchService} (B-028, FR-013, FR-015).
 *
 * <p>Uses an in-memory store and the deterministic embedding model (C-38). The floor is set to 0
 * here so that the top-K and validation rules are tested alone. The floor itself is tested against
 * Chroma in {@code SearchThresholdIT} (spike S1).
 */
class SearchServiceTest {

    private static final int MAX_QUERY = 2000;

    private DeterministicEmbeddingModel embeddings;
    private SimpleVectorStore store;
    private Ledger ledger;
    private KnowledgeBaseGuard guard;
    private KnowledgeProperties knowledge;
    private SearchService search;

    @BeforeEach
    void setUp() throws IOException {
        Path dataDir = Files.createTempDirectory("testforge-search-");
        embeddings = new DeterministicEmbeddingModel(1536);
        store = SimpleVectorStore.builder(embeddings).build();
        knowledge = new KnowledgeProperties(dataDir, 10_485_760L, 5, 20, 0.0,
                Map.of("primary", PRIMARY, "fallback", FALLBACK), 0.15);
        ledger = new Ledger(knowledge, JsonMapper.builder().build());
        guard = new KnowledgeBaseGuard(ledger, new EmbeddingProperties("openrouter", "openai/text-embedding-3-small", 1536));
        search = new SearchService(store, guard, knowledge);
    }

    @Test
    void defaultKIsFiveWhenNotGiven() {
        addPieces(8);

        SearchResponse response = search.search("login piece 3", null);

        assertThat(response.k()).isEqualTo(5);
        assertThat(response.results()).hasSize(5);
    }

    @Test
    void kOfZeroAndTwentyOneAreInvalidRequests() {
        addPieces(3);

        assertInvalid(() -> search.search("login", 0));
        assertInvalid(() -> search.search("login", 21));
    }

    @Test
    void kOfOneAndTwentyAreAccepted() {
        addPieces(25);

        assertThat(search.search("login", 1).results()).hasSize(1);
        assertThat(search.search("login", 20).results()).hasSize(20);
    }

    @Test
    void emptyStoreReturnsEmptyListWithoutError() {
        SearchResponse response = search.search("anything at all", 5);

        assertThat(response.results()).isEmpty();
        assertThat(response.k()).isEqualTo(5);
    }

    @Test
    void emptyQueryIsInvalidRequest() {
        addPieces(1);

        assertInvalid(() -> search.search("", 5));
        assertInvalid(() -> search.search("   ", 5));
        assertInvalid(() -> search.search(null, 5));
    }

    @Test
    void queryOfTwoThousandCharactersIsAcceptedAndTwoThousandOneIsRejected() {
        addPieces(1);

        assertThat(search.search("q".repeat(MAX_QUERY), 5).results()).hasSize(1);
        assertInvalid(() -> search.search("q".repeat(MAX_QUERY + 1), 5));
    }

    @Test
    void resultsAreOrderedByScoreDescendingAndScoresStayInUnitRange() {
        addPieces(10);

        List<SearchService.SearchResult> results = search.search("login piece 4", 10).results();

        assertThat(results).isNotEmpty();
        for (int i = 0; i < results.size(); i++) {
            assertThat(results.get(i).score()).isBetween(0.0, 1.0);
            if (i > 0) {
                assertThat(results.get(i - 1).score()).isGreaterThanOrEqualTo(results.get(i).score());
            }
        }
    }

    @Test
    void resultCarriesPieceIdentityPositionAndText() {
        String id = UUID.randomUUID().toString();
        store.add(List.of(new Document(id, "The login form shows an error.", Map.of(
                "source", "login-spec.md",
                "title", "Login spec",
                "docType", "QA_SPECIFICATION",
                "position", 2,
                "tokenCount", 7))));

        SearchService.SearchResult hit = search.search("The login form shows an error.", 1).results().get(0);

        assertThat(hit.pieceId()).isEqualTo(id);
        assertThat(hit.source()).isEqualTo("login-spec.md");
        assertThat(hit.title()).isEqualTo("Login spec");
        assertThat(hit.position()).isEqualTo(2);
        assertThat(hit.text()).isEqualTo("The login form shows an error.");
        assertThat(hit.score()).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-4));
    }

    @Test
    void searchEmbeddingOutageIsEmbeddingUnavailableAndLeaksNothing() {
        addPieces(2);
        embeddings.setFailing(true);
        try {
            assertThatThrownBy(() -> search.search("login", 5))
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.code()).isEqualTo(ErrorCode.EMBEDDING_UNAVAILABLE);
                        assertThat(e.getMessage()).doesNotContain("simulated");
                    });
        } finally {
            embeddings.setFailing(false);
        }
    }

    @Test
    void mismatchedKnowledgeBaseIsRefusedBeforeAnyQuery() {
        addPieces(2);
        ledger.commit(new KnowledgeBaseHeader("openrouter", "some/other-model", 768, 500, 100),
                "seed.md", new SourceRecord("seed.md", "OTHER", "MARKDOWN", "0".repeat(64), 1, List.of(), Instant.now()));

        assertThatThrownBy(() -> search.search("login", 5))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.KB_MODEL_MISMATCH));
    }

    private void addPieces(int count) {
        List<Document> docs = new java.util.ArrayList<>();
        for (int i = 0; i < count; i++) {
            String text = "login piece " + i + " describes step " + i + " of the sign-in flow";
            docs.add(new Document(UUID.randomUUID().toString(), text, Map.of(
                    "source", "login.md", "title", "login.md", "docType", "OTHER", "position", i, "tokenCount", 12)));
        }
        store.add(docs);
    }

    private static void assertInvalid(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_REQUEST));
    }
}
