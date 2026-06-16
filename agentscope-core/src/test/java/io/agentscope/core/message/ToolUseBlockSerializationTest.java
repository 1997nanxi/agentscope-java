package io.agentscope.core.message;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

public class ToolUseBlockSerializationTest {
    @Test
    public void testSerializationIncludesType() throws Exception {
        ToolUseBlock block = new ToolUseBlock("test-id", "test-name", Map.of("key", "value"));
        ObjectMapper mapper = new ObjectMapper();
        String json = mapper.writeValueAsString(block);
        System.out.println("=== SERIALIZED JSON ===");
        System.out.println(json);
        System.out.println("=======================");
        assertTrue(json.contains("\"type\""), "JSON should contain type field");
        assertTrue(json.contains("\"tool_use\""), "JSON should contain tool_use value");
    }
}
