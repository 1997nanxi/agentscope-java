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
package io.agentscope.harness.agent.middleware;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.core.plan.ConfirmPolicy;
import io.agentscope.core.plan.PlanStatus;
import io.agentscope.core.plan.PlanStep;
import io.agentscope.core.plan.StepStatus;
import io.agentscope.core.plan.TaskPlan;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.TaskPlanContextState;
import java.util.List;
import org.junit.jupiter.api.Test;

class TaskPlanMiddlewareTest {

    private final TaskPlanMiddleware mw = new TaskPlanMiddleware();

    private static PlanStep step(String title, int order, ConfirmPolicy policy) {
        PlanStep s = new PlanStep();
        s.setTitle(title);
        s.setOrder(order);
        s.setConfirmPolicy(policy);
        return s;
    }

    private static TaskPlan plan(String title, PlanStatus status, List<PlanStep> steps) {
        TaskPlan p = new TaskPlan();
        p.setTitle(title);
        p.setStatus(status);
        p.setSteps(steps);
        return p;
    }

    @Test
    void systemPromptInjectionWhenExecuting() {
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan =
                plan(
                        "Refactor auth",
                        PlanStatus.EXECUTING,
                        List.of(step("Analyze JWT", 1, ConfirmPolicy.AUTO)));
        plan.setCurrentStepIndex(0);
        planState.addPlan(plan);

        AgentState state =
                AgentState.builder().sessionId("test").taskPlanContext(planState).build();

        String prompt = mw.onSystemPrompt(null, null, state, "Base prompt").block();
        assertNotNull(prompt);
        assertTrue(prompt.contains("PLAN EXECUTION CONTEXT"));
        assertTrue(prompt.contains("Refactor auth"));
        assertTrue(prompt.contains("Analyze JWT"));
    }

    @Test
    void approvedTransitionsToExecuting() {
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan =
                plan("Test", PlanStatus.APPROVED, List.of(step("Step 1", 1, ConfirmPolicy.AUTO)));
        planState.addPlan(plan);

        AgentState state =
                AgentState.builder().sessionId("test").taskPlanContext(planState).build();

        mw.onSystemPrompt(null, null, state, "").block();
        assertEquals(PlanStatus.EXECUTING, plan.getStatus());
        assertEquals(0, plan.getCurrentStepIndex());
    }

    @Test
    void noPromptInjectionWhenNoActivePlan() {
        AgentState state = AgentState.builder().sessionId("test").build();
        String prompt = mw.onSystemPrompt(null, null, state, "Base").block();
        assertEquals("Base", prompt);
    }

    @Test
    void noPromptInjectionWhenPlanIsDraft() {
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan =
                plan("Draft plan", PlanStatus.DRAFT, List.of(step("Step 1", 1, ConfirmPolicy.AUTO)));
        planState.addPlan(plan);

        AgentState state =
                AgentState.builder().sessionId("test").taskPlanContext(planState).build();
        String prompt = mw.onSystemPrompt(null, null, state, "Base").block();
        assertEquals("Base", prompt);
    }

    @Test
    void denyStepHasCorrectPolicy() {
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan =
                plan(
                        "Test DENY",
                        PlanStatus.EXECUTING,
                        List.of(step("Dangerous step", 1, ConfirmPolicy.DENY)));
        plan.setCurrentStepIndex(0);
        planState.addPlan(plan);

        assertNotNull(plan.getCurrentStep());
        assertEquals(ConfirmPolicy.DENY, plan.getCurrentStep().getConfirmPolicy());
    }

    @Test
    void autoStepHasCorrectPolicy() {
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan =
                plan(
                        "Test AUTO",
                        PlanStatus.EXECUTING,
                        List.of(step("Safe step", 1, ConfirmPolicy.AUTO)));
        plan.setCurrentStepIndex(0);
        planState.addPlan(plan);

        assertEquals(ConfirmPolicy.AUTO, plan.getCurrentStep().getConfirmPolicy());
    }

    @Test
    void completedPlanDoesNotInjectPrompt() {
        TaskPlanContextState planState = new TaskPlanContextState();
        TaskPlan plan =
                plan(
                        "Done",
                        PlanStatus.COMPLETED,
                        List.of(step("Step 1", 1, ConfirmPolicy.AUTO)));
        planState.addPlan(plan);

        AgentState state =
                AgentState.builder().sessionId("test").taskPlanContext(planState).build();
        String prompt = mw.onSystemPrompt(null, null, state, "Base").block();
        assertEquals("Base", prompt);
    }

    @Test
    void todoDirtyFlagLifecycle() {
        AgentState state = AgentState.builder().sessionId("test").build();
        state.getTasksContext().markTodoDirty();
        assertTrue(state.getTasksContext().isTodoDirty());

        // Simulate what middleware does: observe + clear
        state.getTasksContext().clearTodoDirty();
        assertFalse(state.getTasksContext().isTodoDirty());
    }

    @Test
    void planStepStatusTransition() {
        PlanStep s = step("Step 1", 1, ConfirmPolicy.AUTO);
        assertEquals(StepStatus.PENDING, s.getStatus());

        s.setStatus(StepStatus.RUNNING);
        assertEquals(StepStatus.RUNNING, s.getStatus());

        s.setStatus(StepStatus.COMPLETED);
        assertEquals(StepStatus.COMPLETED, s.getStatus());
    }

    @Test
    void allStepsTerminalDetectsCompletion() {
        TaskPlan plan =
                plan(
                        "Test",
                        PlanStatus.EXECUTING,
                        List.of(
                                step("S1", 1, ConfirmPolicy.AUTO),
                                step("S2", 2, ConfirmPolicy.AUTO)));
        plan.getSteps().get(0).setStatus(StepStatus.COMPLETED);
        plan.getSteps().get(1).setStatus(StepStatus.SKIPPED);
        assertTrue(plan.isAllStepsTerminal());
    }
}
