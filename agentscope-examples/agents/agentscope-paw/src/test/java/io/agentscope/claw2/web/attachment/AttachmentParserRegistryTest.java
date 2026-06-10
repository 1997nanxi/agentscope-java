package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class AttachmentParserRegistryTest {

    @Test
    void tryParse_returnsEmpty_whenMimeTypeIsNull() {
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(), 1000);
        assertTrue(registry.tryParse("f.txt", null, new byte[0]).isEmpty());
    }

    @Test
    void tryParse_returnsEmpty_whenNoParserMatches() {
        AttachmentParser noMatch =
                new AttachmentParser() {
                    @Override
                    public boolean supports(String mimeType) {
                        return false;
                    }

                    @Override
                    public ParserResult parse(String fileName, String mimeType, byte[] content) {
                        return new ParserResult("", false, Map.of());
                    }
                };
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(noMatch), 1000);
        assertTrue(registry.tryParse("f.xyz", "application/xyz", new byte[0]).isEmpty());
    }

    @Test
    void tryParse_returnsResult_fromFirstMatchingParser() {
        AttachmentParser matching =
                new AttachmentParser() {
                    @Override
                    public boolean supports(String mimeType) {
                        return "text/plain".equals(mimeType);
                    }

                    @Override
                    public ParserResult parse(String fileName, String mimeType, byte[] content) {
                        return new ParserResult("parsed!", false, Map.of());
                    }
                };
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(matching), 1000);
        Optional<ParserResult> result = registry.tryParse("f.txt", "text/plain", new byte[0]);
        assertTrue(result.isPresent());
        assertEquals("parsed!", result.get().text());
    }

    @Test
    void tryParse_degradesToEmpty_whenParserThrows() {
        AttachmentParser broken =
                new AttachmentParser() {
                    @Override
                    public boolean supports(String mimeType) {
                        return true;
                    }

                    @Override
                    public ParserResult parse(String fileName, String mimeType, byte[] content)
                            throws Exception {
                        throw new RuntimeException("boom");
                    }
                };
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(broken), 1000);
        assertTrue(registry.tryParse("f.bin", "application/octet-stream", new byte[0]).isEmpty());
    }

    @Test
    void tryParse_truncates_whenTextExceedsBudget() {
        AttachmentParser longParser =
                new AttachmentParser() {
                    @Override
                    public boolean supports(String mimeType) {
                        return true;
                    }

                    @Override
                    public ParserResult parse(String fileName, String mimeType, byte[] content) {
                        return new ParserResult("x".repeat(500), false, Map.of());
                    }
                };
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(longParser), 100);
        Optional<ParserResult> result = registry.tryParse("f.txt", "text/plain", new byte[0]);
        assertTrue(result.isPresent());
        assertTrue(result.get().truncated());
        assertTrue(result.get().text().length() < 500);
        assertTrue(result.get().text().contains("内容已截断"));
    }

    @Test
    void tryParse_doesNotTruncate_whenWithinBudget() {
        AttachmentParser shortParser =
                new AttachmentParser() {
                    @Override
                    public boolean supports(String mimeType) {
                        return true;
                    }

                    @Override
                    public ParserResult parse(String fileName, String mimeType, byte[] content) {
                        return new ParserResult("short", false, Map.of());
                    }
                };
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(shortParser), 100);
        Optional<ParserResult> result = registry.tryParse("f.txt", "text/plain", new byte[0]);
        assertTrue(result.isPresent());
        assertFalse(result.get().truncated());
        assertEquals("short", result.get().text());
    }

    @Test
    void getMaxContentChars_returnsConfiguredValue() {
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(), 42);
        assertEquals(42, registry.getMaxContentChars());
    }
}
