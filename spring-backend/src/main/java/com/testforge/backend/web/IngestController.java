package com.testforge.backend.web;

import com.testforge.backend.config.KnowledgeProperties;
import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import com.testforge.backend.ingest.IngestionService;
import com.testforge.backend.ingest.IngestionService.IngestResult;
import java.io.IOException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * {@code POST /api/ingest} (B-027, FR-001, FR-002, FR-008, FR-010). Multipart upload with
 * {@code file}, optional {@code sourceName}, and optional {@code docType} (default OTHER).
 * Validation and storage rules live in {@link IngestionService}.
 */
@RestController
public class IngestController {

    private final IngestionService ingestion;
    private final KnowledgeProperties knowledge;

    public IngestController(IngestionService ingestion, KnowledgeProperties knowledge) {
        this.ingestion = ingestion;
        this.knowledge = knowledge;
    }

    @PostMapping(path = "/api/ingest", consumes = "multipart/form-data", produces = "application/json")
    public IngestResponse ingest(
            @RequestParam("file") MultipartFile file,
            @RequestParam(name = "sourceName", required = false) String sourceName,
            @RequestParam(name = "docType", required = false) String docType) {
        if (file.getSize() > knowledge.maxDocumentBytes()) {
            throw new ApiException(ErrorCode.FILE_TOO_LARGE, "The file exceeds the 10 MB limit.");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, "The uploaded file could not be read.");
        }
        IngestResult result = ingestion.ingest(file.getOriginalFilename(), bytes, sourceName, docType);
        return new IngestResponse(
                result.source(),
                result.docType(),
                result.pieceCount(),
                result.added(),
                result.unchanged(),
                result.removed(),
                result.embeddingModel());
    }

    /** Response body (contracts/backend-api.yaml: IngestResponse). */
    public record IngestResponse(
            String source,
            String docType,
            int pieceCount,
            int added,
            int unchanged,
            int removed,
            String embeddingModel) {}
}
