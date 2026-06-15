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
package io.agentscope.harness.agent.middleware;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.PlanStatusChangedEvent;
import io.agentscope.core.event.TodoChangedEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultStartEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.plan.ConfirmPolicy;
import io.agentscope.core.plan.PlanStatus;
import io.agentscope.core.plan.PlanStep;
import io.agentscope.core.plan.StepStatus;
import io.agentscope.core.plan.TaskPlan;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.TaskContextState;
import io.agentscope.core.state.TaskPlanContextState;
import io.agentscope.core.tool.ToolResultMessageBuilder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Middleware that drives the task plan lifecycle:
 *
 * <ul>
 *   <li>{@link #onSystemPrompt} injects plan execution context into the system prompt and handles
 *       the {@code APPROVED → EXECUTING} status transition on first invocation.
 *   <li>{@link #onActing} enforces per-step {@link ConfirmPolicy}: DENY steps are blocked with
 *       synthetic tool results; AUTO steps proceed and emit a RUNNING status event; ASK steps are
 *       passed through (the PermissionEngine handles the confirmation gate separately). After tool
 *       execution, the {@code todoDirty} flag on {@link TaskContextState} is observed and a {@link
 *       TodoChangedEvent} is emitted if set.
 * </ul>
 */
public class TaskPlanMiddleware implements MiddlewareBase {

    private static final String PLAN_CONTEXT_TEMPLATE =
            """

            <system-reminder>
            PLAN EXECUTION CONTEXT:
            Plan: %s (%s)
            Status: %s
            Current Step: %d/%d — %s
            %s
            Follow the plan steps. After completing each step, call update_plan_step to report \
            status.
            </system-reminder>""";

    /**
     * Testable overload that accepts an explicit {@link AgentState}. The interface method delegates
     * here after resolving state from the runtime context.
     */
    public Mono<String> onSystemPrompt(
            Agent agent, RuntimeContext ctx, AgentState state, String currentPrompt) {
        String base = currentPrompt != null ? currentPrompt : "";
        if (state == null) {
            return Mono.just(base);
        }

        TaskPlanContextState planState = state.getTaskPlanContext();
        if (planState == null) {
            return Mono.just(base);
        }

        TaskPlan plan = planState.getActivePlan();
        if (plan == null) {
            return Mono.just(base);
        }

        // APPROVED → EXECUTING transition on first system-prompt call after approval
        if (plan.getStatus() == PlanStatus.APPROVED) {
            plan.setStatus(PlanStatus.EXECUTING);
            plan.setCurrentStepIndex(0);
        }

        if (plan.getStatus() != PlanStatus.EXECUTING) {
            return Mono.just(base);
        }

        PlanStep currentStep = plan.getCurrentStep();
        String stepInfo =
                currentStep != null
                        ? "%s [%s]"
                                .formatted(currentStep.getTitle(), currentStep.getConfirmPolicy())
                        : "All steps completed";
        String lastResult =
                plan.getCurrentStepIndex() > 0
                        ? "Last: Step %d %s"
                                .formatted(
                                        plan.getCurrentStepIndex(),
                                        plan.getSteps()
                                                .get(plan.getCurrentStepIndex() - 1)
                                                .getStatus())
                        : "";

        return Mono.just(
                base
                        + PLAN_CONTEXT_TEMPLATE.formatted(
                                plan.getTitle(),
                                plan.getId(),
                                plan.getStatus(),
                                plan.getCurrentStepIndex() + 1,
                                plan.getSteps().size(),
                                stepInfo,
                                lastResult));
    }

    @Override
    public Mono<String> onSystemPrompt(Agent agent, RuntimeContext ctx, String currentPrompt) {
        AgentState state = RuntimeContext.resolveAgentState(ctx, agent);
        return onSystemPrompt(agent, ctx, state, currentPrompt);
    }

    @Override
    public Flux<AgentEvent> onActing(
            Agent agent,
            RuntimeContext ctx,
            ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next) {
        AgentState state = RuntimeContext.resolveAgentState(ctx, agent);
        if (state == null || input.toolCalls() == null || input.toolCalls().isEmpty()) {
            return next.apply(input);
        }

        TaskPlanContextState planState = state.getTaskPlanContext();
        if (planState == null) {
            return next.apply(input);
        }

        TaskPlan plan = planState.getActivePlan();
        if (plan == null || plan.getStatus() != PlanStatus.EXECUTING) {
            return next.apply(input);
        }

        PlanStep currentStep = plan.getCurrentStep();
        if (currentStep == null) {
            return next.apply(input);
        }

        // Mark step as RUNNING
        currentStep.setStatus(StepStatus.RUNNING);
        currentStep.setStartedAt(Instant.now());

        ConfirmPolicy policy = currentStep.getConfirmPolicy();
        String replyId = state.getReplyId();

        PlanStatusChangedEvent runningEvent =
                new PlanStatusChangedEvent(
                        plan.getId(),
                        currentStep.getId(),
                        currentStep.getTitle(),
                        StepStatus.RUNNING.getValue());

        // DENY: block the tool call with synthetic DENIED results
        if (policy == ConfirmPolicy.DENY) {
            List<AgentEvent> events = new ArrayList<>();
            events.add(runningEvent);
            String agentName = agent.getName() != null ? agent.getName() : "agent";

            for (ToolUseBlock call : input.toolCalls()) {
                String denyMsg =
                        "Blocked: tool '%s' is marked DENY in the current plan step '%s'. "
                                        .formatted(call.getName(), currentStep.getTitle())
                                + "This operation is too dangerous to execute automatically. "
                                + "Call update_plan_step to skip this step or revise the plan.";

                ToolResultBlock result =
                        ToolResultBlock.text(denyMsg)
                                .withIdAndName(call.getId(), call.getName())
                                .withState(ToolResultState.DENIED);
                Msg msg = ToolResultMessageBuilder.buildToolResultMsg(result, call, agentName);
                state.contextMutable().add(msg);

                events.add(new ToolResultStartEvent(replyId, call.getId(), call.getName()));
                events.add(new ToolResultTextDeltaEvent(replyId, call.getId(), denyMsg));
                events.add(
                        new ToolResultEndEvent(replyId, call.getId(), ToolResultState.DENIED));
            }
            return Flux.fromIterable(events);
        }

        // AUTO / ASK: pass through with RUNNING event prepended
        Flux<AgentEvent> result =
                Flux.<AgentEvent>just(runningEvent).concatWith(next.apply(input));
        return appendTodoChangedIfNeeded(state, result);
    }

    private Flux<AgentEvent> appendTodoChangedIfNeeded(
            AgentState state, Flux<AgentEvent> upstream) {
        TaskContextState tasksCtx = state.getTasksContext();
        if (tasksCtx != null && tasksCtx.isTodoDirty()) {
            tasksCtx.clearTodoDirty();
            return upstream.concatWith(Flux.just(new TodoChangedEvent()));
        }
        return upstream;
    }
}
