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

import io.agentscope.claw2.runtime.ClawBootstrap;
import io.agentscope.claw2.web.catalog.AgentCatalogService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MCP 管理服务 Spring 配置。
 *
 * <p>注册 MCP 生命周期管理相关的 Spring Bean：
 * <ul>
 *   <li>{@link McpServerRegistry} — 运行时状态注册表（单例）</li>
 *   <li>{@link McpLifecycleManager} — 生命周期管理器（单例，依赖 ClawBootstrap）</li>
 * </ul>
 *
 * <p>{@link McpManagementController} 由 Spring 的 {@code @RestController} 注解自动扫描注册，
 * 无需在此显式声明。
 */
@Configuration
public class McpManagementConfig {

    /**
     * 创建 MCP 服务器运行时注册表（内存状态追踪）。
     *
     * @return 注册表实例
     */
    @Bean
    public McpServerRegistry mcpServerRegistry() {
        return new McpServerRegistry();
    }

    /**
     * 创建 MCP 服务器生命周期管理器。
     *
     * <p>依赖 ClawBootstrap（获取运行中的 Agent 和 Toolkit）
     * 和 McpServerRegistry（维护运行时状态）。
     *
     * @param bootstrap       Claw 运行时引导器
     * @param catalogService  Agent 目录服务
     * @param registry        MCP 服务器注册表
     * @return 生命周期管理器实例
     */
    @Bean
    public McpLifecycleManager mcpLifecycleManager(
            ClawBootstrap bootstrap,
            AgentCatalogService catalogService,
            McpServerRegistry registry) {
        return new McpLifecycleManager(bootstrap, catalogService, registry);
    }
}
