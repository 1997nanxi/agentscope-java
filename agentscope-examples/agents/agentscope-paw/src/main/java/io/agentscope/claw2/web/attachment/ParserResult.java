package io.agentscope.claw2.web.attachment;

import java.util.Map;

/**
 * Result of parsing an attachment file.
 *
 * @param text extracted text content (may be empty, never null)
 * @param truncated true if text was truncated due to content budget
 * @param metadata parser-specific metadata (e.g., "pages" -> "5", "title" -> "Report")
 */
public record ParserResult(String text, boolean truncated, Map<String, String> metadata) {

    public ParserResult {
        if (text == null) text = "";
        if (metadata == null) metadata = Map.of();
    }
}
