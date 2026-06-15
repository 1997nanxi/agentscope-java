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
 * Emitted when a new task plan is created and registered in the session state.
 */
public class PlanCreatedEvent extends AgentEvent {

    private final String planId;
    private final String planTitle;
    private final String planJson;

    @JsonCreator
    public PlanCreatedEvent(
            @JsonProperty("id") String id,
            @JsonProperty("createdAt") String createdAt,
            @JsonProperty("planId") String planId,
            @JsonProperty("planTitle") String planTitle,
            @JsonProperty("planJson") String planJson) {
        super(id, createdAt);
        this.planId = planId;
        this.planTitle = planTitle;
        this.planJson = planJson;
    }

    public PlanCreatedEvent(String planId, String planTitle, String planJson) {
        super();
        this.planId = planId;
        this.planTitle = planTitle;
        this.planJson = planJson;
    }

    @Override
    public AgentEventType getType() {
        return AgentEventType.PLAN_CREATED;
    }

    public String getPlanId() {
        return planId;
    }

    public String getPlanTitle() {
        return planTitle;
    }

    public String getPlanJson() {
        return planJson;
    }
}
