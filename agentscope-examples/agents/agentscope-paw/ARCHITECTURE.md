# Architecture — AgentScope Java (Paw)

## Overview

AgentScope Java is a multi-module framework for building AI agent applications. The **paw** module (`agentscope-paw`) is a local-only personal assistant: a Spring Boot backend with a React SPA frontend that runs on a single user's machine. It wraps a `HarnessAgent` with direct access to the host filesystem and shell, supports multiple IM channels (DingTalk, WeCom, Feishu, GitHub, GitLab), and enables self-evolution through skills, sub-agents, and persistent memory.

The platform follows a **gateway-style architecture**: inbound messages from any channel flow through a `Gateway` that routes to the appropriate `HarnessAgent`, which executes a reasoning loop (LLM calls + tool invocations) and returns responses through the originating channel.

---

## Module Structure

```
agentscope-java/
├── agentscope-core/                    # Core abstractions: Agent, Model, Msg, Toolkit, RuntimeContext
├── agentscope-harness/                 # Harness runtime: HarnessAgent, Gateway, Channels, Middleware, Tools
├── agentscope-extensions/              # Pluggable extensions
│   ├── agentscope-extensions-channel/  # IM channel implementations (dingtalk, feishu, wecom, github, gitlab)
│   ├── agentscope-extensions-skill/    # Skill repository implementations (git, nacos)
│   ├── agentscope-extensions-mem/      # Memory/storage extensions
│   └── ...                             # Other extensions (higress, oss, rag, scheduler, state, studio, training)
├── agentscope-examples/
│   └── agents/
│       └── agentscope-paw/             # ← This project: local personal assistant
├── agentscope-dependencies-bom/        # BOM for dependency version management
└── agentscope-distribution/            # Packaging/distribution module
```

---

## Functional Areas

### 1. Bootstrap & Configuration

| Component | Path | Responsibility |
|---|---|---|
| `Claw2App` | `claw2/Claw2App.java` | Spring Boot entry point; launches WebFlux server |
| `ClawBootstrap` | `claw2/runtime/ClawBootstrap.java` | Assembles agents, channels, gateway from `agentscope.json` |
| `AgentscopeConfig` | `claw2/runtime/config/AgentscopeConfig.java` | Root config model: agents, channels, session lifecycle, marketplaces |
| `AgentConfigEntry` | `claw2/runtime/config/AgentConfigEntry.java` | Per-agent config: name, sysPrompt, model, tools, skills, sandbox |
| `ChannelConfigEntry` | `claw2/runtime/config/ChannelConfigEntry.java` | Channel config: type, dmScope, bindings, properties |
| `ChannelTypeRegistry` | `claw2/runtime/config/ChannelTypeRegistry.java` | Registry of `ChannelFactory` implementations by type |
| `SkillRepositorySupport` | `claw2/runtime/config/SkillRepositorySupport.java` | Creates skill repositories from config entries |

### 2. Agent Runtime (Harness)

| Component | Path | Responsibility |
|---|---|---|
| `HarnessAgent` | `harness/agent/HarnessAgent.java` | Core agent: reasoning loop with LLM + tool calls + middleware pipeline |
| `HarnessAgentBuilderSupport` | `harness/agent/HarnessAgentBuilderSupport.java` | Builder for HarnessAgent with workspace, model, tools, subagents |
| `DefaultAgentManager` | `harness/agent/subagent/DefaultAgentManager.java` | Factory and invoker for sub-agents |
| `SubagentFactory` | `harness/agent/subagent/SubagentFactory.java` | Interface for creating agent instances by id |
| `AgentSpecLoader` | `harness/agent/subagent/AgentSpecLoader.java` | Loads subagent definitions from workspace YAML/MD files |

### 3. Gateway & Channel Routing

