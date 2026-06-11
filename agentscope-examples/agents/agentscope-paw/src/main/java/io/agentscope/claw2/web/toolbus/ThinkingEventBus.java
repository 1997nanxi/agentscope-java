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
package io.agentscope.claw2.web.toolbus;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

/**
 * Singleton in-memory event bus for thinking-block events emitted by the agent's event stream.
 *
 * <p>Consumers subscribe via {@link #subscribe(String)} filtering by session key.
 * The {@link io.agentscope.claw2.runtime.gateway.HarnessGateway} publishes
 * {@link io.agentscope.core.event.ThinkingBlockStartEvent},
 * {@link io.agentscope.core.event.ThinkingBlockDeltaEvent}, and
 * {@link io.agentscope.core.event.ThinkingBlockEndEvent} as they occur during agent execution.
 *
 * <p>The {@link io.agentscope.claw2.web.api.ChatController} subscribes to this bus and forwards
 * thinking events through the SSE stream, enabling real-time display of the LLM's reasoning chain
 * in the frontend.
 */
@Component
public class ThinkingEventBus {

    private final Sinks.Many<ThinkingEvent> sink =
            Sinks.many().multicast().onBackpressureBuffer(256, false);

    /** Publishes a thinking-block event to all current subscribers. */
    public void publish(ThinkingEvent event) {
        sink.tryEmitNext(event);
    }

    /**
     * Returns a {@link Flux} filtered to events matching the given session key.
     * Callers should manage the flux lifecycle (e.g. take-until-signal).
     */
    public Flux<ThinkingEvent> subscribe(String sessionKey) {
        return sink.asFlux().filter(e -> sessionKey.equals(e.sessionKey()));
    }

    /**
     * A single thinking-block event.
     *
     * @param sessionKey the session key that produced this event
     * @param eventType one of {@code THINKING_BLOCK_START}, {@code THINKING_BLOCK_DELTA}, or
     *     {@code THINKING_BLOCK_END}
     * @param blockId unique identifier for this thinking block (groups start/delta/end)
     * @param delta the thinking text chunk (only present for DELTA events)
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ThinkingEvent(
            String sessionKey, String eventType, String blockId, String delta) {

        public static ThinkingEvent start(String sessionKey, String blockId) {
            return new ThinkingEvent(sessionKey, "THINKING_BLOCK_START", blockId, null);
        }

        public static ThinkingEvent delta(String sessionKey, String blockId, String delta) {
            return new ThinkingEvent(sessionKey, "THINKING_BLOCK_DELTA", blockId, delta);
        }

        public static ThinkingEvent end(String sessionKey, String blockId) {
            return new ThinkingEvent(sessionKey, "THINKING_BLOCK_END", blockId, null);
        }
    }
}
