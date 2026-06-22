package io.agentscope.fundreview;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.DashScopeChatModel;
import io.agentscope.core.model.OpenAIChatModel;
import io.agentscope.core.tool.Toolkit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    private final AuditConfig config;
    /** Stored for NL mode — provides docx/output paths after loadReportData runs. */
    private volatile PythonToolBridge bridge;
    /** NL mode output dir override (set before bridge exists). */
    private volatile String nlOutputDir;

    public AuditService(AuditConfig config) {
        this.config = config;
    }

    /**
     * Run the full audit pipeline.
     *
     * @return AuditResult with issues and summary, streamed via SSE or collected.
     */
    public Mono<AuditResult> runAudit(AuditRequest request) {
        String apiKey = config.getLlm().getApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            return Mono.just(AuditResult.error(
                    "LLM API key not configured. "
                    + "Set DEEPSEEK_API_KEY environment variable."));
        }
        return Mono.fromCallable(() -> loadInputs(request))
                .flatMap(inputs -> {
                    Toolkit toolkit = initToolkit(inputs.marketPath);
                    return buildAgent(toolkit, inputs.sysPrompt())
                            .flatMap(agent -> executeAudit(agent, inputs));
                })
                .map(this::parseAuditResult)
                .flatMap(result -> {
                    // 自然语言模式：用 loadReportData 记录的实际路径生成批注文档
                    if (request.getQuestion() != null && !request.getQuestion().isBlank()) {
                        var nlReq = new AuditRequest();
                        nlReq.setDocxPath(bridge != null ? bridge.getCurrentDocxPath() : null);
                        nlReq.setOutputDir(bridge != null ? bridge.getCurrentOutputDir() : null);
                        nlReq.setOutputSuffix("nl");
                        if (nlReq.getDocxPath() == null) {
                            return Mono.just(result);
                        }
                        return generateOutputs(result, nlReq);
                    }
                    return generateOutputs(result, request);
                })
                .onErrorResume(e -> {
                    log.error("Audit failed", e);
                    return Mono.just(AuditResult.error(e.getMessage()));
                });
    }

    // ── Step 1: Load input files ──────────────────────────────────────

    private AuditInputs loadInputs(AuditRequest req) throws IOException {
        // 自然语言模式：用户直接说「审核 V1 的 2024Q3 报」
        if (req.getQuestion() != null && !req.getQuestion().isBlank()) {
            return loadFromQuestion(req);
        }

        String rulesPath = req.getRulesPath() != null
                ? req.getRulesPath() : config.getPaths().getRules();
        String sectionPath;
        String marketPath;

        // If docx is provided without preprocessed files, run preprocessing first
        if (req.getDocxPath() != null && !req.getDocxPath().isBlank()
                && (req.getSectionTextPath() == null || req.getSectionTextPath().isBlank())) {
            String outputDir = req.getOutputDir() != null && !req.getOutputDir().isBlank()
                    ? req.getOutputDir()
                    : Path.of(req.getDocxPath()).getParent().toString();
            String baseName = Path.of(req.getDocxPath()).getFileName().toString()
                    .replace(".docx", "");
            sectionPath = outputDir + "/" + baseName + "_section_text.json";
            marketPath = outputDir + "/" + baseName + "_market.json";

            // Only run preprocessing if output files don't exist
            if (!Files.exists(Path.of(sectionPath)) || !Files.exists(Path.of(marketPath))) {
                log.info("Running preprocessing for: {}", req.getDocxPath());
                runPreprocessing(req);
            }
        } else {
            sectionPath = req.getSectionTextPath() != null
                    ? req.getSectionTextPath() : config.getPaths().getSectionText();
            marketPath = req.getMarketPath() != null
                    ? req.getMarketPath() : config.getPaths().getMarket();
        }

        @SuppressWarnings("unchecked")
        var rules = (Map<String, Object>) mapper.readValue(Files.readString(Path.of(rulesPath)), Map.class);
        @SuppressWarnings("unchecked")
        var section = (Map<String, Object>) mapper.readValue(Files.readString(Path.of(sectionPath)), Map.class);

        String docxPath = req.getDocxPath() != null
                ? req.getDocxPath() : config.getPaths().getSectionText()
                    .replace("_section_text.json", ".docx");
        String outputDir = req.getOutputDir() != null
                ? req.getOutputDir() : Path.of(docxPath).getParent().toString();
        String suffix = req.getOutputSuffix() != null ? req.getOutputSuffix() : "all";

        return new AuditInputs(rules, section, buildSystemPrompt(rules),
                buildSectionPrompt(section), marketPath, docxPath, outputDir, suffix);
    }

    /** 自然语言模式：Agent 通过 loadReportData 工具自主取数。 */
    private AuditInputs loadFromQuestion(AuditRequest req) throws IOException {
        String rulesPath = req.getRulesPath() != null
                ? req.getRulesPath() : config.getPaths().getRules();
        @SuppressWarnings("unchecked")
        var rules = (Map<String, Object>) mapper.readValue(
                Files.readString(Path.of(rulesPath)), Map.class);

        // sys prompt = SKILL.md + rules + report catalog
        String sysPrompt = buildSystemPromptWithCatalog(rules);

        // section prompt = 用户的自然语言问题 + JSON输出指令
        String sectionPrompt = req.getQuestion()
                + "\n\n请调用 loadReportData 工具获取报告全文后，逐段对照规则进行审核。"
                + "每发现一个问题，输出一行JSON。"
                + "如果没有问题，输出 {\"status\":\"no_issues\"}";

        // 如果请求指定了 output_dir，记下来等 bridge 创建后再设
        this.nlOutputDir = req.getOutputDir();

        // market 用默认配置（loadReportData 会更新）
        String marketPath = config.getPaths().getMarket();

        return new AuditInputs(rules,
                Map.of("fund_name", "待加载", "paragraphs", List.of()),
                sysPrompt, sectionPrompt, marketPath, null, null, "nl");
    }

    /** 构建报告目录文本，追加到系统提示词中。 */
    private String buildReportCatalog() {
        var reports = config.getReports();
        if (reports == null || reports.isEmpty()) return "";
        var sb = new StringBuilder();
        sb.append("\n\n---\n\n## 可审核报告目录\n\n");
        sb.append("以下是你可以通过 loadReportData 工具加载的报告标识：\n\n");
        for (var r : reports) {
            sb.append("- **").append(r.getId()).append("**");
            if (r.getStartDate() != null && r.getEndDate() != null) {
                sb.append("（").append(r.getStartDate()).append(" ~ ").append(r.getEndDate()).append("）");
            }
            sb.append("\n");
        }
        sb.append("\n收到审核请求时，先调用 loadReportData 获取报告全文，然后逐规则逐段审核。\n");
        return sb.toString();
    }

    /** 构建含报告目录的系统提示词（自然语言模式用）。 */
    private String buildSystemPromptWithCatalog(Map<String, Object> rules) throws IOException {
        return buildSystemPrompt(rules) + buildReportCatalog();
    }

    /** Run Python preprocessing (section extraction + market data). */
    private void runPreprocessing(AuditRequest req) throws IOException {
        String workDir = resolveEnvVar(config.getMcpServer().getWorkDir());
        String mainPy = workDir + "/scripts/main.py";

        var cmd = new java.util.ArrayList<String>();
        cmd.add("python3");
        cmd.add(mainPy);
        cmd.add(req.getDocxPath());
        cmd.add("--agent-mode");

        if (req.getExcelPath() != null && !req.getExcelPath().isBlank()) {
            cmd.add("--excel");
            cmd.add(req.getExcelPath());
        }
        if (req.getStartDate() != null && !req.getStartDate().isBlank()) {
            cmd.add("--start");
            cmd.add(req.getStartDate());
        }
        if (req.getEndDate() != null && !req.getEndDate().isBlank()) {
            cmd.add("--end");
            cmd.add(req.getEndDate());
        }
        if (req.isExcelOnly()) {
            cmd.add("--excel-only");
        }
        String outputDir = req.getOutputDir() != null && !req.getOutputDir().isBlank()
                ? req.getOutputDir()
                : Path.of(req.getDocxPath()).getParent().toString();
        cmd.add("-d");
        cmd.add(outputDir);

        log.info("Preprocessing: {}", String.join(" ", cmd));
        var pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        try {
            Process p = pb.start();
            String out = new String(p.getInputStream().readAllBytes());
            int exit = p.waitFor();
            log.info("Preprocessing exit={}\n{}", exit, out);
            if (exit != 0) {
                throw new IOException("Preprocessing failed: " + out);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Preprocessing interrupted", e);
        }
    }

    /**
     * Build system prompt from SKILL.md + rules_template.json.
     * No hand-written prompt — the SKILL.md IS the prompt.
     */
    private String buildSystemPrompt(Map<String, Object> rules) throws IOException {
        String skillContent = loadSkillMd();

        var sb = new StringBuilder();
        sb.append(skillContent);
        sb.append("\n\n---\n\n");
        sb.append("## 附录：rules_template.json（24条规则完整定义）\n\n");
        sb.append(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(rules));
        return sb.toString();
    }

    /** Load SKILL.md from the work-dir, stripping YAML frontmatter. */
    private String loadSkillMd() throws IOException {
        String workDir = resolveEnvVar(config.getMcpServer().getWorkDir());
        String content = Files.readString(Path.of(workDir, "SKILL.md"));

        // Strip YAML frontmatter (between --- delimiters)
        if (content.startsWith("---")) {
            int end = content.indexOf("---", 3);
            if (end > 0) {
                content = content.substring(end + 3).trim();
            }
        }
        return content;
    }

    /** Build the section text prompt. */
    @SuppressWarnings("unchecked")
    private String buildSectionPrompt(Map<String, Object> section) {
        var sb = new StringBuilder();
        sb.append("请审核以下基金季度报告「报告期内基金的投资策略和运作分析」章节：\n\n");

        String fundName = (String) section.getOrDefault("fund_name", "未知基金");
        String reportType = (String) section.getOrDefault("report_type", "");
        sb.append("基金名称：").append(fundName).append("\n");
        sb.append("报告类型：").append(reportType).append("\n\n");

        // Flat structure: paragraphs is a direct array
        var paragraphs = (List<Map<String, Object>>) section.get("paragraphs");
        if (paragraphs != null) {
            sb.append("=== 正文（共").append(paragraphs.size()).append("段） ===\n\n");
            for (var para : paragraphs) {
                int idx = (int) para.get("index");
                String text = (String) para.get("text");
                sb.append("[第").append(idx).append("段] ").append(text).append("\n\n");
            }
        }

        sb.append("\n=== 审核要求 ===\n");
        sb.append("请对以上文本，逐段对照规则进行审核。每发现一个问题，输出一行JSON。\n");
        sb.append("如果没有问题，输出 {\"status\":\"no_issues\"}\n");
        return sb.toString();
    }

    // ── Step 2: Initialize toolkit with Python tool bridge ─────────────

    private Toolkit initToolkit(String marketPath) {
        String projectDir = resolveEnvVar(config.getMcpServer().getWorkDir());
        log.info("Initializing Python tool bridge, dir: {}, market: {}", projectDir, marketPath);

        PythonToolBridge b = new PythonToolBridge(projectDir, marketPath,
                config.getReports());
        this.bridge = b;
        if (nlOutputDir != null && !nlOutputDir.isBlank()) {
            b.setPreferredOutputDir(nlOutputDir);
        }
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(b);
        log.info("Tools registered: {}", toolkit.getToolNames());
        return toolkit;
    }

    // ── Step 3: Build Agent ────────────────────────────────────────────

    private Mono<ReActAgent> buildAgent(Toolkit toolkit, String sysPrompt) {
        return Mono.fromCallable(() -> {
            var llmCfg = config.getLlm();
            String apiKey = llmCfg.getApiKey();
            String provider = llmCfg.getProvider();
            String modelName = llmCfg.getModel();

            io.agentscope.core.model.Model model;
            if ("deepseek".equalsIgnoreCase(provider) || "openai".equalsIgnoreCase(provider)) {
                String baseUrl = llmCfg.getBaseUrl();
                if (baseUrl == null || baseUrl.isBlank()) {
                    baseUrl = "https://api.deepseek.com";
                }
                log.info("Using OpenAI-compatible model: {} baseUrl={}", modelName, baseUrl);
                model = OpenAIChatModel.builder()
                        .apiKey(apiKey)
                        .baseUrl(baseUrl)
                        .modelName(modelName)
                        .stream(false)
                        .build();
            } else {
                log.info("Using DashScope model: {}", modelName);
                model = DashScopeChatModel.builder()
                        .apiKey(apiKey)
                        .modelName(modelName)
                        .stream(false)
                        .build();
            }

            return ReActAgent.builder()
                    .name("FundReportReviewer")
                    .sysPrompt(sysPrompt)
                    .model(model)
                    .toolkit(toolkit)
                    .maxIters(100)
                    .build();
        });
    }

    // ── Step 4: Execute audit ──────────────────────────────────────────

    private Mono<String> executeAudit(ReActAgent agent, AuditInputs inputs) {
        log.info("Starting audit execution...");
        Msg userMsg = Msg.builder()
                .role(MsgRole.USER)
                .content(TextBlock.builder().text(inputs.sectionPrompt()).build())
                .build();

        return agent.call(userMsg)
                .map(Msg::getTextContent)
                .doOnNext(result -> log.info("Audit completed, output length: {}",
                        result != null ? result.length() : 0));
    }

    // ── Step 5: Parse result ───────────────────────────────────────────

    private AuditResult parseAuditResult(String rawOutput) {
        if (rawOutput == null || rawOutput.isBlank()) {
            return AuditResult.error("Agent returned empty output");
        }
        try {
            return mapper.readValue(rawOutput, AuditResult.class);
        } catch (JsonProcessingException e) {
            // Extract JSON objects from various formats
            var issues = new java.util.ArrayList<Map<String, Object>>();

            // Strip markdown code blocks
            String text = rawOutput
                    .replaceAll("```json\\s*", "")
                    .replaceAll("```\\s*", "");

            // Method 1: try JSON array
            try {
                @SuppressWarnings("unchecked")
                var list = (List<Map<String, Object>>) mapper.readValue(text.trim(), List.class);
                issues.addAll(list);
            } catch (JsonProcessingException ignored) {
                // Method 2: JSON Lines (one object per line)
                for (String line : text.split("\n")) {
                    line = line.trim();
                    if (line.startsWith("{") && (line.endsWith("}") || line.endsWith("},"))) {
                        if (line.endsWith(",")) line = line.substring(0, line.length() - 1);
                        try {
                            @SuppressWarnings("unchecked")
                            var issue = (Map<String, Object>) mapper.readValue(line, Map.class);
                            String status = (String) issue.get("status");
                            if (!"no_issues".equals(status)) {
                                issues.add(issue);
                            }
                        } catch (JsonProcessingException ignored2) {}
                    }
                }
            }

            var result = new AuditResult();
            result.setStatus("completed");
            result.setIssues(issues);
            result.setSummary("审核完成，发现 " + issues.size() + " 个问题");
            result.setRawOutput(rawOutput.substring(0, Math.min(2000, rawOutput.length())));
            log.info("Parsed {} issues from {} chars raw output. First 300: {}",
                    issues.size(), rawOutput.length(),
                    rawOutput.substring(0, Math.min(300, rawOutput.length())).replace("\n", "\\n"));
            return result;
        }
    }

    // ── Step 6: Generate output files (.docx + .md) ────────────────────

    private Mono<AuditResult> generateOutputs(AuditResult result, AuditRequest req) {
        if (!"completed".equals(result.getStatus()) || result.getIssues().isEmpty()) {
            return Mono.just(result);
        }
        return Mono.fromCallable(() -> {
            String projectDir = resolveEnvVar(config.getMcpServer().getWorkDir());
            // Resolve docx path: request > config default
            String origDocx = req.getDocxPath();
            if (origDocx == null || origDocx.isBlank()) {
                origDocx = config.getPaths().getSectionText()
                        .replace("_section_text.json", ".docx");
            }
            String outputDir = req.getOutputDir() != null && !req.getOutputDir().isBlank()
                    ? req.getOutputDir()
                    : Path.of(origDocx).getParent().toString();
            String suffix = req.getOutputSuffix() != null && !req.getOutputSuffix().isBlank()
                    ? req.getOutputSuffix() : "agentscope";
            String baseName = Path.of(origDocx).getFileName().toString()
                    .replace(".docx", "") + "_" + suffix;
            String sourceFile = baseName + ".docx";

            // Build properly formatted issues JSON for output_generator.py
            Map<String, Object> issuesData = new HashMap<>();
            issuesData.put("source_file", sourceFile);

            // Assign sequential IDs and count by severity
            int[] bySeverity = new int[4]; // 1-3
            List<Map<String, Object>> enriched = new java.util.ArrayList<>();
            int id = 1;
            for (Map<String, Object> issue : result.getIssues()) {
                int sev = issue.containsKey("severity")
                        ? ((Number) issue.get("severity")).intValue() : 3;
                if (sev >= 1 && sev <= 3) bySeverity[sev]++;

                issue.putIfAbsent("id", id++);
                issue.putIfAbsent("location",
                        "第" + issue.getOrDefault("para_index", "?") + "段");
                issue.putIfAbsent("original_text",
                        issue.getOrDefault("original_text", ""));
                enriched.add(issue);
            }

            // Summary
            Map<String, Object> summary = new HashMap<>();
            summary.put("total", result.getIssues().size());
            Map<String, Integer> bySevMap = new HashMap<>();
            bySevMap.put("1", bySeverity[1]);
            bySevMap.put("2", bySeverity[2]);
            bySevMap.put("3", bySeverity[3]);
            summary.put("by_severity", bySevMap);
            issuesData.put("summary", summary);
            issuesData.put("issues", enriched);

            // Write issues JSON
            Path issuesPath = Path.of(outputDir, baseName + "_issues.json");
            mapper.writerWithDefaultPrettyPrinter()
                    .writeValue(issuesPath.toFile(), issuesData);
            log.info("Issues saved to: {}", issuesPath);

            // Call Python output_generator.py
            ProcessBuilder pb = new ProcessBuilder(
                    "python3",
                    projectDir + "/scripts/output_generator.py",
                    "--issues", issuesPath.toString(),
                    "--docx", origDocx,
                    "--output-dir", outputDir);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String pOutput = new String(p.getInputStream().readAllBytes());
            int exit = p.waitFor();
            log.info("output_generator exit={} output={}", exit, pOutput.trim());

            if (exit == 0) {
                result.setAnnotatedDocxPath(
                        outputDir + "/" + baseName + "_AI审核意见.docx");
                result.setIssuesReportMdPath(
                        outputDir + "/" + baseName + "_issues_report.md");
            } else {
                log.warn("output_generator failed: {}", pOutput);
            }
            return result;
        });
    }

    // ── Helpers ────────────────────────────────────────────────────────

    private static final Pattern ENV_VAR_PATTERN =
            Pattern.compile("\\$\\{([^}:]+)(?::([^}]*))?}");

    private String resolveEnvVar(String value) {
        if (value == null) return null;
        return ENV_VAR_PATTERN.matcher(value).replaceAll(match -> {
            String envValue = System.getenv(match.group(1));
            if (envValue != null && !envValue.isEmpty()) return envValue;
            String defaultValue = match.group(2);
            return defaultValue != null ? defaultValue : "";
        });
    }

    // ── Inner types ────────────────────────────────────────────────────

    private record AuditInputs(
            Map<String, Object> rules,
            Map<String, Object> section,
            String sysPrompt,
            String sectionPrompt,
            String marketPath,
            String docxPath,
            String outputDir,
            String outputSuffix) {}
}
