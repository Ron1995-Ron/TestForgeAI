package com.testforge.backend.retrieval;

import com.testforge.backend.config.KnowledgeProperties;
import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import com.testforge.backend.ingest.KnowledgeBaseGuard;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

/**
 * Top-K retrieval for {@code GET /api/search} (B-030, FR-012 to FR-015, data-model SearchResult).
 *
 * <p>Order of work: validate {@code q} and {@code k}, run {@link KnowledgeBaseGuard} (FR-012), then
 * query the vector store with the configured top-K and the similarity floor.
 *
 * <p>Relevance floor (plan.md "Abstention and relevance"): pieces scoring below
 * {@code testforge.knowledge.similarity-floor} (default 0.20) are not returned. The floor is a low
 * absolute cut, not an abstention decision; abstention on the answer path is decided by the grounding
 * prompt and the margin rule (US3).
 *
 * <p>Score mapping (spike S1): the Chroma collection is cosine, and Spring AI reports
 * {@code 1 - distance}, which is cosine similarity in [-1, 1]. Scores are clamped to [0, 1] to match
 * the contract. Results are sorted by score, descending.
 *
 * <p>Logs carry counts only, never query text or piece text (FR-034).
 */
@Service
public class SearchService {

    private static final Logger log = LoggerFactory.getLogger(SearchService.class);

    static final int MAX_QUERY_CHARS = 2000;

    /** One retrieved piece (contracts/backend-api.yaml: SearchResult). */
    public record SearchResult(
            String pieceId,
            String source,
            String title,
            int position,
            String text,
            double score) {}

    /** Search response (contracts/backend-api.yaml: SearchResponse). {@code k} is the value used. */
    public record SearchResponse(String query, int k, List<SearchResult> results) {}

    private final VectorStore vectorStore;
    private final KnowledgeBaseGuard guard;
    private final KnowledgeProperties knowledge;

    public SearchService(VectorStore vectorStore, KnowledgeBaseGuard guard, KnowledgeProperties knowledge) {
        this.vectorStore = vectorStore;
        this.guard = guard;
        this.knowledge = knowledge;
    }

    /**
     * @param query the search text, 1 to 2000 characters, not blank
     * @param requestedK top-K, 1 to {@code testforge.knowledge.max-top-k}; {@code null} uses the default
     */
    public SearchResponse search(String query, Integer requestedK) {
        if (query == null || query.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, "q must be 1 to 2000 characters.");
        }
        if (query.length() > MAX_QUERY_CHARS) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, "q must be 1 to 2000 characters.");
        }
        int k = requestedK == null ? knowledge.defaultTopK() : requestedK;
        if (k < 1 || k > knowledge.maxTopK()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST,
                    "k must be between 1 and " + knowledge.maxTopK() + ".");
        }

        guard.verify();

        List<Document> hits;
        try {
            hits = vectorStore.similaritySearch(SearchRequest.builder()
                    .query(query)
                    .topK(k)
                    .similarityThreshold(knowledge.similarityFloor())
                    .build());
        } catch (RuntimeException e) {
            log.warn("search failed k={} errorType={}", k, e.getClass().getSimpleName());
            throw new ApiException(ErrorCode.EMBEDDING_UNAVAILABLE,
                    "The search could not run. Try again later.");
        }

        List<SearchResult> results = hits.stream()
                .map(SearchService::toResult)
                .sorted(Comparator.comparingDouble(SearchResult::score).reversed())
                .toList();
        log.info("search k={} results={}", k, results.size());
        if (log.isDebugEnabled()) {
            traceScores(query, k, results);
        }
        return new SearchResponse(query, k, results);
    }

    /**
     * Debug-only score trace (enable with {@code logging.level.com.testforge.backend.retrieval=DEBUG}).
     *
     * <p>Logs raw cosine scores and piece IDs, never query or piece text (FR-034). When nothing passed the
     * floor, a second query without the floor shows the best raw candidates. That separates "the store is
     * empty" (zero candidates) from "candidates exist but scored below the floor" (scores listed).
     */
    private void traceScores(String query, int k, List<SearchResult> results) {
        for (int i = 0; i < results.size(); i++) {
            SearchResult hit = results.get(i);
            log.debug("search hit rank={} pieceId={} score={}", i + 1, hit.pieceId(), formatScore(hit.score()));
        }
        if (!results.isEmpty()) {
            return;
        }
        try {
            List<SearchResult> candidates = vectorStore.similaritySearch(SearchRequest.builder()
                            .query(query)
                            .topK(k)
                            .similarityThresholdAll()
                            .build())
                    .stream()
                    .map(SearchService::toResult)
                    .sorted(Comparator.comparingDouble(SearchResult::score).reversed())
                    .toList();
            log.debug("search below floor: floor={} rawCandidates={}", knowledge.similarityFloor(), candidates.size());
            for (int i = 0; i < candidates.size(); i++) {
                SearchResult candidate = candidates.get(i);
                log.debug("search candidate rank={} pieceId={} score={}",
                        i + 1, candidate.pieceId(), formatScore(candidate.score()));
            }
        } catch (RuntimeException e) {
            log.debug("search trace skipped errorType={}", e.getClass().getSimpleName());
        }
    }

    private static String formatScore(double score) {
        return String.format(Locale.ROOT, "%.4f", score);
    }

    private static SearchResult toResult(Document document) {
        var metadata = document.getMetadata();
        return new SearchResult(
                document.getId(),
                stringValue(metadata.get("source")),
                stringValue(metadata.get("title")),
                intValue(metadata.get("position")),
                document.getText() == null ? "" : document.getText(),
                clampUnit(document.getScore()));
    }

    private static double clampUnit(Double score) {
        if (score == null || Double.isNaN(score)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, score));
    }

    private static String stringValue(Object value) {
        return value == null ? "" : value.toString();
    }

    private static int intValue(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }
}
