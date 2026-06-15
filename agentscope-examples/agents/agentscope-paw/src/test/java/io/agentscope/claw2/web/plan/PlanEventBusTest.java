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

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class PlanEventBusTest {

    @Test
    void publishAndSubscribe() {
        PlanEventBus bus = new PlanEventBus();
        PlanEventBus.PlanEvent event =
                PlanEventBus.PlanEvent.planCreated("session-1", "plan-123", "Test Plan", "{}");

        StepVerifier.create(bus.subscribe("session-1").take(1))
                .then(() -> bus.publish(event))
                .assertNext(
                        e -> {
                            assertEquals("session-1", e.sessionKey());
                            assertEquals("PLAN_CREATED", e.eventType());
                            assertEquals("plan-123", e.planId());
                        })
                .verifyComplete();
    }

    @Test
    void subscribeFiltersBySessionKey() {
        PlanEventBus bus = new PlanEventBus();
        PlanEventBus.PlanEvent event1 =
                PlanEventBus.PlanEvent.planCreated("session-1", "plan-1", "P1", "{}");
        PlanEventBus.PlanEvent event2 =
                PlanEventBus.PlanEvent.planCreated("session-2", "plan-2", "P2", "{}");

        StepVerifier.create(bus.subscribe("session-1").take(1))
                .then(
                        () -> {
                            bus.publish(event1);
                            bus.publish(event2);
                        })
                .assertNext(e -> assertEquals("plan-1", e.planId()))
                .verifyComplete();
    }

    @Test
    void planStatusChangedEvent() {
        PlanEventBus bus = new PlanEventBus();
        PlanEventBus.PlanEvent event =
                PlanEventBus.PlanEvent.planStatusChanged(
                        "s1", "plan-1", "step-1", "Analyze code", "RUNNING");

        StepVerifier.create(bus.subscribe("s1").take(1))
                .then(() -> bus.publish(event))
                .assertNext(
                        e -> {
                            assertEquals("PLAN_STATUS_CHANGED", e.eventType());
                            assertEquals("step-1", e.stepId());
                            assertEquals("RUNNING", e.newStatus());
                        })
                .verifyComplete();
    }

    @Test
    void planCompletedEvent() {
        PlanEventBus bus = new PlanEventBus();
        PlanEventBus.PlanEvent event =
                PlanEventBus.PlanEvent.planCompleted("s1", "plan-1", "All done");

        StepVerifier.create(bus.subscribe("s1").take(1))
                .then(() -> bus.publish(event))
                .assertNext(
                        e -> {
                            assertEquals("PLAN_COMPLETED", e.eventType());
                            assertEquals("All done", e.summary());
                        })
                .verifyComplete();
    }

    @Test
    void todoUpdatedEvent() {
        PlanEventBus bus = new PlanEventBus();
        PlanEventBus.PlanEvent event = PlanEventBus.PlanEvent.todoUpdated("s1");

        StepVerifier.create(bus.subscribe("s1").take(1))
                .then(() -> bus.publish(event))
                .assertNext(e -> assertEquals("TODO_CHANGED", e.eventType()))
                .verifyComplete();
    }
}
