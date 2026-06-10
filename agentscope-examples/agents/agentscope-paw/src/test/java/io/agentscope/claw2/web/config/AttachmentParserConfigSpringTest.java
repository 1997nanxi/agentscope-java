package io.agentscope.claw2.web.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.claw2.Claw2App;
import io.agentscope.claw2.web.attachment.AttachmentParserRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(classes = Claw2App.class)
class AttachmentParserConfigSpringTest {

    @Autowired private AttachmentParserRegistry registry;

    @Test
    void springContext_loadsAttachmentParserRegistryBean() {
        assertNotNull(
                registry, "AttachmentParserRegistry should be auto-wired from Spring context");
        assertEquals(
                20000,
                registry.getMaxContentChars(),
                "Default budget should be 20000 from application.yml");
    }

    @Test
    void springContext_registryParsesTextPlain() {
        var result = registry.tryParse("test.txt", "text/plain", "hello".getBytes());
        assertTrue(result.isPresent(), "text/plain should be parseable");
        assertEquals("hello", result.get().text());
    }
}
