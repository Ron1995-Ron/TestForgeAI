package com.testforge.backend.chat;

import static com.testforge.backend.chat.GroundedHarness.Q;
import static com.testforge.backend.chat.GroundedHarness.reply;
import static org.assertj.core.api.Assertions.assertThat;

import com.testforge.backend.chat.GroundedAnswerService.Turn;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.vectorstore.SearchRequest;

/**
 * Prior turns (B-035, FR-019). History is sent to the model as messages and is never stored: the
 * vector store and the ledger are unchanged after a chat call (FR-019, C-30).
 */
class ChatHistoryTest {

    private static final String A = "Five failed attempts lock the account for thirty minutes.";
    private static final String FOLLOW_UP = "How long is it locked?";

    @Test
    void priorTurnsAreSentAsMessagesInOrderBeforeTheCurrentQuestion() {
        GroundedHarness h = new GroundedHarness(Map.of(Q, new float[] {1f, 0f, 0f}, A, new float[] {1f, 0f, 0f},
                FOLLOW_UP, new float[] {1f, 0f, 0f}),
                reply(true, "Thirty minutes."));
        h.add(A, "login-spec.md", 0);

        h.service.answer(FOLLOW_UP, List.of(
                new Turn("user", "What locks an account?"),
                new Turn("assistant", "Five failed attempts.")));

        List<Message> sent = h.model.receivedPrompts().get(0).getInstructions();
        List<String> texts = sent.stream().map(Message::getText).toList();
        int userPrior = indexOf(texts, "What locks an account?");
        int assistantPrior = indexOf(texts, "Five failed attempts.");
        int current = indexContaining(texts, "How long is it locked?");
        assertThat(userPrior).isNotNegative();
        assertThat(assistantPrior).isGreaterThan(userPrior);
        assertThat(current).isGreaterThan(assistantPrior);
        assertThat(sent.get(userPrior).getMessageType()).isEqualTo(MessageType.USER);
        assertThat(sent.get(assistantPrior).getMessageType()).isEqualTo(MessageType.ASSISTANT);
    }

    @Test
    void chatWritesNothingToStoreOrLedger() throws IOException {
        GroundedHarness h = new GroundedHarness(Map.of(Q, new float[] {1f, 0f, 0f}, A, new float[] {1f, 0f, 0f},
                FOLLOW_UP, new float[] {1f, 0f, 0f}),
                reply(true, "Thirty minutes."));
        h.add(A, "login-spec.md", 0);
        int before = countPieces(h);

        h.service.answer(FOLLOW_UP, List.of(
                new Turn("user", "What locks an account?"),
                new Turn("assistant", "Five failed attempts.")));

        assertThat(countPieces(h)).isEqualTo(before);
        assertThat(h.ledger.header()).isEmpty();
        assertThat(Files.exists(h.dataDir.resolve("ledger.json"))).isFalse();
    }

    private static int countPieces(GroundedHarness h) {
        return h.store.similaritySearch(SearchRequest.builder()
                .query(Q)
                .topK(10_000)
                .similarityThresholdAll()
                .build()).size();
    }

    private static int indexOf(List<String> texts, String exact) {
        return texts.indexOf(exact);
    }

    private static int indexContaining(List<String> texts, String part) {
        for (int i = 0; i < texts.size(); i++) {
            if (texts.get(i) != null && texts.get(i).contains(part)) {
                return i;
            }
        }
        return -1;
    }
}
