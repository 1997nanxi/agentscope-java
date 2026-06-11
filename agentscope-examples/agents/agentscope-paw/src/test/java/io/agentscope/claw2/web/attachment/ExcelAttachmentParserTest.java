package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class ExcelAttachmentParserTest {

    private final ExcelAttachmentParser parser = new ExcelAttachmentParser();

    @Test
    void supports_xlsx() {
        assertTrue(
                parser.supports(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
    }

    @Test
    void supports_xls() {
        assertTrue(parser.supports("application/vnd.ms-excel"));
    }

    @Test
    void doesNotSupport_otherMime() {
        assertFalse(parser.supports("text/plain"));
        assertFalse(parser.supports("application/pdf"));
    }

    @Test
    void parse_extractsSheetDataAsMarkdown() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            var sheet = wb.createSheet("Sales");
            var row0 = sheet.createRow(0);
            row0.createCell(0).setCellValue("Product");
            row0.createCell(1).setCellValue("Revenue");
            var row1 = sheet.createRow(1);
            row1.createCell(0).setCellValue("Widget");
            row1.createCell(1).setCellValue(1000);
            var row2 = sheet.createRow(2);
            row2.createCell(0).setCellValue("Gadget");
            row2.createCell(1).setCellValue(2000);

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            wb.write(baos);

            ParserResult result =
                    parser.parse(
                            "sales.xlsx",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            baos.toByteArray());

            String text = result.text();
            assertTrue(text.contains("| Product | Revenue |"), "header row: " + text);
            assertTrue(
                    text.contains("| Widget | 1000 |") || text.contains("| Widget |"),
                    "data row 1: " + text);
            assertTrue(
                    text.contains("| Gadget | 2000 |") || text.contains("| Gadget |"),
                    "data row 2: " + text);
            assertTrue(text.contains("Sheet: Sales"), "sheet name in header: " + text);
            assertEquals("1", result.metadata().get("sheets"));
        }
    }

    @Test
    void parse_degradesOnInvalidContent() {
        assertThrows(
                Exception.class,
                () ->
                        parser.parse(
                                "bad.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                new byte[] {1, 2, 3}));
    }
}
