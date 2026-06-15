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
package io.agentscope.harness.agent.tool;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEventEmitter;
import io.agentscope.core.event.PlanCompletedEvent;
import io.agentscope.core.event.PlanStatusChangedEvent;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.plan.PlanStatus;
import io.agentscope.core.plan.PlanStep;
import io.agentscope.core.plan.StepStatus;
import io.agentscope.core.plan.TaskPlan;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.TaskPlanContextState;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import reactor.core.publisher.Mono;

/**
 * {@code update_plan_step}: updates the status of a step in the active task plan.
 *
 * <p>The agent calls this tool after completing, failing, or skipping a plan step. On success the
 * current step index advances; on failure the index stays so the LLM can retry or skip. When all
 * steps reach a terminal state, the plan transitions to {@link PlanStatus#COMPLETED} and a {@link
 * PlanCompletedEvent} is emitted.
 */
public final class PlanStepTool extends ToolBase {

    public static final String TOOL_NAME = "update_plan_step";

    public PlanStepTool() {
        super(
                ToolBase.builder()
                        .name(TOOL_NAME)
                        .description(
                                "Update the status of a plan step. Call after completing, failing,"
                                    + " or skipping a step in the active plan. When all steps reach"
                                    + " a terminal state the plan is marked COMPLETED.")
                        .inputSchema(
                                Map.of(
                                        "type",
                                        "object",
                                        "properties",
                                        Map.of(
                                                "stepId",
                                                Map.of(
                                                        "type",
                                                        "string",
                                                        "description",
                                                        "The ID of the plan step to update"),
                                                "status",
                                                Map.of(
                                                        "type",
                                                        "string",
                                                        "description",
                                                        "New status: COMPLETED, FAILED, or"
                                                            + " SKIPPED"),
                                                "result",
                                                Map.of(
                                                        "type",
                                                        "string",
                                                        "description",
                                                        "Brief result summary (optional)")),
                                        "required",
                                        List.of("stepId", "status")))
                        .readOnly(false)
                        .concurrencySafe(false));
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.deferContextual(
                ctxView -> {
                    AgentState state =
                            RuntimeContext.resolveAgentState(
                                    param.getRuntimeContext(), param.getAgent());
                    if (state == null) {
                        return Mono.just(errorResult(param, "Error: agent state unavailable."));
                    }

                    String stepId = (String) param.getInput().get("stepId");
                    String statusStr = (String) param.getInput().get("status");
                    String resultText = (String) param.getInput().getOrDefault("result", "");

                    StepStatus newStatus;
                    try {
                        newStatus = StepStatus.fromValue(statusStr);
                    } catch (IllegalArgumentException e) {
                        return Mono.just(
                                errorResult(
                                        param,
                                        "Error: invalid status '"
                                                + statusStr
                                                + "'. Use COMPLETED, FAILED, or SKIPPED."));
                    }

                    // Only terminal statuses are allowed via this tool
                    if (newStatus != StepStatus.COMPLETED
                            && newStatus != StepStatus.FAILED
                            && newStatus != StepStatus.SKIPPED) {
                        return Mono.just(
                                errorResult(
                                        param,
                                        "Error: only COMPLETED, FAILED, or SKIPPED are allowed."
                                            + " RUNNING and WAITING_CONFIRM are managed by the"
                                            + " middleware."));
                    }

                    TaskPlanContextState planState = state.getTaskPlanContext();
                    if (planState == null) {
                        return Mono.just(
                                errorResult(param, "Error: no plan context in agent state."));
                    }

                    TaskPlan plan = planState.getActivePlan();
                    if (plan == null) {
                        return Mono.just(errorResult(param, "Error: no active plan."));
                    }

                    if (plan.getStatus() != PlanStatus.EXECUTING) {
                        return Mono.just(
                                errorResult(
                                        param,
                                        "Error: active plan is not in EXECUTING status (current:"
                                            + " %s).".formatted(plan.getStatus())));
                    }

                    // Find the step
                    PlanStep target = null;
                    for (PlanStep s : plan.getSteps()) {
                        if (s.getId().equals(stepId)) {
                            target = s;
                            break;
                        }
                    }
                    if (target == null) {
                        return Mono.just(
                                errorResult(
                                        param,
                                        "Error: step '%s' not found in active plan."
                                                .formatted(stepId)));
                    }

                    // Capture as final for lambda use below
                    final PlanStep step = target;

                    // Update step
                    step.setStatus(newStatus);
                    step.setCompletedAt(Instant.now());
                    if (newStatus == StepStatus.FAILED) {
                        step.setErrorMessage(resultText);
                    } else {
                        step.setResult(resultText);
                    }

                    // Advance currentStepIndex only on success/skip
                    if (newStatus == StepStatus.COMPLETED || newStatus == StepStatus.SKIPPED) {
                        if (plan.getCurrentStepIndex() < plan.getSteps().size() - 1) {
                            plan.setCurrentStepIndex(plan.getCurrentStepIndex() + 1);
                        }
                    }

                    Optional<AgentEventEmitter> emitterOpt =
                            AgentEventEmitter.fromContext(ctxView);

                    // Emit PlanStatusChangedEvent
                    emitterOpt.ifPresent(
                            emitter ->
                                    emitter.emit(
                                            new PlanStatusChangedEvent(
                                                    plan.getId(),
                                                    step.getId(),
                                                    step.getTitle(),
                                                    newStatus.getValue())));

                    // Check if all steps are terminal
                    if (plan.isAllStepsTerminal()) {
                        plan.setStatus(PlanStatus.COMPLETED);
                        emitterOpt.ifPresent(
                                emitter -> {
                                    String summary =
                                            plan.getSteps().stream()
                                                    .map(
                                                            s ->
                                                                    "%s: %s"
                                                                            .formatted(
                                                                                    s.getTitle(),
                                                                                    s.getStatus()))
                                                    .reduce((a, b) -> a + "; " + b)
                                                    .orElse("");
                                    emitter.emit(new PlanCompletedEvent(plan.getId(), summary));
                                });
                    }

                    return Mono.just(
                            result(
                                    param,
                                    "Step '%s' updated to %s. Current progress: %d/%d."
                                            .formatted(
                                                    step.getTitle(),
                                                    newStatus,
                                                    plan.getCurrentStepIndex() + 1,
                                                    plan.getSteps().size())));
                });
    }

    private static ToolResultBlock result(ToolCallParam param, String text) {
        return ToolResultBlock.text(text)
                .withIdAndName(param.getToolUseBlock().getId(), param.getToolUseBlock().getName());
    }

    private static ToolResultBlock errorResult(ToolCallParam param, String text) {
        return result(param, text);
    }
}