| Component | Path | Responsibility |
|---|---|---|
| `HarnessGateway` (paw) | `claw2/runtime/gateway/HarnessGateway.java` | Routes inbound turns by MsgContext, dispatches subagent announces |
| `Gateway` | `harness/agent/gateway/Gateway.java` | Interface: `run(MsgContext, messages)` contract |
| `ChannelManager` | `harness/agent/gateway/ChannelManager.java` | Registers channels, routes inbound messages, delivers outbound |
| `Channel` | `harness/agent/gateway/channel/Channel.java` | Interface: lifecycle (init/start/stop) + dispatch |
| `ChatUiChannel` | `harness/agent/gateway/channel/chatui/ChatUiChannel.java` | In-process channel for direct programmatic interaction |
| `ChannelRouter` | `harness/agent/gateway/channel/ChannelRouter.java` | Resolves route from inbound message using bindings/dmScope |
| `SessionTurnGate` | `harness/agent/gateway/SessionTurnGate.java` | Per-session fair lock for turn serialization |

### 4. Session Management

| Component | Path | Responsibility |
|---|---|---|
| `SessionAgentManager` | `claw2/runtime/session/SessionAgentManager.java` | Full session lifecycle: registry, execution, announce queue, maintenance |
| `SessionStore` | `claw2/runtime/session/SessionStore.java` | Durable JSON store for session metadata |
| `SubagentRunRegistry` | `claw2/runtime/session/SubagentRunRegistry.java` | Tracks subagent run lifecycle (pending/running/completed/failed) |
| `SessionEntry` | `claw2/runtime/session/SessionEntry.java` | Session metadata: key, agentId, kind, label, parent, timestamps |
| `SessionView` | `claw2/runtime/session/SessionView.java` | Read-only session view for API responses |
| `SessionKind` | `claw2/runtime/session/SessionKind.java` | MAIN vs SUBAGENT session types |
| `SessionsTool` | `claw2/runtime/session/tool/SessionsTool.java` | Agent tool: spawn, send, list, history for session management |

### 5. Web API Layer

| Component | Path | Responsibility |
|---|---|---|
| `ChatController` | `claw2/web/api/ChatController.java` | SSE streaming chat, sync chat, session query, slash commands |
| `SessionController` | `claw2/web/api/SessionController.java` | Session listing, history, management endpoints |
| `AgentCatalogController` | `claw2/web/catalog/AgentCatalogController.java` | Agent CRUD REST endpoints |
| `AgentCatalogService` | `claw2/web/catalog/AgentCatalogService.java` | Business logic: built-in + custom agents, lazy gateway registration |
| `AgentWorkspaceController` | `claw2/web/api/AgentWorkspaceController.java` | Workspace file CRUD per agent |
| `AgentSkillsController` | `claw2/web/api/AgentSkillsController.java` | Skill management per agent |
| `AgentToolsController` | `claw2/web/api/AgentToolsController.java` | Tool configuration per agent |
| `AgentBindingController` | `claw2/web/api/AgentBindingController.java` | Channel-agent binding management |
| `MarketplacesController` | `claw2/web/api/MarketplacesController.java` | Skill marketplace browse/install |
| `ChannelDirectoryController` | `claw2/web/api/ChannelDirectoryController.java` | Registered channels directory |
| `TemplateController` | `claw2/web/template/TemplateController.java` | Bundled starter templates |
| `AgentDraftService` / `AgentDraftController` | `claw2/web/ai/` | AI-generated agent drafts |
| `OutboundController` | `claw2/runtime/outbound/OutboundController.java` | Proactive outbound message API |

### 6. Attachment Parsing

| Component | Path | Responsibility |
|---|---|---|
| `AttachmentParserRegistry` | `claw2/web/attachment/AttachmentParserRegistry.java` | Registry for typed attachment parsers |
| `AttachmentParser` | `claw2/web/attachment/AttachmentParser.java` | Interface: parse binary content to text |
| `PdfAttachmentParser` | `claw2/web/attachment/PdfAttachmentParser.java` | PDF parsing via Apache PDFBox |
| `DocxAttachmentParser` | `claw2/web/attachment/DocxAttachmentParser.java` | DOCX parsing via Apache POI |
| `ExcelAttachmentParser` | `claw2/web/attachment/ExcelAttachmentParser.java` | Excel parsing via Apache POI |
| `HtmlAttachmentParser` | `claw2/web/attachment/HtmlAttachmentParser.java` | HTML parsing via Jsoup |
| `CsvAttachmentParser` | `claw2/web/attachment/CsvAttachmentParser.java` | CSV parsing |
| `TextAttachmentParser` | `claw2/web/attachment/TextAttachmentParser.java` | Plain text parsing |

