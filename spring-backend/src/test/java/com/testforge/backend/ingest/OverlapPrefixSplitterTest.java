package com.testforge.backend.ingest;

import static com.testforge.backend.support.IngestFixtures.FALLBACK;
import static com.testforge.backend.support.IngestFixtures.PRIMARY;
import static com.testforge.backend.support.IngestFixtures.words;
import static org.assertj.core.api.Assertions.assertThat;

import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingType;
import com.knuddels.jtokkit.api.IntArrayList;
import com.testforge.backend.config.KnowledgeProperties.ChunkProfile;
import com.testforge.backend.ingest.OverlapPrefixSplitter.Chunk;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** B-017: chunk sizes, overlap, short documents, and hard splits (FR-003, C-32, spike S3). */
class OverlapPrefixSplitterTest {

    private static final Encoding ENC = Encodings.newDefaultEncodingRegistry().getEncoding(EncodingType.CL100K_BASE);

    @Test
    void primaryProfileGivesNonFinalPiecesBetween400And600Tokens() {
        List<Chunk> chunks = new OverlapPrefixSplitter(PRIMARY).split(words("alpha", 6000));

        assertThat(chunks).hasSizeGreaterThan(5);
        for (Chunk chunk : chunks.subList(0, chunks.size() - 1)) {
            assertThat(chunk.tokenCount()).isBetween(400, 600);
        }
        assertThat(chunks.get(chunks.size() - 1).tokenCount()).isBetween(1, 600);
    }

    @Test
    void positionsAreSequentialFromZero() {
        List<Chunk> chunks = new OverlapPrefixSplitter(PRIMARY).split(words("beta", 4000));

        for (int i = 0; i < chunks.size(); i++) {
            assertThat(chunks.get(i).position()).isEqualTo(i);
        }
    }

    @Test
    void eachPieceStartsWithTheLast100TokensOfThePreviousPiece() {
        List<Chunk> chunks = new OverlapPrefixSplitter(PRIMARY).split(words("gamma", 6000));

        for (int i = 0; i + 1 < chunks.size(); i++) {
            String overlap = tailText(chunks.get(i).text(), 100);
            assertThat(chunks.get(i + 1).text()).startsWith(overlap);
            // Spike S3: the overlap prefix is exactly 100 tokens under the TokenTextSplitter encoding.
            assertThat(ENC.countTokensOrdinary(overlap)).isEqualTo(100);
        }
    }

    @Test
    void fallbackProfileGivesNonFinalPiecesBetween150And250TokensWith40TokenOverlap() {
        List<Chunk> chunks = new OverlapPrefixSplitter(FALLBACK).split(words("delta", 3000));

        assertThat(chunks).hasSizeGreaterThan(5);
        for (Chunk chunk : chunks.subList(0, chunks.size() - 1)) {
            assertThat(chunk.tokenCount()).isBetween(150, 250);
        }
        for (int i = 0; i + 1 < chunks.size(); i++) {
            String overlap = tailText(chunks.get(i).text(), 40);
            assertThat(chunks.get(i + 1).text()).startsWith(overlap);
            assertThat(ENC.countTokensOrdinary(overlap)).isEqualTo(40);
        }
    }

    @Test
    void shortDocumentIsOneChunk() {
        List<Chunk> chunks = new OverlapPrefixSplitter(PRIMARY).split("A short requirement with a single sentence.");

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).position()).isZero();
    }

    @Test
    void shortFinalChunkIsAllowed() {
        List<Chunk> chunks = new OverlapPrefixSplitter(PRIMARY).split(words("eps", 330));

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(1).tokenCount()).isLessThan(400);
    }

    @Test
    void everyWordAppearsInSomePiece() {
        String input = words("zeta", 3000);
        List<Chunk> chunks = new OverlapPrefixSplitter(PRIMARY).split(input);

        Set<String> covered = new HashSet<>();
        for (Chunk chunk : chunks) {
            for (String token : chunk.text().split("\\s+")) {
                covered.add(token.replace(".", ""));
            }
        }
        for (String word : input.split("\\s+")) {
            assertThat(covered).as("word %s is covered", word.replace(".", "")).contains(word.replace(".", ""));
        }
    }

    @Test
    void sentenceLongerThanTheMaximumIsHardSplit() {
        // No punctuation at all: one unbroken "sentence" far longer than the 600-token maximum.
        String unbroken = words("omega", 1500).replace(".", "");
        List<Chunk> chunks = new OverlapPrefixSplitter(PRIMARY).split(unbroken);

        assertThat(chunks).hasSizeGreaterThan(2);
        for (Chunk chunk : chunks) {
            assertThat(chunk.tokenCount()).isLessThanOrEqualTo(PRIMARY.maxChunkTokens());
        }
    }

    @Test
    void blankInputGivesNoChunks() {
        assertThat(new OverlapPrefixSplitter(PRIMARY).split("   ")).isEmpty();
    }

    @Test
    void profileRejectsPieceLargerThanMaximum() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ChunkProfile(500, 100, 400, 550))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static String tailText(String text, int tokens) {
        IntArrayList all = ENC.encodeOrdinary(text);
        IntArrayList tail = new IntArrayList();
        for (int i = all.size() - tokens; i < all.size(); i++) {
            tail.add(all.get(i));
        }
        return ENC.decode(tail);
    }
}
