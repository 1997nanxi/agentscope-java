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
package io.agentscope.claw2.web.config;

import io.agentscope.claw2.runtime.ClawBootstrap;
import io.agentscope.claw2.runtime.config.ChannelConfigEntry;
import io.agentscope.claw2.web.scaffold.WorkspaceScaffolder;
import io.agentscope.claw2.web.toolbus.ThinkingEventBus;
import io.agentscope.claw2.web.toolbus.ToolEventBus;
import io.agentscope.claw2.web.toolbus.ToolNotificationMiddleware;
import io.agentscope.core.model.DashScopeChatModel;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.OpenAIChatModel;
import io.agentscope.harness.agent.gateway.channel.ChannelConfig;
import io.agentscope.harness.agent.gateway.channel.DmScope;
import io.agentscope.harness.agent.gateway.channel.chatui.ChatUiChannel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.agentscope.core.model.ExecutionConfig;
import java.time.Duration;

/**
 * Spring Boot configuration for agentscope-claw — the local single-user assistant.
 *
 * <p>Assembles a {@link ClawBootstrap} rooted at {@code ${claw.home}} (defaults to
 * {@code ~/.agentscope/claw}). The {@code agentscope.json} file defines the built-in agents; if it
 * does not exist, a minimal default agent is auto-generated so the app starts without manual
 * setup.
 *
 * <h2>Model wiring (priority order)</h2>
 *
 * <ol>
 *   <li>If a {@link Model} Spring Bean is already present (provided by another
 *       {@code @Configuration}), it is used as-is.
 *   <li>Otherwise, if {@code claw.openai.api-key} is set, an {@link OpenAIChatModel}
 *       is created — works with <b>any OpenAI-compatible API</b> (OpenAI, SiliconFlow,
 *       DeepSeek, OpenRouter, local vLLM/Ollama, etc.) by setting {@code claw.openai.base-url}.
 *   <li>Otherwise, if {@code claw.dashscope.api-key} is set, a {@link DashScopeChatModel} is
 *       created automatically.
 *   <li>If none of the above is available, the app starts without a model (agent calls will fail
 *       until one is configured).
 * </ol>
 */
@Configuration
public class BuilderConfig {

    private static final Logger log = LoggerFactory.getLogger(BuilderConfig.class);

    @Value("${claw.home:#{systemProperties['user.home']}/.agentscope/claw}")
    private String clawHome;

    @Value("${claw.dashscope.api-key:}")
    private String dashscopeApiKey;

    @Value("${claw.dashscope.model-name:qwen-max}")
    private String dashscopeModelName;

    @Value("${claw.dashscope.stream:true}")
    private boolean dashscopeStream;

    // ---- Generic OpenAI-compatible model properties ----
    // Works with any OpenAI-compatible API: OpenAI, SiliconFlow (硅基流动),
    // DeepSeek, OpenRouter, local vLLM / Ollama, etc.

    @Value("${claw.openai.api-key:}")
    private String openaiApiKey;

    @Value("${claw.openai.base-url:https://api.siliconflow.cn/v1}")
    private String openaiBaseUrl;

    @Value("${claw.openai.model-name:deepseek-ai/DeepSeek-V3.2}")
    private String openaiModelName;

    @Value("${claw.openai.stream:true}")
    private boolean openaiStream;

    @Value("${claw.openai.endpoint-path:}")
    private String openaiEndpointPath;
    @Value("${claw.openai.execution-config.max-attempts:6}")
    private int execMaxAttempts;

    @Value("${claw.openai.execution-config.initial-backoff:PT5S}")
    private String execInitialBackoff;

    @Value("${claw.openai.execution-config.max-backoff:PT60S}")
    private String execMaxBackoff;

    @Value("${claw.openai.execution-config.timeout:PT5M}")
    private String execTimeout;

    /**
     * Comma-separated list of tool names to deny for all agents. Deny always wins — these tools
     * are removed even if they appear in the allow list or are MCP tools. Useful for excluding
     * heavy MCP tools (e.g. baidu-map) that inflate context size and may cause LLM hallucination.
     * Each denied tool saves ~600-1700 tokens of context window.
     */
    @Value("${claw.mcp-tool-deny:}")
    private String mcpToolDeny;

