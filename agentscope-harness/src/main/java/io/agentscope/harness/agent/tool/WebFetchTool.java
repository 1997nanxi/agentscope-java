/*
 * Copyright 2024-2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.agentscope.harness.agent.tool;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Built-in {@code fetch_url} tool that retrieves the content of a public URL
 * and returns either clean plain text (default) or raw HTML.
 *
 * <p>Uses the JDK {@link HttpClient} — no extra dependencies required.
 * HTML text extraction is done with lightweight regex stripping (no Jsoup needed
 * in the harness module).
 */
public class WebFetchTool {

    private static final Logger log = LoggerFactory.getLogger(WebFetchTool.class);

    /** Default ceiling for returned content length (characters). */
    private static final int DEFAULT_MAX_CHARS = 50_000;

    /** Absolute ceiling to prevent memory blow-ups. */
    private static final int ABSOLUTE_MAX_CHARS = 200_000;

    /** HTTP request timeout. */
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    /** User-Agent sent with every request so sites don't reject us outright. */
    private static final String USER_AGENT =
            "Mozilla/5.0 (compatible; AgentScope-Harness/1.0; +https://agentscope.io)";

    // Compiled once — reused across calls.
    private static final Pattern SCRIPT_STYLE =
            Pattern.compile(
                    "(?is)<(script|style|noscript|svg|head)\\b[^>]*>.*?</\\1>",
                    Pattern.DOTALL);
    private static final Pattern HTML_TAG = Pattern.compile("<[^>]+>");
    private static final Pattern WHITESPACE_RUN = Pattern.compile("[ \\t]+");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n{3,}");

    @Tool(
            name = "fetch_url",
            description =
                    "Fetch a public URL and return its content.\n\n"
                            + "**Web pages (HTML/text):** Strips scripts, styles, and tags,"
                            + " returning clean readable plain text. Set extractMode='html' to"
                            + " get raw HTML instead.\n\n"
                            + "**Binary documents (PDF/Word/PPT/Excel/ZIP/JAR):** Returns a"
                            + " message directing you to use the `execute` tool with `curl` to"
                            + " download the file. This tool does NOT parse binary formats.\n\n"
                            + "**Limits:** Content is truncated at maxChars (default 50000,"
                            + " max 200000). Only http:// and https:// URLs are supported.")
    public String fetchUrl(
            @ToolParam(
                            name = "url",
                            description =
                                    "The full URL to fetch (must start with http:// or"
                                            + " https://)")
                    String url,
            @ToolParam(
                            name = "extractMode",
                            description =
                                    "Content extraction mode: 'text' (default, strips HTML"
                                            + " tags and returns readable plain text) or"
                                            + " 'html' (returns raw HTML body)")
                    String extractMode,
            @ToolParam(
                            name = "maxChars",
                            description =
                                    "Maximum number of characters to return (default: 50000)."
                                            + " Content exceeding this limit is truncated.")
                    int maxChars) {

        // --- Validate URL --------------------------------------------------
        if (url == null || url.isBlank()) {
            return "Error: url parameter is required and must not be blank.";
        }
        URI uri;
        try {
            uri = URI.create(url.trim());
            String scheme = uri.getScheme();
            if (scheme == null || (!scheme.equalsIgnoreCase("http")
                    && !scheme.equalsIgnoreCase("https"))) {
                return "Error: Only http:// and https:// URLs are supported. Got: " + scheme;
            }
        } catch (IllegalArgumentException e) {
            return "Error: Invalid URL — " + e.getMessage();
        }

        // --- Resolve parameters -------------------------------------------
        String mode = (extractMode == null || extractMode.isBlank()) ? "text" : extractMode.trim();
        if (!"text".equalsIgnoreCase(mode) && !"html".equalsIgnoreCase(mode)) {
            return "Error: extractMode must be 'text' or 'html'. Got: " + mode;
        }
        int limit = maxChars > 0 ? Math.min(maxChars, ABSOLUTE_MAX_CHARS) : DEFAULT_MAX_CHARS;

        // --- HTTP GET ------------------------------------------------------
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();

        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(REQUEST_TIMEOUT)
                .header("User-Agent", USER_AGENT)
                .header("Accept",
                        "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .GET()
                .build();

        String body;
        int statusCode;
        String contentType = "";
        try {
            HttpResponse<String> response =
                    client.send(request, HttpResponse.BodyHandlers.ofString());
            statusCode = response.statusCode();
            body = response.body();
            contentType = response.headers().firstValue("content-type").orElse("").toLowerCase();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Error: Request interrupted.";
        } catch (Exception e) {
            log.warn("fetch_url failed for {}: {}", url, e.getMessage());
            return "Error: Failed to fetch URL — " + e.getMessage();
        }

        if (statusCode < 200 || statusCode >= 300) {
            return "Error: HTTP " + statusCode + " returned for URL: " + url;
        }

        // --- Detect binary document types --------------------------------
        if (isBinaryDocument(contentType, url)) {
            return "This URL points to a binary document ("
                    + documentTypeName(contentType, url)
                    + "). fetch_url only supports web pages (HTML/text)."
                    + " Use the `execute` tool with `curl -L -O '"
                    + url
                    + "'` to download the file, then use `read_file` if it is a text-based format.";
        }

        // --- Extract content ----------------------------------------------
        String result;
        if ("html".equalsIgnoreCase(mode)) {
            result = body;
        } else {
            result = extractText(body);
        }

        // --- Truncate if needed -------------------------------------------
        if (result.length() > limit) {
            result = result.substring(0, limit)
                    + "\n\n[Truncated — content exceeded " + limit + " characters]";
        }

        return result;
    }

    // ---------------------------------------------------------------------
    //  HTML → plain text extraction
    // ---------------------------------------------------------------------

    /**
     * Strips HTML tags, scripts, and styles from the given HTML string and returns
     * human-readable plain text. Not a full browser-grade renderer — but good enough
     * for article pages, documentation, and typical web content.
     */
    static String extractText(String html) {
        if (html == null || html.isEmpty()) {
            return "";
        }

        // 1. Extract the page title for context.
        String title = "";
        Matcher titleMatcher = Pattern.compile("(?is)<title[^>]*>(.*?)</title>").matcher(html);
        if (titleMatcher.find()) {
            title = decodeEntities(titleMatcher.group(1)).trim();
        }

        // 2. Remove script, style, noscript, svg, head blocks.
        String cleaned = SCRIPT_STYLE.matcher(html).replaceAll("");

        // 3. Replace block-level closing tags with newlines to preserve paragraph structure.
        cleaned = cleaned.replaceAll(
                "(?i)</(p|div|h[1-6]|li|tr|br|hr|blockquote|section|article|header|footer)"
                        + "[^>]*>",
                "\n");
        cleaned = cleaned.replaceAll("(?i)<(br|hr)[^>]*/?>", "\n");

        // 4. Strip all remaining tags.
        cleaned = HTML_TAG.matcher(cleaned).replaceAll("");

        // 5. Decode HTML entities.
        cleaned = decodeEntities(cleaned);

        // 6. Collapse horizontal whitespace (tabs, multiple spaces).
        cleaned = WHITESPACE_RUN.matcher(cleaned).replaceAll(" ");

        // 7. Trim each line individually (removes leading indentation from HTML formatting).
        StringBuilder sb = new StringBuilder(cleaned.length());
        for (String line : cleaned.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                sb.append(trimmed).append('\n');
            }
        }
        cleaned = sb.toString();

        // 8. Collapse runs of 3+ blank lines into 2.
        cleaned = BLANK_LINES.matcher(cleaned).replaceAll("\n\n");

        // 9. Prepend title if present.
        if (!title.isEmpty()) {
            cleaned = "Title: " + title + "\n\n" + cleaned;
        }

        return cleaned.trim();
    }

