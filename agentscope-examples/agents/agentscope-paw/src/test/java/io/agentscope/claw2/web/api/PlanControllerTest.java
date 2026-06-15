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
package io.agentscope.claw2.web.api;

import static org.junit.jupiter.api.Assertions.*;

import io.agentscope.claw2.web.plan.PendingApprovalRegistry;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class PlanControllerTest {

    @Test
    void pendingApprovalRegistryRegisterAndResolve() throws Exception {
        PendingApprovalRegistry registry = new PendingApprovalRegistry();
        CompletableFuture<Boolean> future = registry.register("plan-123");
        assertTrue(registry.hasPending("plan-123"));
        assertTrue(registry.resolve("plan-123", true));
        assertTrue(future.get());
        assertFalse(registry.hasPending("plan-123"));
    }

    @Test
    void pendingApprovalRegistryReject() throws Exception {
        PendingApprovalRegistry registry = new PendingApprovalRegistry();
        CompletableFuture<Boolean> future = registry.register("plan-456");
        assertTrue(registry.resolve("plan-456", false));
        assertFalse(future.get());
    }

    @Test
    void pendingApprovalRegistryResolveNonexistent() {
        PendingApprovalRegistry registry = new PendingApprovalRegistry();
        assertFalse(registry.resolve("nonexistent", true));
    }
}
