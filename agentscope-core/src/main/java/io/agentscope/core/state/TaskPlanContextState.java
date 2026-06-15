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

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.agentscope.core.plan.TaskPlan;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Holds the task plans associated with an agent session.
 *
 * <p>Each {@link AgentState} carries one {@code TaskPlanContextState}
 * so plans survive serialization round-trips and can be looked up by ID.
 */
@JsonPropertyOrder({"plans", "active_plan_id"})
public class TaskPlanContextState {
    private List<TaskPlan> plans;
    private String activePlanId;

    public TaskPlanContextState() {
        this.plans = new ArrayList<>();
    }

    @JsonCreator
    public TaskPlanContextState(
            @JsonProperty("plans") List<TaskPlan> plans,
            @JsonProperty("active_plan_id") String activePlanId) {
        this.plans = plans == null ? new ArrayList<>() : new ArrayList<>(plans);
        this.activePlanId = activePlanId;
    }

    public void addPlan(TaskPlan plan) {
        plans.add(plan);
        this.activePlanId = plan.getId();
    }

    @JsonIgnore
    public TaskPlan getActivePlan() {
        return activePlanId != null ? getPlanById(activePlanId).orElse(null) : null;
    }

    public void setActivePlanId(String id) {
        this.activePlanId = id;
    }

    @JsonProperty("active_plan_id")
    public String getActivePlanId() {
        return activePlanId;
    }

    public Optional<TaskPlan> getPlanById(String id) {
        return plans.stream().filter(p -> p.getId().equals(id)).findFirst();
    }

    @JsonProperty("plans")
    public List<TaskPlan> getAllPlans() {
        return new ArrayList<>(plans);
    }

    @Override
    public String toString() {
        return "TaskPlanContextState{plans=%d, activePlanId=%s}"
                .formatted(plans.size(), activePlanId);
    }
}
