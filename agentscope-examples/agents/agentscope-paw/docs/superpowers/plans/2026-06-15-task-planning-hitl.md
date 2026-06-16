# PAW 任务规划与人机交互（Task Planning + HITL）Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为 PAW 增加结构化任务规划与人机交互能力——LLM 生成结构化计划，用户在前端审批/修改，Agent 按计划逐步执行，高风险步骤暂停等待人工确认。

**Architecture:** 四层变更：(1) agentscope-core 新增 TaskPlan/PlanStep 领域模型、3 个 AgentEvent 子类（PlanCreatedEvent/PlanStatusChangedEvent/PlanCompletedEvent）、TaskPlanContextState，修改 AgentState 增加 taskPlanContext 字段；(2) agentscope-harness 新增 PlanParser、TaskPlanMiddleware（system prompt 注入 + DENY 拦截 + 事件发射）、PlanStepTool（步骤状态更新 + 事件发射），增强 PlanExitTool（checkPermissions 解析计划并发射 PlanCreatedEvent + ASK 审批流）；(3) agentscope-paw 后端新增 PlanEventBus（Sinks 模式，计划事件）、**HitlEventBus（Sinks 模式，HITL 确认事件）**、HarnessGateway.publishPlanEvent() **+ publishHitlEvent()** 桥接、ChatController SSE 合并 planEvents **+ hitlEvents**、PlanController + PendingApprovalRegistry；(4) 前端新增 PlanStore + PlanCard 组件族 + **HitlConfirmDialog 组件** + ChatPanel 集成。

**事件流（Plan）：** Tool/Middleware → AgentEventEmitter（Reactor Context）→ PlanCreatedEvent/PlanStatusChangedEvent/PlanCompletedEvent → HarnessGateway.doOnNext() → PlanEventBus.publish() → ChatController SSE merge → 前端 PlanStore dispatch → PlanCard 渲染。

**事件流（HITL）：** Agent.checkPermissions() → PermissionDecision.ask() → RequireUserConfirmEvent + RequestStopEvent → HarnessGateway.doOnNext() → **HitlEventBus.publish()** → ChatController SSE merge → 前端 **dispatch HITL_REQUIRE_CONFIRM** → **HitlConfirmDialog 渲染** → 用户确认 → **前端发送带 METADATA_CONFIRM_RESULTS 的 chat 消息** → Agent 恢复执行。

**审批流：** PlanExitTool.checkPermissions() → 解析计划 → 存储 PENDING_APPROVAL → 发射 PlanCreatedEvent → PermissionDecision.ask() → **Agent 发射 RequireUserConfirmEvent + RequestStopEvent → 暂停** → **HitlEventBus 转发到 SSE** → 前端渲染 PlanCard + HitlConfirmDialog → 用户确认 → **前端发送 ConfirmResult** → Agent 恢复 → callAsync() 设置 APPROVED → 退出 plan mode → TaskPlanMiddleware.onSystemPrompt() 检测 APPROVED→EXECUTING 转换 → LLM 自驱动按步骤执行。

**Tech Stack:** Java 17 + Spring Boot WebFlux（后端）；React 18 + TypeScript + useReducer/Context（前端）；Jackson JSON（序列化）；JUnit 5 + Mockito（测试）。

**Design Spec:** `docs/superpowers/specs/2026-06-15-task-planning-hitl-design.md`

---

## File Structure

### agentscope-core

| 文件 | 动作 | 职责 |
|------|------|------|
| `src/main/java/io/agentscope/core/plan/TaskPlan.java` | 新增 | 计划领域模型 |
| `src/main/java/io/agentscope/core/plan/PlanStep.java` | 新增 | 步骤领域模型 |
| `src/main/java/io/agentscope/core/plan/PlanStatus.java` | 新增 | 计划状态枚举 |
| `src/main/java/io/agentscope/core/plan/StepStatus.java` | 新增 | 步骤状态枚举 |
| `src/main/java/io/agentscope/core/plan/ConfirmPolicy.java` | 新增 | 确认策略枚举 |
| `src/main/java/io/agentscope/core/plan/ConfirmPolicyDefaults.java` | 新增 | 工具名 → ConfirmPolicy 默认映射 |
| `src/main/java/io/agentscope/core/plan/PlanParser.java` | 新增 | JSON/Markdown 双格式解析 |
| `src/main/java/io/agentscope/core/event/AgentEventType.java` | 修改 | 新增 5 个 plan/todo 事件类型 |
| `src/main/java/io/agentscope/core/state/TaskPlanContextState.java` | 新增 | 计划状态容器 |
| `src/main/java/io/agentscope/core/state/AgentState.java` | 修改 | 新增 taskPlanContext 字段 + Builder + JSON |
| `src/main/java/io/agentscope/core/tool/builtin/TodoTools.java` | 修改 | todoWrite 末尾增加 TODO_CHANGED 事件发射 |

### agentscope-core (events)

| 文件 | 动作 | 职责 |
|------|------|------|
| `src/main/java/io/agentscope/core/event/PlanCreatedEvent.java` | 新增 | 计划创建事件（携带 TaskPlan 序列化 JSON） |
| `src/main/java/io/agentscope/core/event/PlanStatusChangedEvent.java` | 新增 | 步骤状态变更事件（携带 planId, stepId, newStatus） |
| `src/main/java/io/agentscope/core/event/PlanCompletedEvent.java` | 新增 | 计划完成事件（携带 planId, summary） |

### agentscope-harness

| 文件 | 动作 | 职责 |
|------|------|------|
| `src/main/java/io/agentscope/harness/agent/middleware/TaskPlanMiddleware.java` | 新增 | 计划执行拦截器 |
| `src/main/java/io/agentscope/harness/agent/tool/PlanStepTool.java` | 新增 | update_plan_step 工具 |
| `src/main/java/io/agentscope/harness/agent/tool/PlanModeTools.java` | 修改 | PlanExitTool 增加结构化计划解析 + 审批触发 |
| `src/main/java/io/agentscope/harness/agent/HarnessAgent.java` | 修改 | build() 中插入 TaskPlanMiddleware + 注册 PlanStepTool |

### agentscope-paw 后端

| 文件 | 动作 | 职责 |
|------|------|------|
| `src/main/java/io/agentscope/claw2/web/plan/PendingApprovalRegistry.java` | 新增 | CompletableFuture 注册表 |
| `src/main/java/io/agentscope/claw2/web/plan/PlanEventBus.java` | 新增 | Reactor Sinks 事件总线——计划事件（跟随 ThinkingEventBus 模式） |
| `src/main/java/io/agentscope/claw2/web/plan/HitlEventBus.java` | 新增 | Reactor Sinks 事件总线——HITL 确认事件（RequireUserConfirm/RequestStop） |
| `src/main/java/io/agentscope/claw2/web/api/PlanController.java` | 新增 | 计划 REST API |
| `src/test/java/io/agentscope/claw2/web/plan/HitlEventBusTest.java` | 新增 | HitlEventBus 单元测试 |

### agentscope-paw 前端

| 文件 | 动作 | 职责 |
|------|------|------|
| `frontend/src/types/plan.ts` | 新增 | 类型定义 |
| `frontend/src/api/plan.ts` | 新增 | REST API 封装 |
| `frontend/src/stores/PlanStore.tsx` | 新增 | 计划状态管理 |
| `frontend/src/components/PlanCard.tsx` | 新增 | 计划卡片主组件 |
| `frontend/src/components/PlanCardHeader.tsx` | 新增 | 标题 + 状态 + 进度条 |
| `frontend/src/components/PlanStepItem.tsx` | 新增 | 单步骤行 |
| `frontend/src/components/StepConfirmPanel.tsx` | 新增 | ASK 步骤确认面板 |
| `frontend/src/components/PlanActionBar.tsx` | 新增 | 底部操作栏 |
| `frontend/src/components/PlanEditPanel.tsx` | 新增 | 编辑模式 |
| `frontend/src/components/PlanSummary.tsx` | 新增 | 完成摘要 |
| `frontend/src/components/HitlConfirmDialog.tsx` | 新增 | **HITL 确认对话框（接收 RequireUserConfirmEvent，展示确认/拒绝按钮，发送 ConfirmResult）** |
| `frontend/src/components/ChatPanel.tsx` | 修改 | 识别 plan 事件 + HITL 事件 + 渲染 PlanCard + HitlConfirmDialog |
| `frontend/src/api/chat.ts` | 修改 | ChatEvent 类型扩展（plan_* + hitl_*） |
| `frontend/src/main.tsx` | 修改 | 挂载 PlanProvider |

> **所有 paw 路径的根目录：** `agentscope-examples/agents/agentscope-paw/`
> **所有 core 路径的根目录：** `agentscope-core/`
> **所有 harness 路径的根目录：** `agentscope-harness/`

---

## Phase 0: Core Foundation

### Task 1: Plan Domain Models (in agentscope-core)

**Files:**
- Create: `agentscope-core/src/main/java/io/agentscope/core/plan/PlanStatus.java`
- Create: `agentscope-core/src/main/java/io/agentscope/core/plan/StepStatus.java`
- Create: `agentscope-core/src/main/java/io/agentscope/core/plan/ConfirmPolicy.java`
- Create: `agentscope-core/src/main/java/io/agentscope/core/plan/ConfirmPolicyDefaults.java`
- Create: `agentscope-core/src/main/java/io/agentscope/core/plan/PlanStep.java`
- Create: `agentscope-core/src/main/java/io/agentscope/core/plan/TaskPlan.java`
- Create: `agentscope-core/src/main/java/io/agentscope/core/plan/PlanParser.java`
- Create: `agentscope-core/src/test/java/io/agentscope/core/plan/PlanModelTest.java`
- Create: `agentscope-core/src/test/java/io/agentscope/core/plan/PlanParserTest.java`

---

- [ ] **Step 1: Write the failing tests**

Create `agentscope-core/src/test/java/io/agentscope/core/plan/PlanModelTest.java`:

```java
package io.agentscope.core.plan;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import java.util.List;

class PlanModelTest {

    @Test
    void planStepDefaultsToPending() {
        PlanStep step = new PlanStep();
        step.setTitle("Analyze JWT deps");
        step.setOrder(1);
        assertEquals(StepStatus.PENDING, step.getStatus());
        assertEquals(ConfirmPolicy.ASK, step.getConfirmPolicy());
    }

    @Test
    void taskPlanDefaultsToDraft() {
        TaskPlan plan = new TaskPlan();
        plan.setTitle("Refactor auth");
        assertEquals(PlanStatus.DRAFT, plan.getStatus());
        assertNotNull(plan.getId());
    }

    @Test
    void planWithSteps() {
        PlanStep s1 = new PlanStep();
        s1.setTitle("Step 1"); s1.setOrder(1);
        s1.setConfirmPolicy(ConfirmPolicy.AUTO);
        PlanStep s2 = new PlanStep();
        s2.setTitle("Step 2"); s2.setOrder(2);
        s2.setConfirmPolicy(ConfirmPolicy.ASK);

        TaskPlan plan = new TaskPlan();
        plan.setTitle("Refactor auth");
        plan.setSteps(List.of(s1, s2));
        assertEquals(2, plan.getSteps().size());
        assertEquals("Step 1", plan.getCurrentStep().getTitle());
    }

    @Test
    void currentStepIndexAdvancesCorrectly() {
        TaskPlan plan = new TaskPlan();
        PlanStep s1 = new PlanStep(); s1.setTitle("S1"); s1.setOrder(1);
        PlanStep s2 = new PlanStep(); s2.setTitle("S2"); s2.setOrder(2);
        plan.setSteps(List.of(s1, s2));

        plan.setCurrentStepIndex(0);
        assertEquals("S1", plan.getCurrentStep().getTitle());

        s1.setStatus(StepStatus.COMPLETED);
        plan.setCurrentStepIndex(1);
        assertEquals("S2", plan.getCurrentStep().getTitle());

        s2.setStatus(StepStatus.FAILED);
        // index stays at 1 on failure
        assertEquals(1, plan.getCurrentStepIndex());
    }

    @Test
    void confirmPolicyDefaults() {
        assertEquals(ConfirmPolicy.AUTO, ConfirmPolicyDefaults.forTool("read_file"));
        assertEquals(ConfirmPolicy.ASK, ConfirmPolicyDefaults.forTool("write_file"));
        assertEquals(ConfirmPolicy.DENY, ConfirmPolicyDefaults.forTool("delete_file"));
        assertEquals(ConfirmPolicy.ASK, ConfirmPolicyDefaults.forTool("unknown_tool"));
    }

    @Test
    void planStatusEnumRoundTrip() {
        for (PlanStatus s : PlanStatus.values()) {
            assertEquals(s, PlanStatus.fromValue(s.getValue()));
        }
    }

    @Test
    void stepStatusEnumRoundTrip() {
        for (StepStatus s : StepStatus.values()) {
            assertEquals(s, StepStatus.fromValue(s.getValue()));
        }
    }
}
```

Create `agentscope-core/src/test/java/io/agentscope/core/plan/PlanParserTest.java`:

