package io.agentscope.claw2.web.attachment;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Parses {@code text/csv} files into Markdown tables.
 * Uses JDK {@link BufferedReader} — no external dependencies.
 */
public class CsvAttachmentParser implements AttachmentParser {

    @Override
    public boolean supports(String mimeType) {
        if (mimeType == null) return false;
        String lower = mimeType.toLowerCase().trim();
        int semi = lower.indexOf(';');
        if (semi >= 0) lower = lower.substring(0, semi).trim();
        return "text/csv".equals(lower)
                || "text/comma-separated-values".equals(lower)
                || lower.endsWith(".csv");
    }

    @Override
    public ParserResult parse(String fileName, String mimeType, byte[] content) throws Exception {
        List<String[]> rows = parseCsvRows(content);
        if (rows.isEmpty()) {
            return new ParserResult("", false, Map.of("rows", "0"));
        }

        String[] header = rows.get(0);
        StringBuilder sb = new StringBuilder();
        sb.append("| ").append(String.join(" | ", header)).append(" |\n");
        sb.append("|");
        for (int i = 0; i < header.length; i++) {
            sb.append("------|");
        }
        sb.append("\n");

        int dataRows = 0;
        for (int i = 1; i < rows.size(); i++) {
            String[] row = rows.get(i);
            sb.append("| ").append(String.join(" | ", row)).append(" |\n");
            dataRows++;
        }

        return new ParserResult(
                sb.toString().trim(), false, Map.of("rows", String.valueOf(dataRows)));
    }

    private List<String[]> parseCsvRows(byte[] content) throws Exception {
        List<String[]> rows = new ArrayList<>();
        try (BufferedReader reader =
                new BufferedReader(
                        new InputStreamReader(
                                new ByteArrayInputStream(content), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                rows.add(parseCsvLine(line));
            }
        }
        return rows;
    }

    /**
     * Simple CSV line parser that handles quoted fields (RFC 4180 subset).
     * Does not handle embedded newlines in quoted fields.
     */
    private String[] parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    current.append(c);
                }
            } else {
                if (c == '"') {
                    inQuotes = true;
                } else if (c == ',') {
                    fields.add(current.toString().trim());
                    current.setLength(0);
                } else {
                    current.append(c);
                }
            }
        }
        fields.add(current.toString().trim());
        return fields.toArray(new String[0]);
    }
}
