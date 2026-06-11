package io.agentscope.claw2.web.config;

import io.agentscope.claw2.web.attachment.AttachmentParser;
import io.agentscope.claw2.web.attachment.AttachmentParserRegistry;
import io.agentscope.claw2.web.attachment.CsvAttachmentParser;
import io.agentscope.claw2.web.attachment.DocxAttachmentParser;
import io.agentscope.claw2.web.attachment.ExcelAttachmentParser;
import io.agentscope.claw2.web.attachment.HtmlAttachmentParser;
import io.agentscope.claw2.web.attachment.PdfAttachmentParser;
import io.agentscope.claw2.web.attachment.TextAttachmentParser;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AttachmentParserConfig {

    @Value("${paw.attachment.max-content-chars:20000}")
    private int maxContentChars;

    /** Visible for testing — allows setter injection without Spring context. */
    void setMaxContentChars(int maxContentChars) {
        this.maxContentChars = maxContentChars;
    }

    @Bean
    public AttachmentParserRegistry attachmentParserRegistry() {
        // Order matters: specific parsers first, text/plain last (catches text/* subtypes)
        List<AttachmentParser> parsers =
                List.of(
                        new PdfAttachmentParser(),
                        new ExcelAttachmentParser(),
                        new CsvAttachmentParser(),
                        new DocxAttachmentParser(),
                        new HtmlAttachmentParser(),
                        new TextAttachmentParser() // text/plain last
                        );
        return new AttachmentParserRegistry(parsers, maxContentChars);
    }
}