    @Value("${claw.agent.name:claw}")
    private String agentName;

    @Value(
            "${claw.agent.sys-prompt:You are a helpful local assistant. Answer accurately and"
                    + " concisely.}")
    private String agentSysPrompt;

    /**
     * Startup self-check: logs all resolved model properties so misconfigurations
     * are visible immediately in the console, before any chat request is made.
     */
    @jakarta.annotation.PostConstruct
    void logModelConfig() {
        String maskedOpenAiKey = openaiApiKey != null && openaiApiKey.length() > 8
                ? openaiApiKey.substring(0, 6) + "***" + openaiApiKey.substring(openaiApiKey.length() - 4)
                : (openaiApiKey == null || openaiApiKey.isEmpty() ? "[NOT SET]" : "[TOO SHORT]");
        String maskedDashKey = dashscopeApiKey != null && dashscopeApiKey.length() > 8
                ? dashscopeApiKey.substring(0, 6) + "***" + dashscopeApiKey.substring(dashscopeApiKey.length() - 4)
                : (dashscopeApiKey == null || dashscopeApiKey.isEmpty() ? "[NOT SET]" : "[TOO SHORT]");
        log.info("====== Model Configuration Self-Check ======");
        log.info("  openai.api-key     : {} (len={})", maskedOpenAiKey, openaiApiKey != null ? openaiApiKey.length() : 0);
        log.info("  openai.base-url    : {}", openaiBaseUrl);
        log.info("  openai.model-name  : {}", openaiModelName);
        log.info("  openai.stream      : {}", openaiStream);
        log.info("  openai.endpoint    : {}", openaiEndpointPath == null || openaiEndpointPath.isBlank() ? "(default)" : openaiEndpointPath);
        log.info("  dashscope.api-key  : {} (len={})", maskedDashKey, dashscopeApiKey != null ? dashscopeApiKey.length() : 0);
        log.info("  dashscope.model    : {}", dashscopeModelName);
        log.info("==========================================");
    }

    // -----------------------------------------------------------------
    //  Model bean #1 — Generic OpenAI-compatible model.
    //  Created when claw.openai.api-key is set AND no other Model bean
    //  exists. Supports any OpenAI-compatible API by overriding base-url.
    // -----------------------------------------------------------------

    /**
     * Creates an {@link OpenAIChatModel} bean for <b>any OpenAI-compatible API</b>.
     *
     * <p>Override {@code claw.openai.base-url} to point at different providers:
     * <ul>
     *   <li><b>OpenAI</b>: {@code https://api.openai.com/v1} (default)
     *   <li><b>SiliconFlow (硅基流动)</b>: {@code https://api.siliconflow.cn/v1}
     *   <li><b>DeepSeek</b>: {@code https://api.deepseek.com/v1}
     *   <li><b>OpenRouter</b>: {@code https://openrouter.ai/api/v1}
     *   <li><b>Local vLLM / Ollama</b>: {@code http://localhost:8000/v1}
     * </ul>
     */
    @Bean
    @ConditionalOnMissingBean(Model.class)
    @ConditionalOnExpression("'${claw.openai.api-key:}' != ''")
    public Model openaiCompatibleModel() {
        String maskedKey = openaiApiKey != null && openaiApiKey.length() > 8
                ? openaiApiKey.substring(0, 6) + "***" + openaiApiKey.substring(openaiApiKey.length() - 4)
                : "[EMPTY/SHORT]";
        log.info(
                "Building OpenAIChatModel: model={}, baseUrl={}, apiKey={}, keyLen={}",
                openaiModelName,
                openaiBaseUrl,
                maskedKey,
                openaiApiKey != null ? openaiApiKey.length() : 0);
        OpenAIChatModel.Builder builder =
                OpenAIChatModel.builder()
                        .apiKey(openaiApiKey)
                        .modelName(openaiModelName)
                        .baseUrl(openaiBaseUrl)
                        .stream(openaiStream);
        if (openaiEndpointPath != null && !openaiEndpointPath.isBlank()) {
            builder.endpointPath(openaiEndpointPath);
        }
        GenerateOptions execOptions =
                GenerateOptions.builder()
                        .executionConfig(
                                ExecutionConfig.builder()
                                        .maxAttempts(execMaxAttempts)
                                        .initialBackoff(Duration.parse(execInitialBackoff))
                                        .maxBackoff(Duration.parse(execMaxBackoff))
                                        .timeout(Duration.parse(execTimeout))
                                        .build())
                        .build();
        builder.generateOptions(execOptions);
        return builder.build();
    }

