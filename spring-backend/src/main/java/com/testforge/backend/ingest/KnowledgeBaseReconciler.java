package com.testforge.backend.ingest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chroma.vectorstore.ChromaApi;
import org.springframework.ai.vectorstore.chroma.autoconfigure.ChromaVectorStoreProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Warns when the ledger records pieces that the Chroma collection does not hold (demo fix, 2026-12-18).
 *
 * <p>The ledger and the vector store are separate. If the Chroma container is recreated without a
 * persistent volume, the ledger still lists the pieces, so ingest treats them as unchanged and never
 * writes them again. Searches then return nothing, with no error. This check compares the two counts
 * at startup and logs a WARN when the store is short.
 *
 * <p>The check only counts pieces. It never reads or logs piece text or query text (FR-034). It never
 * throws: if Chroma cannot be reached, it logs a WARN and startup continues.
 */
@Component
public class KnowledgeBaseReconciler {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseReconciler.class);

    /** Tenant and database that Spring AI's Chroma client writes to (see the README, "Chroma storage"). */
    static final String DEFAULT_TENANT = "SpringAiTenant";
    static final String DEFAULT_DATABASE = "SpringAiDatabase";

    /**
     * Result of one check. {@code storedPieces} is -1 when Chroma was not checked (no ledger pieces, no
     * Chroma client, or Chroma unreachable).
     */
    public record Reconciliation(int ledgerPieces, long storedPieces) {

        public boolean checked() {
            return storedPieces >= 0;
        }

        /** True only when the store holds fewer pieces than the ledger records. */
        public boolean missing() {
            return checked() && storedPieces < ledgerPieces;
        }
    }

    private final Ledger ledger;
    private final ObjectProvider<ChromaApi> chroma;
    private final ObjectProvider<ChromaVectorStoreProperties> chromaProperties;

    public KnowledgeBaseReconciler(Ledger ledger,
                                   ObjectProvider<ChromaApi> chroma,
                                   ObjectProvider<ChromaVectorStoreProperties> chromaProperties) {
        this.ledger = ledger;
        this.chroma = chroma;
        this.chromaProperties = chromaProperties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void checkOnStartup() {
        check();
    }

    /** Compares the ledger's piece total with the collection's count, logging a WARN on shortfall. */
    public Reconciliation check() {
        int ledgerPieces = ledger.pieceCount();
        ChromaApi api = chroma.getIfAvailable();
        if (ledgerPieces == 0 || api == null) {
            return new Reconciliation(ledgerPieces, -1);
        }

        ChromaVectorStoreProperties props = chromaProperties.getIfAvailable();
        String tenant = textOr(props == null ? null : props.getTenantName(), DEFAULT_TENANT);
        String database = textOr(props == null ? null : props.getDatabaseName(), DEFAULT_DATABASE);
        String collection = textOr(props == null ? null : props.getCollectionName(), "testforge-knowledge");

        long stored;
        try {
            String collectionId = api.getCollection(tenant, database, collection).id();
            Long count = api.countEmbeddings(tenant, database, collectionId);
            stored = count == null ? 0 : count;
        } catch (RuntimeException e) {
            log.warn("knowledge base check skipped collection={} errorType={}", collection, e.getClass().getSimpleName());
            return new Reconciliation(ledgerPieces, -1);
        }

        Reconciliation result = new Reconciliation(ledgerPieces, stored);
        if (result.missing()) {
            log.warn("knowledge base mismatch: ledger lists {} pieces but Chroma collection {} holds {}; {} are missing "
                            + "and searches cannot return them. Keep Chroma on a persistent volume (see the README), "
                            + "or move data/ledger.json aside and re-ingest the sources.",
                    ledgerPieces, collection, stored, ledgerPieces - stored);
        } else {
            log.info("knowledge base check ok: ledger pieces={} chroma pieces={}", ledgerPieces, stored);
        }
        return result;
    }

    private static String textOr(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
