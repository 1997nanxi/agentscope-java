package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class TextAttachmentParserTest {

    private final TextAttachmentParser parser = new TextAttachmentParser();

    @Test
    void supports_textPlain() {
        assertTrue(parser.supports("text/plain"));
    }

    @Test
    void doesNotSupport_otherMime() {
        assertFalse(parser.supports("text/html"));
        assertFalse(parser.supports("text/csv"));
        assertFalse(parser.supports("application/pdf"));
    }

    @Test
    void parse_returnsUtf8String() throws Exception {
        byte[] content = "Hello, 世界!".getBytes(StandardCharsets.UTF_8);
        ParserResult result = parser.parse("test.txt", "text/plain", content);
        assertEquals("Hello, 世界!", result.text());
        assertFalse(result.truncated());
        assertTrue(result.metadata().isEmpty());
    }

    @Test
    void parse_handlesEmptyContent() throws Exception {
        ParserResult result = parser.parse("empty.txt", "text/plain", new byte[0]);
        assertEquals("", result.text());
    }
}