    // -----------------------------------------------------------------
    //  Model bean #2 — DashScope (only when no OpenAI model is wired).
    //  Created when claw.dashscope.api-key is set AND no other Model
    //  bean (including the OpenAI one above) is present.
    // -----------------------------------------------------------------

    /**
     * Creates a {@link DashScopeChatModel} bean when {@code claw.dashscope.api-key} is
     * configured and no other {@link Model} bean is present. Skipped entirely when the property is
     * blank so that {@code Optional<Model>} injection sites receive {@code Optional.empty()}
     * instead of a null-valued bean.
     */
    @Bean
    @ConditionalOnMissingBean(Model.class)
    @ConditionalOnExpression("'${claw.dashscope.api-key:}' != ''")
    public Model dashscopeModel() {
        log.info("Building DashScopeChatModel: model={}", dashscopeModelName);
        return DashScopeChatModel.builder()
                .apiKey(dashscopeApiKey)
                .modelName(dashscopeModelName)
                .stream(dashscopeStream)
                .build();
    }

    // -----------------------------------------------------------------
    //  Core bootstrap — model injected as method parameter to avoid the
    //  circular dependency that would occur with field-level @Autowired.
    // -----------------------------------------------------------------

    @Bean
    public ClawBootstrap builderBootstrap(
            Optional<Model> modelOpt,
            ToolEventBus toolEventBus,
            ThinkingEventBus thinkingEventBus,
            io.agentscope.claw2.web.plan.PlanEventBus planEventBus,
            io.agentscope.claw2.web.plan.HitlEventBus hitlEventBus)
            throws IOException {
        Path home = resolveClawHome();
        ensureAgentscopeConfig(home);

        ClawBootstrap.Builder builder =
                ClawBootstrap.builder()
                        .cwd(home)
                        .thinkingEventBus(thinkingEventBus)
                        .planEventBus(planEventBus)
                        .hitlEventBus(hitlEventBus);

        if (modelOpt.isPresent()) {
            builder.model(modelOpt.get());
        } else {
            // Fail fast at startup with an actionable message — without a model every chat
            // request later NPEs deep inside ReActAgent on Model.getModelName(), which is
            // confusing to diagnose. Surface the misconfiguration here instead.
            throw new IllegalStateException(
                    "agentscope-claw cannot start without a model.\n"
                            + "  Configure one of the following before launching:\n"
                            + "    * set claw.openai.api-key (+ claw.openai.base-url) for OpenAI-compatible APIs,\n"
                            + "      e.g. SiliconFlow: base-url=https://api.siliconflow.cn/v1\n"
                            + "    * set DASHSCOPE_API_KEY environment variable, or\n"
                            + "    * set claw.dashscope.api-key in application.yml, or\n"
                            + "    * register your own io.agentscope.core.model.Model"
                            + " Spring @Bean.");
        }

        builder.configureAllAgents(b -> b.middleware(new ToolNotificationMiddleware(toolEventBus)));

        // Apply programmatic MCP tool deny list from claw.mcp-tool-deny property.
        // Each denied tool saves ~600-1700 tokens of context window, reducing the risk of
        // model timeouts and LLM tool-name hallucination.
        List<String> denyList = parseMcpToolDeny(mcpToolDeny);
        if (!denyList.isEmpty()) {
            log.info("MCP tool deny list active: {} tools will be excluded from all agents", denyList.size());
            builder.configureAllAgents(b -> b.extraToolDeny(denyList));
        }

        ClawBootstrap bootstrap = builder.build();

        // Build the chatui channel. Honor file-config bindings & dmScope when present, otherwise
        // default to a single shared session (DmScope.MAIN) since this is a local single-user app.
        ChannelConfigEntry ce =
                bootstrap.loadedConfig().getChannels() != null
                        ? bootstrap.loadedConfig().getChannels().get(ChatUiChannel.CHANNEL_ID)
                        : null;
        ChannelConfig chatuiCfg =
                ce != null
                        ? ce.toChannelConfig(ChatUiChannel.CHANNEL_ID)
                        : ChannelConfig.builder(ChatUiChannel.CHANNEL_ID)
                                .dmScope(DmScope.MAIN)
                                .build();
        ChatUiChannel webChannel = ChatUiChannel.create(chatuiCfg);

        // Pre-register file-resolved channels (dingtalk, wecom, …) into the channel manager so
        // bootstrap.start(webChannel) starts them alongside the always-on chatui channel.
        for (io.agentscope.harness.agent.gateway.channel.Channel ch :
                bootstrap.registeredChannels()) {
            if (ch != null && !ChatUiChannel.CHANNEL_ID.equals(ch.channelId())) {
                bootstrap.channelManager().register(ch);
            }
        }
        bootstrap.start(webChannel);

        log.info(
                "ClawBootstrap initialized: home={}, chatui dmScope={}, bindings={}, channels={}",
                home,
                chatuiCfg.dmScope(),
                chatuiCfg.bindings().size(),
                bootstrap.channelManager().channelIds());
        return bootstrap;
    }