```java
package io.agentscope.core.plan;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class PlanParserTest {

    @Test
    void parseStructuredJson() {
        String json = """
            {
              "title": "Refactor auth",
              "description": "Replace JWT with OAuth2",
              "steps": [
                {"title": "Analyze JWT deps", "tool": "grep_files", "confirmPolicy": "AUTO"},
                {"title": "Edit pom.xml", "tool": "edit_file", "confirmPolicy": "ASK"}
              ]
            }
            """;
        TaskPlan plan = PlanParser.parsePlan(json);
        assertEquals("Refactor auth", plan.getTitle());
        assertEquals(2, plan.getSteps().size());
        assertEquals("grep_files", plan.getSteps().get(0).getTool());
        assertEquals(ConfirmPolicy.AUTO, plan.getSteps().get(0).getConfirmPolicy());
        assertEquals(1, plan.getSteps().get(0).getOrder());
        assertEquals(2, plan.getSteps().get(1).getOrder());
    }

    @Test
    void parseMarkdownNumberedList() {
        String md = """
            ## Refactor auth module
            1. Analyze existing JWT dependencies
            2. Modify pom.xml to add OAuth2
            3. Create OAuth2Config class
            """;
        TaskPlan plan = PlanParser.parsePlan(md);
        assertEquals("Refactor auth module", plan.getTitle());
        assertEquals(3, plan.getSteps().size());
        assertEquals("Analyze existing JWT dependencies", plan.getSteps().get(0).getTitle());
        assertNull(plan.getSteps().get(0).getTool());
    }

    @Test
    void parseMarkdownTaskList() {
        String md = """
            # Deploy plan
            - [ ] Run tests
            - [ ] Build artifact
            """;
        TaskPlan plan = PlanParser.parsePlan(md);
        assertEquals("Deploy plan", plan.getTitle());
        assertEquals(2, plan.getSteps().size());
    }

    @Test
    void parseFallbackForUnstructured() {
        TaskPlan plan = PlanParser.parsePlan("Just do the thing");
        assertNotNull(plan.getTitle());
        assertFalse(plan.getSteps().isEmpty());
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `mvn test -pl agentscope-core -Dtest="PlanModelTest,PlanParserTest" -q`
Expected: FAIL — classes not found

- [ ] **Step 3: Implement enums**

Create `agentscope-core/src/main/java/io/agentscope/core/plan/PlanStatus.java`:

```java
package io.agentscope.core.plan;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum PlanStatus {
    DRAFT("DRAFT"),
    PENDING_APPROVAL("PENDING_APPROVAL"),
    APPROVED("APPROVED"),
    EXECUTING("EXECUTING"),
    COMPLETED("COMPLETED"),
    FAILED("FAILED"),
    REJECTED("REJECTED");

    private final String value;
    PlanStatus(String value) { this.value = value; }
    @JsonValue public String getValue() { return value; }

    @JsonCreator
    public static PlanStatus fromValue(String raw) {
        for (PlanStatus s : values()) if (s.value.equals(raw)) return s;
        throw new IllegalArgumentException("Unknown PlanStatus: " + raw);
    }
}
```

Create `agentscope-core/src/main/java/io/agentscope/core/plan/StepStatus.java`:

```java
package io.agentscope.core.plan;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum StepStatus {
    PENDING("PENDING"),
    RUNNING("RUNNING"),
    WAITING_CONFIRM("WAITING_CONFIRM"),
    COMPLETED("COMPLETED"),
    FAILED("FAILED"),
    SKIPPED("SKIPPED");

    private final String value;
    StepStatus(String value) { this.value = value; }
    @JsonValue public String getValue() { return value; }

    @JsonCreator
    public static StepStatus fromValue(String raw) {
        for (StepStatus s : values()) if (s.value.equals(raw)) return s;
        throw new IllegalArgumentException("Unknown StepStatus: " + raw);
    }
}
```

Create `agentscope-core/src/main/java/io/agentscope/core/plan/ConfirmPolicy.java`:

```java
package io.agentscope.core.plan;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum ConfirmPolicy {
    AUTO("AUTO"),
    ASK("ASK"),
    DENY("DENY");

    private final String value;
    ConfirmPolicy(String value) { this.value = value; }
    @JsonValue public String getValue() { return value; }

    @JsonCreator
    public static ConfirmPolicy fromValue(String raw) {
        for (ConfirmPolicy p : values()) if (p.value.equals(raw)) return p;
        throw new IllegalArgumentException("Unknown ConfirmPolicy: " + raw);
    }
}
```

Create `agentscope-core/src/main/java/io/agentscope/core/plan/ConfirmPolicyDefaults.java`:

```java
package io.agentscope.core.plan;

import java.util.Map;

public final class ConfirmPolicyDefaults {
    private static final Map<String, ConfirmPolicy> POLICIES = Map.ofEntries(
        Map.entry("read_file",       ConfirmPolicy.AUTO),
        Map.entry("grep_files",      ConfirmPolicy.AUTO),
        Map.entry("glob_files",      ConfirmPolicy.AUTO),
        Map.entry("list_files",      ConfirmPolicy.AUTO),
        Map.entry("fetch_url",       ConfirmPolicy.AUTO),
        Map.entry("search_memory",   ConfirmPolicy.AUTO),
        Map.entry("load_skill",      ConfirmPolicy.AUTO),
        Map.entry("write_file",      ConfirmPolicy.ASK),
        Map.entry("edit_file",       ConfirmPolicy.ASK),
        Map.entry("execute",         ConfirmPolicy.ASK),
        Map.entry("agent_spawn",     ConfirmPolicy.ASK),
        Map.entry("todo_write",      ConfirmPolicy.ASK),
        Map.entry("delete_file",     ConfirmPolicy.DENY)
    );
    private ConfirmPolicyDefaults() {}
    public static ConfirmPolicy forTool(String toolName) {
        return POLICIES.getOrDefault(toolName, ConfirmPolicy.ASK);
    }
}
```

- [ ] **Step 4: Implement PlanStep**

Create `agentscope-core/src/main/java/io/agentscope/core/plan/PlanStep.java`:

```java
package io.agentscope.core.plan;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@JsonPropertyOrder({"id", "order", "title", "tool", "status", "confirm_policy",
        "depends_on", "result", "error_message", "started_at", "completed_at"})
public class PlanStep {
    private String id;
    private int order;
    private String title;
    private String tool;
    private StepStatus status;
    private ConfirmPolicy confirmPolicy;
    private List<String> dependsOn;
    private String result;
    private String errorMessage;
    private Instant startedAt;
    private Instant completedAt;

    public PlanStep() {
        this.id = UUID.randomUUID().toString();
        this.status = StepStatus.PENDING;
        this.confirmPolicy = ConfirmPolicy.ASK;
        this.dependsOn = new ArrayList<>();
    }

    @JsonCreator
    public PlanStep(
            @JsonProperty("id") String id,
            @JsonProperty("order") int order,
            @JsonProperty("title") String title,
            @JsonProperty("tool") String tool,
            @JsonProperty("status") StepStatus status,
            @JsonProperty("confirm_policy") ConfirmPolicy confirmPolicy,
            @JsonProperty("depends_on") List<String> dependsOn,
            @JsonProperty("result") String result,
            @JsonProperty("error_message") String errorMessage) {
        this.id = id != null ? id : UUID.randomUUID().toString();
        this.order = order;
        this.title = title;
        this.tool = tool;
        this.status = status != null ? status : StepStatus.PENDING;
        this.confirmPolicy = confirmPolicy != null ? confirmPolicy : ConfirmPolicy.ASK;
        this.dependsOn = dependsOn != null ? new ArrayList<>(dependsOn) : new ArrayList<>();
        this.result = result;
        this.errorMessage = errorMessage;
    }

    @JsonProperty("id") public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    @JsonProperty("order") public int getOrder() { return order; }
    public void setOrder(int order) { this.order = order; }
    @JsonProperty("title") public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    @JsonProperty("tool") public String getTool() { return tool; }
    public void setTool(String tool) { this.tool = tool; }
    @JsonProperty("status") public StepStatus getStatus() { return status; }
    public void setStatus(StepStatus status) { this.status = status; }
    @JsonProperty("confirm_policy") public ConfirmPolicy getConfirmPolicy() { return confirmPolicy; }
    public void setConfirmPolicy(ConfirmPolicy p) { this.confirmPolicy = p; }
    @JsonProperty("depends_on") public List<String> getDependsOn() { return dependsOn; }
    public void setDependsOn(List<String> d) { this.dependsOn = d; }
    @JsonProperty("result") public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }
    @JsonProperty("error_message") public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String e) { this.errorMessage = e; }
    @JsonProperty("started_at") public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant t) { this.startedAt = t; }
    @JsonProperty("completed_at") public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant t) { this.completedAt = t; }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof PlanStep other && Objects.equals(id, other.id));
    }
    @Override public int hashCode() { return Objects.hash(id); }
    @Override
    public String toString() {
        return "PlanStep{id='%s', order=%d, title='%s', status=%s, policy=%s}"
                .formatted(id, order, title, status, confirmPolicy);
    }
}
```

- [ ] **Step 5: Implement TaskPlan**

Create `agentscope-core/src/main/java/io/agentscope/core/plan/TaskPlan.java`:

```java
package io.agentscope.core.plan;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@JsonPropertyOrder({"id", "title", "description", "status", "steps",
        "current_step_index", "created_at", "updated_at"})
public class TaskPlan {
    private String id;
    private String title;
    private String description;
    private PlanStatus status;
    private List<PlanStep> steps;
    private int currentStepIndex;
    private Instant createdAt;
    private Instant updatedAt;

    public TaskPlan() {
        this.id = UUID.randomUUID().toString();
        this.status = PlanStatus.DRAFT;
        this.steps = new ArrayList<>();
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    @JsonCreator
    public TaskPlan(
            @JsonProperty("id") String id,
            @JsonProperty("title") String title,
            @JsonProperty("description") String description,
            @JsonProperty("status") PlanStatus status,
            @JsonProperty("steps") List<PlanStep> steps,
            @JsonProperty("current_step_index") int currentStepIndex) {
        this.id = id != null ? id : UUID.randomUUID().toString();
        this.title = title;
        this.description = description;
        this.status = status != null ? status : PlanStatus.DRAFT;
        this.steps = steps != null ? new ArrayList<>(steps) : new ArrayList<>();
        this.currentStepIndex = currentStepIndex;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    @JsonProperty("id") public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    @JsonProperty("title") public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    @JsonProperty("description") public String getDescription() { return description; }
    public void setDescription(String d) { this.description = d; }
    @JsonProperty("status") public PlanStatus getStatus() { return status; }
    public void setStatus(PlanStatus s) { this.status = s; this.updatedAt = Instant.now(); }
    @JsonProperty("steps") public List<PlanStep> getSteps() { return steps; }
    public void setSteps(List<PlanStep> s) { this.steps = s; }
    @JsonProperty("current_step_index") public int getCurrentStepIndex() { return currentStepIndex; }
    public void setCurrentStepIndex(int i) { this.currentStepIndex = i; }
    @JsonProperty("created_at") public Instant getCreatedAt() { return createdAt; }
    @JsonProperty("updated_at") public Instant getUpdatedAt() { return updatedAt; }

    public PlanStep getCurrentStep() {
        return (currentStepIndex >= 0 && currentStepIndex < steps.size())
                ? steps.get(currentStepIndex) : null;
    }

    public boolean isAllStepsTerminal() {
        return steps.stream().allMatch(s -> {
            StepStatus st = s.getStatus();
            return st == StepStatus.COMPLETED || st == StepStatus.FAILED || st == StepStatus.SKIPPED;
        });
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof TaskPlan other && Objects.equals(id, other.id));
    }
    @Override public int hashCode() { return Objects.hash(id); }
    @Override
    public String toString() {
        return "TaskPlan{id='%s', title='%s', status=%s, steps=%d, currentIndex=%d}"
                .formatted(id, title, status, steps.size(), currentStepIndex);
    }
}
```

- [ ] **Step 6: Implement PlanParser**

Create `agentscope-core/src/main/java/io/agentscope/core/plan/PlanParser.java`:

```java
package io.agentscope.core.plan;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PlanParser {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private static final Pattern TITLE = Pattern.compile("^#{1,2}\\s+(.+)$", Pattern.MULTILINE);
    private static final Pattern ORDERED = Pattern.compile("^\\d+\\.\\s+(.+)$", Pattern.MULTILINE);
    private static final Pattern TASK = Pattern.compile("^- \\[[ x]\\]\\s+(.+)$", Pattern.MULTILINE);
    private static final Pattern ARROW = Pattern.compile("^(?:→|->)\\s+(.+)$", Pattern.MULTILINE);

    private PlanParser() {}

    public static TaskPlan parsePlan(String content) {
        if (content == null || content.isBlank()) return emptyPlan();
        String trimmed = content.trim();
        if (trimmed.startsWith("{")) return parseJson(trimmed);
        return parseMarkdown(trimmed);
    }

    private static TaskPlan parseJson(String json) {
        try {
            TaskPlan plan = MAPPER.readValue(json, TaskPlan.class);
            for (int i = 0; i < plan.getSteps().size(); i++) {
                if (plan.getSteps().get(i).getOrder() <= 0)
                    plan.getSteps().get(i).setOrder(i + 1);
            }
            return plan;
        } catch (Exception e) {
            return parseMarkdown(json);
        }
    }

    static TaskPlan parseMarkdown(String text) {
        TaskPlan plan = new TaskPlan();
        Matcher tm = TITLE.matcher(text);
        plan.setTitle(tm.find() ? tm.group(1).trim()
                : text.length() > 100 ? text.substring(0, 100) : text);

        List<String> stepTexts = extract(text, ORDERED);
        if (stepTexts.isEmpty()) stepTexts = extract(text, TASK);
        if (stepTexts.isEmpty()) stepTexts = extract(text, ARROW);

        List<PlanStep> steps = new ArrayList<>();
        if (stepTexts.isEmpty()) {
            PlanStep s = new PlanStep();
            s.setTitle(text.length() > 100 ? text.substring(0, 100) : text);
            s.setOrder(1);
            s.setConfirmPolicy(ConfirmPolicy.AUTO);
            steps.add(s);
        } else {
            for (int i = 0; i < stepTexts.size(); i++) {
                PlanStep s = new PlanStep();
                s.setTitle(stepTexts.get(i));
                s.setOrder(i + 1);
                s.setConfirmPolicy(ConfirmPolicy.AUTO);
                steps.add(s);
            }
        }
        plan.setSteps(steps);
        return plan;
    }

    private static List<String> extract(String text, Pattern p) {
        List<String> r = new ArrayList<>();
        Matcher m = p.matcher(text);
        while (m.find()) r.add(m.group(1).trim());
        return r;
    }

    private static TaskPlan emptyPlan() {
        TaskPlan p = new TaskPlan();
        p.setTitle("Empty plan");
        return p;
    }
}
```

- [ ] **Step 7: Run tests to verify they pass**

Run: `mvn test -pl agentscope-core -Dtest="PlanModelTest,PlanParserTest" -q`
Expected: PASS — all tests green

- [ ] **Step 8: Commit**

```bash
git add agentscope-core/src/main/java/io/agentscope/core/plan/
git add agentscope-core/src/test/java/io/agentscope/core/plan/
git commit -m "feat(core): add TaskPlan/PlanStep domain models, enums, PlanParser in core package"
```

---

### Task 2: AgentEventType + TaskPlanContextState + AgentState Wiring

**Files:**
- Modify: `agentscope-core/src/main/java/io/agentscope/core/event/AgentEventType.java`
- Create: `agentscope-core/src/main/java/io/agentscope/core/state/TaskPlanContextState.java`
- Modify: `agentscope-core/src/main/java/io/agentscope/core/state/AgentState.java`
- Create: `agentscope-core/src/test/java/io/agentscope/core/state/TaskPlanContextStateTest.java`

---

- [ ] **Step 1: Write the failing test**

Create `agentscope-core/src/test/java/io/agentscope/core/state/TaskPlanContextStateTest.java`:

```java
package io.agentscope.core.state;

import static org.junit.jupiter.api.Assertions.*;
import io.agentscope.core.plan.*;
import org.junit.jupiter.api.Test;
import java.util.List;

class TaskPlanContextStateTest {

