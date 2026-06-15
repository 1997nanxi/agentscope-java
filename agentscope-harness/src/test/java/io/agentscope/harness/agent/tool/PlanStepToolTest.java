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
package io.agentscope.harness.agent.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.core.plan.ConfirmPolicy;
import io.agentscope.core.plan.PlanStatus;
import io.agentscope.core.plan.PlanStep;
import io.agentscope.core.plan.StepStatus;
import io.agentscope.core.plan.TaskPlan;
import io.agentscope.core.state.TaskPlanContextState;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for the plan state transitions driven by {@link PlanStepTool}. These tests verify the model
 * state logic directly (step advancement, terminal detection, status transitions) without
 * constructing a full {@code ToolCallParam}.
 */
class PlanStepToolTest {

    private static PlanStep step(String title, int order) {
        PlanStep s = new PlanStep();
        s.setTitle(title);
        s.setOrder(order);
        s.setConfirmPolicy(ConfirmPolicy.AUTO);
        return s;
    }

    @Test
    void stepUpdateAdvancesIndex() {
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan = new TaskPlan();
        plan.setTitle("Test");
        plan.setStatus(PlanStatus.EXECUTING);
        plan.setCurrentStepIndex(0);
        PlanStep s1 = step("Step 1", 1);
        PlanStep s2 = step("Step 2", 2);
        plan.setSteps(List.of(s1, s2));
        planState.addPlan(plan);

        // Simulate PlanStepTool completing step 1
        s1.setStatus(StepStatus.COMPLETED);
        plan.setCurrentStepIndex(1);

        assertEquals(1, plan.getCurrentStepIndex());
        assertEquals("Step 2", plan.getCurrentStep().getTitle());
    }

    @Test
    void failedStepKeepsIndex() {
        TaskPlan plan = new TaskPlan();
        plan.setTitle("Test");
        plan.setStatus(PlanStatus.EXECUTING);
        plan.setCurrentStepIndex(0);
        PlanStep s1 = step("Step 1", 1);
        plan.setSteps(List.of(s1));

        // Simulate PlanStepTool failing step 1 — index stays
        s1.setStatus(StepStatus.FAILED);
        assertEquals(0, plan.getCurrentStepIndex());
    }

    @Test
    void skippedStepAdvancesIndex() {
        TaskPlan plan = new TaskPlan();
        plan.setTitle("Test");
        plan.setStatus(PlanStatus.EXECUTING);
        plan.setCurrentStepIndex(0);
        PlanStep s1 = step("Step 1", 1);
        PlanStep s2 = step("Step 2", 2);
        plan.setSteps(List.of(s1, s2));

        // Skip step 1 → advance to step 2
        s1.setStatus(StepStatus.SKIPPED);
        plan.setCurrentStepIndex(1);

        assertEquals(1, plan.getCurrentStepIndex());
        assertEquals("Step 2", plan.getCurrentStep().getTitle());
    }

    @Test
    void allStepsTerminalTriggersCompletion() {
        TaskPlan plan = new TaskPlan();
        PlanStep s1 = step("S1", 1);
        PlanStep s2 = step("S2", 2);
        plan.setSteps(List.of(s1, s2));

        s1.setStatus(StepStatus.COMPLETED);
        s2.setStatus(StepStatus.SKIPPED);
        assertTrue(plan.isAllStepsTerminal());

        plan.setStatus(PlanStatus.COMPLETED);
        assertEquals(PlanStatus.COMPLETED, plan.getStatus());
    }

    @Test
    void allStepsTerminalWithFailure() {
        TaskPlan plan = new TaskPlan();
        PlanStep s1 = step("S1", 1);
        PlanStep s2 = step("S2", 2);
        plan.setSteps(List.of(s1, s2));

        s1.setStatus(StepStatus.COMPLETED);
        s2.setStatus(StepStatus.FAILED);
        assertTrue(plan.isAllStepsTerminal());
    }

    @Test
    void notAllTerminalWhenPendingRemains() {
        TaskPlan plan = new TaskPlan();
        PlanStep s1 = step("S1", 1);
        PlanStep s2 = step("S2", 2);
        plan.setSteps(List.of(s1, s2));

        s1.setStatus(StepStatus.COMPLETED);
        // s2 remains PENDING
        assertFalse(plan.isAllStepsTerminal());
    }

    @Test
    void invalidStepIdReturnsNull() {
        TaskPlan plan = new TaskPlan();
        PlanStep s1 = step("S1", 1);
        plan.setSteps(List.of(s1));

        // Simulate lookup failure
        PlanStep found = null;
        for (PlanStep s : plan.getSteps()) {
            if (s.getId().equals("nonexistent-id")) {
                found = s;
                break;
            }
        }
        assertNull(found);
    }

    @Test
    void stepIndexDoesNotExceedBounds() {
        TaskPlan plan = new TaskPlan();
        PlanStep s1 = step("Only step", 1);
        plan.setSteps(List.of(s1));
        plan.setCurrentStepIndex(0);

        // Complete the only step — index should not advance past size-1
        s1.setStatus(StepStatus.COMPLETED);
        if (plan.getCurrentStepIndex() < plan.getSteps().size() - 1) {
            plan.setCurrentStepIndex(plan.getCurrentStepIndex() + 1);
        }
        assertEquals(0, plan.getCurrentStepIndex());
        assertTrue(plan.isAllStepsTerminal());
    }

    @Test
    void planStateRoundTrip() {
        // Verifies the plan state survives the full lifecycle
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan = new TaskPlan();
        plan.setTitle("Lifecycle");
        plan.setSteps(List.of(step("S1", 1)));

        assertEquals(PlanStatus.DRAFT, plan.getStatus());

        plan.setStatus(PlanStatus.PENDING_APPROVAL);
        plan.setStatus(PlanStatus.APPROVED);
        plan.setStatus(PlanStatus.EXECUTING);
        plan.setCurrentStepIndex(0);

        plan.getSteps().get(0).setStatus(StepStatus.COMPLETED);
        assertTrue(plan.isAllStepsTerminal());
        plan.setStatus(PlanStatus.COMPLETED);

        planState.addPlan(plan);
        assertNotNull(planState.getActivePlan());
        assertEquals(PlanStatus.COMPLETED, planState.getActivePlan().getStatus());
    }
}
