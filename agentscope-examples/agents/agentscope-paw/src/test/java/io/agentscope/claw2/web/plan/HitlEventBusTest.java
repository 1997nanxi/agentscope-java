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

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class HitlEventBusTest {

    @Test
    void publishAndSubscribeRequireConfirm() {
        HitlEventBus bus = new HitlEventBus();
        HitlEventBus.HitlEvent event =
                HitlEventBus.HitlEvent.requireConfirm(
                        "session-1", "reply-abc", "[bash, edit]", "{\"tools\":2}");

        StepVerifier.create(bus.subscribe("session-1").take(1))
                .then(() -> bus.publish(event))
                .assertNext(
                        e -> {
                            assertEquals("session-1", e.sessionKey());
                            assertEquals("HITL_REQUIRE_CONFIRM", e.eventType());
                            assertEquals("reply-abc", e.replyId());
                            assertEquals("[bash, edit]", e.toolNames());
                            assertEquals("{\"tools\":2}", e.toolCallsJson());
                        })
                .verifyComplete();
    }

    @Test
    void subscribeFiltersBySessionKey() {
        HitlEventBus bus = new HitlEventBus();
        HitlEventBus.HitlEvent e1 =
                HitlEventBus.HitlEvent.requireConfirm("session-1", "r1", "[a]", null);
        HitlEventBus.HitlEvent e2 =
                HitlEventBus.HitlEvent.requireConfirm("session-2", "r2", "[b]", null);

        StepVerifier.create(bus.subscribe("session-1").take(1))
                .then(
                        () -> {
                            bus.publish(e1);
                            bus.publish(e2);
                        })
                .assertNext(e -> assertEquals("r1", e.replyId()))
                .verifyComplete();
    }

    @Test
    void requestStopEvent() {
        HitlEventBus bus = new HitlEventBus();
        HitlEventBus.HitlEvent event = HitlEventBus.HitlEvent.requestStop("session-1");

        StepVerifier.create(bus.subscribe("session-1").take(1))
                .then(() -> bus.publish(event))
                .assertNext(e -> assertEquals("HITL_REQUEST_STOP", e.eventType()))
                .verifyComplete();
    }
}
