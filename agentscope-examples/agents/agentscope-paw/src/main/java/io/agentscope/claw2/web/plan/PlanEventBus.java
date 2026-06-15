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
package io.agentscope.claw2.web.plan;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

/**
 * In-process event bus that bridges plan-related {@code AgentEvent}s (PlanCreatedEvent,
 * PlanStatusChangedEvent, PlanCompletedEvent, TodoChangedEvent) from the harness layer to the SSE
 * stream in {@code ChatController}. Follows the same architecture as {@code ThinkingEventBus}.
 */
@Component
public class PlanEventBus {

    private final Sinks.Many<PlanEvent> sink =
            Sinks.many().multicast().onBackpressureBuffer(256, false);

    /** Publishes a plan event to all current subscribers. */
    public void publish(PlanEvent event) {
        sink.tryEmitNext(event);
    }

    /** Returns a Flux filtered to events matching the given session key. */
    public Flux<PlanEvent> subscribe(String sessionKey) {
        return sink.asFlux().filter(e -> sessionKey.equals(e.sessionKey()));
    }

    /** SSE-serializable plan event record. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlanEvent(
            String sessionKey,
            String eventType,
            String planId,
            String planTitle,
            String planJson,
            String stepId,
            String stepTitle,
            String newStatus,
            String summary) {

        public static PlanEvent planCreated(
                String sessionKey, String planId, String planTitle, String planJson) {
            return new PlanEvent(
                    sessionKey,
                    "PLAN_CREATED",
                    planId,
                    planTitle,
                    planJson,
                    null,
                    null,
                    null,
                    null);
        }

        public static PlanEvent planStatusChanged(
                String sessionKey,
                String planId,
                String stepId,
                String stepTitle,
                String newStatus) {
            return new PlanEvent(
                    sessionKey,
                    "PLAN_STATUS_CHANGED",
                    planId,
                    null,
                    null,
                    stepId,
                    stepTitle,
                    newStatus,
                    null);
        }

        public static PlanEvent planCompleted(String sessionKey, String planId, String summary) {
            return new PlanEvent(
                    sessionKey,
                    "PLAN_COMPLETED",
                    planId,
                    null,
                    null,
                    null,
                    null,
                    null,
                    summary);
        }

        public static PlanEvent todoUpdated(String sessionKey) {
            return new PlanEvent(
                    sessionKey, "TODO_CHANGED", null, null, null, null, null, null, null);
        }
    }
}
