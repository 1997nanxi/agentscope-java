package io.agentscope.claw2.web.attachment;

/**
 * Parses file content from an attachment into extractable text.
 * Implementations should be stateless and thread-safe.
 */
public interface AttachmentParser {

    /**
     * Returns true if this parser supports the given MIME type.
     * Called in registry registration order; first match wins.
     */
    boolean supports(String mimeType);

    /**
     * Parses the decoded file content and returns extracted text.
     *
     * @param fileName human-readable file name (for metadata/logging)
     * @param mimeType MIME type of the file
     * @param content decoded file bytes (never null)
     * @return parsed result; never null
     * @throws Exception on parse failure; caught by registry and degraded
     */
    ParserResult parse(String fileName, String mimeType, byte[] content) throws Exception;
}
