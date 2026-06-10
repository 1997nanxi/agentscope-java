package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class HtmlAttachmentParserTest {

    private final HtmlAttachmentParser parser = new HtmlAttachmentParser();

    @Test
    void supports_textHtml() {
        assertTrue(parser.supports("text/html"));
    }

    @Test
    void doesNotSupport_otherMime() {
        assertFalse(parser.supports("text/plain"));
        assertFalse(parser.supports("text/csv"));
        assertFalse(parser.supports("application/pdf"));
    }

    @Test
    void parse_extractsBodyText() throws Exception {
        String html =
                "<html><head><title>Test Page</title></head>"
                        + "<body><p>Hello world</p><p>Second paragraph</p></body></html>";
        ParserResult result =
                parser.parse("page.html", "text/html", html.getBytes(StandardCharsets.UTF_8));
        assertTrue(result.text().contains("Hello world"), "first paragraph");
        assertTrue(result.text().contains("Second paragraph"), "second paragraph");
        assertEquals("Test Page", result.metadata().get("title"));
    }

    @Test
    void parse_stripsScriptAndStyle() throws Exception {
        String html =
                "<html><body><script>var x=1;</script>"
                        + "<style>.foo{color:red}</style>"
                        + "<p>Visible text</p></body></html>";
        ParserResult result =
                parser.parse("scripts.html", "text/html", html.getBytes(StandardCharsets.UTF_8));
        assertFalse(result.text().contains("var x=1"), "script content should be stripped");
        assertFalse(result.text().contains("color:red"), "style content should be stripped");
        assertTrue(result.text().contains("Visible text"), "body text preserved");
    }

    @Test
    void parse_handlesEmptyHtml() throws Exception {
        ParserResult result =
                parser.parse(
                        "empty.html",
                        "text/html",
                        "<html><body></body></html>".getBytes(StandardCharsets.UTF_8));
        assertEquals("", result.text());
    }
}