### 7. Tool Event Bus

| Component | Path | Responsibility |
|---|---|---|
| `ToolEventBus` | `claw2/web/toolbus/ToolEventBus.java` | Reactive event bus for tool call/result streaming to frontend |
| `ToolNotificationMiddleware` | `claw2/web/toolbus/ToolNotificationMiddleware.java` | HarnessAgent middleware that publishes tool events |

### 8. Marketplace & Skills

| Component | Path | Responsibility |
|---|---|---|
| `ClawMarketplaceRegistry` | `claw2/marketplace/ClawMarketplaceRegistry.java` | Registry of skill marketplaces |
| `ClawMarketplace` | `claw2/marketplace/ClawMarketplace.java` | Interface: browse, fetch skills |
| `GitClawMarketplace` | `claw2/marketplace/GitClawMarketplace.java` | Git-based skill marketplace |
| `NacosClawMarketplace` | `claw2/marketplace/NacosClawMarketplace.java` | Nacos-based skill marketplace |

### 9. Harness Middleware Pipeline

| Component | Path | Responsibility |
|---|---|---|
| `WorkspaceContextMiddleware` | `harness/agent/middleware/WorkspaceContextMiddleware.java` | Injects workspace context into prompts |
| `DynamicSubagentsMiddleware` | `harness/agent/middleware/DynamicSubagentsMiddleware.java` | Enables dynamic subagent spawning |
| `SubagentsMiddleware` | `harness/agent/middleware/SubagentsMiddleware.java` | Static subagent support |
| `HarnessSkillMiddleware` | `harness/agent/middleware/HarnessSkillMiddleware.java` | Skill loading and execution |
| `SkillCuratorMiddleware` | `harness/agent/middleware/SkillCuratorMiddleware.java` | Skill curation and selection |
| `SkillUsageMiddleware` | `harness/agent/middleware/SkillUsageMiddleware.java` | Tracks skill usage |
| `CompactionMiddleware` | `harness/agent/middleware/CompactionMiddleware.java` | Conversation history compaction |
| `MemoryFlushMiddleware` | `harness/agent/middleware/MemoryFlushMiddleware.java` | Persists agent memory to disk |
| `MemoryMaintenanceMiddleware` | `harness/agent/middleware/MemoryMaintenanceMiddleware.java` | Memory cleanup and maintenance |
| `SandboxLifecycleMiddleware` | `harness/agent/middleware/SandboxLifecycleMiddleware.java` | Sandbox acquire/release lifecycle |
| `PlanModeMiddleware` | `harness/agent/middleware/PlanModeMiddleware.java` | Planning mode support |
| `ToolResultEvictionMiddleware` | `harness/agent/middleware/ToolResultEvictionMiddleware.java` | Evicts large tool results |
| `AtPathExpansionMiddleware` | `harness/agent/middleware/AtPathExpansionMiddleware.java` | Expands @-references in messages |
| `AgentTraceMiddleware` | `harness/agent/middleware/AgentTraceMiddleware.java` | Traces agent execution |

### 10. Agent Tools

| Component | Path | Responsibility |
|---|---|---|
| `FilesystemTool` | `harness/agent/tool/FilesystemTool.java` | File read/write/list operations |
| `ShellExecuteTool` | `harness/agent/tool/ShellExecuteTool.java` | Shell command execution |
| `MemorySearchTool` | `harness/agent/tool/MemorySearchTool.java` | Search agent memory |
| `MemoryGetTool` | `harness/agent/tool/MemoryGetTool.java` | Retrieve memory entries |
| `SessionSearchTool` | `harness/agent/tool/SessionSearchTool.java` | Search session history |
| `AgentSpawnTool` | `harness/agent/tool/AgentSpawnTool.java` | Spawn subagent sessions |
| `SkillManageTool` | `harness/agent/tool/SkillManageTool.java` | Skill install/manage operations |
| `ProposeSkillTool` | `harness/agent/tool/ProposeSkillTool.java` | Propose new skills |
| `TaskTool` | `harness/agent/tool/TaskTool.java` | Task management |
| `PlanModeTools` | `harness/agent/tool/PlanModeTools.java` | Planning mode tools |
| `AgentGenerateTool` | `harness/agent/tool/AgentGenerateTool.java` | Generate agent definitions |
| `OutboundTool` | `claw2/runtime/outbound/OutboundTool.java` | Send outbound messages to channels |

