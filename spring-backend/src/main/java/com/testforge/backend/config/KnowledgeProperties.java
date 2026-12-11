package com.testforge.backend.config;

import java.nio.file.Path;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Knowledge-base settings bound from {@code testforge.knowledge.*} (B-008, plan Configuration).
 *
 * <p>Chunk profiles are bound to the embedding model (C-32 Revision 9, decision D-3): the
 * {@code primary} profile is used with OpenRouter embeddings and the {@code fallback} profile with
 * the local ONNX model. Startup fails when a profile is inconsistent.
 */
@ConfigurationProperties("testforge.knowledge")
public record KnowledgeProperties(
        @DefaultValue("./data") Path dataDir,
        @DefaultValue("10485760") long maxDocumentBytes,
        @DefaultValue("5") int defaultTopK,
        @DefaultValue("20") int maxTopK,
        @DefaultValue("0.20") double similarityFloor,
        Map<String, ChunkProfile> profiles,
        @DefaultValue("0.15") double answerMargin) {

    public KnowledgeProperties {
        if (maxDocumentBytes <= 0) {
            throw new IllegalArgumentException("testforge.knowledge.max-document-bytes must be positive");
        }
        if (defaultTopK < 1 || maxTopK < defaultTopK || maxTopK > 20) {
            throw new IllegalArgumentException("testforge.knowledge top-K must satisfy 1 <= default <= max <= 20 (FR-013)");
        }
        if (similarityFloor < 0.0 || similarityFloor > 1.0) {
            throw new IllegalArgumentException("testforge.knowledge.similarity-floor must be between 0 and 1");
        }
        if (answerMargin < 0.0 || answerMargin > 1.0) {
            throw new IllegalArgumentException("testforge.knowledge.answer-margin must be between 0 and 1");
        }
        if (profiles == null || !profiles.containsKey("primary") || !profiles.containsKey("fallback")) {
            throw new IllegalArgumentException("testforge.knowledge.profiles must define 'primary' and 'fallback'");
        }
    }

    /** One chunking profile (research R-05, constitution C-32). */
    public record ChunkProfile(int targetTokens, int overlapTokens, int minChunkTokens, int maxChunkTokens) {

        public ChunkProfile {
            if (overlapTokens <= 0 || overlapTokens >= targetTokens) {
                throw new IllegalArgumentException("overlap-tokens must be positive and less than target-tokens");
            }
            if (!(minChunkTokens <= targetTokens && targetTokens <= maxChunkTokens)) {
                throw new IllegalArgumentException("min-chunk-tokens <= target-tokens <= max-chunk-tokens must hold");
            }
            if (targetTokens + overlapTokens > maxChunkTokens) {
                throw new IllegalArgumentException("target-tokens + overlap-tokens must not exceed max-chunk-tokens (a piece is overlap plus core)");
            }
        }
    }
}
