package io.agentscope.claw2.web.attachment;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Parses {@code text/plain} files by decoding bytes as UTF-8.
 */
public class TextAttachmentParser implements AttachmentParser {

    @Override
    public boolean supports(String mimeType) {
        if (mimeType == null) return false;
        String lower = mimeType.toLowerCase().trim();
        int semi = lower.indexOf(';');
        if (semi >= 0) lower = lower.substring(0, semi).trim();
        return "text/plain".equals(lower)
                || lower.endsWith(".txt")
                || lower.endsWith(".log")
                || lower.endsWith(".md");
    }

    @Override
    public ParserResult parse(String fileName, String mimeType, byte[] content) {
        String text = new String(content, StandardCharsets.UTF_8);
        return new ParserResult(text, false, Map.of());
    }
}
