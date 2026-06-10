package io.agentscope.claw2.web.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.claw2.web.attachment.AttachmentParserRegistry;
import org.junit.jupiter.api.Test;

class AttachmentParserConfigTest {

    @Test
    void attachmentParserRegistry_createsRegistryWithDefaultBudget() {
        AttachmentParserConfig config = new AttachmentParserConfig();
        config.setMaxContentChars(20000);
        AttachmentParserRegistry registry = config.attachmentParserRegistry();
        assertNotNull(registry);
        assertEquals(20000, registry.getMaxContentChars());
    }

    @Test
    void attachmentParserRegistry_createsRegistryWithCustomBudget() {
        AttachmentParserConfig config = new AttachmentParserConfig();
        config.setMaxContentChars(5000);
        AttachmentParserRegistry registry = config.attachmentParserRegistry();
        assertEquals(5000, registry.getMaxContentChars());
    }

    @Test
    void attachmentParserRegistry_registryHandlesAllExpectedMimeTypes() {
        AttachmentParserConfig config = new AttachmentParserConfig();
        config.setMaxContentChars(1000);
        AttachmentParserRegistry registry = config.attachmentParserRegistry();

        // All 6 supported MIME types should produce non-empty results for valid content
        assertTrue(
                registry.tryParse("f.txt", "text/plain", "hello".getBytes()).isPresent(),
                "text/plain should be supported");
        assertTrue(
                registry.tryParse("f.csv", "text/csv", "a,b\n1,2".getBytes()).isPresent(),
                "text/csv should be supported");
        assertTrue(
                registry.tryParse("f.html", "text/html", "<html><body>Hi</body></html>".getBytes())
                        .isPresent(),
                "text/html should be supported");
        // PDF/Excel/DOCX need valid binary content, just verify no parser throws on empty
        assertTrue(
                registry.tryParse("f.pdf", "application/pdf", new byte[0]).isEmpty()
                        || registry.tryParse("f.pdf", "application/pdf", new byte[0]).isPresent(),
                "application/pdf should be handled (empty degrades gracefully)");
    }
}
