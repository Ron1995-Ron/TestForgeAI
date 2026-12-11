package com.testforge.backend.ingest;

import static com.testforge.backend.support.IngestFixtures.bytes;
import static com.testforge.backend.support.IngestFixtures.countForSource;
import static com.testforge.backend.support.IngestFixtures.markdown;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import com.testforge.backend.support.IngestHarness;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** B-020: when embedding fails, nothing is stored and the ledger is unchanged (FR-009). */
class IngestionAllOrNothingTest {

    @TempDir
    Path dir;

    @Test
    void embeddingFailureOnNewSourceStoresNothingAndRecordsNothing() {
        IngestHarness h = new IngestHarness(dir);
        h.embeddings.setFailing(true);

        assertThatThrownBy(() -> h.service.ingest("spec.md", bytes(markdown("login", 3, 200)), null, null))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.EMBEDDING_UNAVAILABLE);
                    assertThat(e.code().httpStatus()).isEqualTo(502);
                });

        h.embeddings.setFailing(false);
        assertThat(countForSource(h.store, "spec.md")).isZero();
        assertThat(h.ledger.source("spec.md")).isEmpty();
        assertThat(h.ledger.header()).isEmpty();
    }

    @Test
    void embeddingFailureOnEditLeavesStoreAndLedgerAsTheyWere() {
        IngestHarness h = new IngestHarness(dir);
        var first = h.service.ingest("spec.md", bytes(markdown("login", 3, 200)), null, null);
        List<String> idsBefore = h.ledger.source("spec.md").orElseThrow().pieceIds();
        h.embeddings.setFailing(true);

        assertThatThrownBy(() -> h.service.ingest("spec.md",
                bytes(markdown("login", 3, 200).replace("logins0w0 ", "edited ")), null, null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.EMBEDDING_UNAVAILABLE));

        h.embeddings.setFailing(false);
        assertThat(countForSource(h.store, "spec.md")).isEqualTo(first.pieceCount());
        assertThat(h.ledger.source("spec.md").orElseThrow().pieceIds()).isEqualTo(idsBefore);
    }
}
