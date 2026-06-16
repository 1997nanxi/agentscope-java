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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.claw2.runtime.ClawBootstrap;
import io.agentscope.claw2.runtime.gateway.HarnessGateway;
import io.agentscope.claw2.runtime.session.SessionAgentManager;
import io.agentscope.claw2.runtime.session.SessionEntry;
import io.agentscope.claw2.runtime.session.SessionKind;
import io.agentscope.claw2.web.attachment.AttachmentParserRegistry;
import io.agentscope.claw2.web.attachment.ParserResult;
import io.agentscope.claw2.web.catalog.AgentCatalogService;
import io.agentscope.claw2.web.plan.HitlEventBus;
import io.agentscope.claw2.web.plan.PlanEventBus;
import io.agentscope.claw2.web.toolbus.ThinkingEventBus;
import io.agentscope.claw2.web.toolbus.ToolEventBus;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.DataBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.event.ConfirmResult;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.harness.agent.gateway.ChannelManager;
import io.agentscope.harness.agent.gateway.MsgContext;
import io.agentscope.harness.agent.gateway.channel.Channel;
import io.agentscope.harness.agent.gateway.channel.ChannelRouter;
import io.agentscope.harness.agent.gateway.channel.InboundMessage;
import io.agentscope.harness.agent.gateway.channel.RouteResult;
import io.agentscope.harness.agent.gateway.channel.chatui.ChatUiChannel;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Chat endpoints, scoped to a specific agent.
 *
 * <ul>
 *   <li>{@code POST /api/agents/{agentId}/chat/stream} — SSE stream of {@code token | tool_call |
 *       tool_result | done | error} events.
 *   <li>{@code POST /api/agents/{agentId}/chat/send} — synchronous reply (no streaming).
 *   <li>{@code GET  /api/agents/{agentId}/chat/session} — current session key for rehydration.
 * </ul>
 *
 * <p>Each agent has a single per-process session keyed by its id. Slash commands {@code /new} and
 * {@code /reset} clear the conversation history before the agent is invoked.
 */
