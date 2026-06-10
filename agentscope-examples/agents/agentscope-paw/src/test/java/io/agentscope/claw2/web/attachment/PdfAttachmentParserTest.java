package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

class PdfAttachmentParserTest {

    private final PdfAttachmentParser parser = new PdfAttachmentParser();

    @Test
    void supports_applicationPdf() {
        assertTrue(parser.supports("application/pdf"));
    }

    @Test
    void doesNotSupport_otherMime() {
        assertFalse(parser.supports("text/plain"));
        assertFalse(parser.supports("text/html"));
    }

    @Test
    void parse_extractsTextFromSimplePdf() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(100, 700);
                cs.showText("Hello PDF world");
                cs.endText();
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            doc.save(baos);

            ParserResult result = parser.parse("test.pdf", "application/pdf", baos.toByteArray());
            assertTrue(
                    result.text().contains("Hello PDF world"),
                    "Extracted text should contain the visible text: " + result.text());
            assertEquals("1", result.metadata().get("pages"));
        }
    }

    @Test
    void parse_degradesOnInvalidContent() {
        assertThrows(
                Exception.class,
                () -> parser.parse("bad.pdf", "application/pdf", new byte[] {1, 2, 3}));
    }
}
