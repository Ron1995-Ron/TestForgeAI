package com.testforge.backend.ingest;

import com.testforge.backend.config.KnowledgeProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON ledger at {@code data-dir/ledger.json} (R-07, B-013, data-model.md "Ledger file").
 *
 * <p>The ledger records what is stored, not the content: piece IDs, content hashes, labels, and the
 * embedding identity. It never holds document text, embeddings, or secrets (FR-034, C-30).
 * Writes are atomic (temp file, then move), and all access is serialized on this instance. A
 * failed write leaves the in-memory state unchanged.
 */
@Component
public class Ledger {

    static final int SCHEMA_VERSION = 1;

    /** Embedding identity and chunk settings recorded at the first successful ingest (FR-012). */
    public record KnowledgeBaseHeader(
            String embeddingProvider,
            String embeddingModel,
            int vectorDimension,
            int chunkSizeTokens,
            int chunkOverlapTokens) {}

    /** Bookkeeping for one normalized source name (data-model.md: SourceDocument). */
    public record SourceRecord(
            String displayName,
            String docType,
            String fileType,
            String contentSha256,
            long byteSize,
            List<String> pieceIds,
            Instant ingestedAt) {

        public SourceRecord {
            pieceIds = List.copyOf(pieceIds);
        }
    }

    /** The whole file. */
    public record LedgerFile(int schemaVersion, KnowledgeBaseHeader knowledgeBase, Map<String, SourceRecord> sources) {}

    private final Path file;
    private final JsonMapper mapper;
    private LedgerFile state;

    public Ledger(KnowledgeProperties props, JsonMapper mapper) {
        this.file = props.dataDir().toAbsolutePath().resolve("ledger.json");
        this.mapper = mapper;
        this.state = load();
    }

    public synchronized Optional<KnowledgeBaseHeader> header() {
        return Optional.ofNullable(state.knowledgeBase());
    }

    public synchronized Optional<SourceRecord> source(String sourceKey) {
        return Optional.ofNullable(state.sources().get(sourceKey));
    }

    /** Total number of piece IDs the ledger records across all sources. */
    public synchronized int pieceCount() {
        return state.sources().values().stream().mapToInt(record -> record.pieceIds().size()).sum();
    }

    /**
     * Records one source and, if no header exists yet, the knowledge-base header. Called only after
     * the vector store has accepted the new pieces and removed the stale ones (R-07).
     */
    public synchronized void commit(KnowledgeBaseHeader headerIfAbsent, String sourceKey, SourceRecord record) {
        Map<String, SourceRecord> sources = new TreeMap<>(state.sources());
        sources.put(sourceKey, record);
        KnowledgeBaseHeader header = state.knowledgeBase() != null ? state.knowledgeBase() : headerIfAbsent;
        LedgerFile next = new LedgerFile(SCHEMA_VERSION, header, sources);
        write(next);
        state = next;
    }

    private LedgerFile load() {
        if (!Files.exists(file)) {
            return new LedgerFile(SCHEMA_VERSION, null, new TreeMap<>());
        }
        try {
            LedgerFile loaded = mapper.readValue(file.toFile(), LedgerFile.class);
            if (loaded.schemaVersion() != SCHEMA_VERSION) {
                throw new IllegalStateException("ledger.json schemaVersion " + loaded.schemaVersion()
                        + " is not supported (expected " + SCHEMA_VERSION + ")");
            }
            return new LedgerFile(loaded.schemaVersion(), loaded.knowledgeBase(),
                    new TreeMap<>(loaded.sources() == null ? Map.of() : loaded.sources()));
        } catch (RuntimeException e) {
            throw new IllegalStateException("ledger.json at " + file + " could not be read; fix or remove it", e);
        }
    }

    private void write(LedgerFile content) {
        try {
            Path dir = file.getParent();
            Files.createDirectories(dir);
            Path tmp = Files.createTempFile(dir, "ledger-", ".tmp");
            try {
                mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), content);
                try {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException atomicUnsupported) {
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("ledger.json could not be written", e);
        }
    }
}
