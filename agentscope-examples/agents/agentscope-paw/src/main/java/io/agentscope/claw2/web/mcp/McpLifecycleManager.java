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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.agentscope.claw2.runtime.ClawBootstrap;
import io.agentscope.claw2.web.catalog.AgentCatalogService;
import io.agentscope.claw2.web.catalog.UserAgentDefinitionStore;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.mcp.McpClientBuilder;
import io.agentscope.core.tool.mcp.McpClientWrapper;
import io.agentscope.claw2.web.mcp.McpServerRegistry.McpServerEntry;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.filesystem.local.LocalFilesystem;
import io.agentscope.harness.agent.tools.McpServerConfig;
import io.agentscope.harness.agent.tools.ToolsConfig;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * MCP 服务器运行时生命周期管理器。
 *
 * <p>核心职责：
 * <ul>
 *   <li>运行时热注册/热注销 MCP 服务器（无需重启 Agent）</li>
 *   <li>连接测试（验证服务器可达性后再持久化）</li>
 *   <li>连接重连（关闭旧连接 → 重新建立 → 重新注册工具）</li>
 *   <li>状态追踪（通过 {@link McpServerRegistry} 维护每个服务器的运行时状态）</li>
 *   <li>tools.json 同步（运行时操作自动持久化到 workspace 配置）</li>
 * </ul>
 *
 * <p>依赖 AgentScope 2.0 Core 层的 {@link Toolkit#registerMcpClient} 和
 * {@link Toolkit#removeMcpClient} 实现 MCP 客户端的动态注册与注销。
 */
public class McpLifecycleManager {

    private static final Logger log = LoggerFactory.getLogger(McpLifecycleManager.class);

    /** JSON 序列化工具（与 AgentToolsController 保持一致的配置） */
    private static final ObjectMapper MAPPER =
            new ObjectMapper()
                    .registerModule(new JavaTimeModule())
                    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                    .enable(SerializationFeature.INDENT_OUTPUT);

    private final ClawBootstrap bootstrap;
    private final AgentCatalogService catalogService;
    private final McpServerRegistry registry;

    public McpLifecycleManager(
            ClawBootstrap bootstrap,
            AgentCatalogService catalogService,
            McpServerRegistry registry) {
        this.bootstrap = bootstrap;
        this.catalogService = catalogService;
        this.registry = registry;
    }

    // -----------------------------------------------------------------
    //  查询：列出所有 MCP 服务器状态
    // -----------------------------------------------------------------

    /**
     * 列出指定 Agent 的所有 MCP 服务器状态。
     *
     * <p>合并两个数据源：
     * <ol>
     *   <li>tools.json 中的配置（已持久化但可能未连接的服务器）</li>
     *   <li>运行时注册表（通过 API 动态添加的服务器）</li>
     * </ol>
     *
     * @param agentId Agent 标识符
     * @return 服务器状态列表
     */
    public List<McpServerInfo> listServers(String agentId) {
        // 从 tools.json 读取已配置的 MCP 服务器
        ToolsConfig cfg = readConfig(agentId);
        Map<String, McpServerConfig> configured =
                cfg != null && cfg.getMcpServers() != null ? cfg.getMcpServers() : Map.of();

        List<McpServerInfo> result = new ArrayList<>();

        // 合并 tools.json 配置和运行时注册表
        for (Map.Entry<String, McpServerConfig> entry : configured.entrySet()) {
            String name = entry.getKey();
            McpServerConfig config = entry.getValue();
            McpServerEntry runtime = registry.getEntry(name);

            if (runtime != null) {
                // 有运行时状态，使用运行时信息
                result.add(toServerInfo(name, runtime));
            } else {
                // 仅在 tools.json 中存在，标记为 CONFIGURED
                result.add(new McpServerInfo(
                        name,
                        McpServerStatus.CONFIGURED,
                        config.getTransport(),
                        displayUrl(config),
                        0,
                        null,
                        config.getReadOnlyTools()));
            }
        }

        // 添加仅在运行时注册表中存在但不在 tools.json 中的条目
        for (Map.Entry<String, McpServerEntry> entry : registry.getAll().entrySet()) {
            if (!configured.containsKey(entry.getKey())) {
                result.add(toServerInfo(entry.getKey(), entry.getValue()));
            }
        }

        return result;
    }

    // -----------------------------------------------------------------
    //  添加：运行时热注册 MCP 服务器
    // -----------------------------------------------------------------

    /**
     * 运行时添加 MCP 服务器（无需重启 Agent）。
     *
     * <p>执行流程：
     * <ol>
     *   <li>获取运行中的 Agent 的 {@link Toolkit}</li>
     *   <li>通过 {@link McpClientBuilder} 构建 MCP 客户端</li>
     *   <li>初始化连接并获取工具列表</li>
     *   <li>注册工具到 Toolkit</li>
     *   <li>持久化到 tools.json</li>
     *   <li>更新运行时注册表状态</li>
     * </ol>
     *
     * @param agentId Agent 标识符
     * @param name    服务器名称（tools.json 中的 key，不可重复）
     * @param config  服务器配置
     * @return 注册后的服务器状态
     * @throws IllegalArgumentException 如果名称已存在
     * @throws IllegalStateException    如果 Agent 未运行
     * @throws RuntimeException         如果连接或注册失败
     */
    public McpServerInfo addServer(String agentId, String name, McpServerConfig config) {
        // 检查名称是否已存在
        ToolsConfig cfg = readConfig(agentId);
        if (cfg != null && cfg.getMcpServers() != null && cfg.getMcpServers().containsKey(name)) {
            throw new IllegalArgumentException("MCP server name already exists: " + name);
        }
        if (registry.contains(name)) {
            throw new IllegalArgumentException("MCP server name already registered: " + name);
        }

        // 设置状态为 CONNECTING
        registry.put(name, new McpServerEntry(
                McpServerStatus.CONNECTING, config, null, 0, null, Instant.now()));

        try {
            // 获取运行中 Agent 的 Toolkit
            Toolkit toolkit = resolveToolkit(agentId);

            // 构建 MCP 客户端并初始化连接
            McpClientWrapper wrapper = buildClient(name, config);
            wrapper.initialize().block();

            // 获取工具列表
            List<String> toolNames = extractToolNames(wrapper);
            int toolCount = toolNames.size();

            // 注册到 Toolkit（使用 AgentScope 2.0 Core API）
            Toolkit.ToolRegistration reg = toolkit.registration().mcpClient(wrapper);
            List<String> enableTools = config.getEnableTools();
            if (enableTools != null && !enableTools.isEmpty()) {
                reg.enableTools(enableTools);
            }
            reg.apply();

            // 持久化到 tools.json（同时更新 allow 列表，避免 ToolFilter 过滤掉 MCP 工具）
            persistServerConfig(agentId, name, config, true, toolNames);

            // 更新注册表为 CONNECTED
            McpServerEntry connectedEntry = new McpServerEntry(
                    McpServerStatus.CONNECTED, config, wrapper, toolCount, null, Instant.now());
            registry.put(name, connectedEntry);

            log.info("MCP 服务器 '{}' 已运行时注册 (transport={}, tools={})",
                    name, config.getTransport(), toolCount);
            return toServerInfo(name, connectedEntry);

        } catch (Exception e) {
            // 注册失败，更新状态为 ERROR
            log.warn("MCP 服务器 '{}' 注册失败: {}", name, e.getMessage());
            McpServerEntry errorEntry = new McpServerEntry(
                    McpServerStatus.ERROR, config, null, 0, e.getMessage(), Instant.now());
            registry.put(name, errorEntry);
            throw new RuntimeException(
                    "Failed to add MCP server '" + name + "': " + e.getMessage(), e);
        }
    }

    // -----------------------------------------------------------------
    //  删除：运行时热注销 MCP 服务器
    // -----------------------------------------------------------------

    /**
     * 运行时移除 MCP 服务器（无需重启 Agent）。
     *
     * <p>执行流程：
     * <ol>
     *   <li>从 Toolkit 注销所有属于该服务器的工具</li>
     *   <li>关闭 MCP 客户端连接</li>
     *   <li>从 tools.json 中删除配置</li>
     *   <li>从运行时注册表中移除</li>
     * </ol>
     *
     * @param agentId Agent 标识符
     * @param name    服务器名称
     * @throws IllegalArgumentException 如果服务器不存在
     */
    public void removeServer(String agentId, String name) {
        McpServerEntry entry = registry.getEntry(name);
        if (entry == null && !hasConfiguredServer(agentId, name)) {
            throw new IllegalArgumentException("MCP server not found: " + name);
        }

        // 在清理前读取旧的工具名称，用于从 allow 列表中移除
        List<String> oldToolNames = List.of();
        if (entry != null && entry.wrapper() != null) {
            oldToolNames = extractToolNames(entry.wrapper());
        } else {
            // 尝试从 MCP 服务器获取工具列表（用于清理 allow 列表）
            McpServerConfig serverCfg = readServerConfig(agentId, name);
            if (serverCfg != null) {
                try {
                    McpClientWrapper tmpWrapper = buildClient(name, serverCfg);
                    tmpWrapper.initialize().block();
                    oldToolNames = extractToolNames(tmpWrapper);
                    tmpWrapper.close();
                } catch (Exception e) {
                    log.warn("无法获取 MCP 服务器 '{}' 的工具列表（allow 列表可能残留旧条目）: {}",
                            name, e.getMessage());
                }
            }
        }

        try {
            // 从 Toolkit 注销（使用 AgentScope 2.0 Core API）
            Toolkit toolkit = resolveToolkit(agentId);
            toolkit.removeMcpClient(name).block();
            log.info("MCP 服务器 '{}' 已从 Toolkit 注销", name);
        } catch (Exception e) {
            log.warn("从 Toolkit 注销 MCP 服务器 '{}' 时出错（继续清理）: {}", name, e.getMessage());
        }

        // 关闭客户端连接
        if (entry != null && entry.wrapper() != null) {
            try {
                entry.wrapper().close();
            } catch (Exception e) {
                log.warn("关闭 MCP 服务器 '{}' 连接时出错: {}", name, e.getMessage());
            }
        }

        // 从 tools.json 中删除（同时更新 allow 列表）
        persistServerConfig(agentId, name, null, false, oldToolNames);

        // 从运行时注册表中移除
        registry.remove(name);

        log.info("MCP 服务器 '{}' 已移除", name);
    }

    // -----------------------------------------------------------------
    //  重连：关闭旧连接 → 重新建立
    // -----------------------------------------------------------------

    /**
     * 重连指定的 MCP 服务器。
     *
     * <p>执行流程：
     * <ol>
     *   <li>关闭旧的 MCP 客户端连接</li>
     *   <li>从 Toolkit 注销旧工具</li>
     *   <li>重新构建客户端并初始化</li>
     *   <li>重新注册工具到 Toolkit</li>
     *   <li>更新运行时注册表状态</li>
     * </ol>
     *
     * @param agentId Agent 标识符
     * @param name    服务器名称
     * @return 重连后的服务器状态
     */
    public McpServerInfo reconnect(String agentId, String name) {
        McpServerEntry existing = registry.getEntry(name);
        McpServerConfig config =
                existing != null ? existing.config() : readServerConfig(agentId, name);
        if (config == null) {
            throw new IllegalArgumentException("MCP server not found: " + name);
        }

        // 更新状态为 CONNECTING
        registry.put(name, new McpServerEntry(
                McpServerStatus.CONNECTING, config, null, 0, null, Instant.now()));

        try {
            Toolkit toolkit = resolveToolkit(agentId);

            // 记录旧工具名称（用于更新 allow 列表）
            List<String> oldToolNames = List.of();
            // 关闭旧连接
            if (existing != null && existing.wrapper() != null) {
                oldToolNames = extractToolNames(existing.wrapper());
                toolkit.removeMcpClient(name).block();
                existing.wrapper().close();
            }

            // 重新构建并注册
            McpClientWrapper wrapper = buildClient(name, config);
            wrapper.initialize().block();

            List<String> newToolNames = extractToolNames(wrapper);
            int toolCount = newToolNames.size();

            Toolkit.ToolRegistration reg = toolkit.registration().mcpClient(wrapper);
            List<String> enableTools = config.getEnableTools();
            if (enableTools != null && !enableTools.isEmpty()) {
                reg.enableTools(enableTools);
            }
            reg.apply();

            // 持久化到 tools.json（更新 allow 列表：移除旧工具名，添加新工具名）
            updateAllowListForReconnect(agentId, oldToolNames, newToolNames);

            McpServerEntry connectedEntry = new McpServerEntry(
                    McpServerStatus.CONNECTED, config, wrapper, toolCount, null, Instant.now());
            registry.put(name, connectedEntry);

            log.info("MCP 服务器 '{}' 已重连 (tools={})", name, toolCount);
            return toServerInfo(name, connectedEntry);

        } catch (Exception e) {
            log.warn("MCP 服务器 '{}' 重连失败: {}", name, e.getMessage());
            McpServerEntry errorEntry = new McpServerEntry(
                    McpServerStatus.ERROR, config, null, 0, e.getMessage(), Instant.now());
            registry.put(name, errorEntry);
            throw new RuntimeException(
                    "Failed to reconnect MCP server '" + name + "': " + e.getMessage(), e);
        }
    }

    // -----------------------------------------------------------------
    //  连接测试：验证服务器可达性（不持久化）
    // -----------------------------------------------------------------

    /**
     * 测试 MCP 服务器连接（不注册到 Toolkit，不持久化到 tools.json）。
     *
     * <p>用于在添加服务器前验证配置是否正确、服务器是否可达。
     * 测试完成后自动关闭连接。
     *
     * @param config 服务器配置
     * @return 连接测试结果
     */
    public TestConnectionResult testConnection(McpServerConfig config) {
        String testName = "__test_" + System.currentTimeMillis();
        McpClientWrapper wrapper = null;
        try {
            wrapper = buildClient(testName, config);
            wrapper.initialize().block();

            List<?> tools = wrapper.listTools().block();
            int toolCount = tools != null ? tools.size() : 0;

            // 提取工具名称列表
            List<String> toolNames = new ArrayList<>();
            if (tools != null) {
                for (Object t : tools) {
                    // McpSchema.Tool 有 name() 方法，通过反射提取
                    try {
                        java.lang.reflect.Method nameMethod = t.getClass().getMethod("name");
                        Object toolName = nameMethod.invoke(t);
                        if (toolName != null) {
                            toolNames.add(toolName.toString());
                        }
                    } catch (Exception ignored) {
                        toolNames.add(t.toString());
                    }
                }
            }

            return new TestConnectionResult(true, toolCount, toolNames, null);

        } catch (Exception e) {
            return new TestConnectionResult(false, 0, List.of(), e.getMessage());
        } finally {
            // 测试完成后务必关闭连接，避免资源泄漏
            if (wrapper != null) {
                try {
                    wrapper.close();
                } catch (Exception ignored) {
                    // 测试连接，忽略关闭异常
                }
            }
        }
    }

    /**
     * 连接测试结果 DTO。
     *
     * @param success   是否连接成功
     * @param toolCount 可用工具数量
     * @param toolNames 工具名称列表
     * @param error     错误信息（成功时为 null）
     */
    public record TestConnectionResult(
            boolean success, int toolCount, List<String> toolNames, String error) {}

    // -----------------------------------------------------------------
    //  初始化：从 tools.json 加载已有配置到注册表
    // -----------------------------------------------------------------

    /**
     * 从 tools.json 加载已配置的 MCP 服务器到运行时注册表。
     *
     * <p>在应用启动或 Agent 首次访问 MCP 管理面板时调用。
     * 将 tools.json 中的服务器以 {@link McpServerStatus#CONFIGURED} 状态注册，
     * 不主动建立连接（连接在实际 addServer/reconnect 时建立）。
     *
     * @param agentId Agent 标识符
     */
    public void initFromConfig(String agentId) {
        ToolsConfig cfg = readConfig(agentId);
        if (cfg == null || cfg.getMcpServers() == null) return;

        for (Map.Entry<String, McpServerConfig> entry : cfg.getMcpServers().entrySet()) {
            String name = entry.getKey();
            if (!registry.contains(name)) {
                registry.put(name, new McpServerEntry(
                        McpServerStatus.CONFIGURED,
                        entry.getValue(),
                        null,
                        0,
                        null,
                        Instant.now()));
            }
        }
    }

    // -----------------------------------------------------------------
    //  内部方法：MCP 客户端构建
    // -----------------------------------------------------------------

    /**
     * 根据配置构建 MCP 客户端包装器。
     *
     * <p>使用 {@link McpClientBuilder} 的流式 API，支持 stdio / sse / http / streamable-http
     * 四种传输类型。与 Harness 层 {@code McpServerRegistrar} 的构建逻辑保持一致。
     *
     * @param name   服务器名称
     * @param config 服务器配置
     * @return 构建完成但尚未初始化的客户端包装器
     */
    private static McpClientWrapper buildClient(String name, McpServerConfig config) {
        String transport = config.getTransport();
        if (transport == null || transport.isBlank()) {
            throw new IllegalArgumentException(
                    "MCP server '" + name + "' missing required 'transport' field.");
        }

        McpClientBuilder builder = McpClientBuilder.create(name);

        // 根据传输类型配置连接参数
        switch (transport.toLowerCase(Locale.ROOT)) {
            case "stdio" -> {
                if (config.getCommand() == null || config.getCommand().isBlank()) {
                    throw new IllegalArgumentException(
                            "stdio MCP server '" + name + "' requires a 'command'.");
                }
                List<String> args = config.getArgs() != null ? config.getArgs() : List.of();
                Map<String, String> env = config.getEnv() != null ? config.getEnv() : Map.of();
                builder.stdioTransport(config.getCommand(), args, env);
            }
            case "sse" -> {
                if (config.getUrl() == null || config.getUrl().isBlank()) {
                    throw new IllegalArgumentException(
                            "sse MCP server '" + name + "' requires a 'url'.");
                }
                builder.sseTransport(config.getUrl());
                if (config.getHeaders() != null && !config.getHeaders().isEmpty()) {
                    builder.headers(config.getHeaders());
                }
                if (config.getQueryParams() != null && !config.getQueryParams().isEmpty()) {
                    builder.queryParams(config.getQueryParams());
                }
            }
            case "http", "streamable-http", "streamablehttp" -> {
                if (config.getUrl() == null || config.getUrl().isBlank()) {
                    throw new IllegalArgumentException(
                            "http MCP server '" + name + "' requires a 'url'.");
                }
                builder.streamableHttpTransport(config.getUrl());
                if (config.getHeaders() != null && !config.getHeaders().isEmpty()) {
                    builder.headers(config.getHeaders());
                }
                if (config.getQueryParams() != null && !config.getQueryParams().isEmpty()) {
                    builder.queryParams(config.getQueryParams());
                }
            }
            default -> throw new IllegalArgumentException(
                    "MCP server '" + name + "' has unsupported transport '" + transport + "'");
        }

        // 声明支持的 MCP 协议版本，兼容新旧版本服务器
        // LifecycleInitializer 会严格检查服务端返回的版本是否在客户端支持列表中
        builder.protocolVersions("2024-11-05", "2025-03-26", "2025-06-18");

        // 设置超时参数
        if (config.getTimeout() != null) {
            builder.timeout(config.getTimeout());
        }
        if (config.getInitializationTimeout() != null) {
            builder.initializationTimeout(config.getInitializationTimeout());
        }

        return builder.buildAsync().block();
    }

    // -----------------------------------------------------------------
    //  内部方法：Agent / Toolkit 解析
    // -----------------------------------------------------------------

    /**
     * 解析指定 Agent 的 Toolkit 实例。
     *
     * <p>优先从 {@link ClawBootstrap} 的 agents 表获取运行中的 Agent，
     * 若不存在则构建一个临时的内省 Agent（与 AgentToolsController 一致）。
     */
    private Toolkit resolveToolkit(String agentId) {
        // 优先从已运行的 Agent 中获取
        HarnessAgent agent = bootstrap.agents().get(agentId);
        if (agent != null) {
            return agent.getToolkit();
        }

        // 回退：构建临时内省 Agent（仅用于获取 Toolkit）
        Path ws = resolveWorkspace(agentId);
        try {
            HarnessAgent tmp = HarnessAgent.builder()
                    .name("__mcp_lifecycle__")
                    .model(new NoopModel())
                    .workspace(ws)
                    .abstractFilesystem(new LocalFilesystem(ws))
                    .build();
            return tmp.getToolkit();
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Cannot resolve Toolkit for agent '" + agentId + "': " + e.getMessage(), e);
        }
    }

    // -----------------------------------------------------------------
    //  内部方法：tools.json 读写
    // -----------------------------------------------------------------

    /** 读取指定 Agent 的 tools.json 配置 */
    private ToolsConfig readConfig(String agentId) {
        Path workspace = resolveWorkspace(agentId);
        WorkspaceManager wsm = newWorkspaceManager(workspace);
        try {
            String raw = wsm.readManagedWorkspaceFileUtf8(RuntimeContext.empty(), "tools.json");
            if (raw == null || raw.isBlank()) return null;
            return MAPPER.readValue(raw, ToolsConfig.class);
        } catch (Exception e) {
            log.debug("tools.json 不存在或不可读 ({}): {}", workspace, e.getMessage());
            return null;
        } finally {
            wsm.close();
        }
    }

    /** 读取 tools.json 中指定服务器的配置 */
    private McpServerConfig readServerConfig(String agentId, String name) {
        ToolsConfig cfg = readConfig(agentId);
        if (cfg != null && cfg.getMcpServers() != null) {
            return cfg.getMcpServers().get(name);
        }
        return null;
    }

    /** 检查 tools.json 中是否存在指定服务器 */
    private boolean hasConfiguredServer(String agentId, String name) {
        ToolsConfig cfg = readConfig(agentId);
        return cfg != null && cfg.getMcpServers() != null && cfg.getMcpServers().containsKey(name);
    }

    /**
     * 从 MCP 客户端包装器提取工具名称列表。
     *
     * <p>通过反射调用 {@code McpSchema.Tool.name()} 获取每个工具的名称。
     * 连接失败时返回空列表（不中断上层流程）。
     *
     * @param wrapper 已初始化的 MCP 客户端包装器
     * @return 工具名称列表（永不返回 null）
     */
    private static List<String> extractToolNames(McpClientWrapper wrapper) {
        try {
            List<?> tools = wrapper.listTools().block();
            if (tools == null || tools.isEmpty()) return List.of();
            List<String> names = new ArrayList<>(tools.size());
            for (Object t : tools) {
                try {
                    java.lang.reflect.Method nameMethod = t.getClass().getMethod("name");
                    Object toolName = nameMethod.invoke(t);
                    if (toolName != null) {
                        names.add(toolName.toString());
                    }
                } catch (Exception e) {
                    names.add(t.toString());
                }
            }
            return names;
        } catch (Exception e) {
            log.warn("提取 MCP 工具名称失败: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 持久化 MCP 服务器配置到 tools.json。
     *
     * <p>当 tools.json 存在 {@code allow} 列表时，同步更新该列表：
     * <ul>
     *   <li>添加服务器时：将 MCP 工具名追加到 allow 列表</li>
     *   <li>移除服务器时：将 MCP 工具名从 allow 列表移除</li>
     * </ul>
     * 这确保 {@link io.agentscope.harness.agent.tools.ToolFilter} 不会过滤掉已注册的 MCP 工具。
     *
     * @param agentId   Agent 标识符
     * @param name      服务器名称
     * @param config    服务器配置（add 时传入，remove 时为 null）
     * @param add       true=添加，false=删除
     * @param toolNames 该服务器提供的工具名称（用于更新 allow 列表）
     */
    private void persistServerConfig(
            String agentId, String name, McpServerConfig config, boolean add,
            List<String> toolNames) {
        ToolsConfig cfg = readConfig(agentId);
        if (cfg == null) cfg = new ToolsConfig();
        if (cfg.getMcpServers() == null) {
            cfg.setMcpServers(new LinkedHashMap<>());
        }

        if (add) {
            cfg.getMcpServers().put(name, config);
        } else {
            cfg.getMcpServers().remove(name);
        }

        // 同步更新 allow 列表（仅在 allow 列表存在时）
        if (toolNames != null && !toolNames.isEmpty() && cfg.getAllow() != null) {
            List<String> allow = new ArrayList<>(new LinkedHashSet<>(cfg.getAllow()));
            if (add) {
                for (String tn : toolNames) {
                    if (!allow.contains(tn)) {
                        allow.add(tn);
                    }
                }
            } else {
                allow.removeAll(new LinkedHashSet<>(toolNames));
            }
            cfg.setAllow(allow);
        }

        // 写回 tools.json
        Path workspace = resolveWorkspace(agentId);
        WorkspaceManager wsm = newWorkspaceManager(workspace);
        try {
            String json = MAPPER.writeValueAsString(cfg);
            wsm.writeUtf8WorkspaceRelative(RuntimeContext.empty(), "tools.json", json + "\n");
        } catch (IOException e) {
            log.error("写入 tools.json 失败: {}", e.getMessage());
            throw new RuntimeException("Failed to persist tools.json: " + e.getMessage(), e);
        } finally {
            wsm.close();
        }
    }

    /**
     * 重连时更新 allow 列表：移除旧工具名，添加新工具名。
     *
     * <p>仅在 tools.json 存在 allow 列表时执行。用于处理重连后 MCP 服务器工具列表变更的场景。
     *
     * @param agentId      Agent 标识符
     * @param oldToolNames 旧连接的工具名称
     * @param newToolNames 新连接的工具名称
     */
    private void updateAllowListForReconnect(
            String agentId, List<String> oldToolNames, List<String> newToolNames) {
        ToolsConfig cfg = readConfig(agentId);
        if (cfg == null || cfg.getAllow() == null) return;

        Set<String> oldSet = new LinkedHashSet<>(oldToolNames);
        Set<String> newSet = new LinkedHashSet<>(newToolNames);

        // 无变更则跳过
        if (oldSet.equals(newSet)) return;

        List<String> allow = new ArrayList<>(new LinkedHashSet<>(cfg.getAllow()));
        allow.removeAll(oldSet);
        for (String tn : newToolNames) {
            if (!allow.contains(tn)) {
                allow.add(tn);
            }
        }
        cfg.setAllow(allow);

        Path workspace = resolveWorkspace(agentId);
        WorkspaceManager wsm = newWorkspaceManager(workspace);
        try {
            String json = MAPPER.writeValueAsString(cfg);
            wsm.writeUtf8WorkspaceRelative(RuntimeContext.empty(), "tools.json", json + "\n");
            log.debug("重连后更新 allow 列表：移除 {} 个工具，添加 {} 个工具",
                    oldToolNames.size(), newToolNames.size());
        } catch (IOException e) {
            log.error("写入 tools.json 失败（重连 allow 更新）: {}", e.getMessage());
        } finally {
            wsm.close();
        }
    }

    // -----------------------------------------------------------------
    //  内部方法：Workspace 解析（与 AgentToolsController 一致）
    // -----------------------------------------------------------------

    private Path resolveWorkspace(String agentId) {
        if (catalogService.isBuiltin(agentId)) {
            return bootstrap.resolveWorkspace(agentId).normalize();
        }
        UserAgentDefinitionStore.StoredEntry entry = catalogService.findStoredEntry(agentId)
                .orElseThrow(() -> new IllegalArgumentException("Agent not found: " + agentId));
        Path clawHome = bootstrap.clawHome();
        if (entry.workspacePath() != null && !entry.workspacePath().isBlank()) {
            Path p = Paths.get(entry.workspacePath());
            return p.isAbsolute() ? p.normalize() : clawHome.resolve(p).normalize();
        }
        return ClawBootstrap.defaultAgentWorkspace(clawHome, entry.id());
    }

    /** 创建 WorkspaceManager（与 AgentToolsController 一致，启用虚拟模式） */
    private static WorkspaceManager newWorkspaceManager(Path workspace) {
        return new WorkspaceManager(workspace, new LocalFilesystem(workspace, true, 10, null));
    }

    // -----------------------------------------------------------------
    //  辅助方法
    // -----------------------------------------------------------------

    /** 将注册表条目转换为 REST API 响应 DTO */
    private static McpServerInfo toServerInfo(String name, McpServerEntry entry) {
        return new McpServerInfo(
                name,
                entry.status(),
                entry.config() != null ? entry.config().getTransport() : null,
                entry.config() != null ? displayUrl(entry.config()) : null,
                entry.toolCount(),
                entry.error(),
                entry.config() != null ? entry.config().getReadOnlyTools() : null);
    }

    /** 获取服务器的展示地址（HTTP 类显示 URL，stdio 显示 command） */
    private static String displayUrl(McpServerConfig config) {
        if (config.getUrl() != null && !config.getUrl().isBlank()) {
            return config.getUrl();
        }
        if (config.getCommand() != null) {
            return config.getCommand();
        }
        return null;
    }

    /**
     * 空模型实现，仅用于构建临时内省 Agent。
     * {@code stream()} 不会被调用——只需要 Toolkit 的 schema 信息。
     */
    private static final class NoopModel implements io.agentscope.core.model.Model {
        @Override
        public reactor.core.publisher.Flux<io.agentscope.core.model.ChatResponse> stream(
                List<io.agentscope.core.message.Msg> messages,
                List<io.agentscope.core.model.ToolSchema> tools,
                io.agentscope.core.model.GenerateOptions options) {
            return reactor.core.publisher.Flux.empty();
        }

        @Override
        public String getModelName() {
            return "noop";
        }
    }
}
