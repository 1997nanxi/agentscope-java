package io.agentscope.claw2.web.attachment;

import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Routes attachment parsing to the first matching {@link AttachmentParser}.
 * Handles truncation and error degradation centrally.
 */
public class AttachmentParserRegistry {

    private static final Logger log = LoggerFactory.getLogger(AttachmentParserRegistry.class);

    private final List<AttachmentParser> parsers;
    private final int maxContentChars;

    public AttachmentParserRegistry(List<AttachmentParser> parsers, int maxContentChars) {
        this.parsers = List.copyOf(parsers);
        this.maxContentChars = maxContentChars;
    }

    public int getMaxContentChars() {
        return maxContentChars;
    }

    /**
     * Attempts to parse the given attachment content.
     * Returns empty if no parser supports the MIME type, or if parsing fails (degraded).
     */
    public Optional<ParserResult> tryParse(String fileName, String mimeType, byte[] content) {
        if (mimeType == null || mimeType.isBlank()) return Optional.empty();

        for (AttachmentParser parser : parsers) {
            if (!parser.supports(mimeType)) continue;
            try {
                ParserResult result = parser.parse(fileName, mimeType, content);
                return Optional.of(truncateIfNeeded(result));
            } catch (Exception e) {
                log.warn(
                        "Attachment parse failed (degraded): file={}, mime={}, error={}",
                        fileName,
                        mimeType,
                        e.getMessage());
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    private ParserResult truncateIfNeeded(ParserResult result) {
        if (result.text().length() <= maxContentChars) return result;
        String truncated =
                result.text().substring(0, maxContentChars)
                        + "\n\n... [内容已截断，共 "
                        + result.text().length()
                        + " 字符]";
        return new ParserResult(truncated, true, result.metadata());
    }
}
