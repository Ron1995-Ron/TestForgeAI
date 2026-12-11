package com.testforge.backend.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** B-018: piece IDs are deterministic and version 8 (FR-005, data-model.md PieceIdentity). */
class PieceIdentityTest {

    @Test
    void sameInputGivesSameId() {
        assertThat(PieceIdentity.pieceId("spec.md", 3, "text"))
                .isEqualTo(PieceIdentity.pieceId("spec.md", 3, "text"));
    }

    @Test
    void changingAnyInputChangesTheId() {
        UUID base = PieceIdentity.pieceId("spec.md", 3, "text");

        assertThat(PieceIdentity.pieceId("other.md", 3, "text")).isNotEqualTo(base);
        assertThat(PieceIdentity.pieceId("spec.md", 4, "text")).isNotEqualTo(base);
        assertThat(PieceIdentity.pieceId("spec.md", 3, "text ")).isNotEqualTo(base);
    }

    @Test
    void versionNibbleIsEightAndVariantIsRfc9562() {
        UUID id = PieceIdentity.pieceId("spec.md", 0, "text");

        assertThat(id.version()).isEqualTo(8);
        assertThat(id.variant()).isEqualTo(2);
    }

    @Test
    void sourceKeysAreTrimmedAndLowerCased() {
        assertThat(PieceIdentity.normalizeSourceKey("  Spec.MD ")).isEqualTo("spec.md");
        assertThat(PieceIdentity.pieceId(PieceIdentity.normalizeSourceKey("  Spec.MD "), 0, "text"))
                .isEqualTo(PieceIdentity.pieceId("spec.md", 0, "text"));
    }
}
