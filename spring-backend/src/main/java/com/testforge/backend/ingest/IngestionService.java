package com.testforge.backend.ingest;

import com.testforge.backend.config.EmbeddingProperties;
import com.testforge.backend.config.KnowledgeProperties;
import com.testforge.backend.config.KnowledgeProperties.ChunkProfile;
import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import com.testforge.backend.ingest.DocumentReaders.ParsedDocument;
import com.testforge.backend.ingest.Ledger.SourceRecord;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

/**
 * Ingest slice: read, split, diff, store, record (B-026, FR-004, FR-006 to FR-009).
 *
 * <p>Order of work for one source:
 * <ol>
 *   <li>Reject oversize input (FILE_TOO_LARGE), then parse the type (UNSUPPORTED_FILE and so on).</li>
 *   <li>Check the embedding model against the ledger header (KB_MODEL_MISMATCH). Nothing is written
 *       before this check.</li>
 *   <li>Split, compute the desired piece IDs, and diff them against the ledger's IDs for this source.</li>
 *   <li>Add new pieces in one {@code VectorStore.add} call. This embeds them, so a provider failure
 *       stores nothing (FR-009).</li>
 *   <li>Delete stale pieces by ID.</li>
 *   <li>Commit the ledger atomically. If the commit fails, the pieces added in step 4 are deleted again.</li>
 * </ol>
 *
 * <p>The method is {@code synchronized} so that two ingests cannot interleave their diffs. Logs carry
 * counts and the normalized source key only, never document text (FR-034).
 */
@Service
public class IngestionService {

    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);
    static final int MAX_SOURCE_KEY_CHARS = 200;

    /** Outcome returned to the controller (contracts/backend-api.yaml: IngestResponse). */
    public record IngestResult(
            String source,
            String docType,
            int pieceCount,
            int added,
            int unchanged,
            int removed,
            String embeddingModel) {}

    private final VectorStore vectorStore;
    private final Ledger ledger;
    private final KnowledgeBaseGuard guard;
    private final KnowledgeProperties knowledge;
    private final EmbeddingProperties embedding;

    public IngestionService(
            VectorStore vectorStore,
            Ledger ledger,
            KnowledgeBaseGuard guard,
            KnowledgeProperties knowledge,
            EmbeddingProperties embedding) {
        this.vectorStore = vectorStore;
        this.ledger = ledger;
        this.guard = guard;
        this.knowledge = knowledge;
        this.embedding = embedding;
    }

    public synchronized IngestResult ingest(String fileName, byte[] bytes, String sourceName, String docTypeValue) {
        if (bytes != null && bytes.length > knowledge.maxDocumentBytes()) {
            throw new ApiException(ErrorCode.FILE_TOO_LARGE, "The file exceeds the 10 MB limit.");
        }
        DocType docType = DocType.parse(docTypeValue);
        ParsedDocument parsed = DocumentReaders.read(fileName, bytes);

        String displayName = (sourceName == null || sourceName.isBlank()) ? fileName.trim() : sourceName.trim();
        String sourceKey = PieceIdentity.normalizeSourceKey(displayName);
        if (sourceKey.length() > MAX_SOURCE_KEY_CHARS) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, "sourceName must be at most 200 characters.");
        }

        guard.verify();
        ChunkProfile profile = knowledge.profiles().get(embedding.profileName());

        Map<UUID, Document> desired = new LinkedHashMap<>();
        for (OverlapPrefixSplitter.Chunk chunk : new OverlapPrefixSplitter(profile).split(parsed.text())) {
            UUID id = PieceIdentity.pieceId(sourceKey, chunk.position(), chunk.text());
            desired.put(id, new Document(id.toString(), chunk.text(), pieceMetadata(sourceKey, displayName, docType, chunk)));
        }

        SourceRecord previous = ledger.source(sourceKey).orElse(null);
        Set<String> previousIds = previous == null ? Set.of() : new LinkedHashSet<>(previous.pieceIds());

        List<Document> toAdd = new ArrayList<>();
        int unchanged = 0;
        for (Map.Entry<UUID, Document> entry : desired.entrySet()) {
            if (previousIds.contains(entry.getKey().toString())) {
                unchanged++;
            } else {
                toAdd.add(entry.getValue());
            }
        }
        Set<String> desiredIds = new LinkedHashSet<>();
        desired.keySet().forEach(id -> desiredIds.add(id.toString()));
        List<String> toRemove = previousIds.stream().filter(id -> !desiredIds.contains(id)).toList();

        List<String> addedIds = toAdd.stream().map(Document::getId).toList();
        if (!toAdd.isEmpty()) {
            try {
                vectorStore.add(toAdd);
            } catch (RuntimeException e) {
                log.warn("ingest add failed source={} pieces={} errorType={}", sourceKey, toAdd.size(), e.getClass().getSimpleName());
                throw new ApiException(ErrorCode.EMBEDDING_UNAVAILABLE,
                        "The embedding service is unavailable. Nothing was stored; try again later.");
            }
        }

        if (!toRemove.isEmpty()) {
            try {
                vectorStore.delete(toRemove);
            } catch (RuntimeException e) {
                deleteQuietly(addedIds);
                log.warn("ingest delete failed source={} pieces={} errorType={}", sourceKey, toRemove.size(), e.getClass().getSimpleName());
                throw new ApiException(ErrorCode.INTERNAL_ERROR, "The knowledge base could not be updated. Nothing was stored.");
            }
        }

        SourceRecord record = new SourceRecord(
                displayName,
                docType.name(),
                parsed.fileType(),
                parsed.contentSha256(),
                bytes.length,
                new ArrayList<>(desiredIds),
                Instant.now());
        try {
            ledger.commit(guard.headerFor(profile), sourceKey, record);
        } catch (RuntimeException e) {
            deleteQuietly(addedIds);
            log.warn("ingest ledger commit failed source={} errorType={}", sourceKey, e.getClass().getSimpleName());
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "The ingest could not be recorded. Nothing was stored.");
        }

        log.info("ingest source={} pieces={} added={} unchanged={} removed={}",
                sourceKey, desired.size(), toAdd.size(), unchanged, toRemove.size());
        return new IngestResult(sourceKey, docType.name(), desired.size(), toAdd.size(), unchanged,
                toRemove.size(), embedding.model());
    }

    private void deleteQuietly(List<String> ids) {
        if (ids.isEmpty()) {
            return;
        }
        try {
            vectorStore.delete(ids);
        } catch (RuntimeException e) {
            log.error("compensating delete failed count={} errorType={}", ids.size(), e.getClass().getSimpleName());
        }
    }

    private static Map<String, Object> pieceMetadata(String sourceKey, String displayName, DocType docType,
                                                     OverlapPrefixSplitter.Chunk chunk) {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("source", sourceKey);
        metadata.put("title", displayName);
        metadata.put("docType", docType.name());
        metadata.put("position", chunk.position());
        metadata.put("tokenCount", chunk.tokenCount());
        return metadata;
    }
}