    /**
     * Decodes the five predefined XML/HTML entities plus numeric character references.
     * Does not depend on any external library.
     */
    static String decodeEntities(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String s = text;
        s = s.replace("&amp;", "&");
        s = s.replace("&lt;", "<");
        s = s.replace("&gt;", ">");
        s = s.replace("&quot;", "\"");
        s = s.replace("&#39;", "'");
        s = s.replace("&apos;", "'");
        s = s.replace("&nbsp;", " ");

        // Numeric character references: &#123; or &#x1A;
        Matcher numRef = Pattern.compile("&#(x?)([0-9a-fA-F]+);").matcher(s);
        StringBuilder out = new StringBuilder(s.length());
        int last = 0;
        while (numRef.find()) {
            out.append(s, last, numRef.start());
            try {
                int codePoint;
                if ("x".equals(numRef.group(1))) {
                    codePoint = Integer.parseInt(numRef.group(2), 16);
                } else {
                    codePoint = Integer.parseInt(numRef.group(2));
                }
                if (codePoint > 0 && codePoint <= 0x10FFFF) {
                    out.appendCodePoint(codePoint);
                }
            } catch (NumberFormatException ignored) {
                out.append(numRef.group());
            }
            last = numRef.end();
        }
        out.append(s, last, s.length());
        return out.toString();
    }

    // ---------------------------------------------------------------------
    //  Binary document detection
    // ---------------------------------------------------------------------

    private static boolean isBinaryDocument(String contentType, String url) {
        if (contentType.contains("application/pdf")
                || contentType.contains("application/msword")
                || contentType.contains("application/vnd.openxmlformats-officedocument")) {
            return true;
        }
        String lower = url.toLowerCase();
        return lower.endsWith(".pdf")
                || lower.endsWith(".doc")
                || lower.endsWith(".docx")
                || lower.endsWith(".ppt")
                || lower.endsWith(".pptx")
                || lower.endsWith(".xls")
                || lower.endsWith(".xlsx")
                || lower.endsWith(".zip")
                || lower.endsWith(".jar");
    }

    private static String documentTypeName(String contentType, String url) {
        if (contentType.contains("application/pdf") || url.toLowerCase().endsWith(".pdf")) {
            return "PDF";
        }
        if (contentType.contains("application/vnd.openxmlformats-officedocument")) {
            String lower = url.toLowerCase();
            if (lower.endsWith(".docx")) return "Word (.docx)";
            if (lower.endsWith(".pptx")) return "PowerPoint (.pptx)";
            if (lower.endsWith(".xlsx")) return "Excel (.xlsx)";
            return "Office Open XML";
        }
        if (contentType.contains("application/msword") || url.toLowerCase().endsWith(".doc")) {
            return "Word (.doc)";
        }
        String lower = url.toLowerCase();
        if (lower.endsWith(".docx")) return "Word (.docx)";
        if (lower.endsWith(".doc")) return "Word (.doc)";
        if (lower.endsWith(".ppt") || lower.endsWith(".pptx")) return "PowerPoint";
        if (lower.endsWith(".xls") || lower.endsWith(".xlsx")) return "Excel";
        if (lower.endsWith(".zip")) return "ZIP archive";
        if (lower.endsWith(".jar")) return "JAR archive";
        return "binary document";
    }
}
