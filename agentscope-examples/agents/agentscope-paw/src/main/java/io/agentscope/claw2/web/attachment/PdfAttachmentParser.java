package io.agentscope.claw2.web.attachment;

import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

/**
 * Parses {@code application/pdf} files using Apache PDFBox 3.x.
 * Extracts text page by page, separated by {@code --- Page N ---} markers.
 *
 * <p>Scanned PDFs (image-only) will produce empty text — the registry degrades gracefully.
 */
public class PdfAttachmentParser implements AttachmentParser {

    @Override
    public boolean supports(String mimeType) {
        if (mimeType == null) return false;
        String lower = mimeType.toLowerCase().trim();
        int semi = lower.indexOf(';');
        if (semi >= 0) lower = lower.substring(0, semi).trim();
        return "application/pdf".equals(lower)
                || "application/x-pdf".equals(lower)
                || lower.endsWith(".pdf");
    }

    @Override
    public ParserResult parse(String fileName, String mimeType, byte[] content) throws Exception {
        try (PDDocument doc = Loader.loadPDF(content)) {
            PDFTextStripper stripper = new PDFTextStripper();
            int pages = doc.getNumberOfPages();
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i <= pages; i++) {
                stripper.setStartPage(i);
                stripper.setEndPage(i);
                sb.append("\n\n--- Page ").append(i).append(" ---\n\n");
                sb.append(stripper.getText(doc));
            }
            return new ParserResult(
                    sb.toString().trim(), false, Map.of("pages", String.valueOf(pages)));
        }
    }
}