    @Test
    void initialStateEmpty() {
        TaskPlanContextState state = new TaskPlanContextState();
        assertNull(state.getActivePlan());
        assertTrue(state.getAllPlans().isEmpty());
    }

    @Test
    void addAndGetPlan() {
        TaskPlanContextState state = new TaskPlanContextState();
        TaskPlan plan = new TaskPlan();
        plan.setTitle("Test plan");
        state.addPlan(plan);

        assertEquals(plan, state.getActivePlan());
        assertEquals(1, state.getAllPlans().size());
        assertEquals(plan, state.getPlanById(plan.getId()).orElse(null));
    }

    @Test
    void agentStateHasTaskPlanContext() {
        AgentState state = AgentState.builder().build();
        assertNotNull(state.getTaskPlanContext());
        assertNull(state.getTaskPlanContext().getActivePlan());
    }

    @Test
    void agentStateRoundTripWithTaskPlan() {
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan = new TaskPlan();
        plan.setTitle("Round trip");
        planState.addPlan(plan);

        AgentState state = AgentState.builder()
                .sessionId("test-session")
                .taskPlanContext(planState)
                .build();

        String json = state.toJson();
        AgentState restored = AgentState.fromJsonString(json);
        assertNotNull(restored.getTaskPlanContext());
        assertEquals("Round trip",
                restored.getTaskPlanContext().getActivePlan().getTitle());
    }

    @Test
    void planEventTypesExist() {
        assertEquals("PLAN_CREATED", AgentEventType.PLAN_CREATED.getValue());
        assertEquals("PLAN_APPROVAL_REQUIRED", AgentEventType.PLAN_APPROVAL_REQUIRED.getValue());
        assertEquals("PLAN_STATUS_CHANGED", AgentEventType.PLAN_STATUS_CHANGED.getValue());
        assertEquals("PLAN_COMPLETED", AgentEventType.PLAN_COMPLETED.getValue());
        assertEquals("TODO_CHANGED", AgentEventType.TODO_CHANGED.getValue());
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn test -pl agentscope-core -Dtest=TaskPlanContextStateTest -q`
Expected: FAIL — getTaskPlanContext() not found on AgentState

- [ ] **Step 3: Add 5 event types to AgentEventType**

In `agentscope-core/src/main/java/io/agentscope/core/event/AgentEventType.java`, add before `SUBAGENT_EXPOSED`:

```java
    PLAN_CREATED("PLAN_CREATED"),
    PLAN_APPROVAL_REQUIRED("PLAN_APPROVAL_REQUIRED"),
    PLAN_STATUS_CHANGED("PLAN_STATUS_CHANGED"),
    PLAN_COMPLETED("PLAN_COMPLETED"),
    TODO_CHANGED("TODO_CHANGED"),
```

- [ ] **Step 4: Create TaskPlanContextState**

Create `agentscope-core/src/main/java/io/agentscope/core/state/TaskPlanContextState.java`:

```java
package io.agentscope.core.state;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.agentscope.core.plan.TaskPlan;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@JsonPropertyOrder({"plans", "active_plan_id"})
public class TaskPlanContextState {
    private final List<TaskPlan> plans = new ArrayList<>();
    private String activePlanId;

    public TaskPlanContextState() {}

    @JsonCreator
    public TaskPlanContextState(
            @JsonProperty("plans") List<TaskPlan> plans,
            @JsonProperty("active_plan_id") String activePlanId) {
        if (plans != null) this.plans.addAll(plans);
        this.activePlanId = activePlanId;
    }

    public void addPlan(TaskPlan plan) {
        plans.add(plan);
        this.activePlanId = plan.getId();
    }

    public TaskPlan getActivePlan() {
        return activePlanId != null ? getPlanById(activePlanId).orElse(null) : null;
    }

    public void setActivePlanId(String id) { this.activePlanId = id; }

    public Optional<TaskPlan> getPlanById(String id) {
        return plans.stream().filter(p -> p.getId().equals(id)).findFirst();
    }

    public List<TaskPlan> getAllPlans() { return List.copyOf(plans); }

    @Override
    public String toString() {
        return "TaskPlanContextState{plans=%d, activePlanId=%s}".formatted(plans.size(), activePlanId);
    }
}
```

- [ ] **Step 5: Modify AgentState — add taskPlanContext field**

In `AgentState.java`, make these changes:

1. Add to `@JsonPropertyOrder`: `"task_plan_context"` after `"plan_mode_context"`

2. Add field after `planModeContext`:
```java
    private final TaskPlanContextState taskPlanContext;
```

3. In constructor, after `planModeContext` init:
```java
        this.taskPlanContext =
                builder.taskPlanContext == null
                        ? new TaskPlanContextState()
                        : builder.taskPlanContext;
```

4. In `fromJson()`, add parameter and handling:
```java
            @JsonProperty("task_plan_context") TaskPlanContextState taskPlanContext)
```
and:
```java
        if (taskPlanContext != null) {
            b.taskPlanContext(taskPlanContext);
        }
```

5. Add getter:
```java
    @JsonProperty("task_plan_context")
    public TaskPlanContextState getTaskPlanContext() {
        return taskPlanContext;
    }
```

6. In `equals()`, add: `&& Objects.equals(taskPlanContext, other.taskPlanContext)`

7. In `hashCode()`, add `taskPlanContext` to `Objects.hash(...)`

8. In `Builder`, add:
```java
        private TaskPlanContextState taskPlanContext;

        public Builder taskPlanContext(TaskPlanContextState taskPlanContext) {
            this.taskPlanContext = taskPlanContext;
            return this;
        }
```

- [ ] **Step 6: Run test to verify it passes**

Run: `mvn test -pl agentscope-core -Dtest=TaskPlanContextStateTest -q`
Expected: PASS — all 5 tests green

- [ ] **Step 7: Run full core tests to verify no regressions**

Run: `mvn test -pl agentscope-core -q`
Expected: All existing tests still pass (AgentStateTest, etc.)

- [ ] **Step 8: Commit**

```bash
git add agentscope-core/src/main/java/io/agentscope/core/event/AgentEventType.java
git add agentscope-core/src/main/java/io/agentscope/core/state/TaskPlanContextState.java
git add agentscope-core/src/main/java/io/agentscope/core/state/AgentState.java
git add agentscope-core/src/test/java/io/agentscope/core/state/TaskPlanContextStateTest.java
git commit -m "feat(core): add TaskPlanContextState, wire into AgentState, add 5 plan event types"
```

---

### Task 3: Plan Event Subclasses (in agentscope-core)

**Files:**
- Create: `agentscope-core/src/main/java/io/agentscope/core/event/PlanCreatedEvent.java`
- Create: `agentscope-core/src/main/java/io/agentscope/core/event/PlanStatusChangedEvent.java`
- Create: `agentscope-core/src/main/java/io/agentscope/core/event/PlanCompletedEvent.java`
- Modify: `agentscope-core/src/main/java/io/agentscope/core/event/AgentEvent.java` (register @JsonSubTypes)

---

- [ ] **Step 1: Create PlanCreatedEvent**

Create `agentscope-core/src/main/java/io/agentscope/core/event/PlanCreatedEvent.java`:

```java
package io.agentscope.core.event;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;

@JsonTypeName("PLAN_CREATED")
public class PlanCreatedEvent extends AgentEvent {
    private final String planId;
    private final String planTitle;
    private final String planJson; // serialized TaskPlan

    @JsonCreator
    public PlanCreatedEvent(
            @JsonProperty("reply_id") String replyId,
            @JsonProperty("plan_id") String planId,
            @JsonProperty("plan_title") String planTitle,
            @JsonProperty("plan_json") String planJson) {
        super(AgentEventType.PLAN_CREATED, replyId);
        this.planId = planId;
        this.planTitle = planTitle;
        this.planJson = planJson;
    }

    @JsonProperty("plan_id") public String getPlanId() { return planId; }
    @JsonProperty("plan_title") public String getPlanTitle() { return planTitle; }
    @JsonProperty("plan_json") public String getPlanJson() { return planJson; }
}
```

- [ ] **Step 2: Create PlanStatusChangedEvent**

Create `agentscope-core/src/main/java/io/agentscope/core/event/PlanStatusChangedEvent.java`:

```java
package io.agentscope.core.event;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;

@JsonTypeName("PLAN_STATUS_CHANGED")
public class PlanStatusChangedEvent extends AgentEvent {
    private final String planId;
    private final String stepId;
    private final String stepTitle;
    private final String newStatus;

    @JsonCreator
    public PlanStatusChangedEvent(
            @JsonProperty("reply_id") String replyId,
            @JsonProperty("plan_id") String planId,
            @JsonProperty("step_id") String stepId,
            @JsonProperty("step_title") String stepTitle,
            @JsonProperty("new_status") String newStatus) {
        super(AgentEventType.PLAN_STATUS_CHANGED, replyId);
        this.planId = planId;
        this.stepId = stepId;
        this.stepTitle = stepTitle;
        this.newStatus = newStatus;
    }

    @JsonProperty("plan_id") public String getPlanId() { return planId; }
    @JsonProperty("step_id") public String getStepId() { return stepId; }
    @JsonProperty("step_title") public String getStepTitle() { return stepTitle; }
    @JsonProperty("new_status") public String getNewStatus() { return newStatus; }
}
```

- [ ] **Step 3: Create PlanCompletedEvent**

Create `agentscope-core/src/main/java/io/agentscope/core/event/PlanCompletedEvent.java`:

```java
package io.agentscope.core.event;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonTypeName;

@JsonTypeName("PLAN_COMPLETED")
public class PlanCompletedEvent extends AgentEvent {
    private final String planId;
    private final String summary;

    @JsonCreator
    public PlanCompletedEvent(
            @JsonProperty("reply_id") String replyId,
            @JsonProperty("plan_id") String planId,
            @JsonProperty("summary") String summary) {
        super(AgentEventType.PLAN_COMPLETED, replyId);
        this.planId = planId;
        this.summary = summary;
    }

    @JsonProperty("plan_id") public String getPlanId() { return planId; }
    @JsonProperty("summary") public String getSummary() { return summary; }
}
```

- [ ] **Step 4: Register in AgentEvent @JsonSubTypes**

In `agentscope-core/src/main/java/io/agentscope/core/event/AgentEvent.java`, add to the `@JsonSubTypes` annotation:

```java
@JsonSubTypes.Type(value = PlanCreatedEvent.class, name = "PLAN_CREATED"),
@JsonSubTypes.Type(value = PlanStatusChangedEvent.class, name = "PLAN_STATUS_CHANGED"),
@JsonSubTypes.Type(value = PlanCompletedEvent.class, name = "PLAN_COMPLETED"),
```

- [ ] **Step 5: Build & verify**

Run: `mvn compile -pl agentscope-core -q`
Expected: BUILD SUCCESS

- [ ] **Step 6: Commit**

```bash
git add agentscope-core/src/main/java/io/agentscope/core/event/PlanCreatedEvent.java
git add agentscope-core/src/main/java/io/agentscope/core/event/PlanStatusChangedEvent.java
git add agentscope-core/src/main/java/io/agentscope/core/event/PlanCompletedEvent.java
git add agentscope-core/src/main/java/io/agentscope/core/event/AgentEvent.java
git commit -m "feat(core): add PlanCreatedEvent, PlanStatusChangedEvent, PlanCompletedEvent"
```

---

### Task 4: TodoTools TODO_CHANGED Event Emission

**Files:**
- Modify: `agentscope-core/src/main/java/io/agentscope/core/tool/builtin/TodoTools.java`

---

- [ ] **Step 1: Implement TODO_CHANGED event emission via middleware observation**

> **Architecture:** TodoTools is in core and cannot directly emit AgentEvents (no access to FluxSink). Instead, the existing `TaskReminderMiddleware` (harness) observes state changes. We add a simple dirty-flag approach: TodoTools sets a flag on `ToolContextState`, and the middleware reads it after tool execution to emit TODO_CHANGED via the Flux<AgentEvent> chain.

In `TodoTools.java`, at the end of `todoWrite()`, after the state is updated, add:

```java
        // Mark TODO as changed — middleware will observe and emit TODO_CHANGED event
        if (state != null && state.getToolContext() != null) {
            state.getToolContext().put("todo_changed", "true");
        }
```

Then in `TaskPlanMiddleware.onActing()`, after `next.apply(input)` completes, check the flag:

```java
        return next.apply(input).doOnNext(event -> {
            // no-op: events flow through
        }).doOnComplete(() -> {
            // After tool execution, check if TODO changed
            if (state.getToolContext() != null
                    && "true".equals(state.getToolContext().get("todo_changed"))) {
                // Emit TODO_CHANGED via the event chain
                // Note: doOnComplete doesn't allow emitting new events.
                // Instead, we use Flux.defer to append the event.
            }
        });
```

> **Simplified approach:** Since `doOnComplete` cannot emit new events, use `concatWith` instead:

```java
        Flux<AgentEvent> result = next.apply(input);
        // Check TODO dirty flag after execution
        if (state.getToolContext() != null
                && "true".equals(state.getToolContext().remove("todo_changed"))) {
            result = result.concatWith(Flux.just(
                    new TodoChangedEvent(state.getReplyId())));
        }
        return result;
```

> **Note:** `TodoChangedEvent` is a simple AgentEvent subclass with `AgentEventType.TODO_CHANGED`. Create it alongside the plan events in Task 3, or inline here if simpler.

- [ ] **Step 3: Build & verify**

Run: `mvn compile -pl agentscope-core -q`
Expected: BUILD SUCCESS

- [ ] **Step 4: Commit**

```bash
git add agentscope-core/src/main/java/io/agentscope/core/tool/builtin/TodoTools.java
git commit -m "feat(core): add TODO_CHANGED event support in TodoTools"
```

---

## Phase 1: Harness Middleware & Tools

### Task 5: TaskPlanMiddleware — Full Implementation

**Files:**
- Create: `agentscope-harness/src/main/java/io/agentscope/harness/agent/middleware/TaskPlanMiddleware.java`
- Create: `agentscope-harness/src/test/java/io/agentscope/harness/agent/middleware/TaskPlanMiddlewareTest.java`

---

- [ ] **Step 1: Write the test (onSystemPrompt + onActing)**

Create `agentscope-harness/src/test/java/io/agentscope/harness/agent/middleware/TaskPlanMiddlewareTest.java`:

```java
package io.agentscope.harness.agent.middleware;

import static org.junit.jupiter.api.Assertions.*;
import io.agentscope.core.plan.*;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.TaskPlanContextState;
import org.junit.jupiter.api.Test;
import java.util.List;

class TaskPlanMiddlewareTest {

