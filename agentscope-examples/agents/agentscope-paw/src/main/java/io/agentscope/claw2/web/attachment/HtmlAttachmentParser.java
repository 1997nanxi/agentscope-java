package io.agentscope.claw2.web.attachment;

import java.io.ByteArrayInputStream;
import java.util.Map;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

/**
 * Parses {@code text/html} files using jsoup.
 * Strips script/style/nav/footer/header, preserves paragraph structure.
 */
public class HtmlAttachmentParser implements AttachmentParser {

    @Override
    public boolean supports(String mimeType) {
        if (mimeType == null) return false;
        String lower = mimeType.toLowerCase().trim();
        int semi = lower.indexOf(';');
        if (semi >= 0) lower = lower.substring(0, semi).trim();
        return "text/html".equals(lower)
                || "application/xhtml+xml".equals(lower)
                || lower.endsWith(".html")
                || lower.endsWith(".htm");
    }

    @Override
    public ParserResult parse(String fileName, String mimeType, byte[] content) throws Exception {
        Document doc = Jsoup.parse(new ByteArrayInputStream(content), "UTF-8", "");
        String title = doc.title();

        // Remove non-content elements
        doc.select("script, style, nav, footer, header").remove();

        // Append newlines after block-level elements to preserve paragraph structure
        doc.select("p, div, h1, h2, h3, h4, h5, h6, li, tr, br").append("\n");

        String text = doc.body() != null ? doc.body().text() : doc.text();

        // Collapse excessive blank lines
        String formatted = text.replaceAll("\\n{3,}", "\n\n").trim();

        Map<String, String> meta = title.isEmpty() ? Map.of() : Map.of("title", title);
        return new ParserResult(formatted, false, meta);
    }
}
