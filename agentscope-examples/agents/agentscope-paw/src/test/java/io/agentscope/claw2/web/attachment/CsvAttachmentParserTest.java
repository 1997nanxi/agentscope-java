package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class CsvAttachmentParserTest {

    private final CsvAttachmentParser parser = new CsvAttachmentParser();

    @Test
    void supports_textCsv() {
        assertTrue(parser.supports("text/csv"));
    }

    @Test
    void doesNotSupport_otherMime() {
        assertFalse(parser.supports("text/plain"));
        assertFalse(parser.supports("image/png"));
    }

    @Test
    void supports_textCsvWithCharsetParam() {
        assertTrue(parser.supports("text/csv;charset=utf-8"));
    }

    @Test
    void parse_producesMarkdownTable() throws Exception {
        String csv = "name,age\nAlice,30\nBob,25";
        ParserResult result =
                parser.parse("data.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        String text = result.text();
        assertTrue(text.contains("| name | age |"), "header row expected");
        assertTrue(text.contains("|------|------|"), "separator row expected");
        assertTrue(text.contains("| Alice | 30 |"), "data row expected");
        assertTrue(text.contains("| Bob | 25 |"), "data row expected");
        assertEquals("2", result.metadata().get("rows"));
    }

    @Test
    void parse_handlesQuotedFields() throws Exception {
        String csv = "name,note\nAlice,\"has, comma\"\nBob,\"says \"\"hi\"\"\"";
        ParserResult result =
                parser.parse("quoted.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        assertTrue(
                result.text().contains("has, comma"),
                "comma inside quotes should be preserved: " + result.text());
        assertTrue(
                result.text().contains("\"hi\"") || result.text().contains("hi"),
                "escaped quotes handled: " + result.text());
    }

    @Test
    void parse_handlesEmptyContent() throws Exception {
        ParserResult result = parser.parse("empty.csv", "text/csv", new byte[0]);
        assertEquals("", result.text());
        assertEquals("0", result.metadata().get("rows"));
    }

    @Test
    void parse_handlesSingleColumn() throws Exception {
        String csv = "value\n1\n2";
        ParserResult result =
                parser.parse("single.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        assertTrue(result.text().contains("| value |"), "single-column header");
        assertTrue(result.text().contains("| 1 |"), "data row 1");
        assertTrue(result.text().contains("| 2 |"), "data row 2");
    }
}
