package io.agentscope.claw2.web.attachment;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Parses {@code text/plain} files by decoding bytes as UTF-8.
 */
public class TextAttachmentParser implements AttachmentParser {

    @Override
    public boolean supports(String mimeType) {
        return "text/plain".equals(mimeType);
    }

    @Override
    public ParserResult parse(String fileName, String mimeType, byte[] content) {
        String text = new String(content, StandardCharsets.UTF_8);
        return new ParserResult(text, false, Map.of());
    }
}
