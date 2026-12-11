package com.testforge.backend.ingest;

import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingRegistry;
import com.knuddels.jtokkit.api.EncodingType;
import com.knuddels.jtokkit.api.IntArrayList;
import com.testforge.backend.config.KnowledgeProperties.ChunkProfile;
import java.util.ArrayList;
import java.util.List;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;

/**
 * Token-based chunker with an overlap prefix (B-024, FR-003, C-32, decision D-2).
 *
 * <p>Steps:
 * <ol>
 *   <li>Base segments come from Spring AI {@link TokenTextSplitter} at the profile's target size. Each
 *       segment is re-tokenized and hard-split if it is still larger than the target.</li>
 *   <li>Core chunks are packed greedily. A non-final core reaches at least {@code minChunkTokens} and
 *       never exceeds {@code targetTokens}. When a segment does not fit, the core is closed. If the
 *       core is still too small, it is filled from the segment, so the segment is split mid-way.</li>
 *   <li>Each piece is the last {@code overlapTokens} tokens of the previous core, followed by its own
 *       core. The piece therefore holds at most {@code targetTokens + overlapTokens} tokens, which the
 *       profile validation keeps within {@code maxChunkTokens}.</li>
 * </ol>
 *
 * <p>Token counts use jtokkit CL100K_BASE, the same encoding as {@link TokenTextSplitter}. Splitting at
 * token boundaries can leave a partial UTF-8 sequence, which decodes as U+FFFD. This is rare and only
 * affects multi-byte text at a hard-split point.
 */
public final class OverlapPrefixSplitter {

    /** One output piece: text, zero-based position, and token count of {@code text}. */
    public record Chunk(String text, int position, int tokenCount) {}

    private static final EncodingRegistry REGISTRY = Encodings.newDefaultEncodingRegistry();
    private static final Encoding ENCODING = REGISTRY.getEncoding(EncodingType.CL100K_BASE);

    private final ChunkProfile profile;

    public OverlapPrefixSplitter(ChunkProfile profile) {
        this.profile = profile;
    }

    /** Splits {@code text} into pieces. Returns an empty list for blank input. */
    public List<Chunk> split(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<IntArrayList> cores = packCores(baseUnits(text));
        List<Chunk> chunks = new ArrayList<>(cores.size());
        for (int i = 0; i < cores.size(); i++) {
            IntArrayList piece = new IntArrayList();
            if (i > 0) {
                IntArrayList previous = cores.get(i - 1);
                append(piece, previous, Math.max(0, previous.size() - profile.overlapTokens()), previous.size());
            }
            append(piece, cores.get(i), 0, cores.get(i).size());
            String pieceText = ENCODING.decode(piece);
            chunks.add(new Chunk(pieceText, i, ENCODING.countTokensOrdinary(pieceText)));
        }
        return chunks;
    }

    private List<IntArrayList> baseUnits(String text) {
        TokenTextSplitter base = TokenTextSplitter.builder()
                .withEncodingType(EncodingType.CL100K_BASE)
                .withChunkSize(profile.targetTokens())
                .withMinChunkSizeChars(1)
                .withMinChunkLengthToEmbed(1)
                .withMaxNumChunks(1_000_000)
                .withKeepSeparator(true)
                .build();
        List<IntArrayList> units = new ArrayList<>();
        for (String span : spansOf(text, base.split(new Document(text)))) {
            IntArrayList tokens = ENCODING.encodeOrdinary(span);
            for (int start = 0; start < tokens.size(); start += profile.targetTokens()) {
                units.add(slice(tokens, start, Math.min(tokens.size(), start + profile.targetTokens())));
            }
        }
        return units;
    }

    /**
     * Maps each base segment back to its exact span of {@code original}. TokenTextSplitter trims the
     * whitespace at segment edges ("a. b" becomes "a." and "b"), which would glue words together when the
     * segments are rejoined. Each span therefore keeps the gap that precedes its segment, so the spans
     * tile the input exactly.
     */
    static List<String> spansOf(String original, List<Document> segments) {
        List<String> spans = new ArrayList<>(segments.size());
        int cursor = 0;
        for (Document segment : segments) {
            String text = segment.getText();
            int at = text == null || text.isEmpty() ? -1 : original.indexOf(text, cursor);
            if (at < 0) {
                spans.add(text == null ? "" : text);
                continue;
            }
            spans.add(original.substring(cursor, at + text.length()));
            cursor = at + text.length();
        }
        if (spans.isEmpty()) {
            return List.of(original);
        }
        if (cursor < original.length()) {
            int last = spans.size() - 1;
            spans.set(last, spans.get(last) + original.substring(cursor));
        }
        return spans;
    }

    private List<IntArrayList> packCores(List<IntArrayList> units) {
        int target = profile.targetTokens();
        int minimum = profile.minChunkTokens();
        List<IntArrayList> cores = new ArrayList<>();
        IntArrayList current = new IntArrayList();
        for (IntArrayList unit : units) {
            if (current.size() + unit.size() <= target) {
                append(current, unit, 0, unit.size());
            } else if (current.size() >= minimum) {
                cores.add(current);
                current = copyOf(unit);
            } else {
                int take = target - current.size();
                append(current, unit, 0, take);
                cores.add(current);
                current = slice(unit, take, unit.size());
            }
        }
        if (current.size() > 0) {
            cores.add(current);
        }
        return cores;
    }

    private static IntArrayList slice(IntArrayList source, int from, int to) {
        IntArrayList out = new IntArrayList();
        append(out, source, from, to);
        return out;
    }

    private static IntArrayList copyOf(IntArrayList source) {
        return slice(source, 0, source.size());
    }

    private static void append(IntArrayList target, IntArrayList source, int from, int to) {
        for (int i = from; i < to; i++) {
            target.add(source.get(i));
        }
    }
}