    @Bean
    public ChatUiChannel chatUiChannel(ClawBootstrap bootstrap) {
        return (ChatUiChannel)
                bootstrap
                        .channelManager()
                        .getChannel(ChatUiChannel.CHANNEL_ID)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "ChatUiChannel not registered in ChannelManager"));
    }

    // -----------------------------------------------------------------
    //  Internal helpers
    // -----------------------------------------------------------------

    private Path resolveClawHome() {
        String raw = clawHome != null && !clawHome.isBlank() ? clawHome : "~/.agentscope/claw";
        if (raw.startsWith("~")) {
            raw = System.getProperty("user.home") + raw.substring(1);
        }
        return Paths.get(raw).toAbsolutePath().normalize();
    }

    /**
     * Auto-generates a minimal {@code agentscope.json} (and scaffolds the default agent
     * workspace) if it doesn't already exist. The generated config defines a single
     * {@code default} built-in agent with an explicit {@code workspace} of {@code "workspace"},
     * resolving to {@code ${clawHome}/workspace} (i.e. {@code ~/.agentscope/claw/workspace} by
     * default) so the main HarnessAgent's tree is right under {@code clawHome} rather than
     * buried beneath {@code agents/default/workspace}.
     */
    private void ensureAgentscopeConfig(Path home) throws IOException {
        Path configFile = home.resolve("agentscope.json");
        Path defaultWorkspace = home.resolve("workspace").normalize();

        if (Files.exists(configFile)) {
            return;
        }
        Files.createDirectories(home);
        Files.createDirectories(defaultWorkspace);

        String agentsJson =
                """
                {
                  "main": "default",
                  "agents": {
                    "default": {
                      "name": "%s",
                      "workspace": "workspace",
                      "sysPrompt": "%s"
                    }
                  }
                }
                """
                        .formatted(
                                agentName.replace("\"", "\\\""),
                                agentSysPrompt.replace("\"", "\\\"").replace("\n", "\\n"));

        Files.writeString(configFile, agentsJson);
        log.info("Auto-generated agent config at {}", configFile);

        WorkspaceScaffolder.scaffold(defaultWorkspace, agentName, agentSysPrompt);
    }

    /**
     * Parses a comma-separated tool deny list from the {@code claw.mcp-tool-deny} Spring property.
     * Trims whitespace, drops blank entries. Returns an empty list when the property is blank.
     */
    private static List<String> parseMcpToolDeny(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
