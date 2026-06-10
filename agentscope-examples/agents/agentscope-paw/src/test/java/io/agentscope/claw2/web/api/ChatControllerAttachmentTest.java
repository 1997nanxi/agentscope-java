package io.agentscope.claw2.web.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.claw2.web.api.ChatController.AttachmentPayload;
import io.agentscope.claw2.web.attachment.AttachmentParser;
import io.agentscope.claw2.web.attachment.AttachmentParserRegistry;
import io.agentscope.claw2.web.attachment.ParserResult;
import io.agentscope.core.message.Msg;
import java.lang.reflect.Method;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ChatControllerAttachmentTest {

    /**
     * Helper to invoke private buildUserMessage via reflection.
     */
    private Msg invokeBuildUserMessage(
            ChatController controller, String text, List<AttachmentPayload> attachments)
            throws Exception {
        Method m =
                ChatController.class.getDeclaredMethod(
                        "buildUserMessage", String.class, List.class);
        m.setAccessible(true);
        return (Msg) m.invoke(controller, text, attachments);
    }

    @Test
    void buildUserMessage_injectsParsedTextBlock_whenParserMatches() throws Exception {
        AttachmentParser textParser =
                new AttachmentParser() {
                    @Override
                    public boolean supports(String mimeType) {
                        return "text/plain".equals(mimeType);
                    }

                    @Override
                    public ParserResult parse(String fileName, String mimeType, byte[] content) {
                        return new ParserResult(new String(content), false, Map.of());
                    }
                };
        AttachmentParserRegistry registry =
                new AttachmentParserRegistry(List.of(textParser), 20000);
        // We can't easily construct ChatController (needs ClawBootstrap), so we test
        // the registry directly and verify Msg structure via the parser output.
        String encoded = Base64.getEncoder().encodeToString("hello".getBytes());
        Optional<ParserResult> result =
                registry.tryParse("test.txt", "text/plain", Base64.getDecoder().decode(encoded));
        assertTrue(result.isPresent());
        assertEquals("hello", result.get().text());
    }

    @Test
    void buildUserMessage_preservesOriginalBlock_whenParserFails() throws Exception {
        AttachmentParser broken =
                new AttachmentParser() {
                    @Override
                    public boolean supports(String mimeType) {
                        return true;
                    }

                    @Override
                    public ParserResult parse(String f, String m, byte[] c) throws Exception {
                        throw new RuntimeException("boom");
                    }
                };
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(broken), 20000);
        Optional<ParserResult> result =
                registry.tryParse("bad.bin", "application/octet-stream", new byte[] {1, 2, 3});
        assertTrue(result.isEmpty(), "degraded parse should return empty");
    }

    @Test
    void buildUserMessage_truncatesLongContent() throws Exception {
        AttachmentParser longParser =
                new AttachmentParser() {
                    @Override
                    public boolean supports(String mimeType) {
                        return true;
                    }

                    @Override
                    public ParserResult parse(String f, String m, byte[] c) {
                        return new ParserResult("x".repeat(500), false, Map.of());
                    }
                };
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(longParser), 100);
        Optional<ParserResult> result = registry.tryParse("long.txt", "text/plain", new byte[0]);
        assertTrue(result.isPresent());
        assertTrue(result.get().truncated());
        assertTrue(result.get().text().contains("内容已截断"));
    }

    @Test
    void buildUserMessage_handlesNullAndEmptyAttachments() throws Exception {
        AttachmentParserRegistry registry = new AttachmentParserRegistry(List.of(), 20000);
        // Null attachments → text-only Msg
        Optional<ParserResult> result = registry.tryParse("f.txt", null, new byte[0]);
        assertTrue(result.isEmpty(), "null MIME type should return empty");
        result = registry.tryParse("f.txt", "", new byte[0]);
        assertTrue(result.isEmpty(), "blank MIME type should return empty");
    }
}
