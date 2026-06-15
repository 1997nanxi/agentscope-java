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
package io.agentscope.core.state;

import static org.junit.jupiter.api.Assertions.*;
import io.agentscope.core.event.AgentEventType;
import io.agentscope.core.plan.*;
import org.junit.jupiter.api.Test;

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