@RestController
@RequestMapping("/api/agents/{agentId}/chat")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HarnessGateway gateway;
    private final SessionAgentManager sessionAgentManager;
    private final AgentCatalogService catalogService;
    private final ToolEventBus toolEventBus;
    private final ThinkingEventBus thinkingEventBus;
    private final PlanEventBus planEventBus;
    private final HitlEventBus hitlEventBus;
    private final AttachmentParserRegistry parserRegistry;
    private final ChannelManager channelManager;
    private final ChannelRouter router = new ChannelRouter(null);

    public ChatController(
            ClawBootstrap bootstrap,
            AgentCatalogService catalogService,
            ToolEventBus toolEventBus,
            ThinkingEventBus thinkingEventBus,
            PlanEventBus planEventBus,
            HitlEventBus hitlEventBus,
            AttachmentParserRegistry parserRegistry) {
        this.gateway = bootstrap.gateway();
        this.sessionAgentManager = bootstrap.gateway().sessionAgentManager();
        this.catalogService = catalogService;
        this.toolEventBus = toolEventBus;
        this.thinkingEventBus = thinkingEventBus;
        this.planEventBus = planEventBus;
        this.hitlEventBus = hitlEventBus;
        this.parserRegistry = parserRegistry;
        this.channelManager = bootstrap.channelManager();
    }

    /**
     * A single attachment sent inline as base64. The backend converts each entry
     * into an {@link ImageBlock} (when {@code mediaType} starts with "image/") or
     * a {@link DataBlock} (for all other types).
     *
     * @param name      human-readable file name (e.g. "screenshot.png")
     * @param mediaType MIME type (e.g. "image/png", "text/plain")
     * @param data      base64-encoded file content (no data-URI prefix)
     */
    public record AttachmentPayload(String name, String mediaType, String data) {}

    /**
     * Request body for both endpoints.
     *
     * @param message     the text message
     * @param sessionKey  optional session key for routing (reserved for future use)
     * @param attachments optional list of inline base64 attachments; may be null or empty
     * @param metadata    optional metadata (e.g. HITL confirm results)
     */
    public record ChatRequest(
            String message,
            String sessionKey,
            List<AttachmentPayload> attachments,
            Map<String, Object> metadata) {}

    /** Response for the synchronous endpoint. */
    public record ChatResponse(String reply, String sessionKey) {}

    /**
     * Response for {@link #currentSession}. {@code exists} is {@code true} when a session entry has
     * already been created (i.e. the user has sent at least one message); the frontend uses this to
     * decide whether to fetch turns on mount.
     */
    public record CurrentSessionResponse(String sessionKey, boolean exists) {}

    /**
     * Request body for the HITL (Human-In-The-Loop) confirm endpoint.
     *
     * @param sessionKey the session key the agent is paused in
     * @param replyId    the reply ID from the RequireUserConfirmEvent
     * @param confirms   per-tool-call confirmation decisions
     */
    public record HitlConfirmRequest(
            String sessionKey,
            String replyId,
            List<ConfirmPayload> confirms) {}

    /**
     * A single tool-call confirmation decision within a {@link HitlConfirmRequest}.
     *
     * @param confirmed whether the user approved this tool call
     * @param toolCall  the original {@link ToolUseBlock} from the RequireUserConfirmEvent
     */
    public record ConfirmPayload(boolean confirmed, ToolUseBlock toolCall) {}

    /** SSE streaming endpoint. */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(
            @PathVariable("agentId") String agentId, @RequestBody ChatRequest req) {
        CommandResult cmd = handleSlashCommand(agentId, req.message());
        if (cmd != null) {
            return Flux.just(
                    sse("token", Map.of("type", "token", "data", cmd.message)),
                    sse("done", Map.of("type", "done")));
        }

        String gateKey = resolveGateKey(agentId);

        // done sink must be created first — both agentCall and event subscriptions reference it.
        Sinks.One<Boolean> done = Sinks.one();

        // Create the agent call BEFORE event subscriptions. gateway.run()
        // creates the session synchronously via resolveOrCreateMainSession(),
        // but the returned Mono is lazy — the agent only starts executing
        // when subscribed to (inside Flux.merge below). By resolving the
        // session key first, event bus subscriptions are guaranteed to
        // match the session the agent publishes events under.
        Mono<Flux<ServerSentEvent<String>>> agentCall =
                executeChat(agentId, req.message(), req.attachments())
                        .map(
                                reply -> {
                                    String text =
                                            reply.getTextContent() != null
                                                    ? reply.getTextContent()
                                                    : "";
                                    done.tryEmitValue(true);
                                    Map<String, Object> doneFrame = new LinkedHashMap<>();
                                    doneFrame.put("type", "done");
                                    String resolved = findSessionKeyByGate(gateKey);
                                    if (resolved != null) {
                                        doneFrame.put("sessionKey", resolved);
                                    }
                                    return Flux.just(
                                            sse("token", Map.of("type", "token", "data", text)),
                                            sse("done", doneFrame));
                                })
                        .onErrorResume(
                                ex -> {
                                    log.warn(
                                            "Chat stream error: agentId={}, error={}",
                                            agentId,
                                            ex.getMessage());
                                    done.tryEmitValue(false);
                                    return Mono.just(
                                            Flux.just(
                                                    sse(
                                                            "error",
                                                            Map.of(
                                                                    "type",
                                                                    "error",
                                                                    "error",
                                                                    ex.getMessage()))));
                                });

        // Session is already created by executeChat() → gateway.run() above,
        // so findSessionKeyByGate() reliably returns the key even on first message.
        String existingSessionKey = findSessionKeyByGate(gateKey);
        Flux<ServerSentEvent<String>> toolEvents =
                existingSessionKey != null
                        ? toolEventBus
                                .subscribe(existingSessionKey)
                                .takeUntilOther(done.asMono().timeout(Duration.ofMinutes(10)))
                                .map(this::toToolFrame)
                                .onErrorResume(ex -> Flux.empty())
                        : Flux.empty();
        Flux<ServerSentEvent<String>> thinkingEvents =
                existingSessionKey != null && thinkingEventBus != null
                        ? thinkingEventBus
                                .subscribe(existingSessionKey)
                                .takeUntilOther(done.asMono().timeout(Duration.ofMinutes(10)))
                                .map(this::toThinkingFrame)
                                .onErrorResume(ex -> Flux.empty())
                        : Flux.empty();
        Flux<ServerSentEvent<String>> planEvents =
                existingSessionKey != null && planEventBus != null
                        ? planEventBus
                                .subscribe(existingSessionKey)
                                .takeUntilOther(done.asMono().timeout(Duration.ofMinutes(10)))
                                .map(this::toPlanFrame)
                                .onErrorResume(ex -> Flux.empty())
                        : Flux.empty();
        Flux<ServerSentEvent<String>> hitlEvents =
                existingSessionKey != null && hitlEventBus != null
                        ? hitlEventBus
                                .subscribe(existingSessionKey)
                                .takeUntilOther(done.asMono().timeout(Duration.ofMinutes(10)))
                                .map(this::toHitlFrame)
                                .onErrorResume(ex -> Flux.empty())
                        : Flux.empty();

        return Flux.merge(
                toolEvents,
                thinkingEvents,
                planEvents,
                hitlEvents,
                Flux.from(agentCall.flatMapMany(f -> f)));
    }

    /** Returns the current session key for {@code agentId}, used by the UI on mount. */
    @GetMapping("/session")
    public Mono<CurrentSessionResponse> currentSession(@PathVariable("agentId") String agentId) {
        return Mono.fromCallable(
                () -> {
                    String gateKey = resolveGateKey(agentId);
                    if (gateKey != null) {
                        String sessionKey = findSessionKeyByGate(gateKey);
                        if (sessionKey != null) {
                            return new CurrentSessionResponse(sessionKey, true);
                        }
                    }
                    // Fallback: gateKey lookup failed (e.g. routing drift after restart).
                    // Return the most-recently-active MAIN session for this agent so the
                    // UI can still show history instead of a blank screen.
                    String fallback = findMostRecentMainSession(agentId);
                    if (fallback != null) {
                        return new CurrentSessionResponse(fallback, true);
                    }
                    return new CurrentSessionResponse(null, false);
                });
    }

    /** Synchronous (non-streaming) chat. Blocks until the agent produces a reply. */
    @PostMapping("/send")
    public Mono<ChatResponse> send(
            @PathVariable("agentId") String agentId, @RequestBody ChatRequest req) {
        CommandResult cmd = handleSlashCommand(agentId, req.message());
        if (cmd != null) {
            return Mono.just(new ChatResponse(cmd.message, null));
        }
        String gateKey = resolveGateKey(agentId);
        return executeChat(agentId, req.message(), req.attachments())
                .map(
                        reply -> {
                            String text =
                                    reply.getTextContent() != null ? reply.getTextContent() : "";
                            String sessionKey = findSessionKeyByGate(gateKey);
                            return new ChatResponse(text, sessionKey);
                        });
    }

    /**
     * SSE streaming endpoint for HITL (Human-In-The-Loop) confirmation.
     *
     * <p>Called after the user approves/rejects tool calls in the {@code HitlConfirmDialog}.
     * Builds a user message carrying {@link ConfirmResult}s in
     * {@link Msg#METADATA_CONFIRM_RESULTS} metadata, then runs the agent and streams back
     * the continued response (tokens, tool events, plan events, HITL events, done/error).
     */
    @PostMapping(value = "/hitl/confirm/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> hitlConfirmStream(
            @PathVariable("agentId") String agentId,
            @RequestBody HitlConfirmRequest req) {
        String gateKey = resolveGateKey(agentId);
        String existingSessionKey =
                req.sessionKey() != null ? req.sessionKey() : findSessionKeyByGate(gateKey);

        Sinks.One<Boolean> done = Sinks.one();
        Flux<ServerSentEvent<String>> toolEvents =
                existingSessionKey != null
                        ? toolEventBus
                                .subscribe(existingSessionKey)
                                .takeUntilOther(done.asMono().timeout(Duration.ofMinutes(10)))
                                .map(this::toToolFrame)
                                .onErrorResume(ex -> Flux.empty())
                        : Flux.empty();
        Flux<ServerSentEvent<String>> thinkingEvents =
                existingSessionKey != null && thinkingEventBus != null
                        ? thinkingEventBus
                                .subscribe(existingSessionKey)
                                .takeUntilOther(done.asMono().timeout(Duration.ofMinutes(10)))
                                .map(this::toThinkingFrame)
                                .onErrorResume(ex -> Flux.empty())
                        : Flux.empty();
        Flux<ServerSentEvent<String>> planEvents =
                existingSessionKey != null && planEventBus != null
                        ? planEventBus
                                .subscribe(existingSessionKey)
                                .takeUntilOther(done.asMono().timeout(Duration.ofMinutes(10)))
                                .map(this::toPlanFrame)
                                .onErrorResume(ex -> Flux.empty())
                        : Flux.empty();
        Flux<ServerSentEvent<String>> hitlEvents =
                existingSessionKey != null && hitlEventBus != null
                        ? hitlEventBus
                                .subscribe(existingSessionKey)
                                .takeUntilOther(done.asMono().timeout(Duration.ofMinutes(10)))
                                .map(this::toHitlFrame)
                                .onErrorResume(ex -> Flux.empty())
                        : Flux.empty();

        Mono<Flux<ServerSentEvent<String>>> agentCall =
                executeHitlConfirm(agentId, req)
                        .map(reply -> {
                            String text =
                                    reply.getTextContent() != null
                                            ? reply.getTextContent() : "";
                            done.tryEmitValue(true);
                            Map<String, Object> doneFrame = new LinkedHashMap<>();
                            doneFrame.put("type", "done");
                            String resolved = findSessionKeyByGate(gateKey);
                            if (resolved != null) {
                                doneFrame.put("sessionKey", resolved);
                            }
                            return Flux.just(
                                    sse("token", Map.of("type", "token", "data", text)),
                                    sse("done", doneFrame));
                        })
                        .onErrorResume(ex -> {
                            done.tryEmitValue(true);
                            Map<String, Object> errFrame = new LinkedHashMap<>();
                            errFrame.put("type", "error");
                            errFrame.put("error", ex.getMessage() != null
                                    ? ex.getMessage() : ex.getClass().getSimpleName());
                            return Mono.just(Flux.just(sse("error", errFrame)));
                        });

        return Flux.merge(Flux.just(),
                toolEvents,
                thinkingEvents,
                planEvents,
                hitlEvents,
                Flux.from(agentCall.flatMapMany(f -> f)));
    }

    // -----------------------------------------------------------------
    //  Internal helpers
    // -----------------------------------------------------------------

    private ServerSentEvent<String> toToolFrame(ToolEventBus.ToolEvent e) {
        Map<String, Object> data = new LinkedHashMap<>();
        boolean isResult = "TOOL_RESULT".equalsIgnoreCase(e.eventType());
        data.put("type", isResult ? "tool_result" : "tool_call");
        data.put("toolName", e.toolName());
        if (e.data() != null) {
            String payload;
            try {
                payload = MAPPER.writeValueAsString(e.data());
            } catch (JsonProcessingException ex) {
                payload = String.valueOf(e.data());
            }
            data.put(isResult ? "toolResult" : "toolInput", payload);
        }
        return sse(isResult ? "tool_result" : "tool_call", data);
    }

    private ServerSentEvent<String> toThinkingFrame(ThinkingEventBus.ThinkingEvent e) {
        Map<String, Object> data = new LinkedHashMap<>();
        String sseType =
                switch (e.eventType()) {
                    case "THINKING_BLOCK_START" -> "thinking_start";
                    case "THINKING_BLOCK_DELTA" -> "thinking_delta";
                    case "THINKING_BLOCK_END" -> "thinking_end";
                    default -> "thinking";
                };
        data.put("type", sseType);
        data.put("blockId", e.blockId());
        if (e.delta() != null) {
            data.put("delta", e.delta());
        }
        return sse(sseType, data);
    }

    private ServerSentEvent<String> toPlanFrame(PlanEventBus.PlanEvent e) {
        Map<String, Object> data = new LinkedHashMap<>();
        String sseType =
                switch (e.eventType()) {
                    case "PLAN_CREATED" -> "plan_created";
                    case "PLAN_STATUS_CHANGED" -> "plan_status_changed";
                    case "PLAN_COMPLETED" -> "plan_completed";
                    case "TODO_CHANGED" -> "todo_changed";
                    default -> "plan_event";
                };
        data.put("type", sseType);
        if (e.planId() != null) data.put("planId", e.planId());
        if (e.planTitle() != null) data.put("planTitle", e.planTitle());
        if (e.planJson() != null) data.put("planJson", e.planJson());
        if (e.stepId() != null) data.put("stepId", e.stepId());
        if (e.stepTitle() != null) data.put("stepTitle", e.stepTitle());
        if (e.newStatus() != null) data.put("newStatus", e.newStatus());
        if (e.summary() != null) data.put("summary", e.summary());
        return sse(sseType, data);
    }

    private ServerSentEvent<String> toHitlFrame(HitlEventBus.HitlEvent e) {
        Map<String, Object> data = new LinkedHashMap<>();
        String sseType =
                switch (e.eventType()) {
                    case "HITL_REQUIRE_CONFIRM" -> "hitl_require_confirm";
                    case "HITL_REQUEST_STOP" -> "hitl_request_stop";
                    default -> "hitl_event";
                };
        data.put("type", sseType);
        if (e.replyId() != null) data.put("replyId", e.replyId());
        if (e.toolNames() != null) data.put("toolNames", e.toolNames());
        if (e.toolCallsJson() != null) data.put("toolCallsJson", e.toolCallsJson());
        return sse(sseType, data);
    }

    /**
     * Computes the gateway routing key for the given agent by running the same {@link
     * ChannelRouter} pass that {@link ChatUiChannel#dispatch} will use, then taking the
     * {@link MsgContext#canonicalKey()} of the resolved context. This guarantees the key matches
     * the one created by an in-flight dispatch even when chatui bindings override the requested
     * agent. It is <em>not</em> the {@code SessionEntry.sessionKey()} stored on disk; use
     * {@link #findSessionKeyByGate} to translate.
     */
    String resolveGateKey(String agentId) {
        if (agentId == null || agentId.isBlank()) return null;
        try {
            return resolveRoute(agentId, "__probe__").context().canonicalKey();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Builds the inbound for a chat request and runs it through the chatui channel's router. The
     * router-resolved {@link RouteResult} drives both session-key lookup and {@link
     * HarnessGateway#run} so bindings, channel-default, and requested-agent hints all use a single
     * source of truth.
     */
    private RouteResult resolveRoute(String agentId, String probeText) {
        String gatewayAgentId = catalogService.resolveGatewayAgentId(agentId);
        ChatUiChannel chatui = lookupChatUi();
        InboundMessage inbound =
                InboundMessage.builder(
                                ChatUiChannel.CHANNEL_ID,
                                io.agentscope.harness.agent.gateway.channel.Peer.direct(
                                        "__anonymous__"),
                                List.of(
                                        Msg.builder()
                                                .role(MsgRole.USER)
                                                .textContent(probeText)
                                                .build()))
                        .senderId("__anonymous__")
                        .preferredAgentId(gatewayAgentId)
                        .build();
        return router.resolveRoute(chatui.config(), inbound);
    }

    private ChatUiChannel lookupChatUi() {
        if (channelManager != null) {
            Channel ch = channelManager.getChannel(ChatUiChannel.CHANNEL_ID).orElse(null);
            if (ch instanceof ChatUiChannel chatui) {
                return chatui;
            }
        }
        throw new IllegalStateException(
                "chatui channel not registered with ChannelManager; cannot route chat request");
    }

    /**
     * Translates a gateway routing key into the real {@code SessionEntry.sessionKey()} by scanning
     * registered MAIN sessions. Returns {@code null} when no session has been registered yet.
     */
    private String findSessionKeyByGate(String gateKey) {
        if (gateKey == null) return null;
        for (SessionEntry e : sessionAgentManager.allSessions()) {
            if (e.kind() != SessionKind.MAIN) continue;
            if (!Objects.equals(gateKey, e.gateKey())) continue;
            return e.sessionKey();
        }
        return null;
    }

    /**
     * Fallback for {@link #findSessionKeyByGate}: returns the sessionKey of the most recently
     * active MAIN session. Used when the gateKey-based lookup fails (e.g. after a restart where
     * routing mappings have not been fully restored).
     */
    private String findMostRecentMainSession(String agentId) {
        SessionEntry best = null;
        for (SessionEntry e : sessionAgentManager.allSessions()) {
            if (e.kind() != SessionKind.MAIN) continue;
            if (best == null || e.lastActivityMs() > best.lastActivityMs()) {
                best = e;
            }
        }
        return best != null ? best.sessionKey() : null;
    }

    /**
     * Handles {@code /new} and {@code /reset}. Returns {@code null} for ordinary messages or
     * unknown slash commands.
     */
    private CommandResult handleSlashCommand(String agentId, String message) {
        if (message == null) return null;
        String m = message.trim();
        if (!m.startsWith("/")) return null;
        String cmd = m.split("\\s+", 2)[0].toLowerCase();

        return switch (cmd) {
            case "/new", "/reset" -> {
                String gateKey = resolveGateKey(agentId);
                if (gateKey == null) {
                    yield new CommandResult("No active session to reset.");
                }
                String sessionKey = findSessionKeyByGate(gateKey);
                if (sessionKey == null) {
                    yield new CommandResult(
                            "No active session yet — your next message will start a fresh"
                                    + " conversation.");
                }
                boolean ok = sessionAgentManager.resetSession(sessionKey);
                yield new CommandResult(
                        ok
                                ? "AgentStateStore reset. Conversation history cleared; the next"
                                        + " message starts a fresh turn."
                                : "No matching session found for reset.");
            }
            default -> null;
        };
    }

    /** Internal carrier for slash-command results. */
    private record CommandResult(String message) {}

    private Mono<Msg> executeChat(
            String agentId, String message, List<AttachmentPayload> attachments) {
        RouteResult route = resolveRoute(agentId, message);
        Msg userMsg = buildUserMessage(message, attachments);
        return gateway.run(route.context(), List.of(userMsg), route.outboundAddress());
    }

    /**
     * Runs the agent with a HITL confirmation message. The message carries
     * {@link ConfirmResult}s under the {@link Msg#METADATA_CONFIRM_RESULTS} metadata key
     * so the agent core can resume from its paused ASKING state.
     */
    private Mono<Msg> executeHitlConfirm(String agentId, HitlConfirmRequest req) {
        RouteResult route = resolveRoute(agentId, "[HITL confirm]");
        Msg userMsg = buildHitlConfirmMessage(req);
        return gateway.run(route.context(), List.of(userMsg), route.outboundAddress());
    }

    /**
     * Builds a USER {@link Msg} that carries a {@link TextBlock} describing the HITL
     * decision, plus the list of {@link ConfirmResult}s in metadata under
     * {@link Msg#METADATA_CONFIRM_RESULTS}.
     */
    private Msg buildHitlConfirmMessage(HitlConfirmRequest req) {
        List<ConfirmResult> results = new ArrayList<>();
        StringBuilder desc = new StringBuilder("[HITL] ");
        if (req.confirms() != null) {
            for (ConfirmPayload cp : req.confirms()) {
                results.add(new ConfirmResult(cp.confirmed(), cp.toolCall()));
                String toolName = cp.toolCall() != null ? cp.toolCall().getName() : "unknown";
                desc.append(toolName).append(cp.confirmed() ? " approved; " : " rejected; ");
            }
        }
        Map<String, Object> metadata = new HashMap<>();
        metadata.put(Msg.METADATA_CONFIRM_RESULTS, results);
        return Msg.builder()
                .role(MsgRole.USER)
                .textContent(desc.toString().trim())
                .metadata(metadata)
                .build();
    }

    /**
     * Builds a USER {@link Msg} that carries a {@link TextBlock} for the message
     * text plus one {@link ContentBlock} per attachment (image or data).
     * Falls back to text-only when {@code attachments} is null or empty.
     *
     * <p>For non-image attachments, the parser registry is invoked to extract
     * readable text (PDF, Excel, DOCX, CSV, HTML, plain text). The extracted
     * text is injected as an additional {@link TextBlock} with a header line
     * identifying the file, alongside the original {@link DataBlock}.
     */
    private Msg buildUserMessage(String text, List<AttachmentPayload> attachments) {
        if (attachments == null || attachments.isEmpty()) {
            return Msg.builder().role(MsgRole.USER).textContent(text).build();
        }
        List<ContentBlock> blocks = new ArrayList<>(attachments.size() + 1);
        blocks.add(TextBlock.builder().text(text).build());
        for (AttachmentPayload att : attachments) {
            if (att == null || att.data() == null || att.data().isEmpty()) continue;
            blocks.add(toContentBlock(att));
            if (parserRegistry != null) {
                try {
                    byte[] bytes = Base64.getDecoder().decode(att.data());
                    Optional<ParserResult> parsed =
                            parserRegistry.tryParse(att.name(), att.mediaType(), bytes);
                    parsed.ifPresent(
                            r -> {
                                if (!r.text().isBlank()) {
                                    blocks.add(
                                            TextBlock.builder()
                                                    .text(buildParseHeader(att.name(), r))
                                                    .build());
                                }
                            });
                } catch (Exception e) {
                    log.warn(
                            "Attachment processing failed (kept original block): file={}, error={}",
                            att.name(),
                            e.getMessage());
                }
            }
        }
        return Msg.builder().role(MsgRole.USER).content(blocks).build();
    }

    private static String buildParseHeader(String fileName, ParserResult result) {
        StringBuilder sb = new StringBuilder();
        sb.append("【附件解析：").append(fileName != null ? fileName : "unknown").append("】\n");
        sb.append(result.text());
        if (result.truncated()) {
            sb.append("\n\n[注：内容已截断]");
        }
        return sb.toString();
    }

    /**
     * Converts an {@link AttachmentPayload} into the appropriate {@link ContentBlock}.
     * Image MIME types (image/*) become {@link ImageBlock}; everything else becomes
     * {@link DataBlock} with the original file name preserved.
     */
    private static ContentBlock toContentBlock(AttachmentPayload att) {
        Base64Source source = new Base64Source(att.mediaType(), att.data());
        if (att.mediaType() != null && att.mediaType().startsWith("image/")) {
            return ImageBlock.builder().source(source).build();
        }
        return DataBlock.builder().source(source).name(att.name()).build();
    }

    private ServerSentEvent<String> sse(String eventType, Object data) {
        String json;
        try {
            json = MAPPER.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            json = "{\"type\":\"" + eventType + "\"}";
        }
        return ServerSentEvent.<String>builder().event(eventType).data(json).build();
    }
}
