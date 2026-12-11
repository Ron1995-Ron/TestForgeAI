package com.testforge.backend.support;

import com.testforge.backend.config.KnowledgeProperties.ChunkProfile;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;

/** Deterministic text and profile fixtures shared by ingest tests (C-38: no network, no key). */
public final class IngestFixtures {

    public static final ChunkProfile PRIMARY = new ChunkProfile(500, 100, 400, 600);
    public static final ChunkProfile FALLBACK = new ChunkProfile(200, 40, 150, 250);

    private IngestFixtures() {}

    /** Words {@code prefix0 prefix1 ...}; a full stop after every twelfth word. */
    public static String words(String prefix, int count) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) {
            text.append(prefix).append(i);
            text.append(i % 12 == 11 ? ". " : " ");
        }
        return text.toString().trim();
    }

    /** A markdown document with {@code sections} headed sections. */
    public static String markdown(String label, int sections, int wordsPerSection) {
        StringBuilder md = new StringBuilder("# " + label + " specification\n\n");
        for (int s = 0; s < sections; s++) {
            md.append("## Section ").append(s).append("\n\n");
            md.append(words(label + "s" + s + "w", wordsPerSection)).append("\n\n");
        }
        return md.toString();
    }

    public static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** Number of stored pieces whose metadata {@code source} equals {@code sourceKey}. */
    public static int countForSource(VectorStore store, String sourceKey) {
        List<?> found = store.similaritySearch(SearchRequest.builder()
                .query("any")
                .topK(10_000)
                .similarityThresholdAll()
                .filterExpression("source == '" + sourceKey + "'")
                .build());
        return found.size();
    }
}
