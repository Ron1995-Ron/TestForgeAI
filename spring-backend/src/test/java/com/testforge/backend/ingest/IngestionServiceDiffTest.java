package com.testforge.backend.ingest;

import static com.testforge.backend.support.IngestFixtures.bytes;
import static com.testforge.backend.support.IngestFixtures.countForSource;
import static com.testforge.backend.support.IngestFixtures.markdown;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.testforge.backend.config.EmbeddingProperties;
import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import com.testforge.backend.support.DeterministicEmbeddingModel;
import com.testforge.backend.support.IngestHarness;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** B-019: diff behaviour of ingest against a fake store (FR-004, FR-006 to FR-008, FR-010, FR-012, FR-034). */
class IngestionServiceDiffTest {

    @TempDir
    Path dir;

    @Test
    void firstIngestAddsEveryPiece() {
        IngestHarness h = new IngestHarness(dir);

        var result = h.service.ingest("spec.md", bytes(markdown("login", 4, 300)), null, "QA_SPECIFICATION");

        assertThat(result.pieceCount()).isPositive();
        assertThat(result.added()).isEqualTo(result.pieceCount());
        assertThat(result.unchanged()).isZero();
        assertThat(result.removed()).isZero();
        assertThat(countForSource(h.store, "spec.md")).isEqualTo(result.pieceCount());
    }

    @Test
    void reingestingTheSameFileAddsNothing() {
        IngestHarness h = new IngestHarness(dir);
        byte[] file = bytes(markdown("login", 4, 300));
        var first = h.service.ingest("spec.md", file, null, null);

        var second = h.service.ingest("spec.md", file, null, null);

        assertThat(second.added()).isZero();
        assertThat(second.removed()).isZero();
        assertThat(second.unchanged()).isEqualTo(first.pieceCount());
        assertThat(countForSource(h.store, "spec.md")).isEqualTo(first.pieceCount());
    }

    @Test
    void editedSourceAddsNewPiecesRemovesStaleOnesAndUpdatesTheLedger() {
        IngestHarness h = new IngestHarness(dir);
        var first = h.service.ingest("spec.md", bytes(markdown("login", 4, 300)), null, null);

        var edited = h.service.ingest("spec.md", bytes(markdown("login", 4, 300).replace("logins1w0 ", "rewritten ")), null, null);

        assertThat(edited.added()).isPositive();
        assertThat(edited.removed()).isPositive();
        assertThat(edited.unchanged() + edited.added()).isEqualTo(edited.pieceCount());
        assertThat(countForSource(h.store, "spec.md")).isEqualTo(edited.pieceCount());
        assertThat(h.ledger.source("spec.md").orElseThrow().pieceIds()).hasSize(edited.pieceCount());
        assertThat(first.pieceCount()).isPositive();
    }

    @Test
    void editingOneSourceLeavesAnotherSourceUntouched() {
        IngestHarness h = new IngestHarness(dir);
        h.service.ingest("a.md", bytes(markdown("alpha", 3, 200)), null, null);
        var b = h.service.ingest("b.md", bytes(markdown("beta", 3, 200)), null, null);

        h.service.ingest("a.md", bytes(markdown("alpha", 3, 200).replace("alphas0w0 ", "changed ")), null, null);

        assertThat(countForSource(h.store, "b.md")).isEqualTo(b.pieceCount());
    }

    @Test
    void sourceNameIsNormalizedBeforeIdentity() {
        IngestHarness h = new IngestHarness(dir);
        byte[] file = bytes(markdown("login", 2, 200));
        h.service.ingest("spec.md", file, "  Spec.MD ", null);

        var again = h.service.ingest("spec.md", file, "spec.md", null);

        assertThat(again.source()).isEqualTo("spec.md");
        assertThat(again.added()).isZero();
    }

    @Test
    void headerAndSourceRecordSurviveARestart() {
        IngestHarness first = new IngestHarness(dir);
        var result = first.service.ingest("spec.md", bytes(markdown("login", 2, 200)), null, "ACCEPTANCE_CRITERIA");

        IngestHarness restarted = new IngestHarness(dir);

        assertThat(restarted.ledger.header()).isPresent();
        assertThat(restarted.ledger.header().orElseThrow().embeddingModel()).isEqualTo("openai/text-embedding-3-small");
        assertThat(restarted.ledger.source("spec.md").orElseThrow().pieceIds()).hasSize(result.pieceCount());
        assertThat(restarted.ledger.source("spec.md").orElseThrow().docType()).isEqualTo("ACCEPTANCE_CRITERIA");
    }

    @Test
    void embeddingModelMismatchIsRefusedBeforeAnyWrite() {
        new IngestHarness(dir).service.ingest("spec.md", bytes(markdown("login", 2, 200)), null, null);
        IngestHarness changed = new IngestHarness(dir,
                new EmbeddingProperties("openrouter", "other/embedding-model", 1536),
                new DeterministicEmbeddingModel(1536));

        assertThatThrownBy(() -> changed.service.ingest("other.md", bytes(markdown("beta", 2, 200)), null, null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.KB_MODEL_MISMATCH));
        assertThat(countForSource(changed.store, "other.md")).isZero();
    }

    @Test
    void fileOverTenMegabytesIsRejectedWith413() {
        IngestHarness h = new IngestHarness(dir);
        byte[] oversize = new byte[10 * 1024 * 1024 + 1];

        assertThatThrownBy(() -> h.service.ingest("big.md", oversize, null, null))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.FILE_TOO_LARGE);
                    assertThat(e.code().httpStatus()).isEqualTo(413);
                });
    }

    @Test
    void ledgerFileHoldsIdentifiersOnlyNeverDocumentText() throws Exception {
        IngestHarness h = new IngestHarness(dir);
        h.service.ingest("secret.md", bytes("# Secret\n\nZQXV-MARKER-7731 must never reach the ledger.\n"), null, null);

        String ledgerJson = Files.readString(dir.resolve("ledger.json"));

        assertThat(ledgerJson).doesNotContain("ZQXV-MARKER-7731");
        assertThat(ledgerJson).contains("contentSha256");
    }

    @Test
    void unsupportedDocTypeIsInvalidRequest() {
        IngestHarness h = new IngestHarness(dir);

        assertThatThrownBy(() -> h.service.ingest("spec.md", bytes(markdown("login", 1, 50)), null, "NOT_A_TYPE"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_REQUEST));
    }
}
