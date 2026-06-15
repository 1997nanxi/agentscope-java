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
 * HITL (Human-In-The-Loop) event bus — forwards {@code RequireUserConfirmEvent} and {@code
 * RequestStopEvent} from the agent core to the frontend SSE stream.
 *
 * <p>Follows the same Sinks pattern as {@link PlanEventBus}, {@link
 * io.agentscope.claw2.web.toolbus.ThinkingEventBus ThinkingEventBus}, and {@link
 * io.agentscope.claw2.web.toolbus.ToolEventBus ToolEventBus}.
 */
@Component
public class HitlEventBus {

    private final Sinks.Many<HitlEvent> sink =
            Sinks.many().multicast().onBackpressureBuffer(64, false);

    /** Publishes a HITL event to all current subscribers. */
    public void publish(HitlEvent event) {
        sink.tryEmitNext(event);
    }

    /** Returns a Flux filtered to events matching the given session key. */
    public Flux<HitlEvent> subscribe(String sessionKey) {
        return sink.asFlux().filter(e -> sessionKey.equals(e.sessionKey()));
    }

    /** SSE-serializable HITL event record. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HitlEvent(
            String sessionKey,
            String eventType,
            String replyId,
            String toolNames,
            String toolCallsJson) {

        /**
         * Agent requires user confirmation before executing pending tool calls (corresponds to
         * {@code RequireUserConfirmEvent}).
         *
         * @param sessionKey the session this event belongs to
         * @param replyId the agent reply ID carrying the pending tool calls
         * @param toolNames human-readable list of tool names awaiting confirmation
         * @param toolCallsJson full JSON of the tool call blocks for frontend rendering
         */
        public static HitlEvent requireConfirm(
                String sessionKey, String replyId, String toolNames, String toolCallsJson) {
            return new HitlEvent(
                    sessionKey, "HITL_REQUIRE_CONFIRM", replyId, toolNames, toolCallsJson);
        }

        /** Agent requests stop (corresponds to {@code RequestStopEvent}). */
        public static HitlEvent requestStop(String sessionKey) {
            return new HitlEvent(sessionKey, "HITL_REQUEST_STOP", null, null, null);
        }
    }
}
