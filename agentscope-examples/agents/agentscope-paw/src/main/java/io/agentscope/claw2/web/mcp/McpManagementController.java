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

import io.agentscope.harness.agent.tools.McpServerConfig;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * MCP 服务器运行时管理 REST API。
 *
 * <p>提供 MCP 服务器的全生命周期管理端点：
 * <ul>
 *   <li>{@code GET  /mcp/servers}               — 列出所有 MCP 服务器及状态</li>
 *   <li>{@code POST /mcp/servers/{name}}         — 运行时添加（热注册）</li>
 *   <li>{@code DELETE /mcp/servers/{name}}       — 运行时移除（热注销）</li>
 *   <li>{@code POST /mcp/servers/{name}/reconnect} — 重连</li>
 *   <li>{@code POST /mcp/servers/test}           — 连接测试（不持久化）</li>
 * </ul>
 *
 * <p>所有操作通过 {@link McpLifecycleManager} 委托到 AgentScope 2.0 Core 层的
 * {@code Toolkit.registerMcpClient} / {@code Toolkit.removeMcpClient} 实现。
 */
@RestController
@RequestMapping("/api/agents/{agentId}/mcp")
public class McpManagementController {

    private static final Logger log = LoggerFactory.getLogger(McpManagementController.class);

    private final McpLifecycleManager lifecycleManager;

    public McpManagementController(McpLifecycleManager lifecycleManager) {
        this.lifecycleManager = lifecycleManager;
    }

    // -----------------------------------------------------------------
    //  列出所有 MCP 服务器
    // -----------------------------------------------------------------

    /**
     * 获取指定 Agent 的所有 MCP 服务器及其运行时状态。
     *
     * <p>响应包含 tools.json 中已配置的服务器和运行时注册表中的服务器（合并去重）。
     *
     * @param agentId Agent 标识符
     * @return 服务器状态列表
     */
    @GetMapping("/servers")
    public Mono<List<McpServerInfo>> listServers(@PathVariable("agentId") String agentId) {
        return Mono.fromCallable(() -> {
                    // 首次访问时从 tools.json 初始化注册表
                    lifecycleManager.initFromConfig(agentId);
                    return lifecycleManager.listServers(agentId);
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    // -----------------------------------------------------------------
    //  添加 MCP 服务器（运行时热注册）
    // -----------------------------------------------------------------

    /**
     * 运行时添加 MCP 服务器（无需重启 Agent）。
     *
     * <p>请求体为 {@link McpServerConfig}，包含 transport / url / command / headers 等配置。
     * 操作完成后自动持久化到 tools.json。
     *
     * @param agentId Agent 标识符
     * @param name    服务器名称（URL 路径参数，tools.json 中的 key）
     * @param config  服务器配置
     * @return 注册后的服务器状态
     */
    @PostMapping("/servers/{name}")
    public Mono<McpServerInfo> addServer(
            @PathVariable("agentId") String agentId,
            @PathVariable("name") String name,
            @RequestBody McpServerConfig config) {
        return Mono.fromCallable(() -> {
                    // 验证必填字段
                    validateConfig(name, config);
                    return lifecycleManager.addServer(agentId, name, config);
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    // -----------------------------------------------------------------
    //  删除 MCP 服务器（运行时热注销）
    // -----------------------------------------------------------------

    /**
     * 运行时移除 MCP 服务器（无需重启 Agent）。
     *
     * <p>操作完成后自动从 tools.json 中删除配置。
     *
     * @param agentId Agent 标识符
     * @param name    服务器名称
     * @return 空响应（200 OK 表示删除成功）
     */
    @DeleteMapping("/servers/{name}")
    public Mono<Void> removeServer(
            @PathVariable("agentId") String agentId,
            @PathVariable("name") String name) {
        return Mono.<Void>fromCallable(() -> {
                    lifecycleManager.removeServer(agentId, name);
                    return null;
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    // -----------------------------------------------------------------
    //  重连 MCP 服务器
    // -----------------------------------------------------------------

    /**
     * 重连指定的 MCP 服务器（关闭旧连接 → 重新建立 → 重新注册工具）。
     *
     * @param agentId Agent 标识符
     * @param name    服务器名称
     * @return 重连后的服务器状态
     */
    @PostMapping("/servers/{name}/reconnect")
    public Mono<McpServerInfo> reconnect(
            @PathVariable("agentId") String agentId,
            @PathVariable("name") String name) {
        return Mono.fromCallable(() -> lifecycleManager.reconnect(agentId, name))
                .subscribeOn(Schedulers.boundedElastic());
    }

    // -----------------------------------------------------------------
    //  连接测试（不持久化）
    // -----------------------------------------------------------------

    /**
     * 测试 MCP 服务器连接（不注册到 Toolkit，不持久化到 tools.json）。
     *
     * <p>用于在添加服务器前验证配置是否正确、服务器是否可达。
     * 请求体为 {@link McpServerConfig}，返回可用工具列表。
     *
     * @param config 服务器配置
     * @return 连接测试结果（成功/失败 + 工具列表）
     */
    @PostMapping("/servers/test")
    public Mono<McpLifecycleManager.TestConnectionResult> testConnection(
            @RequestBody McpServerConfig config) {
        return Mono.fromCallable(() -> {
                    // 验证必填字段
                    validateConfig("test", config);
                    return lifecycleManager.testConnection(config);
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    // -----------------------------------------------------------------
    //  配置验证
    // -----------------------------------------------------------------

    /**
     * 验证 MCP 服务器配置的必填字段。
     *
     * <p>检查 transport 类型和对应必填字段（stdio 需要 command，HTTP 类需要 url）。
     * 验证失败时抛出 {@link ResponseStatusException}（400 Bad Request）。
     */
    private static void validateConfig(String name, McpServerConfig config) {
        if (config == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        String transport = config.getTransport();
        if (transport == null || transport.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "mcpServers." + name + ": transport is required");
        }
        String tl = transport.toLowerCase(Locale.ROOT);
        switch (tl) {
            case "stdio" -> {
                if (config.getCommand() == null || config.getCommand().isBlank()) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "mcpServers." + name + ": stdio requires 'command'");
                }
            }
            case "sse", "http", "streamable-http", "streamablehttp" -> {
                if (config.getUrl() == null || config.getUrl().isBlank()) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "mcpServers." + name + ": " + tl + " requires 'url'");
                }
            }
            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "mcpServers." + name + ": unsupported transport '" + transport + "'");
        }
    }
}
