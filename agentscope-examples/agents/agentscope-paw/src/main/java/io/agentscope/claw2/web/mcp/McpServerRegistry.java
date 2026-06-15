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

import io.agentscope.core.tool.mcp.McpClientWrapper;
import io.agentscope.harness.agent.tools.McpServerConfig;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MCP 服务器运行时注册表（内存状态追踪）。
 *
 * <p>维护每个 MCP 服务器的运行时状态（连接状态、客户端包装、工具数量等），
 * 供 {@link McpLifecycleManager} 和 {@link McpManagementController} 读写。
 *
 * <p>注册表数据纯内存存储，应用重启后由 {@link McpLifecycleManager} 从 tools.json 重新加载。
 * 线程安全，内部使用 {@link ConcurrentHashMap}。
 */
public class McpServerRegistry {

    /**
     * 单个 MCP 服务器的运行时状态条目（不可变 record）。
     *
     * @param status    当前连接状态
     * @param config    服务器配置（对应 tools.json 中的一个条目）
     * @param wrapper   MCP 客户端包装器（连接成功后非 null）
     * @param toolCount 已注册的工具数量
     * @param error     错误信息（仅在 ERROR 状态下有值）
     * @param updatedAt 最后状态变更时间
     */
    public record McpServerEntry(
            McpServerStatus status,
            McpServerConfig config,
            McpClientWrapper wrapper,
            int toolCount,
            String error,
            Instant updatedAt) {}

    /** 按服务器名称索引的运行时状态表 */
    private final ConcurrentHashMap<String, McpServerEntry> entries = new ConcurrentHashMap<>();

    /**
     * 注册或更新一个 MCP 服务器条目。
     *
     * @param name  服务器名称
     * @param entry 运行时状态条目
     */
    public void put(String name, McpServerEntry entry) {
        entries.put(name, entry);
    }

    /**
     * 移除一个 MCP 服务器条目。
     *
     * @param name 服务器名称
     * @return 被移除的条目（不存在时返回 null）
     */
    public McpServerEntry remove(String name) {
        return entries.remove(name);
    }

    /**
     * 获取指定服务器的运行时状态。
     *
     * @param name 服务器名称
     * @return 状态条目（不存在时返回 null）
     */
    public McpServerEntry getEntry(String name) {
        return entries.get(name);
    }

    /**
     * 检查指定服务器是否已注册。
     *
     * @param name 服务器名称
     * @return 是否已注册
     */
    public boolean contains(String name) {
        return entries.containsKey(name);
    }

    /**
     * 获取所有已注册的服务器条目（快照副本）。
     *
     * @return 名称 → 条目 的不可变 Map
     */
    public Map<String, McpServerEntry> getAll() {
        return Map.copyOf(entries);
    }

    /**
     * 获取所有已注册的服务器名称列表。
     *
     * @return 服务器名称列表
     */
    public List<String> getAllNames() {
        return new ArrayList<>(entries.keySet());
    }

    /**
     * 清空注册表（用于测试或重置场景）。
     */
    public void clear() {
        entries.clear();
    }
}
