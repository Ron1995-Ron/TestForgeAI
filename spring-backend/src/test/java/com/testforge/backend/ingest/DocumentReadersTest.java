package com.testforge.backend.ingest;

import static com.testforge.backend.support.IngestFixtures.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import java.io.ByteArrayOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

/** B-021: accepted types and the error codes for rejected input (FR-001, FR-010, FR-011). */
class DocumentReadersTest {

    @Test
    void markdownIsAcceptedAndKeepsBodyText() {
        var parsed = DocumentReaders.read("spec.md", bytes("# Login\n\nThe user enters a valid password to sign in.\n"));

        assertThat(parsed.fileType()).isEqualTo("md");
        assertThat(parsed.text()).contains("enters a valid password");
        assertThat(parsed.text()).contains("Login");
        assertThat(parsed.contentSha256()).hasSize(64);
    }

    @Test
    void plainTextIsAccepted() {
        var parsed = DocumentReaders.read("notes.txt", bytes("Checkout must show a total before payment.\n"));

        assertThat(parsed.fileType()).isEqualTo("txt");
        assertThat(parsed.text()).isEqualTo("Checkout must show a total before payment.");
    }

    @Test
    void textPdfIsAccepted() throws Exception {
        var parsed = DocumentReaders.read("report.pdf", textPdf("Refund requests are approved within two days."));

        assertThat(parsed.fileType()).isEqualTo("pdf");
        assertThat(parsed.text()).contains("Refund requests are approved");
    }

    @Test
    void docxIsUnsupported() {
        assertThatThrownBy(() -> DocumentReaders.read("design.docx", bytes("PK\u0003\u0004 not really a docx")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.UNSUPPORTED_FILE));
    }

    @Test
    void emptyInputIsEmptyDocument() {
        assertThatThrownBy(() -> DocumentReaders.read("empty.md", new byte[0]))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.EMPTY_DOCUMENT));
    }

    @Test
    void whitespaceOnlyTextIsEmptyDocument() {
        assertThatThrownBy(() -> DocumentReaders.read("blank.txt", bytes("   \n\n  \r\n")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.EMPTY_DOCUMENT));
    }

    @Test
    void imageOnlyPdfHasNoExtractableText() throws Exception {
        assertThatThrownBy(() -> DocumentReaders.read("scan.pdf", blankPdf()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NO_EXTRACTABLE_TEXT));
    }

    @Test
    void corruptPdfIsUnsupported() {
        assertThatThrownBy(() -> DocumentReaders.read("broken.pdf", bytes("this is not a pdf")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.UNSUPPORTED_FILE));
    }

    @Test
    void normalizationStripsBomAndUnifiesLineEndings() {
        assertThat(DocumentReaders.normalize("\uFEFFline one\r\n\r\n\r\n\r\nline two\r")).isEqualTo("line one\n\nline two");
    }

    private static byte[] textPdf(String text) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(doc, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(50, 700);
                stream.showText(text);
                stream.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] blankPdf() throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            return out.toByteArray();
        }
    }
}