### 11. Workspace & Filesystem

| Component | Path | Responsibility |
|---|---|---|
| `WorkspaceManager` | `harness/agent/workspace/WorkspaceManager.java` | Manages agent workspace directories and files |
| `WorkspaceIndex` | `harness/agent/workspace/WorkspaceIndex.java` | Indexes workspace for fast lookups |
| `PlanModeManager` | `harness/agent/workspace/plan/PlanModeManager.java` | Manages plan mode state |
| `WorkspaceSkillRepository` | `harness/agent/skill/WorkspaceSkillRepository.java` | Loads skills from workspace |
| `ToolsConfigLoader` | `harness/agent/tools/ToolsConfigLoader.java` | Loads tool configuration from workspace |
| `ToolFilter` | `harness/agent/tools/ToolFilter.java` | Filters tools by allow/deny lists |
| `McpServerRegistrar` | `harness/agent/tools/McpServerRegistrar.java` | MCP server registration |

---

## Key Execution Flows

### Flow 1: Client Message → Server Processing → Agent Response

```
User sends message (Web UI / DingTalk / WeCom / etc.)
    │
    ▼
Channel (ChatUiChannel / DingTalkStreamClient / WeComCallbackController / etc.)
    │  Creates InboundMessage with MsgContext
    ▼
ChannelManager.dispatch()
    │  Routes via ChannelRouter → resolves agentId, dmScope, bindings
    ▼
HarnessGateway.run(MsgContext, messages, OutboundAddress)
    │
    ├─► resolveOrCreateMainSession() — find or create MAIN session by gateKey
    ├─► withGatedTurn() — acquire per-session lock (SessionTurnGate)
    │
    ▼
HarnessAgent.call(messages, RuntimeContext)
    │
    ├─► Middleware pipeline (pre-execution):
    │     WorkspaceContextMiddleware → DynamicSubagentsMiddleware → ...
    │
    ├─► LLM reasoning loop (maxIters):
    │     ├─► Call model (DashScopeChatModel / etc.)
    │     ├─► Parse tool calls from response
    │     ├─► Execute tools (FilesystemTool, ShellExecuteTool, etc.)
    │     ├─► ToolNotificationMiddleware → ToolEventBus → SSE to frontend
    │     └─► Repeat until no tool calls or maxIters reached
    │
    ├─► Middleware pipeline (post-execution):
    │     CompactionMiddleware → MemoryFlushMiddleware → ...
    │
    ▼
Reply Msg returned through Gateway
    │
    ▼
Channel.deliver() — send response back through originating channel
```

### Flow 2: Subagent Spawn → Execute → Announce Completion

```
HarnessAgent (parent) calls AgentSpawnTool or DynamicSubagentsMiddleware
    │
    ▼
SessionAgentManager.registerSession(agentId, label, parentSessionKey, depth)
    │  Creates SUBAGENT SessionEntry, assigns sessionKey, runId
    │  Invokes SpawnInterceptor → HarnessGateway.onSpawn()
    │    └─► Records gateKey, agentId, outbound route mappings
    ▼
SessionAgentManager.execute(sessionKey, prompt, timeout)
    │
    ├─► Acquires lane semaphore (bounded concurrency)
    ├─► Acquires per-session lock
    ├─► getOrCreateAgent() — creates/caches agent instance
    ├─► DefaultAgentManager.invokeAgent() — runs the subagent
    │
    ▼
Subagent completes → maybeEnqueueAnnounce()
    │  Formats announce text with result metadata
    │
    ▼
AnnounceDispatcher.dispatch(PendingCompletion)
    │  → HarnessGateway.tryDispatchAnnounce()
    │
    ├─► Resolves requester's gateKey and agent
    ├─► Creates user message with announce text
    ├─► withGatedTurn() — runs agent with announce as new turn
    │
    ▼
HarnessAgent.call(announce_message) — parent processes subagent result
    │
    ▼
Reply delivered via ChannelManager.deliver() to originating channel
```

