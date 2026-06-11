package io.agentscope.claw2.web.attachment;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

/**
 * Parses {@code .docx} files using Apache POI XWPF.
 * Preserves document order (paragraphs and tables interleaved) via
 * {@link XWPFDocument#getBodyElements()}.
 *
 * <p>Sets {@link ZipSecureFile#setMinInflateRatio(double)} to 0.01 to guard against
 * ZIP decompression bombs.
 */
public class DocxAttachmentParser implements AttachmentParser {

    // Set once at class-load time. 0.01 is the POI default; declared
    // explicitly so the security intent is visible in code review.
    static {
        ZipSecureFile.setMinInflateRatio(0.01);
    }

    @Override
    public boolean supports(String mimeType) {
        if (mimeType == null) return false;
        String lower = mimeType.toLowerCase().trim();
        // Normalize: strip parameters like "; charset=..."
        int semi = lower.indexOf(';');
        if (semi >= 0) lower = lower.substring(0, semi).trim();
        return "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                        .equals(lower)
                || "application/msword".equals(lower) // legacy .doc fallback
                || lower.endsWith(".docx"); // browser sometimes sends filename as mime
    }

    @Override
    public ParserResult parse(String fileName, String mimeType, byte[] content) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(content))) {
            StringBuilder sb = new StringBuilder();
            int tableCount = 0;

            // Use getBodyElements() to preserve document order
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph p) {
                    String text = p.getText();
                    if (text != null && !text.isBlank()) {
                        sb.append(text).append("\n");
                    }
                } else if (element instanceof XWPFTable table) {
                    tableCount++;
                    sb.append("\n");
                    appendMarkdownTable(sb, table);
                }
            }

            return new ParserResult(
                    sb.toString().trim(),
                    false,
                    Map.of(
                            "paragraphs",
                            String.valueOf(doc.getParagraphs().size()),
                            "tables",
                            String.valueOf(tableCount)));
        }
    }

    private void appendMarkdownTable(StringBuilder sb, XWPFTable table) {
        List<XWPFTableRow> rows = table.getRows();
        if (rows.isEmpty()) return;

        int cols = rows.get(0).getTableCells().size();
        if (cols == 0) return;

        // Header row
        sb.append("| ");
        for (XWPFTableCell cell : rows.get(0).getTableCells()) {
            sb.append(cell.getText().trim()).append(" | ");
        }
        sb.append("\n");

        // Separator
        sb.append("|");
        for (int c = 0; c < cols; c++) {
            sb.append("------|");
        }
        sb.append("\n");

        // Data rows
        for (int i = 1; i < rows.size(); i++) {
            sb.append("| ");
            for (XWPFTableCell cell : rows.get(i).getTableCells()) {
                sb.append(cell.getText().trim()).append(" | ");
            }
            sb.append("\n");
        }
    }
}
