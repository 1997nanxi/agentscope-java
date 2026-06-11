package io.agentscope.claw2.web.attachment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ParserResultTest {

    @Test
    void constructor_normalizesNullTextToEmpty() {
        ParserResult r = new ParserResult(null, false, null);
        assertEquals("", r.text());
        assertFalse(r.truncated());
        assertNotNull(r.metadata());
        assertTrue(r.metadata().isEmpty());
    }

    @Test
    void constructor_preservesValues() {
        ParserResult r = new ParserResult("hello", true, Map.of("pages", "3"));
        assertEquals("hello", r.text());
        assertTrue(r.truncated());
        assertEquals("3", r.metadata().get("pages"));
    }
}
