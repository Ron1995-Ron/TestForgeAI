package com.testforge.backend.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

import com.testforge.backend.config.KnowledgeProperties;
import com.testforge.backend.ingest.KnowledgeBaseReconciler.Reconciliation;
import com.testforge.backend.ingest.Ledger.KnowledgeBaseHeader;
import com.testforge.backend.ingest.Ledger.SourceRecord;
import com.testforge.backend.support.IngestFixtures;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chroma.vectorstore.ChromaApi;
import org.springframework.ai.chroma.vectorstore.ChromaApi.Collection;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

/**
 * Offline tests for {@link KnowledgeBaseReconciler} (demo fix, 2026-12-18). The Chroma client is mocked,
 * so no Docker, network, or API key is needed (C-38).
 */
class KnowledgeBaseReconcilerTest {

    private static final String TENANT = "SpringAiTenant";
    private static final String DATABASE = "SpringAiDatabase";

    private Ledger ledger;
    private ChromaApi chroma;
    private KnowledgeBaseReconciler reconciler;

    @BeforeEach
    void setUp() throws IOException {
        Path dataDir = Files.createTempDirectory("testforge-reconcile-");
        KnowledgeProperties knowledge = new KnowledgeProperties(dataDir, 10_485_760L, 5, 20, 0.20,
                Map.of("primary", IngestFixtures.PRIMARY, "fallback", IngestFixtures.FALLBACK), 0.15);
        ledger = new Ledger(knowledge, JsonMapper.builder().build());
        chroma = mock(ChromaApi.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<ChromaApi> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(chroma);
        @SuppressWarnings("unchecked")
        ObjectProvider<org.springframework.ai.vectorstore.chroma.autoconfigure.ChromaVectorStoreProperties> props =
                mock(ObjectProvider.class);
        reconciler = new KnowledgeBaseReconciler(ledger, provider, props);
    }

    @Test
    void emptyLedgerSkipsChromaEntirely() {
        Reconciliation result = reconciler.check();

        assertThat(result.ledgerPieces()).isZero();
        assertThat(result.checked()).isFalse();
        assertThat(result.missing()).isFalse();
        verifyNoInteractions(chroma);
    }

    @Test
    void emptyCollectionWhileLedgerListsPiecesIsMissing() {
        commitThreePieces();
        when(chroma.getCollection(TENANT, DATABASE, "testforge-knowledge"))
                .thenReturn(new Collection("col-1", "testforge-knowledge", Map.of()));
        when(chroma.countEmbeddings(TENANT, DATABASE, "col-1")).thenReturn(0L);

        Reconciliation result = reconciler.check();

        assertThat(result.ledgerPieces()).isEqualTo(3);
        assertThat(result.storedPieces()).isZero();
        assertThat(result.missing()).isTrue();
    }

    @Test
    void storeWithAllPiecesIsNotMissing() {
        commitThreePieces();
        when(chroma.getCollection(TENANT, DATABASE, "testforge-knowledge"))
                .thenReturn(new Collection("col-1", "testforge-knowledge", Map.of()));
        when(chroma.countEmbeddings(TENANT, DATABASE, "col-1")).thenReturn(3L);

        Reconciliation result = reconciler.check();

        assertThat(result.checked()).isTrue();
        assertThat(result.missing()).isFalse();
    }

    @Test
    void unreachableChromaDoesNotThrowAndIsNotChecked() {
        commitThreePieces();
        doThrow(new IllegalStateException("connection refused"))
                .when(chroma).getCollection(anyString(), anyString(), anyString());

        Reconciliation result = reconciler.check();

        assertThat(result.checked()).isFalse();
        assertThat(result.missing()).isFalse();
    }

    private void commitThreePieces() {
        KnowledgeBaseHeader header = new KnowledgeBaseHeader("openrouter", "openai/text-embedding-3-small", 1536, 500, 100);
        ledger.commit(header, "login-qa-spec.md", new SourceRecord("login-qa-spec.md", "OTHER", "md",
                "sha", 1114, List.of("p1", "p2", "p3"), Instant.now()));
    }
}
