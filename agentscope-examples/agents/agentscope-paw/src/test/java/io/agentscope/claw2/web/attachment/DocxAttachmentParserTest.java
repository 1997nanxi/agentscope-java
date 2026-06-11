package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;

class DocxAttachmentParserTest {

    private final DocxAttachmentParser parser = new DocxAttachmentParser();

    @Test
    void supports_docx() {
        assertTrue(
                parser.supports(
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"));
    }

    @Test
    void doesNotSupport_otherMime() {
        assertFalse(parser.supports("text/plain"));
        assertFalse(parser.supports("application/pdf"));
        assertFalse(parser.supports("application/vnd.ms-excel"));
    }

    @Test
    void parse_extractsParagraphText() throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            org.apache.poi.xwpf.usermodel.XWPFParagraph para = doc.createParagraph();
            para.createRun().setText("Hello DOCX world");
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            doc.write(baos);

            ParserResult result =
                    parser.parse(
                            "test.docx",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            baos.toByteArray());
            assertTrue(result.text().contains("Hello DOCX world"));
            assertEquals("1", result.metadata().get("paragraphs"));
        }
    }

    @Test
    void parse_degradesOnInvalidContent() {
        assertThrows(
                Exception.class,
                () ->
                        parser.parse(
                                "bad.docx",
                                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                new byte[] {1, 2, 3}));
    }
}