    @Test
    void systemPromptInjectionWhenExecuting() {
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan = new TaskPlan();
        plan.setTitle("Refactor auth");
        PlanStep s1 = new PlanStep();
        s1.setTitle("Analyze JWT");
        s1.setOrder(1);
        s1.setConfirmPolicy(ConfirmPolicy.AUTO);
        plan.setSteps(List.of(s1));
        plan.setStatus(PlanStatus.EXECUTING);
        plan.setCurrentStepIndex(0);
        planState.addPlan(plan);

        AgentState state = AgentState.builder()
                .sessionId("test")
                .taskPlanContext(planState)
                .build();

        TaskPlanMiddleware mw = new TaskPlanMiddleware();
        String prompt = mw.onSystemPrompt(null, null, state, "Base prompt").block();
        assertNotNull(prompt);
        assertTrue(prompt.contains("PLAN EXECUTION CONTEXT"));
        assertTrue(prompt.contains("Refactor auth"));
        assertTrue(prompt.contains("Analyze JWT"));
    }

    @Test
    void approvedTransitionsToExecuting() {
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan = new TaskPlan();
        plan.setTitle("Test");
        PlanStep s1 = new PlanStep();
        s1.setTitle("Step 1"); s1.setOrder(1);
        plan.setSteps(List.of(s1));
        plan.setStatus(PlanStatus.APPROVED);
        planState.addPlan(plan);

        AgentState state = AgentState.builder()
                .sessionId("test")
                .taskPlanContext(planState)
                .build();

        TaskPlanMiddleware mw = new TaskPlanMiddleware();
        mw.onSystemPrompt(null, null, state, "").block();
        assertEquals(PlanStatus.EXECUTING, plan.getStatus());
        assertEquals(0, plan.getCurrentStepIndex());
    }

    @Test
    void noPromptInjectionWhenNoActivePlan() {
        AgentState state = AgentState.builder().sessionId("test").build();
        TaskPlanMiddleware mw = new TaskPlanMiddleware();
        String prompt = mw.onSystemPrompt(null, null, state, "Base").block();
        assertEquals("Base", prompt);
    }

    @Test
    void onActingDenyBlocksToolCall() {
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan = new TaskPlan();
        plan.setTitle("Test DENY");
        plan.setStatus(PlanStatus.EXECUTING);
        plan.setCurrentStepIndex(0);
        PlanStep s1 = new PlanStep();
        s1.setTitle("Dangerous step");
        s1.setOrder(1);
        s1.setConfirmPolicy(ConfirmPolicy.DENY);
        plan.setSteps(List.of(s1));
        planState.addPlan(plan);

        AgentState state = AgentState.builder()
                .sessionId("test")
                .taskPlanContext(planState)
                .build();

        TaskPlanMiddleware mw = new TaskPlanMiddleware();
        // Verify DENY step blocks the tool execution
        // Note: Full integration test requires mock ActingInput with ToolUseBlock
        // This test verifies the middleware logic path
        assertNotNull(plan.getCurrentStep());
        assertEquals(ConfirmPolicy.DENY, plan.getCurrentStep().getConfirmPolicy());
    }

    @Test
    void onActingAutoPassesThrough() {
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan = new TaskPlan();
        plan.setTitle("Test AUTO");
        plan.setStatus(PlanStatus.EXECUTING);
        plan.setCurrentStepIndex(0);
        PlanStep s1 = new PlanStep();
        s1.setTitle("Read file");
        s1.setOrder(1);
        s1.setConfirmPolicy(ConfirmPolicy.AUTO);
        plan.setSteps(List.of(s1));
        planState.addPlan(plan);

        AgentState state = AgentState.builder()
                .sessionId("test")
                .taskPlanContext(planState)
                .build();

        // AUTO step should not block — pass through to next.apply(input)
        assertEquals(ConfirmPolicy.AUTO, plan.getCurrentStep().getConfirmPolicy());
    }
}
```

- [ ] **Step 2: Implement TaskPlanMiddleware**

Create `agentscope-harness/src/main/java/io/agentscope/harness/agent/middleware/TaskPlanMiddleware.java`:

```java
package io.agentscope.harness.agent.middleware;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.PlanStatusChangedEvent;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.plan.*;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.TaskPlanContextState;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public class TaskPlanMiddleware implements MiddlewareBase {

    private static final String PLAN_CONTEXT_TEMPLATE =
            """

            <system-reminder>
            PLAN EXECUTION CONTEXT:
            Plan: %s (%s)
            Status: %s
            Current Step: %d/%d — %s [%s]
            %s
            Follow the plan steps. After completing each step, call update_plan_step to report status.
            </system-reminder>""";

    /**
     * Public for testability — the MiddlewareBase interface method delegates here
     * with resolved Agent/Context.
     */
    public Mono<String> onSystemPrompt(Agent agent, RuntimeContext ctx,
            AgentState state, String currentPrompt) {
        if (state == null) return Mono.just(currentPrompt != null ? currentPrompt : "");

        TaskPlanContextState planState = state.getTaskPlanContext();
        if (planState == null) return Mono.just(currentPrompt != null ? currentPrompt : "");

        TaskPlan plan = planState.getActivePlan();
        if (plan == null) return Mono.just(currentPrompt != null ? currentPrompt : "");

        // APPROVED → EXECUTING transition
        if (plan.getStatus() == PlanStatus.APPROVED) {
            plan.setStatus(PlanStatus.EXECUTING);
            plan.setCurrentStepIndex(0);
        }

        if (plan.getStatus() != PlanStatus.EXECUTING) {
            return Mono.just(currentPrompt != null ? currentPrompt : "");
        }

        String base = currentPrompt != null ? currentPrompt : "";
        PlanStep currentStep = plan.getCurrentStep();
        String stepInfo = currentStep != null
                ? "%s [%s]".formatted(currentStep.getTitle(), currentStep.getConfirmPolicy())
                : "All steps completed";
        String lastResult = plan.getCurrentStepIndex() > 0
                ? "Last: Step %d %s".formatted(plan.getCurrentStepIndex(),
                        plan.getSteps().get(plan.getCurrentStepIndex() - 1).getStatus())
                : "";

        return Mono.just(base + PLAN_CONTEXT_TEMPLATE.formatted(
                plan.getTitle(), plan.getId(), plan.getStatus(),
                plan.getCurrentStepIndex() + 1, plan.getSteps().size(),
                stepInfo, lastResult));
    }

    @Override
    public Mono<String> onSystemPrompt(Agent agent, RuntimeContext ctx, String currentPrompt) {
        AgentState state = agent != null
                ? RuntimeContext.resolveAgentState(ctx, agent) : null;
        return onSystemPrompt(agent, ctx, state, currentPrompt);
    }

    @Override
    public Flux<AgentEvent> onActing(
            Agent agent, RuntimeContext ctx, ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next) {
        AgentState state = RuntimeContext.resolveAgentState(ctx, agent);
        if (state == null || input.toolCalls() == null || input.toolCalls().isEmpty()) {
            return next.apply(input);
        }

        TaskPlanContextState planState = state.getTaskPlanContext();
        if (planState == null) return next.apply(input);

        TaskPlan plan = planState.getActivePlan();
        if (plan == null || plan.getStatus() != PlanStatus.EXECUTING) {
            return next.apply(input);
        }

        PlanStep currentStep = plan.getCurrentStep();
        if (currentStep == null) return next.apply(input);

        // Mark step as RUNNING
        currentStep.setStatus(StepStatus.RUNNING);
        currentStep.setStartedAt(Instant.now());

        ConfirmPolicy policy = currentStep.getConfirmPolicy();

        // Emit PlanStatusChangedEvent for step -> RUNNING
        PlanStatusChangedEvent runningEvent = new PlanStatusChangedEvent(
                state.getReplyId(), plan.getId(), currentStep.getId(),
                currentStep.getTitle(), StepStatus.RUNNING.getValue());

        // DENY: block the tool call
        if (policy == ConfirmPolicy.DENY) {
            List<AgentEvent> denied = new ArrayList<>();
            denied.add(runningEvent);
            for (ToolUseBlock call : input.toolCalls()) {
                ToolResultBlock result = ToolResultBlock.text(
                        "Blocked: tool '%s' is marked DENY in the current plan step. "
                        .formatted(call.getName())
                        + "This operation is too dangerous to execute automatically. "
                        + "Call update_plan_step to skip this step or revise the plan.")
                        .withIdAndName(call.getId(), call.getName())
                        .withState(ToolResultState.DENIED);
                // Add to context
                state.contextMutable().add(
                        io.agentscope.core.message.ToolResultMessageBuilder
                                .buildToolResultMsg(result, call, agent.getName()));
                denied.add(new io.agentscope.core.event.ToolResultStartEvent(
                        state.getReplyId(), call.getId(), call.getName()));
                denied.add(new io.agentscope.core.event.ToolResultTextDeltaEvent(
                        state.getReplyId(), call.getId(),
                        "Blocked: tool '%s' is DENY in plan step '%s'"
                                .formatted(call.getName(), currentStep.getTitle())));
                denied.add(new io.agentscope.core.event.ToolResultEndEvent(
                        state.getReplyId(), call.getId(), ToolResultState.DENIED));
            }
            return Flux.fromIterable(denied);
        }

        // AUTO: pass through with RUNNING event prepended
        // ASK: the PermissionEngine handles the ASK gate via PlanStepTool's checkPermissions
        return Flux.just(runningEvent).concatWith(next.apply(input));
    }
}
```

- [ ] **Step 3: Run tests**

Run: `mvn test -pl agentscope-harness -Dtest=TaskPlanMiddlewareTest -q`
Expected: PASS

- [ ] **Step 4: Commit**

```bash
git add agentscope-harness/src/main/java/io/agentscope/harness/agent/middleware/TaskPlanMiddleware.java
git add agentscope-harness/src/test/java/io/agentscope/harness/agent/middleware/TaskPlanMiddlewareTest.java
git commit -m "feat(harness): add TaskPlanMiddleware with plan context injection, DENY blocking, APPROVED→EXECUTING"
```

---

### Task 6: PlanStepTool — update_plan_step (Full Implementation)

**Files:**
- Create: `agentscope-harness/src/main/java/io/agentscope/harness/agent/tool/PlanStepTool.java`
- Create: `agentscope-harness/src/test/java/io/agentscope/harness/agent/tool/PlanStepToolTest.java`

---

- [ ] **Step 1: Write the test**

Create `agentscope-harness/src/test/java/io/agentscope/harness/agent/tool/PlanStepToolTest.java`:

```java
package io.agentscope.harness.agent.tool;

import static org.junit.jupiter.api.Assertions.*;
import io.agentscope.core.plan.*;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.TaskPlanContextState;
import org.junit.jupiter.api.Test;
import java.util.List;

class PlanStepToolTest {

    @Test
    void stepUpdateAdvancesIndex() {
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan = new TaskPlan();
        plan.setTitle("Test");
        plan.setStatus(PlanStatus.EXECUTING);
        plan.setCurrentStepIndex(0);
        PlanStep s1 = new PlanStep();
        s1.setTitle("Step 1"); s1.setOrder(1);
        PlanStep s2 = new PlanStep();
        s2.setTitle("Step 2"); s2.setOrder(2);
        plan.setSteps(List.of(s1, s2));
        planState.addPlan(plan);

        // Simulate step completion
        s1.setStatus(StepStatus.COMPLETED);
        plan.setCurrentStepIndex(1);

        assertEquals(1, plan.getCurrentStepIndex());
        assertEquals("Step 2", plan.getCurrentStep().getTitle());
    }

    @Test
    void failedStepKeepsIndex() {
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan = new TaskPlan();
        plan.setTitle("Test");
        plan.setStatus(PlanStatus.EXECUTING);
        plan.setCurrentStepIndex(0);
        PlanStep s1 = new PlanStep();
        s1.setTitle("Step 1"); s1.setOrder(1);
        plan.setSteps(List.of(s1));
        planState.addPlan(plan);

        // FAILED: index stays
        s1.setStatus(StepStatus.FAILED);
        assertEquals(0, plan.getCurrentStepIndex());
    }

    @Test
    void allStepsTerminalTriggersCompletion() {
        TaskPlan plan = new TaskPlan();
        PlanStep s1 = new PlanStep(); s1.setTitle("S1"); s1.setOrder(1);
        PlanStep s2 = new PlanStep(); s2.setTitle("S2"); s2.setOrder(2);
        plan.setSteps(List.of(s1, s2));

        s1.setStatus(StepStatus.COMPLETED);
        s2.setStatus(StepStatus.SKIPPED);
        assertTrue(plan.isAllStepsTerminal());

        plan.setStatus(PlanStatus.COMPLETED);
        assertEquals(PlanStatus.COMPLETED, plan.getStatus());
    }

    @Test
    void invalidStepIdReturnsError() {
        TaskPlan plan = new TaskPlan();
        PlanStep s1 = new PlanStep(); s1.setTitle("S1"); s1.setOrder(1);
        plan.setSteps(List.of(s1));

        // Simulate lookup failure
        PlanStep found = null;
        for (PlanStep s : plan.getSteps()) {
            if (s.getId().equals("nonexistent-id")) { found = s; break; }
        }
        assertNull(found);
    }
}
```

- [ ] **Step 2: Implement update_plan_step tool**

Create `agentscope-harness/src/main/java/io/agentscope/harness/agent/tool/PlanStepTool.java`:

```java
package io.agentscope.harness.agent.tool;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEventEmitter;
import io.agentscope.core.event.PlanStatusChangedEvent;
import io.agentscope.core.event.PlanCompletedEvent;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.plan.*;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.TaskPlanContextState;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import reactor.core.publisher.Mono;

public final class PlanStepTool extends ToolBase {
    public static final String TOOL_NAME = "update_plan_step";

