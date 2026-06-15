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

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * Tracks pending plan approvals as {@link CompletableFuture}s so REST callers can poll for
 * approval state. The futures are purely for REST-layer status tracking — the actual HITL approval
 * flow goes through the agent core's {@code ConfirmResult} mechanism.
 */
@Component
public class PendingApprovalRegistry {

    private final ConcurrentHashMap<String, CompletableFuture<Boolean>> pending =
            new ConcurrentHashMap<>();

    /**
     * Registers a pending approval for the given plan ID. Returns a future that completes when
     * {@link #resolve} is called, or times out after 30 minutes.
     */
    public CompletableFuture<Boolean> register(String planId) {
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        future.orTimeout(30, TimeUnit.MINUTES);
        pending.put(planId, future);
        return future;
    }

    /**
     * Resolves a pending approval. Returns {@code true} if a pending entry was found and completed,
     * {@code false} if no pending entry existed for the given plan ID.
     */
    public boolean resolve(String planId, boolean approved) {
        CompletableFuture<Boolean> future = pending.remove(planId);
        return future != null && future.complete(approved);
    }

    /** Removes a pending approval without resolving it (e.g. on cancellation). */
    public void remove(String planId) {
        pending.remove(planId);
    }

    /** Returns {@code true} if there is a pending approval for the given plan ID. */
    public boolean hasPending(String planId) {
        return pending.containsKey(planId);
    }
}
