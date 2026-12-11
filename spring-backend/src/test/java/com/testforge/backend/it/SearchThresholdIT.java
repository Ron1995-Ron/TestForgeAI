package com.testforge.backend.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.testforge.backend.retrieval.SearchService;
import com.testforge.backend.retrieval.SearchService.SearchResponse;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Spike S1 against a real Chroma server (B-029, FR-014, research R-04).
 *
 * <p>Two questions are answered here:
 * <ol>
 *   <li>Is the collection cosine? Spring AI creates the collection with {@code hnsw:space=cosine}
 *       (bytecode of {@code ChromaApi$CreateCollectionRequest}), and its score is {@code 1 - distance}.
 *       With a unit-free vector pair whose cosine is 0.8 and whose L2 distance is 4.24, a cosine
 *       collection reports 0.8. An L2 collection would not.</li>
 *   <li>Does the configured floor keep the relevant piece and drop the unrelated one? Spring AI
 *       keeps a hit when {@code score >= similarityThreshold} (bytecode of
 *       {@code ChromaVectorStore.doSimilaritySearch}), so 0.8 passes the 0.20 floor and 0 does not.</li>
 * </ol>
 *
 * <p>Vectors are fixed and tiny, so the test is offline and needs no key (C-38). It needs Docker, so
 * run it with {@code mvn -Dtest=SearchThresholdIT test}. The image tag must match the pinned
 * {@code chroma.image} property in pom.xml.
 */
@Testcontainers
@SpringBootTest(properties = {
        "spring.ai.openai.api-key=",
        "spring.ai.vectorstore.chroma.initialize-schema=true",
        "testforge.knowledge.similarity-floor=0.20"
})
class SearchThresholdIT {

    private static final String CHROMA_IMAGE = "chromadb/chroma:1.5.10.dev326";

    @Container
    static final GenericContainer<?> CHROMA = new GenericContainer<>(DockerImageName.parse(CHROMA_IMAGE))
            .withExposedPorts(8000);

    private static final Path DATA_DIR = createDataDir();
    private static final String COLLECTION = "it-s1-" + UUID.randomUUID();

    static final String RELEVANT = "The login form shows an error when the password is wrong.";
    static final String UNRELATED = "Shipping rates depend on the parcel weight and destination.";
    static final String QUERY = "What happens when the password is wrong at login?";

    /** Query (1,0,0). Relevant (4,3,0): cosine 0.8, L2 distance 4.24. Unrelated (0,0,5): cosine 0. */
    private static final Map<String, float[]> VECTORS = Map.of(
            QUERY, new float[] {1f, 0f, 0f},
            RELEVANT, new float[] {4f, 3f, 0f},
            UNRELATED, new float[] {0f, 0f, 5f});

    @Autowired
    private VectorStore vectorStore;

    @Autowired
    private SearchService search;

    private final List<String> added = new ArrayList<>();

    @Test
    void thresholdKeepsRelevantPieceAndDropsUnrelatedPiece() {
        String relevantId = add(RELEVANT, 0);
        String unrelatedId = add(UNRELATED, 1);

        SearchResponse response = search.search(QUERY, 5);

        assertThat(response.results()).extracting(SearchService.SearchResult::pieceId)
                .contains(relevantId)
                .doesNotContain(unrelatedId);
    }

    @Test
    void collectionScoresAreCosineSimilarityNotDistanceOrL2() {
        String relevantId = add(RELEVANT, 0);
        String unrelatedId = add(UNRELATED, 1);

        List<Document> raw = vectorStore.similaritySearch(SearchRequest.builder()
                .query(QUERY)
                .topK(5)
                .similarityThreshold(0.0)
                .build());

        Document relevant = raw.stream().filter(d -> d.getId().equals(relevantId)).findFirst().orElseThrow();
        assertThat(relevant.getScore()).isCloseTo(0.8, Offset.offset(1e-3));
        raw.stream().filter(d -> d.getId().equals(unrelatedId)).findFirst()
                .ifPresent(d -> assertThat(d.getScore()).isCloseTo(0.0, Offset.offset(1e-3)));
    }

    @AfterEach
    void removeFixtures() {
        if (!added.isEmpty()) {
            vectorStore.delete(List.copyOf(added));
            added.clear();
        }
    }

    private String add(String text, int position) {
        String id = UUID.randomUUID().toString();
        vectorStore.add(List.of(new Document(id, text, Map.of(
                "source", "s1-fixture.md",
                "title", "s1-fixture.md",
                "docType", "OTHER",
                "position", position,
                "tokenCount", 10))));
        added.add(id);
        return id;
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
            return Files.createTempDirectory("testforge-s1-");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Returns fixed vectors so the similarity values are known in advance (spike S1). */
    static final class FixedVectorEmbeddingModel implements EmbeddingModel {

        @Override
        public EmbeddingResponse call(EmbeddingRequest request) {
            List<Embedding> results = new ArrayList<>();
            int index = 0;
            for (String text : request.getInstructions()) {
                results.add(new Embedding(vectorFor(text), index++));
            }
            return new EmbeddingResponse(results);
        }

        @Override
        public float[] embed(Document document) {
            return vectorFor(document.getText());
        }

        @Override
        public int dimensions() {
            return 3;
        }

        private static float[] vectorFor(String text) {
            float[] vector = VECTORS.get(text);
            if (vector == null) {
                throw new IllegalStateException("no fixed vector for this text");
            }
            return vector;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SpikeEmbedding {

        @Bean
        @Primary
        EmbeddingModel embeddingModel() {
            return new FixedVectorEmbeddingModel();
        }
    }
}