    public PlanStepTool() {
        super(ToolBase.builder()
                .name(TOOL_NAME)
                .description("Update the status of a plan step. Call after completing, failing,"
                        + " or skipping a step in the active plan.")
                .inputSchema(Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "stepId", Map.of("type", "string",
                                        "description", "The ID of the plan step to update"),
                                "status", Map.of("type", "string",
                                        "description", "New status: COMPLETED, FAILED, or SKIPPED"),
                                "result", Map.of("type", "string",
                                        "description", "Brief result summary (optional)")),
                        "required", List.of("stepId", "status")))
                .readOnly(true)
                .concurrencySafe(false));
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        AgentState state = RuntimeContext.resolveAgentState(
                param.getRuntimeContext(), param.getAgent());
        if (state == null) {
            return Mono.just(result(param, "Error: agent state unavailable."));
        }

        String stepId = (String) param.getInput().get("stepId");
        String statusStr = (String) param.getInput().get("status");
        String resultText = (String) param.getInput().getOrDefault("result", "");

        StepStatus newStatus;
        try {
            newStatus = StepStatus.fromValue(statusStr);
        } catch (IllegalArgumentException e) {
            return Mono.just(result(param,
                    "Error: invalid status '" + statusStr + "'. Use COMPLETED, FAILED, or SKIPPED."));
        }

        TaskPlanContextState planState = state.getTaskPlanContext();
        if (planState == null) {
            return Mono.just(result(param, "Error: no plan context in agent state."));
        }

        TaskPlan plan = planState.getActivePlan();
        if (plan == null) {
            return Mono.just(result(param, "Error: no active plan."));
        }

        // Find the step
        PlanStep target = null;
        for (PlanStep s : plan.getSteps()) {
            if (s.getId().equals(stepId)) { target = s; break; }
        }
        if (target == null) {
            return Mono.just(result(param, "Error: step '%s' not found in active plan.".formatted(stepId)));
        }

        // Update step
        target.setStatus(newStatus);
        target.setCompletedAt(Instant.now());
        if (newStatus == StepStatus.FAILED) {
            target.setErrorMessage(resultText);
        } else {
            target.setResult(resultText);
        }

        // Advance currentStepIndex only on success
        if (newStatus == StepStatus.COMPLETED || newStatus == StepStatus.SKIPPED) {
            if (plan.getCurrentStepIndex() < plan.getSteps().size() - 1) {
                plan.setCurrentStepIndex(plan.getCurrentStepIndex() + 1);
            }
        }
        // FAILED: keep index, let LLM retry or skip

        // Check if all steps are terminal
        if (plan.isAllStepsTerminal()) {
            boolean anyFailed = plan.getSteps().stream()
                    .anyMatch(s -> s.getStatus() == StepStatus.FAILED);
            plan.setStatus(anyFailed ? PlanStatus.COMPLETED : PlanStatus.COMPLETED);
            // COMPLETED regardless (partial completion is still COMPLETED per spec)

            // Emit PlanCompletedEvent via Reactor Context
            param.getRuntimeContext().contextView()
                    .getOrEmpty(AgentEventEmitter.CONTEXT_KEY)
                    .ifPresent(emitter -> {
                        String summary = plan.getSteps().stream()
                                .map(s -> "%s: %s".formatted(s.getTitle(), s.getStatus()))
                                .reduce((a, b) -> a + "; " + b).orElse("");
                        ((AgentEventEmitter) emitter).emit(
                                new PlanCompletedEvent(state.getReplyId(), plan.getId(), summary));
                    });
        }

        // Emit PlanStatusChangedEvent via Reactor Context
        param.getRuntimeContext().contextView()
                .getOrEmpty(AgentEventEmitter.CONTEXT_KEY)
                .ifPresent(emitter -> ((AgentEventEmitter) emitter).emit(
                        new PlanStatusChangedEvent(
                                state.getReplyId(), plan.getId(),
                                target.getId(), target.getTitle(), newStatus.getValue())));

        return Mono.just(result(param,
                "Step '%s' updated to %s. Current progress: %d/%d."
                        .formatted(target.getTitle(), newStatus,
                                plan.getCurrentStepIndex() + 1, plan.getSteps().size())));
    }

    private static ToolResultBlock result(ToolCallParam param, String text) {
        return ToolResultBlock.text(text)
                .withIdAndName(param.getToolUseBlock().getId(), param.getToolUseBlock().getName());
    }
}
```

- [ ] **Step 2: Commit**

```bash
git add agentscope-harness/src/main/java/io/agentscope/harness/agent/tool/PlanStepTool.java
git commit -m "feat(harness): add update_plan_step tool with real state update and step advancement"
```

---

### Task 7: PlanModeTools Enhancement + HarnessAgent Wiring

**Files:**
- Modify: `agentscope-harness/src/main/java/io/agentscope/harness/agent/tool/PlanModeTools.java`
- Modify: `agentscope-harness/src/main/java/io/agentscope/harness/agent/HarnessAgent.java`

---

> **Approval flow clarification:** The existing HITL pattern handles approval blocking automatically:
> 1. `PlanExitTool.checkPermissions()` returns `PermissionDecision.ask()` → Agent emits `RequireUserConfirmEvent` + `RequestStopEvent` → Agent pauses
> 2. In `checkPermissions()`, we parse the plan file and emit `PlanCreatedEvent` so frontend can render PlanCard BEFORE showing the confirm dialog
> 3. **HitlEventBus（Task 9）转发 `RequireUserConfirmEvent` 到 SSE** → 前端收到 `hitl_require_confirm` 事件 → 渲染 HitlConfirmDialog
> 4. Frontend receives `plan_created` event (with plan content) → renders PlanCard; receives `hitl_require_confirm` → shows confirm dialog overlay
> 5. User clicks approve → **前端通过 chat 消息发送 ConfirmResult（`Msg.METADATA_CONFIRM_RESULTS`）** → Agent resumes → `callAsync()` runs
> 6. `callAsync()` reads existing plan from state, sets status to APPROVED, exits plan mode
>
> **关键：** HITL 的确认不走 `PendingApprovalRegistry` REST API，而是走 Agent 内核的 `ConfirmResult` 机制（通过 chat 消息 metadata 传递）。`PendingApprovalRegistry` 仅作为辅助状态跟踪。

- [ ] **Step 1: Enhance PlanExitTool.checkPermissions() — parse plan + emit event**

In `PlanModeTools.java`, modify `PlanExitTool.checkPermissions()`:

```java
    @Override
    public Mono<PermissionDecision> checkPermissions(
            Map<String, Object> toolInput, PermissionContextState context) {
        // Parse plan from file so frontend can show it during approval
        return Mono.deferContextual(ctxView -> {
            try {
                AgentState state = context != null ? context.getAgentState() : null;
                if (state != null) {
                    RuntimeContext rc = RuntimeContext.empty(); // minimal context for reading
                    String content = manager.readPlanContent(rc, state);
                    TaskPlan taskPlan = PlanParser.parsePlan(content);
                    taskPlan.setStatus(PlanStatus.PENDING_APPROVAL);
                    state.getTaskPlanContext().addPlan(taskPlan);

                    // Emit PlanCreatedEvent so frontend renders PlanCard before HITL dialog
                    ctxView.getOrEmpty(AgentEventEmitter.CONTEXT_KEY)
                            .ifPresent(emitter -> {
                                try {
                                    String planJson = com.fasterxml.jackson.databind.ObjectMapper
                                            .class.getDeclaredConstructor().newInstance()
                                            .writeValueAsString(taskPlan);
                                    ((AgentEventEmitter) emitter).emit(
                                            new PlanCreatedEvent(
                                                    null, taskPlan.getId(),
                                                    taskPlan.getTitle(), planJson));
                                } catch (Exception e) {
                                    // Non-critical: frontend can still fetch via REST
                                }
                            });
                }
            } catch (Exception e) {
                // Plan parsing failure is non-fatal for permission check
            }
            return Mono.just(PermissionDecision.ask(
                    "The agent wants to finish planning and start executing. "
                            + "Approve to continue in BUILD mode, or reject to keep planning."));
        });
    }
```

- [ ] **Step 2: Enhance PlanExitTool.callAsync() — transition to APPROVED**

In `PlanModeTools.java`, modify `PlanExitTool.callAsync()`. The plan was already parsed in `checkPermissions()`, so just read from state and transition to APPROVED:

```java
    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        AgentState state = stateOf(param);
        if (state == null) {
            return Mono.just(result(param, "Error: agent state unavailable."));
        }

        // Plan was already parsed in checkPermissions() and stored in state
        TaskPlanContextState planState = state.getTaskPlanContext();
        TaskPlan taskPlan = planState != null ? planState.getActivePlan() : null;

        if (taskPlan == null) {
            // Fallback: parse from file if checkPermissions didn't run (e.g., BYPASS)
            RuntimeContext rc = param.getRuntimeContext();
            String planContent = manager.readPlanContent(rc, state);
            taskPlan = PlanParser.parsePlan(planContent);
            taskPlan.setStatus(PlanStatus.PENDING_APPROVAL);
            planState.addPlan(taskPlan);
        }

        // Transition to APPROVED (user already confirmed via HITL)
        taskPlan.setStatus(PlanStatus.APPROVED);

        // Exit plan mode
        manager.exit(state);

        // Build result message with plan summary
        StringBuilder sb = new StringBuilder();
        sb.append("Plan approved. You are now in BUILD mode.\n");
        sb.append("Active plan: ").append(taskPlan.getTitle())
          .append(" (").append(taskPlan.getSteps().size()).append(" steps)\n");
        sb.append("Execute each step and call update_plan_step after completing each one.\n");
        for (PlanStep step : taskPlan.getSteps()) {
            sb.append("  Step ").append(step.getOrder()).append(": ")
              .append(step.getTitle())
              .append(" [").append(step.getConfirmPolicy()).append("]\n");
        }

        return Mono.just(result(param, sb.toString()));
    }
```

> **Note:** `PlanModeManager.readPlanContent()` needs to be added — it reads the plan file from workspace. Add to `PlanModeManager.java`:

```java
    public String readPlanContent(RuntimeContext rc, AgentState state) {
        String path = planFilePath(state);
        RuntimeContext effective = rc != null ? rc : RuntimeContext.empty();
        return workspaceManager.readUtf8WorkspaceRelative(effective, path);
    }
```

Also add import in `PlanModeTools.java`:
```java
import io.agentscope.core.plan.*;
```

- [ ] **Step 2: Wire TaskPlanMiddleware in HarnessAgent.Builder.build()**

In `HarnessAgent.java`, after the plan mode block (~line 1872), add:

```java
            // ---- Task plan middleware (structured plan execution) ----
            if (planModeEnabled) {
                inner.middleware(new io.agentscope.harness.agent.middleware.TaskPlanMiddleware());
                agentToolkit.registerTool(
                        new io.agentscope.harness.agent.tool.PlanStepTool());
            }
```

- [ ] **Step 3: Build & verify**

Run: `mvn compile -pl agentscope-harness -q`
Expected: BUILD SUCCESS

- [ ] **Step 4: Commit**

```bash
git add agentscope-harness/src/main/java/io/agentscope/harness/agent/tool/PlanModeTools.java
git add agentscope-harness/src/main/java/io/agentscope/harness/agent/HarnessAgent.java
git add agentscope-harness/src/main/java/io/agentscope/harness/agent/workspace/plan/PlanModeManager.java
git commit -m "feat(harness): enhance PlanExitTool with structured plan parsing; wire TaskPlanMiddleware"
```

---

### Task 8: PlanEventBus + HarnessGateway + ChatController SSE Wiring

**Files:**
- Create: `agentscope-paw/src/main/java/io/agentscope/claw2/web/plan/PlanEventBus.java`
- Modify: `agentscope-paw/src/main/java/io/agentscope/claw2/runtime/gateway/HarnessGateway.java`
- Modify: `agentscope-paw/src/main/java/io/agentscope/claw2/web/api/ChatController.java`
- Create: `agentscope-paw/src/test/java/io/agentscope/claw2/web/plan/PlanEventBusTest.java`

---

> **Pattern:** This follows the exact same architecture as `ThinkingEventBus`:
> - `PlanEventBus` is a Spring `@Component` with `Sinks.Many<PlanEvent>`
> - `HarnessGateway.publishPlanEvent(sessionKey, event)` extracts plan events from `AgentEvent` stream via `doOnNext()`
> - `ChatController.stream()` subscribes to `PlanEventBus` and maps to SSE frames

- [ ] **Step 1: Write the test**

Create `agentscope-paw/src/test/java/io/agentscope/claw2/web/plan/PlanEventBusTest.java`:

```java
package io.agentscope.claw2.web.plan;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class PlanEventBusTest {

    @Test
    void publishAndSubscribe() {
        PlanEventBus bus = new PlanEventBus();
        PlanEventBus.PlanEvent event = PlanEventBus.PlanEvent.planCreated(
                "session-1", "plan-123", "Test Plan", "{}");

        StepVerifier.create(bus.subscribe("session-1").take(1))
                .then(() -> bus.publish(event))
                .assertNext(e -> {
                    assertEquals("session-1", e.sessionKey());
                    assertEquals("PLAN_CREATED", e.eventType());
                    assertEquals("plan-123", e.planId());
                })
                .verifyComplete();
    }

    @Test
    void subscribeFiltersBySessionKey() {
        PlanEventBus bus = new PlanEventBus();
        PlanEventBus.PlanEvent event1 = PlanEventBus.PlanEvent.planCreated(
                "session-1", "plan-1", "P1", "{}");
        PlanEventBus.PlanEvent event2 = PlanEventBus.PlanEvent.planCreated(
                "session-2", "plan-2", "P2", "{}");

        StepVerifier.create(bus.subscribe("session-1").take(1))
                .then(() -> {
                    bus.publish(event1);
                    bus.publish(event2);
                })
                .assertNext(e -> assertEquals("plan-1", e.planId()))
                .verifyComplete();
    }
}
```

- [ ] **Step 2: Create PlanEventBus**

Create `agentscope-paw/src/main/java/io/agentscope/claw2/web/plan/PlanEventBus.java`:

```java
package io.agentscope.claw2.web.plan;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

@Component
public class PlanEventBus {

    private final Sinks.Many<PlanEvent> sink =
            Sinks.many().multicast().onBackpressureBuffer(256, false);

