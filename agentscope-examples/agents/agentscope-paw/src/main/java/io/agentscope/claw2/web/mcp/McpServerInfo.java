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

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * MCP 服务器运行时状态信息（REST API 响应 DTO）。
 *
 * <p>封装单个 MCP 服务器的当前运行时状态，供前端 MCP 管理面板展示。
 * 包含服务器名称、连接状态、传输类型、连接地址、可用工具数量以及错误信息。
 *
 * @param name      服务器名称（tools.json 中的 key）
 * @param status    当前连接状态
 * @param transport 传输类型（stdio / sse / http / streamable-http）
 * @param url       连接地址（HTTP 类传输）或命令（stdio 传输）
 * @param toolCount     已注册的工具数量（连接成功时有效，否则为 0）
 * @param error         错误信息（仅在 {@link McpServerStatus#ERROR} 状态下有值）
 * @param readOnlyTools 本地配置的只读工具列表（跳过人机交互确认），来自 tools.json readOnlyTools 字段
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record McpServerInfo(
        String name,
        McpServerStatus status,
        String transport,
        String url,
        int toolCount,
        String error,
        List<String> readOnlyTools) {}
