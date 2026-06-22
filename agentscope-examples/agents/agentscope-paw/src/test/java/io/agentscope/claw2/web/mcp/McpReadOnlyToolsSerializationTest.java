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
package io.agentscope.claw2.web.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.harness.agent.tools.McpServerConfig;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Jackson 序列化 / 反序列化测试，验证 readOnlyTools 字段在 DTO 之间的完整传递。
 */
class McpReadOnlyToolsSerializationTest {

    private final ObjectMapper mapper = new ObjectMapper();

    // -----------------------------------------------------------------
    //  McpServerConfig — tools.json 反序列化
    // -----------------------------------------------------------------

    @Test
    void mcpServerConfig_deserializesReadOnlyTools() throws Exception {
        String json =
                """
                {
                  "transport": "sse",
                  "url": "https://mcp.example.com/sse",
                  "readOnlyTools": ["map_weather", "map_geocode"]
                }
                """;

        McpServerConfig config = mapper.readValue(json, McpServerConfig.class);

        assertThat(config.getTransport()).isEqualTo("sse");
        assertThat(config.getUrl()).isEqualTo("https://mcp.example.com/sse");
        assertThat(config.getReadOnlyTools()).containsExactly("map_weather", "map_geocode");
    }

    @Test
    void mcpServerConfig_readOnlyToolsNull_whenAbsent() throws Exception {
        String json =
                """
                {
                  "transport": "sse",
                  "url": "https://mcp.example.com/sse"
                }
                """;

        McpServerConfig config = mapper.readValue(json, McpServerConfig.class);

        assertThat(config.getReadOnlyTools()).isNull();
    }

    // -----------------------------------------------------------------
    //  McpServerInfo — REST API 响应序列化
    // -----------------------------------------------------------------

    @Test
    void mcpServerInfo_serializesReadOnlyTools() throws Exception {
        McpServerInfo info =
                new McpServerInfo(
                        "amap",
                        McpServerStatus.CONNECTED,
                        "sse",
                        "https://mcp.example.com/sse",
                        5,
                        null,
                        List.of("map_weather", "map_geocode"));

        String json = mapper.writeValueAsString(info);

        assertThat(json).contains("\"readOnlyTools\"");
        assertThat(json).contains("map_weather");
        assertThat(json).contains("map_geocode");
    }

    @Test
    void mcpServerInfo_omitsReadOnlyTools_whenNull() throws Exception {
        McpServerInfo info =
                new McpServerInfo(
                        "amap",
                        McpServerStatus.CONNECTED,
                        "sse",
                        "https://mcp.example.com/sse",
                        5,
                        null,
                        null);

        String json = mapper.writeValueAsString(info);

        assertThat(json).doesNotContain("readOnlyTools");
    }

    // -----------------------------------------------------------------
    //  Roundtrip — 完整链路验证
    // -----------------------------------------------------------------

    @Test
    void fullRoundtrip_configToServerInfo() throws Exception {
        // 模拟从 tools.json 读取配置
        String configJson =
                """
                {
                  "transport": "sse",
                  "url": "https://mcp.example.com/sse",
                  "readOnlyTools": ["map_weather", "map_geocode", "map_search_places"]
                }
                """;
        McpServerConfig config = mapper.readValue(configJson, McpServerConfig.class);

        // 模拟 McpLifecycleManager.toServerInfo() 构建响应
        McpServerInfo info =
                new McpServerInfo(
                        "amap",
                        McpServerStatus.CONNECTED,
                        config.getTransport(),
                        config.getUrl(),
                        5,
                        null,
                        config.getReadOnlyTools());

        // 序列化为 JSON（模拟 REST API 响应）
        String responseJson = mapper.writeValueAsString(info);

        // 反序列化验证前端收到的数据
        McpServerInfo parsed = mapper.readValue(responseJson, McpServerInfo.class);
        assertThat(parsed.readOnlyTools())
                .containsExactly("map_weather", "map_geocode", "map_search_places");
    }
}