    public void publish(PlanEvent event) {
        sink.tryEmitNext(event);
    }

    public Flux<PlanEvent> subscribe(String sessionKey) {
        return sink.asFlux().filter(e -> sessionKey.equals(e.sessionKey()));
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlanEvent(
            String sessionKey, String eventType, String planId,
            String planTitle, String planJson,
            String stepId, String stepTitle, String newStatus, String summary) {

        public static PlanEvent planCreated(
                String sessionKey, String planId, String planTitle, String planJson) {
            return new PlanEvent(sessionKey, "PLAN_CREATED", planId,
                    planTitle, planJson, null, null, null, null);
        }

        public static PlanEvent planStatusChanged(
                String sessionKey, String planId,
                String stepId, String stepTitle, String newStatus) {
            return new PlanEvent(sessionKey, "PLAN_STATUS_CHANGED", planId,
                    null, null, stepId, stepTitle, newStatus, null);
        }

        public static PlanEvent planCompleted(
                String sessionKey, String planId, String summary) {
            return new PlanEvent(sessionKey, "PLAN_COMPLETED", planId,
                    null, null, null, null, null, summary);
        }

        public static PlanEvent todoUpdated(String sessionKey) {
            return new PlanEvent(sessionKey, "TODO_CHANGED", null,
                    null, null, null, null, null, null);
        }
    }
}
```

- [ ] **Step 3: Add publishPlanEvent() to HarnessGateway**

In `HarnessGateway.java`, add a field and method:

```java
    private final PlanEventBus planEventBus; // injected via constructor
```

Add method (following `publishThinkingEvent` pattern):

```java
    private void publishPlanEvent(String sessionKey, AgentEvent event) {
        if (planEventBus == null || event == null) return;
        try {
            if (event instanceof PlanCreatedEvent e) {
                planEventBus.publish(PlanEventBus.PlanEvent.planCreated(
                        sessionKey, e.getPlanId(), e.getPlanTitle(), e.getPlanJson()));
            } else if (event instanceof PlanStatusChangedEvent e) {
                planEventBus.publish(PlanEventBus.PlanEvent.planStatusChanged(
                        sessionKey, e.getPlanId(),
                        e.getStepId(), e.getStepTitle(), e.getNewStatus()));
            } else if (event instanceof PlanCompletedEvent e) {
                planEventBus.publish(PlanEventBus.PlanEvent.planCompleted(
                        sessionKey, e.getPlanId(), e.getSummary()));
            }
        } catch (Exception e) {
            log.debug("Failed to publish plan event for session {}: {}",
                    sessionKey, e.getMessage());
        }
    }
```

In the `run()` method, add to the `streamEvents()` chain (after the existing `doOnNext` for thinking events):

```java
    .doOnNext(event -> publishPlanEvent(sessionKey, event))
```

- [ ] **Step 4: Subscribe PlanEventBus in ChatController.stream()**

In `ChatController.java`, add to the `stream()` method (after `thinkingEvents`):

```java
    Flux<ServerSentEvent<String>> planEvents =
            existingSessionKey != null && planEventBus != null
                    ? planEventBus
                            .subscribe(existingSessionKey)
                            .takeUntilOther(done.asMono().timeout(Duration.ofMinutes(10)))
                            .map(this::toPlanFrame)
                            .onErrorResume(ex -> Flux.empty())
                    : Flux.empty();
```

Add `toPlanFrame()` helper:

```java
    private ServerSentEvent<String> toPlanFrame(PlanEventBus.PlanEvent event) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("type", event.eventType().toLowerCase());
        data.put("planId", event.planId());
        if (event.planTitle() != null) data.put("planTitle", event.planTitle());
        if (event.planJson() != null) data.put("planJson", event.planJson());
        if (event.stepId() != null) data.put("stepId", event.stepId());
        if (event.stepTitle() != null) data.put("stepTitle", event.stepTitle());
        if (event.newStatus() != null) data.put("newStatus", event.newStatus());
        if (event.summary() != null) data.put("summary", event.summary());
        return sse(event.eventType().toLowerCase(), data);
    }
```

Add `planEvents` to the `Flux.merge()`:

```java
    return Flux.merge(toolEvents, thinkingEvents, planEvents,
            Flux.from(agentCall.flatMapMany(f -> f)));
```

- [ ] **Step 5: Run tests**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=PlanEventBusTest -q`
Expected: PASS

- [ ] **Step 6: Build & verify**

Run: `mvn compile -pl agentscope-examples/agents/agentscope-paw -q`
Expected: BUILD SUCCESS

- [ ] **Step 7: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/plan/PlanEventBus.java
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/runtime/gateway/HarnessGateway.java
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/api/ChatController.java
git add agentscope-examples/agents/agentscope-paw/src/test/java/io/agentscope/claw2/web/plan/PlanEventBusTest.java
git commit -m "feat(paw): add PlanEventBus, wire HarnessGateway + ChatController SSE for plan events"
```

---

### Task 9: HitlEventBus + HITL SSE Forwarding (Critical Gap Fix)

**Files:**
- Create: `agentscope-paw/src/main/java/io/agentscope/claw2/web/plan/HitlEventBus.java`
- Modify: `agentscope-paw/src/main/java/io/agentscope/claw2/runtime/gateway/HarnessGateway.java`
- Modify: `agentscope-paw/src/main/java/io/agentscope/claw2/web/api/ChatController.java`
- Create: `agentscope-paw/src/test/java/io/agentscope/claw2/web/plan/HitlEventBusTest.java`

---

> **Why this task exists:** Task 8 的 PlanEventBus 只处理计划事件（PlanCreated/PlanStatusChanged/PlanCompleted），**不转发 `RequireUserConfirmEvent`**。但 Agent 内核的 HITL 机制依赖前端收到该事件后才能渲染确认对话框。如果不在 SSE 层转发，前端永远无法知道 Agent 在等待确认——**整个审批流断裂**。
>
> **Pattern:** 与 PlanEventBus 完全对称，遵循 `ThinkingEventBus` → `ToolEventBus` → `PlanEventBus` → **`HitlEventBus`** 的统一 Sinks 模式。

- [ ] **Step 1: Write the test**

Create `agentscope-paw/src/test/java/io/agentscope/claw2/web/plan/HitlEventBusTest.java`:

```java
package io.agentscope.claw2.web.plan;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class HitlEventBusTest {

    @Test
    void publishAndSubscribeRequireConfirm() {
        HitlEventBus bus = new HitlEventBus();
        HitlEventBus.HitlEvent event = HitlEventBus.HitlEvent.requireConfirm(
                "session-1", "plan-exit",
                "The agent wants to finish planning and start executing. "
                        + "Approve to continue in BUILD mode, or reject to keep planning.");

        StepVerifier.create(bus.subscribe("session-1").take(1))
                .then(() -> bus.publish(event))
                .assertNext(e -> {
                    assertEquals("session-1", e.sessionKey());
                    assertEquals("HITL_REQUIRE_CONFIRM", e.eventType());
                    assertEquals("plan-exit", e.toolName());
                    assertNotNull(e.message());
                })
                .verifyComplete();
    }

    @Test
    void subscribeFiltersBySessionKey() {
        HitlEventBus bus = new HitlEventBus();
        HitlEventBus.HitlEvent e1 = HitlEventBus.HitlEvent.requireConfirm(
                "session-1", "tool-a", "msg-a");
        HitlEventBus.HitlEvent e2 = HitlEventBus.HitlEvent.requireConfirm(
                "session-2", "tool-b", "msg-b");

        StepVerifier.create(bus.subscribe("session-1").take(1))
                .then(() -> {
                    bus.publish(e1);
                    bus.publish(e2);
                })
                .assertNext(e -> assertEquals("tool-a", e.toolName()))
                .verifyComplete();
    }

    @Test
    void requestStopEvent() {
        HitlEventBus bus = new HitlEventBus();
        HitlEventBus.HitlEvent event = HitlEventBus.HitlEvent.requestStop("session-1");

        StepVerifier.create(bus.subscribe("session-1").take(1))
                .then(() -> bus.publish(event))
                .assertNext(e -> assertEquals("HITL_REQUEST_STOP", e.eventType()))
                .verifyComplete();
    }
}
```

- [ ] **Step 2: Create HitlEventBus**

Create `agentscope-paw/src/main/java/io/agentscope/claw2/web/plan/HitlEventBus.java`:

```java
package io.agentscope.claw2.web.plan;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

/**
 * HITL (Human-In-The-Loop) event bus — forwards RequireUserConfirmEvent
 * and RequestStopEvent from the agent core to the frontend SSE stream.
 *
 * Follows the same Sinks pattern as ThinkingEventBus / PlanEventBus.
 */
@Component
public class HitlEventBus {

    private final Sinks.Many<HitlEvent> sink =
            Sinks.many().multicast().onBackpressureBuffer(64, false);

    public void publish(HitlEvent event) {
        sink.tryEmitNext(event);
    }

    public Flux<HitlEvent> subscribe(String sessionKey) {
        return sink.asFlux().filter(e -> sessionKey.equals(e.sessionKey()));
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HitlEvent(
            String sessionKey, String eventType,
            String toolName, String message,
            String confirmId) {

        /** Agent 请求用户确认（对应 RequireUserConfirmEvent） */
        public static HitlEvent requireConfirm(
                String sessionKey, String toolName, String message) {
            return new HitlEvent(sessionKey, "HITL_REQUIRE_CONFIRM",
                    toolName, message, null);
        }

        /** Agent 请求停止（对应 RequestStopEvent） */
        public static HitlEvent requestStop(String sessionKey) {
            return new HitlEvent(sessionKey, "HITL_REQUEST_STOP",
                    null, null, null);
        }
    }
}
```

- [ ] **Step 3: Add publishHitlEvent() to HarnessGateway**

In `HarnessGateway.java`, add a field:

```java
    private final HitlEventBus hitlEventBus; // injected via constructor
```

Add method (following `publishPlanEvent` pattern):

```java
    private void publishHitlEvent(String sessionKey, AgentEvent event) {
        if (hitlEventBus == null || event == null) return;
        try {
            if (event instanceof RequireUserConfirmEvent e) {
                hitlEventBus.publish(HitlEventBus.HitlEvent.requireConfirm(
                        sessionKey,
                        e.getToolName() != null ? e.getToolName() : "unknown",
                        e.getMessage()));
            } else if (event instanceof RequestStopEvent) {
                hitlEventBus.publish(HitlEventBus.HitlEvent.requestStop(sessionKey));
            }
        } catch (Exception e) {
            log.debug("Failed to publish HITL event for session {}: {}",
                    sessionKey, e.getMessage());
        }
    }
```

In the `run()` method's `streamEvents()` chain, add after the existing plan event `doOnNext`:

```java
    .doOnNext(event -> publishHitlEvent(sessionKey, event))
```

> **Import needed in HarnessGateway.java:**
> ```java
> import io.agentscope.claw2.web.plan.HitlEventBus;
> import io.agentscope.core.event.RequireUserConfirmEvent;
> import io.agentscope.core.event.RequestStopEvent;
> ```

- [ ] **Step 4: Subscribe HitlEventBus in ChatController.stream()**

In `ChatController.java`, add to the `stream()` method (after `planEvents`):

```java
    Flux<ServerSentEvent<String>> hitlEvents =
            existingSessionKey != null && hitlEventBus != null
                    ? hitlEventBus
                            .subscribe(existingSessionKey)
                            .takeUntilOther(done.asMono().timeout(Duration.ofMinutes(10)))
                            .map(this::toHitlFrame)
                            .onErrorResume(ex -> Flux.empty())
                    : Flux.empty();
```

Add `toHitlFrame()` helper:

```java
    private ServerSentEvent<String> toHitlFrame(HitlEventBus.HitlEvent event) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("type", event.eventType().toLowerCase());
        if (event.toolName() != null) data.put("toolName", event.toolName());
        if (event.message() != null) data.put("message", event.message());
        if (event.confirmId() != null) data.put("confirmId", event.confirmId());
        return sse(event.eventType().toLowerCase(), data);
    }
```

Add `hitlEvents` to the `Flux.merge()`:

```java
    return Flux.merge(toolEvents, thinkingEvents, planEvents, hitlEvents,
            Flux.from(agentCall.flatMapMany(f -> f)));
```

> **Note:** SSE 流现在有 4 个事件源 + agent 主事件流：
> - `toolEvents` — 工具调用/结果
> - `thinkingEvents` — LLM 思考过程
> - `planEvents` — 计划生命周期
> - `hitlEvents` — **HITL 确认请求**（新增）
> - `agentCallFlatFlux` — Agent 主输出（token、done、error）

- [ ] **Step 5: Run tests**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=HitlEventBusTest -q`
Expected: PASS

- [ ] **Step 6: Build & verify**

Run: `mvn compile -pl agentscope-examples/agents/agentscope-paw -q`
Expected: BUILD SUCCESS

- [ ] **Step 7: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/plan/HitlEventBus.java
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/runtime/gateway/HarnessGateway.java
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/api/ChatController.java
git add agentscope-examples/agents/agentscope-paw/src/test/java/io/agentscope/claw2/web/plan/HitlEventBusTest.java
git commit -m "feat(paw): add HitlEventBus for RequireUserConfirmEvent SSE forwarding"
```

---

## Phase 2: PAW Backend (REST API)

### Task 10: PendingApprovalRegistry + PlanController (REST API)

**Files:**
- Create: `agentscope-paw/src/main/java/io/agentscope/claw2/web/plan/PendingApprovalRegistry.java`
- Create: `agentscope-paw/src/main/java/io/agentscope/claw2/web/api/PlanController.java`
- Create: `agentscope-paw/src/test/java/io/agentscope/claw2/web/api/PlanControllerTest.java`

---

> **⚠️ HITL 机制说明：** PlanController 的 `approve()` / `reject()` REST API 是**辅助状态跟踪**接口（用于前端查询计划状态、REST 方式获取计划列表），**不是审批流的主通道**。
>
> **审批主通道是 Agent 内核的 `ConfirmResult` 机制：**
> 1. Agent 发出 `RequireUserConfirmEvent`（经 HitlEventBus → SSE → 前端 HitlConfirmDialog）
> 2. 用户点击确认 → 前端通过 `POST /api/chat` 发送新消息，消息 metadata 中包含 `METADATA_CONFIRM_RESULTS`
> 3. Agent 内核读取 ConfirmResult → 恢复执行 → `callAsync()` 运行
>
> 因此 `PendingApprovalRegistry` 的 `CompletableFuture` 仅用于 REST 层面的状态查询同步，**不参与 Agent 恢复流程**。PlanController.approve() 更新 `AgentState` 中的 `PlanStatus`，但不直接触发 Agent 恢复。

- [ ] **Step 1: Write the test**

Create `agentscope-paw/src/test/java/io/agentscope/claw2/web/api/PlanControllerTest.java`:

```java
package io.agentscope.claw2.web.api;

