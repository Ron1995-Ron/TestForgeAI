package com.testforge.backend.chat;

import static com.testforge.backend.chat.GroundedHarness.Q;
import static com.testforge.backend.chat.GroundedHarness.reply;
import static org.assertj.core.api.Assertions.assertThat;

import com.testforge.backend.chat.GroundedAnswerService.Answer;
import com.testforge.backend.chat.GroundedAnswerService.Citation;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Offline test for the grounded answer path (B-033, FR-016, FR-018, plan "Abstention and relevance").
 *
 * <p>Vectors are chosen so the cosines to the query {@code Q} are exact: A 1.0, A2 0.99 (same source
 * and position as A), B 0.9, C 0.5. The cutoff is {@code max(0.20, 1.0 - 0.15) = 0.85}, so A, A2, and B
 * are grounded on, and C is not. Sources must be deduplicated by (source, position).
 */
class GroundedAnswerServiceTest {

    private static final String A = "Five failed attempts lock the account for thirty minutes.";
    private static final String A2 = "Account lock notice repeated for the same login rule.";
    private static final String B = "Password resets expire after one hour.";
    private static final String C = "Shipping takes three to five business days.";

    private static Map<String, float[]> vectors() {
        return Map.of(
                Q, new float[] {1f, 0f, 0f},
                A, new float[] {1f, 0f, 0f},
                A2, new float[] {0.99f, 0.14107f, 0f},
                B, new float[] {0.9f, 0.43589f, 0f},
                C, new float[] {0.5f, 0.86603f, 0f});
    }

    @Test
    void groundedAnswerReturnsModelTextAndCitesOnlyPiecesWithinMargin() {
        GroundedHarness h = new GroundedHarness(vectors(),
                reply(true, "Five failed attempts lock the account."));
        h.add(A, "login-spec.md", 0);
        h.add(A2, "login-spec.md", 0);
        h.add(B, "password-reset-spec.md", 0);
        h.add(C, "checkout-spec.md", 0);

        Answer answer = h.service.answer(Q, List.of());

        assertThat(answer.abstained()).isFalse();
        assertThat(answer.answer()).isEqualTo("Five failed attempts lock the account.");
        assertThat(answer.sources()).extracting(Citation::source)
                .containsExactly("login-spec.md", "password-reset-spec.md");
        assertThat(answer.sources()).extracting(Citation::position).containsExactly(0, 0);
    }

    @Test
    void groundingContainsMarginPiecesAndNotTheWeakerPiece() {
        GroundedHarness h = new GroundedHarness(vectors(),
                reply(true, "Five failed attempts lock the account."));
        h.add(A, "login-spec.md", 0);
        h.add(B, "password-reset-spec.md", 0);
        h.add(C, "checkout-spec.md", 0);

        h.service.answer(Q, List.of());

        String prompt = h.model.receivedPrompts().get(0).getContents();
        assertThat(prompt).contains(A).contains(B).doesNotContain(C);
    }

    @Test
    void duplicateSourceAndPositionIsListedOnce() {
        GroundedHarness h = new GroundedHarness(vectors(),
                reply(true, "Five failed attempts lock the account."));
        h.add(A, "login-spec.md", 0);
        h.add(A2, "login-spec.md", 0);

        Answer answer = h.service.answer(Q, List.of());

        assertThat(answer.sources()).hasSize(1);
        assertThat(answer.sources().get(0).source()).isEqualTo("login-spec.md");
        assertThat(answer.sources().get(0).pieceId()).isNotBlank();
    }
}
