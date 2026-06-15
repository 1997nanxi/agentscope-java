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
 * Emitted when all steps of a task plan reach a terminal state (COMPLETED, FAILED, or SKIPPED).
 */
public class PlanCompletedEvent extends AgentEvent {

    private final String planId;
    private final String summary;

    @JsonCreator
    public PlanCompletedEvent(
            @JsonProperty("id") String id,
            @JsonProperty("createdAt") String createdAt,
            @JsonProperty("planId") String planId,
            @JsonProperty("summary") String summary) {
        super(id, createdAt);
        this.planId = planId;
        this.summary = summary;
    }

    public PlanCompletedEvent(String planId, String summary) {
        super();
        this.planId = planId;
        this.summary = summary;
    }

    @Override
    public AgentEventType getType() {
        return AgentEventType.PLAN_COMPLETED;
    }

    public String getPlanId() {
        return planId;
    }

    public String getSummary() {
        return summary;
    }
}