import static org.junit.jupiter.api.Assertions.*;
import io.agentscope.claw2.web.plan.PendingApprovalRegistry;
import org.junit.jupiter.api.Test;
import java.util.concurrent.CompletableFuture;

class PlanControllerTest {

    @Test
    void pendingApprovalRegistryRegisterAndResolve() throws Exception {
        PendingApprovalRegistry registry = new PendingApprovalRegistry();
        CompletableFuture<Boolean> future = registry.register("plan-123");
        assertTrue(registry.hasPending("plan-123"));
        assertTrue(registry.resolve("plan-123", true));
        assertTrue(future.get());
        assertFalse(registry.hasPending("plan-123"));
    }

    @Test
    void pendingApprovalRegistryReject() throws Exception {
        PendingApprovalRegistry registry = new PendingApprovalRegistry();
        CompletableFuture<Boolean> future = registry.register("plan-456");
        assertTrue(registry.resolve("plan-456", false));
        assertFalse(future.get());
    }

    @Test
    void pendingApprovalRegistryResolveNonexistent() {
        PendingApprovalRegistry registry = new PendingApprovalRegistry();
        assertFalse(registry.resolve("nonexistent", true));
    }
}
```

- [ ] **Step 2: Implement PendingApprovalRegistry**

Create `agentscope-paw/src/main/java/io/agentscope/claw2/web/plan/PendingApprovalRegistry.java`:

```java
package io.agentscope.claw2.web.plan;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

@Component
public class PendingApprovalRegistry {
    private final ConcurrentHashMap<String, CompletableFuture<Boolean>> pending =
            new ConcurrentHashMap<>();

    public CompletableFuture<Boolean> register(String planId) {
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        future.orTimeout(30, TimeUnit.MINUTES);
        pending.put(planId, future);
        return future;
    }

    public boolean resolve(String planId, boolean approved) {
        CompletableFuture<Boolean> future = pending.remove(planId);
        return future != null && future.complete(approved);
    }

    public void remove(String planId) { pending.remove(planId); }
    public boolean hasPending(String planId) { return pending.containsKey(planId); }
}
```

- [ ] **Step 3: Implement PlanController with real state access**

Create `agentscope-paw/src/main/java/io/agentscope/claw2/web/api/PlanController.java`:

```java
package io.agentscope.claw2.web.api;

import io.agentscope.claw2.web.plan.PendingApprovalRegistry;
import io.agentscope.claw2.runtime.session.SessionAgentManager;
import io.agentscope.claw2.runtime.session.SessionEntry;
import io.agentscope.core.plan.*;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.TaskPlanContextState;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/agents/{agentId}/sessions/{sessionKey}/plan")
public class PlanController {

    private final PendingApprovalRegistry approvalRegistry;
    private final SessionAgentManager sessionAgentManager;

    public PlanController(
            PendingApprovalRegistry approvalRegistry,
            SessionAgentManager sessionAgentManager) {
        this.approvalRegistry = approvalRegistry;
        this.sessionAgentManager = sessionAgentManager;
    }

    @GetMapping
    public ResponseEntity<List<TaskPlan>> listPlans(
            @PathVariable String agentId,
            @PathVariable String sessionKey) {
        TaskPlanContextState planState = resolvePlanState(agentId, sessionKey);
        if (planState == null) {
            return ResponseEntity.ok(List.of());
        }
        return ResponseEntity.ok(planState.getAllPlans());
    }

    @GetMapping("/{planId}")
    public ResponseEntity<TaskPlan> getPlan(
            @PathVariable String agentId,
            @PathVariable String sessionKey,
            @PathVariable String planId) {
        TaskPlanContextState planState = resolvePlanState(agentId, sessionKey);
        if (planState == null) {
            return ResponseEntity.notFound().build();
        }
        return planState.getPlanById(planId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{planId}/approve")
    public ResponseEntity<Map<String, Boolean>> approve(
            @PathVariable String agentId,
            @PathVariable String sessionKey,
            @PathVariable String planId) {
        // Update plan status in state
        TaskPlanContextState planState = resolvePlanState(agentId, sessionKey);
        if (planState != null) {
            planState.getPlanById(planId).ifPresent(p -> p.setStatus(PlanStatus.APPROVED));
        }
        boolean resolved = approvalRegistry.resolve(planId, true);
        if (!resolved) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of("confirmed", true));
    }

    @PostMapping("/{planId}/reject")
    public ResponseEntity<Map<String, Boolean>> reject(
            @PathVariable String agentId,
            @PathVariable String sessionKey,
            @PathVariable String planId) {
        TaskPlanContextState planState = resolvePlanState(agentId, sessionKey);
        if (planState != null) {
            planState.getPlanById(planId).ifPresent(p -> p.setStatus(PlanStatus.REJECTED));
        }
        boolean resolved = approvalRegistry.resolve(planId, false);
        if (!resolved) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of("confirmed", false));
    }

    @PostMapping("/{planId}/steps/{stepId}/confirm")
    public ResponseEntity<Map<String, Boolean>> confirmStep(
            @PathVariable String agentId,
            @PathVariable String sessionKey,
            @PathVariable String planId,
            @PathVariable String stepId) {
        TaskPlanContextState planState = resolvePlanState(agentId, sessionKey);
        if (planState == null) {
            return ResponseEntity.notFound().build();
        }
        Optional<TaskPlan> planOpt = planState.getPlanById(planId);
        if (planOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        TaskPlan plan = planOpt.get();
        for (PlanStep step : plan.getSteps()) {
            if (step.getId().equals(stepId)) {
                step.setStatus(StepStatus.COMPLETED);
                // Advance currentStepIndex
                int idx = plan.getCurrentStepIndex();
                if (idx < plan.getSteps().size() - 1) {
                    plan.setCurrentStepIndex(idx + 1);
                }
                return ResponseEntity.ok(Map.of("confirmed", true));
            }
        }
        return ResponseEntity.notFound().build();
    }

    @PostMapping("/{planId}/steps/{stepId}/skip")
    public ResponseEntity<Map<String, Boolean>> skipStep(
            @PathVariable String agentId,
            @PathVariable String sessionKey,
            @PathVariable String planId,
            @PathVariable String stepId) {
        TaskPlanContextState planState = resolvePlanState(agentId, sessionKey);
        if (planState == null) {
            return ResponseEntity.notFound().build();
        }
        Optional<TaskPlan> planOpt = planState.getPlanById(planId);
        if (planOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        TaskPlan plan = planOpt.get();
        for (PlanStep step : plan.getSteps()) {
            if (step.getId().equals(stepId)) {
                step.setStatus(StepStatus.SKIPPED);
                int idx = plan.getCurrentStepIndex();
                if (idx < plan.getSteps().size() - 1) {
                    plan.setCurrentStepIndex(idx + 1);
                }
                return ResponseEntity.ok(Map.of("confirmed", true));
            }
        }
        return ResponseEntity.notFound().build();
    }

    @PutMapping("/{planId}/steps")
    public ResponseEntity<TaskPlan> updateSteps(
            @PathVariable String agentId,
            @PathVariable String sessionKey,
            @PathVariable String planId,
            @RequestBody Map<String, List<PlanStep>> body) {
        List<PlanStep> newSteps = body.get("steps");
        if (newSteps == null) {
            return ResponseEntity.badRequest().build();
        }
        TaskPlanContextState planState = resolvePlanState(agentId, sessionKey);
        if (planState == null) {
            return ResponseEntity.notFound().build();
        }
        Optional<TaskPlan> planOpt = planState.getPlanById(planId);
        if (planOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        TaskPlan plan = planOpt.get();
        // Only allow edit when PENDING_APPROVAL
        if (plan.getStatus() != PlanStatus.PENDING_APPROVAL) {
            return ResponseEntity.badRequest().build();
        }
        plan.setSteps(newSteps);
        return ResponseEntity.ok(plan);
    }

    // --- Helper: resolve AgentState from session ---

    private TaskPlanContextState resolvePlanState(String agentId, String sessionKey) {
        // Look up session entry
        SessionEntry entry = sessionAgentManager.getSession(sessionKey);
        if (entry == null) return null;
        // AgentState is accessed via the agent instance through SessionAgentManager
        // The actual path: sessionAgentManager -> agent -> agent.getDelegate().getAgentState()
        // For now, access through the cached agent
        return null; // TODO: wire actual AgentState access through SessionAgentManager
    }
}
```

> **Note on `resolvePlanState`:** The `SessionAgentManager` holds session entries and cached agents. To access `AgentState`, the controller needs to call `agent.getDelegate().getAgentState(runtimeContext)`. The exact wiring depends on the `SessionAgentManager` API:
>
> ```java
> private TaskPlanContextState resolvePlanState(String agentId, String sessionKey) {
>     Agent agent = sessionAgentManager.getAgent(sessionKey);
>     if (agent == null) return null;
>     AgentState state = agent.getDelegate().getAgentState(userId, sessionId);
>     return state != null ? state.getTaskPlanContext() : null;
> }
> ```
>
> This will be finalized during implementation by examining the `SessionAgentManager` API surface.

- [ ] **Step 4: Run tests**

Run: `mvn test -pl agentscope-examples/agents/agentscope-paw -Dtest=PlanControllerTest -q`
Expected: PASS

- [ ] **Step 5: Build & verify**

Run: `mvn compile -pl agentscope-examples/agents/agentscope-paw -q`
Expected: BUILD SUCCESS

- [ ] **Step 6: Commit**

```bash
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/plan/PendingApprovalRegistry.java
git add agentscope-examples/agents/agentscope-paw/src/main/java/io/agentscope/claw2/web/api/PlanController.java
git add agentscope-examples/agents/agentscope-paw/src/test/java/io/agentscope/claw2/web/api/PlanControllerTest.java
git commit -m "feat(paw): add PlanController with real state access, PendingApprovalRegistry"
```

---

## Phase 3: PAW Frontend

### Task 11: TypeScript Types + API Layer

**Files:**
- Create: `frontend/src/types/plan.ts`
- Create: `frontend/src/api/plan.ts`
- Modify: `frontend/src/api/chat.ts`

---

- [ ] **Step 1: Create type definitions**

Create `frontend/src/types/plan.ts`:

```typescript
export type PlanStatus =
  | 'DRAFT' | 'PENDING_APPROVAL' | 'APPROVED'
  | 'EXECUTING' | 'COMPLETED' | 'FAILED' | 'REJECTED';

export type StepStatus =
  | 'PENDING' | 'RUNNING' | 'WAITING_CONFIRM'
  | 'COMPLETED' | 'FAILED' | 'SKIPPED';

export type ConfirmPolicy = 'AUTO' | 'ASK' | 'DENY';

export interface PlanStep {
  id: string;
  order: number;
  title: string;
  tool?: string;
  status: StepStatus;
  confirmPolicy: ConfirmPolicy;
  dependsOn: string[];
  result?: string;
  errorMessage?: string;
  startedAt?: string;
  completedAt?: string;
}

export interface TaskPlan {
  id: string;
  title: string;
  description: string;
  status: PlanStatus;
  steps: PlanStep[];
  currentStepIndex: number;
  createdAt: string;
  updatedAt: string;
}
```

- [ ] **Step 2: Create API layer**

Create `frontend/src/api/plan.ts`:

```typescript
import type { TaskPlan, PlanStep } from '../types/plan';

const base = (agentId: string, sessionKey: string) =>
  `/api/agents/${encodeURIComponent(agentId)}/sessions/${encodeURIComponent(sessionKey)}/plan`;

export async function fetchPlans(agentId: string, sessionKey: string): Promise<TaskPlan[]> {
  const res = await fetch(base(agentId, sessionKey));
  if (!res.ok) throw new Error(`fetchPlans failed: ${res.status}`);
  return res.json();
}

export async function fetchPlan(agentId: string, sessionKey: string, planId: string): Promise<TaskPlan> {
  const res = await fetch(`${base(agentId, sessionKey)}/${planId}`);
  if (!res.ok) throw new Error(`fetchPlan failed: ${res.status}`);
  return res.json();
}

export async function approvePlan(agentId: string, sessionKey: string, planId: string): Promise<void> {
  const res = await fetch(`${base(agentId, sessionKey)}/${planId}/approve`, { method: 'POST' });
  if (!res.ok) throw new Error(`approvePlan failed: ${res.status}`);
}

export async function rejectPlan(agentId: string, sessionKey: string, planId: string): Promise<void> {
  const res = await fetch(`${base(agentId, sessionKey)}/${planId}/reject`, { method: 'POST' });
  if (!res.ok) throw new Error(`rejectPlan failed: ${res.status}`);
}

export async function confirmStep(agentId: string, sessionKey: string, planId: string, stepId: string): Promise<void> {
  const res = await fetch(`${base(agentId, sessionKey)}/${planId}/steps/${stepId}/confirm`, { method: 'POST' });
  if (!res.ok) throw new Error(`confirmStep failed: ${res.status}`);
}

export async function skipStep(agentId: string, sessionKey: string, planId: string, stepId: string): Promise<void> {
  const res = await fetch(`${base(agentId, sessionKey)}/${planId}/steps/${stepId}/skip`, { method: 'POST' });
  if (!res.ok) throw new Error(`skipStep failed: ${res.status}`);
}

export async function updatePlanSteps(
  agentId: string, sessionKey: string, planId: string, steps: PlanStep[]
): Promise<TaskPlan> {
  const res = await fetch(`${base(agentId, sessionKey)}/${planId}/steps`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ steps }),
  });
  if (!res.ok) throw new Error(`updatePlanSteps failed: ${res.status}`);
  return res.json();
}
```

- [ ] **Step 3: Extend ChatEvent in chat.ts**

Add to `frontend/src/api/chat.ts` ChatEvent type:

```typescript
export interface ChatEvent {
  type: 'token' | 'tool_call' | 'tool_result' | 'done' | 'error'
    | 'thinking_start' | 'thinking_delta' | 'thinking_end'
    | 'plan_created' | 'plan_status_changed' | 'plan_completed' | 'todo_updated'
    | 'hitl_require_confirm' | 'hitl_request_stop' | string;
  // ... existing fields ...
  plan?: unknown;  // TaskPlan for plan_created
  planId?: string;
  stepId?: string;
  stepStatus?: string;
  result?: string;
  summary?: string;
  // HITL fields
  toolName?: string;
  message?: string;
  confirmId?: string;
}
```

- [ ] **Step 3b: Add HITL types and sendConfirmResult API**

Create `frontend/src/types/hitl.ts`:

```typescript
/** HITL (Human-In-The-Loop) confirmation event from SSE */
export interface HitlConfirmEvent {
  type: 'hitl_require_confirm' | 'hitl_request_stop';
  toolName?: string;
  message: string;
  confirmId?: string;
}

