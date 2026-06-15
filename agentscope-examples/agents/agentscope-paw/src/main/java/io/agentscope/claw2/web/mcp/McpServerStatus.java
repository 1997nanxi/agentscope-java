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

/**
 * MCP 服务器运行时连接状态枚举。
 *
 * <p>描述 MCP 服务器在生命周期管理器中的当前状态，用于前端实时展示和运维监控。
 *
 * <ul>
 *   <li>{@link #CONFIGURED} — 已在 tools.json 中配置但尚未建立运行时连接
 *   <li>{@link #CONNECTING} — 正在初始化连接中（MCP 握手阶段）
 *   <li>{@link #CONNECTED}  — 连接成功，工具已注册到 Toolkit
 *   <li>{@link #DISCONNECTED} — 连接已断开或初始化失败
 *   <li>{@link #ERROR}      — 发生错误（连接异常、工具列表获取失败等）
 * </ul>
 */
public enum McpServerStatus {

    /** 已配置但未连接（仅在 tools.json 中存在） */
    CONFIGURED,

    /** 正在连接中 */
    CONNECTING,

    /** 已连接，工具可用 */
    CONNECTED,

    /** 已断开连接（主动关闭或网络中断） */
    DISCONNECTED,

    /** 发生错误，附带错误信息 */
    ERROR
}
