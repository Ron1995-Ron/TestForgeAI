package com.testforge.backend.ingest;

import com.testforge.backend.config.EmbeddingProperties;
import com.testforge.backend.config.KnowledgeProperties.ChunkProfile;
import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import com.testforge.backend.ingest.Ledger.KnowledgeBaseHeader;
import org.springframework.stereotype.Component;

/**
 * Refuses ingest and search when the configured embedding model differs from the one that built the
 * knowledge base (B-014, FR-012, research R-07).
 *
 * <p>Lives in {@code ingest} so that the dependency runs one way: {@code ingest} reads configuration,
 * and configuration never reads {@code ingest}.
 */
@Component
public class KnowledgeBaseGuard {

    private final Ledger ledger;
    private final EmbeddingProperties embedding;

    public KnowledgeBaseGuard(Ledger ledger, EmbeddingProperties embedding) {
        this.ledger = ledger;
        this.embedding = embedding;
    }

    /** Throws {@code KB_MODEL_MISMATCH} when a recorded header disagrees with the configuration. */
    public void verify() {
        ledger.header().ifPresent(recorded -> {
            boolean same = recorded.embeddingProvider().equals(embedding.provider())
                    && recorded.embeddingModel().equals(embedding.model())
                    && recorded.vectorDimension() == embedding.expectedDimensions();
            if (!same) {
                throw new ApiException(ErrorCode.KB_MODEL_MISMATCH,
                        "The knowledge base was built with " + recorded.embeddingModel()
                                + " (" + recorded.vectorDimension() + " dimensions), but the configured model is "
                                + embedding.model() + " (" + embedding.expectedDimensions()
                                + " dimensions). Rebuild the knowledge base before ingesting or searching.");
            }
        });
    }

    /** The header to record at the first successful ingest. */
    public KnowledgeBaseHeader headerFor(ChunkProfile profile) {
        return new KnowledgeBaseHeader(embedding.provider(), embedding.model(), embedding.expectedDimensions(),
                profile.targetTokens(), profile.overlapTokens());
    }
}