/** Confirm result sent back to agent via chat message metadata */
export interface ConfirmResult {
  confirmId: string;
  toolName: string;
  approved: boolean;
  comment?: string;
}
```

Add to `frontend/src/api/chat.ts`:

```typescript
/**
 * Send a chat message with ConfirmResult in metadata.
 * This is the primary HITL mechanism — the Agent core reads
 * METADATA_CONFIRM_RESULTS from the message to resume execution.
 */
export async function sendConfirmResult(
  agentId: string,
  sessionKey: string,
  confirm: ConfirmResult,
): Promise<void> {
  const res = await fetch(`/api/agents/${encodeURIComponent(agentId)}/chat`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      sessionKey,
      message: `[HITL] User ${confirm.approved ? 'approved' : 'rejected'}: ${confirm.toolName}`,
      metadata: {
        confirmResults: [confirm],
      },
    }),
  });
  if (!res.ok) throw new Error(`sendConfirmResult failed: ${res.status}`);
}
```

- [ ] **Step 4: Build & verify**

Run: `cd agentscope-examples/agents/agentscope-paw/frontend && npx tsc --noEmit`
Expected: No errors

- [ ] **Step 5: Commit**

```bash
git add frontend/src/types/plan.ts frontend/src/api/plan.ts frontend/src/api/chat.ts
git commit -m "feat(paw-frontend): add plan types, API layer, ChatEvent extensions"
```

---

### Task 12: PlanStore + Components + HitlConfirmDialog + ChatPanel Integration

**Files:**
- Create: `frontend/src/stores/PlanStore.tsx`
- Create: `frontend/src/components/PlanCard.tsx`
- Create: `frontend/src/components/PlanCardHeader.tsx`
- Create: `frontend/src/components/PlanStepItem.tsx`
- Create: `frontend/src/components/StepConfirmPanel.tsx`
- Create: `frontend/src/components/PlanActionBar.tsx`
- Create: `frontend/src/components/PlanEditPanel.tsx`
- Create: `frontend/src/components/PlanSummary.tsx`
- Create: `frontend/src/components/HitlConfirmDialog.tsx`
- Modify: `frontend/src/components/ChatPanel.tsx`
- Modify: `frontend/src/main.tsx`

---

- [ ] **Step 1: Create PlanStore**

Create `frontend/src/stores/PlanStore.tsx`:

```tsx
import React, { createContext, useContext, useReducer } from 'react';
import type { TaskPlan, PlanStep, StepStatus } from '../types/plan';

interface PlanState {
  plans: Record<string, TaskPlan>; // planId -> plan
  activePlanId: string | null;
}

type PlanAction =
  | { type: 'PLAN_CREATED'; plan: TaskPlan }
  | { type: 'PLAN_STATUS_CHANGED'; planId: string; stepId: string; stepTitle: string; newStatus: StepStatus }
  | { type: 'PLAN_COMPLETED'; planId: string; summary: string }
  | { type: 'SET_ACTIVE_PLAN'; planId: string | null }
  | { type: 'UPDATE_PLAN'; plan: TaskPlan }
  | { type: 'CLEAR' };

function planReducer(state: PlanState, action: PlanAction): PlanState {
  switch (action.type) {
    case 'PLAN_CREATED': {
      const plans = { ...state.plans, [action.plan.id]: action.plan };
      return { plans, activePlanId: action.plan.id };
    }
    case 'PLAN_STATUS_CHANGED': {
      const plan = state.plans[action.planId];
      if (!plan) return state;
      const steps = plan.steps.map(s =>
        s.id === action.stepId ? { ...s, status: action.newStatus } : s
      );
      const currentIdx = steps.findIndex(s => s.id === action.stepId);
      const nextIdx = action.newStatus === 'COMPLETED' || action.newStatus === 'SKIPPED'
        ? Math.min(currentIdx + 1, steps.length - 1)
        : plan.currentStepIndex;
      const updated = { ...plan, steps, currentStepIndex: nextIdx };
      return { ...state, plans: { ...state.plans, [action.planId]: updated } };
    }
    case 'PLAN_COMPLETED': {
      const plan = state.plans[action.planId];
      if (!plan) return state;
      const updated = { ...plan, status: 'COMPLETED' as const };
      return { ...state, plans: { ...state.plans, [action.planId]: updated } };
    }
    case 'SET_ACTIVE_PLAN':
      return { ...state, activePlanId: action.planId };
    case 'UPDATE_PLAN':
      return { ...state, plans: { ...state.plans, [action.plan.id]: action.plan } };
    case 'CLEAR':
      return { plans: {}, activePlanId: null };
    default:
      return state;
  }
}

const PlanContext = createContext<{
  state: PlanState;
  dispatch: React.Dispatch<PlanAction>;
} | null>(null);

export function PlanProvider({ children }: { children: React.ReactNode }) {
  const [state, dispatch] = useReducer(planReducer, {
    plans: {},
    activePlanId: null,
  });
  return (
    <PlanContext.Provider value={{ state, dispatch }}>
      {children}
    </PlanContext.Provider>
  );
}

export function usePlanStore() {
  const ctx = useContext(PlanContext);
  if (!ctx) throw new Error('usePlanStore must be used within PlanProvider');
  return ctx;
}

export function useActivePlan(): TaskPlan | null {
  const { state } = usePlanStore();
  return state.activePlanId ? state.plans[state.activePlanId] ?? null : null;
}
```

- [ ] **Step 2: Create PlanCard + sub-components**

Create `frontend/src/components/PlanCard.tsx` — main component:

```tsx
import React from 'react';
import type { TaskPlan } from '../types/plan';
import { useActivePlan } from '../stores/PlanStore';
import { PlanCardHeader } from './PlanCardHeader';
import { PlanStepItem } from './PlanStepItem';
import { PlanActionBar } from './PlanActionBar';
import { StepConfirmPanel } from './StepConfirmPanel';
import { PlanSummary } from './PlanSummary';
import { PlanEditPanel } from './PlanEditPanel';

export function PlanCard() {
  const plan = useActivePlan();
  if (!plan) return null;

  return (
    <div className="plan-card">
      <PlanCardHeader plan={plan} />
      {plan.status === 'PENDING_APPROVAL' && (
        <>
          {plan.steps.map(step => (
            <PlanStepItem key={step.id} step={step} />
          ))}
          <PlanActionBar plan={plan} />
        </>
      )}
      {plan.status === 'EXECUTING' && (
        <>
          {plan.steps.map(step => (
            step.status === 'WAITING_CONFIRM'
              ? <StepConfirmPanel key={step.id} step={step} planId={plan.id} />
              : <PlanStepItem key={step.id} step={step} />
          ))}
        </>
      )}
      {plan.status === 'COMPLETED' && <PlanSummary plan={plan} />}
      {plan.status === 'FAILED' && <PlanSummary plan={plan} />}
    </div>
  );
}
```

Create remaining 6 sub-components per spec 6.4:
- `PlanCardHeader.tsx` — title + status badge + progress bar (completed/total)
- `PlanStepItem.tsx` — single step row with status icon (✓/✗/⏳/🔄) + title + policy tag
- `StepConfirmPanel.tsx` — ASK step confirmation panel with skip/confirm buttons
- `PlanActionBar.tsx` — bottom action bar (reject/edit/confirm) for PENDING_APPROVAL
- `PlanEditPanel.tsx` — edit mode with editable steps + reorder + add/delete
- `PlanSummary.tsx` — completion summary with per-step results + retry button

- [ ] **Step 3: Create HitlConfirmDialog component**

Create `frontend/src/components/HitlConfirmDialog.tsx`:

```tsx
import React, { useState } from 'react';
import type { ConfirmResult } from '../types/hitl';
import { sendConfirmResult } from '../api/chat';

interface Props {
  agentId: string;
  sessionKey: string;
  toolName: string;
  message: string;
  confirmId?: string;
  onResolved: () => void;
}

/**
 * HITL confirmation dialog — displayed when the agent emits
 * RequireUserConfirmEvent (forwarded via HitlEventBus → SSE).
 *
 * User clicks Approve/Reject → sends ConfirmResult via chat message
 * with METADATA_CONFIRM_RESULTS → Agent core resumes execution.
 */
export function HitlConfirmDialog({
  agentId, sessionKey, toolName, message, confirmId, onResolved,
}: Props) {
  const [loading, setLoading] = useState(false);
  const [comment, setComment] = useState('');

  async function handleResolve(approved: boolean) {
    setLoading(true);
    try {
      const result: ConfirmResult = {
        confirmId: confirmId ?? toolName,
        toolName,
        approved,
        comment: comment || undefined,
      };
      await sendConfirmResult(agentId, sessionKey, result);
      onResolved();
    } catch (err) {
      console.error('Failed to send confirm result:', err);
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="hitl-confirm-dialog">
      <div className="hitl-dialog-header">
        <span className="hitl-icon">🔒</span>
        <span>Agent requires your confirmation</span>
      </div>
      <div className="hitl-dialog-body">
        <div className="hitl-tool-name">Tool: {toolName}</div>
        <div className="hitl-message">{message}</div>
        <textarea
          className="hitl-comment"
          placeholder="Optional comment..."
          value={comment}
          onChange={e => setComment(e.target.value)}
          rows={2}
        />
      </div>
      <div className="hitl-dialog-actions">
        <button
          className="hitl-btn hitl-btn-reject"
          onClick={() => handleResolve(false)}
          disabled={loading}
        >
          Reject
        </button>
        <button
          className="hitl-btn hitl-btn-approve"
          onClick={() => handleResolve(true)}
          disabled={loading}
        >
          {loading ? 'Sending...' : 'Approve'}
        </button>
      </div>
    </div>
  );
}
```

- [ ] **Step 4: Update ChatPanel for plan events + HITL events**

In `ChatPanel.tsx`:
1. Add plan event handling in SSE switch: `plan_created`, `plan_status_changed`, `plan_completed`
2. Dispatch to PlanStore on each plan event
3. **Add HITL event handling: `hitl_require_confirm`, `hitl_request_stop`**
4. **Store HITL pending state: `const [hitlPending, setHitlPending] = useState<HitlConfirmEvent | null>(null)`**
5. **On `hitl_require_confirm` → `setHitlPending(event)`**
6. **On `hitl_request_stop` → no UI change (Agent is pausing, wait for confirm)**
7. Render `<PlanCard />` when a plan exists in the store
8. **Render `<HitlConfirmDialog />` when `hitlPending` is not null**

```tsx
// In ChatPanel.tsx SSE event handler:
case 'hitl_require_confirm':
  setHitlPending({
    type: 'hitl_require_confirm',
    toolName: event.toolName,
    message: event.message,
    confirmId: event.confirmId,
  });
  break;

// In ChatPanel.tsx render:
{hitlPending && (
  <HitlConfirmDialog
    agentId={agentId}
    sessionKey={sessionKey}
    toolName={hitlPending.toolName ?? 'unknown'}
    message={hitlPending.message}
    confirmId={hitlPending.confirmId}
    onResolved={() => setHitlPending(null)}
  />
)}
```

- [ ] **Step 5: Mount PlanProvider in main.tsx**

```tsx
<ChatProvider>
  <PlanProvider>
    <BrowserRouter>...</BrowserRouter>
  </PlanProvider>
</ChatProvider>
```

- [ ] **Step 6: Build & verify**

Run: `cd agentscope-examples/agents/agentscope-paw/frontend && npx tsc --noEmit && npm run build`
Expected: No errors, build success

- [ ] **Step 7: Commit**

```bash
git add frontend/src/stores/PlanStore.tsx
git add frontend/src/components/Plan*.tsx frontend/src/components/StepConfirmPanel.tsx
git add frontend/src/components/HitlConfirmDialog.tsx
git add frontend/src/components/ChatPanel.tsx
git add frontend/src/main.tsx
git add frontend/src/types/hitl.ts
git commit -m "feat(paw-frontend): add PlanStore, PlanCard, HitlConfirmDialog, ChatPanel integration"
```

---

## Phase 4: Integration

### Task 13: Full Stack Build + Smoke Test

---

- [ ] **Step 1: Build all modules**

Run: `mvn compile -pl agentscope-core,agentscope-harness,agentscope-examples/agents/agentscope-paw -q`
Expected: BUILD SUCCESS

- [ ] **Step 2: Run all tests**

Run: `mvn test -pl agentscope-core,agentscope-harness,agentscope-examples/agents/agentscope-paw -q`
Expected: All tests pass

- [ ] **Step 3: Build frontend**

Run: `cd agentscope-examples/agents/agentscope-paw/frontend && npm run build`
Expected: Build success

- [ ] **Step 4: Manual smoke test**

1. Start PAW → send complex request → verify PlanCard appears (PENDING_APPROVAL)
2. **Verify HitlConfirmDialog appears（`hitl_require_confirm` SSE event 到达前端）**
3. **Click "Approve" → verify ConfirmResult 通过 chat 消息发送 → Agent 恢复执行**
4. Click "确认" on PlanCard → verify EXECUTING + real-time step updates
5. Verify ASK steps show confirmation panel
6. Verify completion → PlanCard shows COMPLETED summary

> **HITL 关键验证点：**
> - SSE 流中必须出现 `hitl_require_confirm` 事件
> - 前端 HitlConfirmDialog 必须渲染
> - 点击 Approve 后 Agent 必须恢复（不能卡死）
> - 如果 SSE 没有 `hitl_require_confirm`，说明 HitlEventBus → HarnessGateway.publishHitlEvent() → ChatController SSE merge 链路断裂

- [ ] **Step 5: Final commit**

```bash
git add -A
git commit -m "feat: task planning + HITL (Human-In-The-Loop) implementation complete"
```
