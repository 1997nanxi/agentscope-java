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
package io.agentscope.core.event;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Emitted when a plan step's status changes (e.g., PENDING → RUNNING → COMPLETED).
 */
public class PlanStatusChangedEvent extends AgentEvent {

    private final String planId;
    private final String stepId;
    private final String stepTitle;
    private final String newStatus;

    @JsonCreator
    public PlanStatusChangedEvent(
            @JsonProperty("id") String id,
            @JsonProperty("createdAt") String createdAt,
            @JsonProperty("planId") String planId,
            @JsonProperty("stepId") String stepId,
            @JsonProperty("stepTitle") String stepTitle,
            @JsonProperty("newStatus") String newStatus) {
        super(id, createdAt);
        this.planId = planId;
        this.stepId = stepId;
        this.stepTitle = stepTitle;
        this.newStatus = newStatus;
    }

    public PlanStatusChangedEvent(
            String planId, String stepId, String stepTitle, String newStatus) {
        super();
        this.planId = planId;
        this.stepId = stepId;
        this.stepTitle = stepTitle;
        this.newStatus = newStatus;
    }

    @Override
    public AgentEventType getType() {
        return AgentEventType.PLAN_STATUS_CHANGED;
    }

    public String getPlanId() {
        return planId;
    }

    public String getStepId() {
        return stepId;
    }

    public String getStepTitle() {
        return stepTitle;
    }

    public String getNewStatus() {
        return newStatus;
    }
}
