package io.agentscope.claw2.web.attachment;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

/**
 * Parses Excel files ({@code .xls} and {@code .xlsx}) into Markdown tables.
 * Each sheet becomes a separate Markdown table with a {@code ## Sheet: name} header.
 *
 * <p>Sets {@link ZipSecureFile#setMinInflateRatio(double)} to 0.01 to guard against
 * ZIP decompression bombs (DOCX/XLSX are ZIP-based).
 */
public class ExcelAttachmentParser implements AttachmentParser {

    // Set once at class-load time. 0.01 is the POI default; declared
    // explicitly so the security intent is visible in code review.
    static {
        ZipSecureFile.setMinInflateRatio(0.01);
    }

    @Override
    public boolean supports(String mimeType) {
        if (mimeType == null) return false;
        String lower = mimeType.toLowerCase().trim();
        int semi = lower.indexOf(';');
        if (semi >= 0) lower = lower.substring(0, semi).trim();
        return "application/vnd.ms-excel".equals(lower)
                || "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        .equals(lower)
                || lower.endsWith(".xlsx")
                || lower.endsWith(".xls");
    }

    @Override
    public ParserResult parse(String fileName, String mimeType, byte[] content) throws Exception {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(content))) {
            StringBuilder sb = new StringBuilder();
            List<String> names = new ArrayList<>();

            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                Sheet sheet = wb.getSheetAt(i);
                names.add(sheet.getSheetName());
                sb.append("\n\n## Sheet: ").append(sheet.getSheetName()).append("\n\n");
                appendMarkdownTable(sb, sheet);
            }

            return new ParserResult(
                    sb.toString().trim(),
                    false,
                    Map.of(
                            "sheets",
                            String.valueOf(wb.getNumberOfSheets()),
                            "sheetNames",
                            String.join(",", names)));
        }
    }

    private void appendMarkdownTable(StringBuilder sb, Sheet sheet) {
        if (sheet.getPhysicalNumberOfRows() == 0) return;

        List<String[]> rows = new ArrayList<>();
        int maxCols = 0;
        for (Row row : sheet) {
            int lastCell = row.getLastCellNum();
            if (lastCell <= 0) continue;
            String[] cells = new String[lastCell];
            for (int c = 0; c < lastCell; c++) {
                cells[c] = getCellValueAsString(row.getCell(c));
            }
            rows.add(cells);
            maxCols = Math.max(maxCols, lastCell);
        }

        if (rows.isEmpty() || maxCols == 0) return;

        // Header row
        sb.append("| ");
        for (int c = 0; c < maxCols; c++) {
            sb.append(rows.get(0).length > c ? rows.get(0)[c] : "").append(" | ");
        }
        sb.append("\n");

        // Separator
        sb.append("|");
        for (int c = 0; c < maxCols; c++) {
            sb.append("------|");
        }
        sb.append("\n");

        // Data rows
        for (int i = 1; i < rows.size(); i++) {
            String[] row = rows.get(i);
            sb.append("| ");
            for (int c = 0; c < maxCols; c++) {
                sb.append(row.length > c ? row[c] : "").append(" | ");
            }
            sb.append("\n");
        }
    }

    private String getCellValueAsString(Cell cell) {
        if (cell == null) return "";
        if (cell.getCellType() == CellType.NUMERIC) {
            double val = cell.getNumericCellValue();
            if (val == Math.floor(val) && !Double.isInfinite(val)) {
                return String.valueOf((long) val);
            }
            return String.valueOf(val);
        }
        return cell.toString().trim();
    }
}
