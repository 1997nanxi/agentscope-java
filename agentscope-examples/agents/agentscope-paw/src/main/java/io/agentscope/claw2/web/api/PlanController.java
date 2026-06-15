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
package io.agentscope.claw2.web.api;

import io.agentscope.claw2.runtime.ClawBootstrap;
import io.agentscope.claw2.runtime.gateway.HarnessGateway;
import io.agentscope.claw2.runtime.session.SessionAgentManager;
import io.agentscope.claw2.runtime.session.SessionEntry;
import io.agentscope.claw2.web.plan.PendingApprovalRegistry;
import io.agentscope.core.plan.PlanStatus;
import io.agentscope.core.plan.PlanStep;
import io.agentscope.core.plan.StepStatus;
import io.agentscope.core.plan.TaskPlan;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.TaskPlanContextState;
import io.agentscope.harness.agent.HarnessAgent;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST API for plan state inspection and approval tracking.
 *
 * <p><b>Important:</b> The approve/reject endpoints are <em>auxiliary state-tracking</em>
 * interfaces for frontend queries and REST-based approval. The <em>primary</em> HITL approval
 * channel is the agent core's {@code ConfirmResult} mechanism: the agent emits {@code
 * RequireUserConfirmEvent} via SSE, the user confirms via a new chat message carrying {@code
 * METADATA_CONFIRM_RESULTS}, and the agent core resumes execution.
 *
 * <p>The {@link PendingApprovalRegistry} futures are for REST-layer polling only and do not
 * participate in the agent's recovery flow.
 */
@RestController
@RequestMapping("/api/agents/{agentId}/sessions/{sessionKey}/plan")
public class PlanController {

    private static final Logger log = LoggerFactory.getLogger(PlanController.class);

    private final PendingApprovalRegistry approvalRegistry;
    private final SessionAgentManager sessionAgentManager;
    private final HarnessGateway gateway;

    public PlanController(
            PendingApprovalRegistry approvalRegistry,
            ClawBootstrap bootstrap) {
        this.approvalRegistry = approvalRegistry;
        this.sessionAgentManager = bootstrap.gateway().sessionAgentManager();
        this.gateway = bootstrap.gateway();
    }

    @GetMapping
    public ResponseEntity<List<TaskPlan>> listPlans(
            @PathVariable String agentId, @PathVariable String sessionKey) {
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
        return planState
                .getPlanById(planId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{planId}/approve")
    public ResponseEntity<Map<String, Boolean>> approve(
            @PathVariable String agentId,
            @PathVariable String sessionKey,
            @PathVariable String planId) {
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
        if (plan.getStatus() != PlanStatus.PENDING_APPROVAL) {
            return ResponseEntity.badRequest().build();
        }
        plan.setSteps(newSteps);
        return ResponseEntity.ok(plan);
    }

    // --- Helper: resolve AgentState from session ---

    /**
     * Resolves the {@link TaskPlanContextState} for a given session by looking up the session
     * entry, finding the corresponding agent, and extracting its agent state.
     *
     * <p>Returns {@code null} when the session or agent cannot be found, or when the agent does
     * not yet have a task plan context.
     */
    private TaskPlanContextState resolvePlanState(String agentId, String sessionKey) {
        Optional<SessionEntry> entryOpt = sessionAgentManager.getSession(sessionKey);
        if (entryOpt.isEmpty()) {
            return null;
        }
        String resolvedAgentId = entryOpt.get().agentId();
        if (resolvedAgentId == null || resolvedAgentId.isBlank()) {
            resolvedAgentId = agentId;
        }
        HarnessAgent ha = gateway.getAgent(resolvedAgentId);
        if (ha == null) {
            log.debug("PlanController: agent not found for agentId={}", resolvedAgentId);
            return null;
        }
        try {
            AgentState state = ha.getDelegate().getAgentState();
            if (state == null) {
                return null;
            }
            return state.getTaskPlanContext();
        } catch (Exception e) {
            log.debug(
                    "PlanController: failed to resolve agent state: sessionKey={}, error={}",
                    sessionKey,
                    e.getMessage());
            return null;
        }
    }
}
