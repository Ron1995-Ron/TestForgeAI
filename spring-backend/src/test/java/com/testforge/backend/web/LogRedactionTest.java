package com.testforge.backend.web;

import static com.testforge.backend.support.IngestFixtures.bytes;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.testforge.backend.chat.GroundedHarness;
import com.testforge.backend.support.IngestHarness;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

/**
 * B-064: ingest and chat logs carry no document text, no question text, no embedding values, and no key
 * (FR-034, FR-032). The checks read what the real services log, captured by a Logback appender on the root logger.
 */
class LogRedactionTest {

    // Distinctive text that must never reach a log line: a document sentence and a question.
    static final String DOC_MARKER = "ZEBRA-MARKER-7731 lockout copy";
    static final String QUESTION_MARKER = "QUESTION-MARKER-4420 lockout";
    // A key-shaped fake that is not hex, so the secrets scan (B-066) does not count it as a real key.
    static final String KEY = "sk-or-v1-FAKEKEYFORLOGTESTONLY0123456789";
    static final Pattern EMBEDDING_VALUE = Pattern.compile("-?\\d\\.\\d{4,}");

    @TempDir
    Path dir;

    private Logger root;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void attachAppender() {
        root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        appender = new ListAppender<>();
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        root.detachAppender(appender);
    }

    @Test
    void ingestLogsTheSourceAndCountsButNeverTheDocumentText() {
        IngestHarness harness = new IngestHarness(dir);
        String document = "# Login\n" + DOC_MARKER + " says five failed attempts lock the account.\n";

        harness.service.ingest("login-spec.md", bytes(document), null, "QA_SPECIFICATION");

        assertThat(messages()).anyMatch(m -> m.contains("ingest source=login-spec.md"));
        assertNothingLeaked();
    }

    @Test
    void chatLogsTheOutcomeButNeverTheQuestionOrThePieceText() {
        float[] vector = {1f, 0f, 0f};
        String question = QUESTION_MARKER + " how many attempts";
        String piece = DOC_MARKER + " five failed attempts lock the account";
        GroundedHarness harness = new GroundedHarness(Map.of(question, vector, piece, vector),
                GroundedHarness.reply(true, "Five failed attempts lock the account."));
        harness.add(piece, "login-spec.md", 0);

        harness.service.answer(question, List.of());

        assertThat(messages()).anyMatch(m -> m.contains("chat answered sources="));
        assertNothingLeaked();
    }

    private void assertNothingLeaked() {
        for (String message : messages()) {
            assertThat(message)
                    .doesNotContain(DOC_MARKER)
                    .doesNotContain(QUESTION_MARKER)
                    .doesNotContain("five failed attempts")
                    .doesNotContain(KEY);
            assertThat(EMBEDDING_VALUE.matcher(message).find())
                    .as("embedding-like value in log line: %s", message)
                    .isFalse();
        }
    }

    private List<String> messages() {
        return appender.list.stream()
                .map(event -> event.getFormattedMessage() + " "
                        + (event.getThrowableProxy() == null ? "" : event.getThrowableProxy().getMessage()))
                .toList();
    }
}