### Flow 3: Custom Agent Creation → Lazy Registration

```
POST /api/agents (AgentCatalogController)
    │
    ▼
AgentCatalogService.createAgent()
    │
    ├─► Validates request, generates id
    ├─► Saves to UserAgentDefinitionStore (agents.json)
    ├─► Scaffolds workspace:
    │     ├─► Template instantiation OR
    │     ├─► AI draft file generation OR
    │     └─► Default scaffold (AGENTS.md, tools.json, skills/, subagents/, memory/)
    │
    ▼
User sends first message to custom agent
    │
    ▼
AgentCatalogService.resolveGatewayAgentId()
    │  Lazy registration: buildAndRegisterCustom()
    │
    ├─► Creates HarnessAgent.Builder with agent definition
    ├─► Adds ToolNotificationMiddleware for SSE streaming
    ├─► Builds HarnessAgent
    └─► Registers in HarnessGateway.agentRegistry
    │
    ▼
Message routed through HarnessGateway → HarnessAgent.call()
```

### Flow 4: Bootstrap & Startup

```
Claw2App.main()
    │
    ▼
Spring Boot auto-configuration
    │
    ├─► WebConfig — WebFlux routes, static resources, SPA fallback
    ├─► SecurityConfig — permit-all filter chain, CORS
    ├─► AttachmentParserConfig — registers attachment parsers
    ├─► TemplateRegistry — loads bundled templates
    └─► All Controllers registered as beans
    │
    ▼
ClawBootstrap.builder().build()
    │
    ├─► Loads agentscope.json from ~/.agentscope/
    ├─► Resolves agent ids (file + programmatic)
    ├─► Builds shared infrastructure:
    │     ├─► WorkspaceManager
    │     ├─► DefaultAgentManager (subagent factory)
    │     ├─► SessionStore (durable session metadata)
    │     ├─► SessionAgentManager (session lifecycle)
    │     ├─► HarnessGateway (routing + announce dispatch)
    │     ├─► ChannelManager (channel lifecycle + outbound)
    │     ├─► SessionsTool (agent-facing session operations)
    │     └─► OutboundTool (agent-facing outbound messaging)
    │
    ├─► Builds each HarnessAgent:
    │     ├─► Applies file config (name, sysPrompt, model, workspace, skills)
    │     ├─► Injects SessionsTool and OutboundTool
    │     └─► Applies programmatic customizers
    │
    ├─► Registers all agents in gateway
    ├─► Binds main agent
    └─► Resolves channels from file config via ChannelTypeRegistry
    │
    ▼
ClawBootstrap.start()
    │
    ├─► ChannelManager.initAll(gateway) — each channel.init(gateway)
    └─► ChannelManager.startAll() — each channel.start()
          ├─► ChatUiChannel (always ready)
          ├─► DingTalkStreamClient (WebSocket to DingTalk gateway)
          ├─► WeComCallbackController (HTTP callback endpoint)
          ├─► FeishuCallbackController (HTTP event callback)
          ├─► GithubWebhookController (webhook endpoint)
          └─► GitlabWebhookController (webhook endpoint)
```

### Flow 5: Skill Marketplace Browse & Install

```
GET /api/marketplaces (MarketplacesController)
    │
    ▼
ClawMarketplaceRegistry.list()
    │  Iterates registered ClawMarketplace implementations
    │
    ├─► GitClawMarketplace — fetches from Git repository
    └─► NacosClawMarketplace — fetches from Nacos config server
    │
    ▼
Returns MarketSkillSummary list to frontend
    │
    ▼
User clicks install → POST /api/marketplaces/{id}/install
    │
    ▼
MarketplacePersistence.install()
    │
    ├─► Fetches skill content from marketplace
    ├─► Writes to agent workspace/skills/{skillName}/SKILL.md
    └─► Updates agent tool/skill configuration
```

---

## Architecture Diagram

