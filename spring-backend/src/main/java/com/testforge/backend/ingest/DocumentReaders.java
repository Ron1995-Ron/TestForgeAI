package com.testforge.backend.ingest;

import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.ai.reader.TextReader;
import org.springframework.core.io.ByteArrayResource;

/**
 * Reads uploads by extension and normalizes the extracted text (B-023, FR-001, FR-011).
 *
 * <p>Accepted types: {@code .md}, {@code .txt}, {@code .pdf}. Markdown is kept as raw text (see the switch below). Anything else is UNSUPPORTED_FILE
 * (FR-001). Empty input and whitespace-only text are EMPTY_DOCUMENT. A PDF with no extractable text
 * (for example, image-only pages) is NO_EXTRACTABLE_TEXT (FR-011).
 */
public final class DocumentReaders {

    /** Normalized text and the lower-case file type it was read as. */
    public record ParsedDocument(String fileType, String text, String contentSha256) {}

    private DocumentReaders() {}

    public static ParsedDocument read(String fileName, byte[] bytes) {
        String fileType = fileType(fileName);
        if (bytes == null || bytes.length == 0) {
            throw new ApiException(ErrorCode.EMPTY_DOCUMENT, "The uploaded file is empty.");
        }
        ByteArrayResource resource = new ByteArrayResource(bytes);
        String raw = switch (fileType) {
            // Markdown is read as raw text. MarkdownDocumentReader moves headings into metadata, which would
            // drop feature names from the chunk text. Raw text keeps headings and markup for the embedder.
            case "md", "txt" -> join(new TextReader(resource).get());
            case "pdf" -> readPdf(resource);
            default -> throw new ApiException(ErrorCode.UNSUPPORTED_FILE,
                    "Only .md, .txt, and .pdf files are supported.");
        };
        String text = normalize(raw);
        if (text.isEmpty()) {
            throw "pdf".equals(fileType)
                    ? new ApiException(ErrorCode.NO_EXTRACTABLE_TEXT, "The PDF has no extractable text. Image-only PDFs are not supported.")
                    : new ApiException(ErrorCode.EMPTY_DOCUMENT, "The uploaded file has no text content.");
        }
        return new ParsedDocument(fileType, text, sha256Hex(text));
    }

    /** Lower-case extension without the dot, or an UNSUPPORTED_FILE error when there is none. */
    static String fileType(String fileName) {
        String name = fileName == null ? "" : fileName.trim().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot + 1);
        return switch (extension) {
            case "md", "markdown" -> "md";
            case "txt" -> "txt";
            case "pdf" -> "pdf";
            default -> throw new ApiException(ErrorCode.UNSUPPORTED_FILE,
                    "Only .md, .txt, and .pdf files are supported.");
        };
    }

    /** Strips a BOM, unifies line endings, trims, and collapses runs of blank lines. */
    static String normalize(String raw) {
        String text = raw.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n');
        text = text.replaceAll("[ \t\u00A0]+", " ").replaceAll(" ?\n ?", "\n");
        return text.replaceAll("\n{3,}", "\n\n").trim();
    }

    static String sha256Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String readPdf(ByteArrayResource resource) {
        try {
            return join(new PagePdfDocumentReader(resource).get());
        } catch (RuntimeException e) {
            throw new ApiException(ErrorCode.UNSUPPORTED_FILE, "The file could not be read as a PDF.");
        }
    }

    private static String join(List<Document> documents) {
        return documents.stream()
                .map(Document::getText)
                .filter(Objects::nonNull)
                .reduce((a, b) -> a + "\n\n" + b)
                .orElse("");
    }
}