```mermaid
graph TB
    subgraph Client
        A[React SPA / Web UI]
    end

    subgraph "IM Channels"
        B[DingTalk Stream]
        C[WeCom Callback]
        D[Feishu Callback]
        E[GitHub Webhook]
        F[GitLab Webhook]
    end

    subgraph "Spring Boot Application (agentscope-paw)"
        subgraph "Web API Layer"
            G[ChatController SSE/Sync]
            H[AgentCatalogController CRUD]
            I[SessionController]
            J[Workspace/Skills/Tools Controllers]
            K[MarketplacesController]
            L[OutboundController]
            M[TemplateController]
        end

        subgraph "Business Services"
            N[AgentCatalogService]
            O[AttachmentParserRegistry]
            P[ToolEventBus]
            Q[TemplateRegistry]
        end

        subgraph "Runtime Core"
            R[ClawBootstrap]
            S[HarnessGateway]
            T[SessionAgentManager]
            U[ChannelManager]
            V[SessionStore JSON]
        end

        subgraph "Harness Agent"
            W[HarnessAgent]
            X[Middleware Pipeline]
            Y[Toolkit: Filesystem, Shell, Memory, Sessions, Outbound]
            Z[LLM Model DashScope]
        end

        subgraph "Session Layer"
            AA[SessionAgentManager]
            AB[SubagentRunRegistry]
            AC[SessionsTool]
            AD[DefaultAgentManager]
        end

        subgraph "Marketplace"
            AE[ClawMarketplaceRegistry]
            AF[GitClawMarketplace]
            AG[NacosClawMarketplace]
        end
    end

    subgraph "Agent Workspace"
        AH[~/.agentscope/agents/{id}/workspace/]
        AI[AGENTS.md]
        AJ[skills/]
        AK[subagents/]
        AL[tools.json]
        AM[memory/]
    end

    subgraph "External Services"
        AN[DashScope API]
        AO[DingTalk Gateway]
        AP[WeCom API]
        AQ[Feishu API]
        AR[GitHub API]
        AS[GitLab API]
        AT[Git Repository]
        AU[Nacos Server]
    end

    A --> G
    B --> U
    C --> U
    D --> U
    E --> U
    F --> U

    G --> N
    G --> O
    G --> P
    H --> N
    I --> T
    J --> AH
    K --> AE
    L --> U
    M --> Q

    N --> R
    N --> AH
    R --> S
    R --> T
    R --> U
    R --> V

    S --> T
    S --> U
    S --> W
    T --> AA
    T --> AB
    T --> AC
    T --> AD
    T --> V

    W --> X
    W --> Y
    W --> Z
    X --> W
    Y --> W
    Z --> AN

    AD --> W
    AC --> T
    AE --> AF
    AE --> AG
    AF --> AT
    AG --> AU

    AH --> AI
    AH --> AJ
    AH --> AK
    AH --> AL
    AH --> AM

    U --> AO
    U --> AP
    U --> AQ
    U --> AR
    U --> AS
```

---

## Key Design Decisions

1. **Gateway-style routing**: All inbound messages flow through `HarnessGateway`, which maintains session state and routes to the correct agent. This provides a single point for session management, turn serialization, and announce dispatch.

2. **Per-session turn serialization**: `SessionTurnGate` ensures at most one agent execution runs per session at any time, preventing concurrent modification of conversation history.

3. **Lazy custom agent registration**: Custom agents defined in `agents.json` are only built and registered in the gateway on first use, avoiding startup overhead.

4. **Workspace-driven self-evolution**: All persistent state (skills, subagents, memory, AGENTS.md) lives in the agent's workspace directory. The agent modifies its own workspace to evolve over time.

5. **Reactive event bus for tool streaming**: `ToolEventBus` enables real-time tool call/result streaming to the frontend via SSE, providing immediate feedback during agent execution.

6. **Channel abstraction**: All IM platforms implement the `Channel` interface with a unified `InboundMessage`/`OutboundAddress` model, making it easy to add new channels.

7. **Announce pattern for subagent completion**: When a subagent finishes, its result is formatted as an "announce" message and dispatched back to the parent agent as a new turn, enabling natural conversation continuation.

8. **No auth, single-user**: Deliberately no authentication or multi-tenant isolation. Runs as the local user with full filesystem and shell access.
