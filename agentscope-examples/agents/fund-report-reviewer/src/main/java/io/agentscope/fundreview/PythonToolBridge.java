package io.agentscope.fundreview;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Bridge to existing Python audit tools — no rewrite, just subprocess calls.
 *
 * <p>The 4 audit tools (check_format, lookup_index, lookup_industry, lookup_stock)
 * plus the data-loading tool (loadReportData) are implemented in Python at
 * {@code scripts/tools.py} and {@code scripts/mcp_tools/*.py}. We call them
 * via {@code python3 -c "..." } using the exact same Python functions.
 *
 * <p>This avoids MCP protocol overhead while keeping the Python tools as
 * the single source of truth.
 */
public class PythonToolBridge {

    private static final Logger log = LoggerFactory.getLogger(PythonToolBridge.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    private final String projectDir;
    /** Mutable — updated by loadReportData after preprocessing produces a new market.json. */
    private volatile String marketPath;
    /** Pre-set by AuditService — output directory override (NL mode). */
    private volatile String preferredOutputDir;
    /** Set by loadReportData — the original docx path for output generation. */
    private volatile String currentDocxPath;
    /** Set by loadReportData — the output directory for generated files. */
    private volatile String currentOutputDir;

    /** Report catalog: id → entry. Used by loadReportData to resolve reportId. */
    private final List<AuditConfig.ReportEntry> reports;

    public PythonToolBridge(String projectDir, String marketPath,
                            List<AuditConfig.ReportEntry> reports) {
        this.projectDir = projectDir;
        this.marketPath = marketPath;
        this.reports = reports;
    }

    // ════════════════════════════════════════════════════════════════
    // Tool: loadReportData — fetch report text + market data (NEW)
    // ════════════════════════════════════════════════════════════════

    @Tool(description = "根据报告标识加载待审核的基金季报原文和行情基准数据。"
            + "调用此工具获取报告全文后，再逐规则逐段审核。"
            + "reportId 示例：'V1/2024年第三季度'。可用标识见系统提示词中的「可审核报告目录」。")
    public String loadReportData(
            @ToolParam(name = "reportId", description = "报告标识，如 'V1/2024年第三季度'")
            String reportId) {
        log.info("loadReportData called with reportId: {}", reportId);

        // 1. Look up report in catalog
        AuditConfig.ReportEntry entry = null;
        for (var r : reports) {
            if (r.getId().equals(reportId)) {
                entry = r;
                break;
            }
        }
        if (entry == null) {
            return "{\"error\": \"未找到报告 '" + reportId + "'，"
                    + "请检查报告标识。可用的报告见系统提示词中的「可审核报告目录」。\"}";
        }

        try {
            // 2. Resolve paths — use preferred dir if set, otherwise temp
            String docxPath = resolveEnvVar(entry.getDocxPath());
            String outputDir = (preferredOutputDir != null && !preferredOutputDir.isBlank())
                    ? preferredOutputDir
                    : Files.createTempDirectory("fund-review-").toString();
            String baseName = Path.of(docxPath).getFileName().toString()
                    .replace(".docx", "");

            // 3. Run Python preprocessing (section extraction + market data)
            String mainPy = projectDir + "/scripts/main.py";
            var cmd = new java.util.ArrayList<String>();
            cmd.add("python3");
            cmd.add(mainPy);
            cmd.add(docxPath);
            cmd.add("--agent-mode");
            cmd.add("-d");
            cmd.add(outputDir);

            if (entry.getExcelPath() != null && !entry.getExcelPath().isBlank()) {
                cmd.add("--excel");
                cmd.add(resolveEnvVar(entry.getExcelPath()));
            }
            if (entry.getStartDate() != null && !entry.getStartDate().isBlank()) {
                cmd.add("--start");
                cmd.add(entry.getStartDate());
            }
            if (entry.getEndDate() != null && !entry.getEndDate().isBlank()) {
                cmd.add("--end");
                cmd.add(entry.getEndDate());
            }
            if (entry.isExcelOnly()) {
                cmd.add("--excel-only");
            }

            log.info("Running preprocessing: {}", String.join(" ", cmd));
            var pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String procOut = new String(p.getInputStream().readAllBytes());
            int exit = p.waitFor();
            log.info("Preprocessing exit={}\n{}", exit, procOut);
            if (exit != 0) {
                return "{\"error\": \"预处理失败: " + escapePy(procOut) + "\"}";
            }

            // 4. Read section_text.json
            String sectionPath = outputDir + "/" + baseName + "_section_text.json";
            String marketJsonPath = outputDir + "/" + baseName + "_market.json";
            if (!Files.exists(Path.of(sectionPath))) {
                return "{\"error\": \"预处理未生成 section_text.json，请检查报告标识是否正确\"}";
            }

            @SuppressWarnings("unchecked")
            var section = (Map<String, Object>) mapper.readValue(
                    Files.readString(Path.of(sectionPath)), Map.class);

            // 5. Update mutable state so AuditService can generate output files
            this.currentDocxPath = docxPath;
            this.currentOutputDir = outputDir;
            if (Files.exists(Path.of(marketJsonPath))) {
                this.marketPath = marketJsonPath;
                log.info("marketPath updated to: {}", marketJsonPath);
            }

            // 6. Format section text for Agent review
            StringBuilder sb = new StringBuilder();
            sb.append("报告已加载，以下是待审核的正文：\n\n");
            String fundName = (String) section.getOrDefault("fund_name", "未知基金");
            sb.append("基金名称：").append(fundName).append("\n\n");

            @SuppressWarnings("unchecked")
            var paragraphs = (List<Map<String, Object>>) section.get("paragraphs");
            if (paragraphs != null) {
                sb.append("正文（共").append(paragraphs.size()).append("段）：\n\n");
                for (var para : paragraphs) {
                    int idx = (int) para.get("index");
                    String text = (String) para.get("text");
                    sb.append("[第").append(idx).append("段] ").append(text).append("\n\n");
                }
            }
            sb.append("\n请立即开始逐段审核，按规则输出所有问题。");

            log.info("loadReportData success: {} paragraphs", paragraphs != null ? paragraphs.size() : 0);
            return sb.toString();

        } catch (Exception e) {
            log.error("loadReportData failed", e);
            return "{\"error\": \"加载报告失败: " + escapePy(e.getMessage()) + "\"}";
        }
    }

    // ════════════════════════════════════════════════════════════════
    // Tool: check_format — format issues (R14-R17)
    // ════════════════════════════════════════════════════════════════

    @Tool(description = "检查文本格式问题：多余空格、中英文标点混用、大小写不规范、缩进问题。返回格式问题列表。")
    public String checkFormat(
            @ToolParam(name = "text", description = "待检查的文本内容")
            String text,
            @ToolParam(name = "para_index", description = "段落索引（从0开始）")
            int paraIndex) {
        String code = String.format(
                "import sys, json; sys.path.insert(0, '%s'); "
                + "from scripts.tools import check_format; "
                + "result = check_format('''%s''', %d); "
                + "print(json.dumps(result, ensure_ascii=False))",
                escapePy(projectDir), escapePy(text), paraIndex);
        return runPython(code);
    }

    // ════════════════════════════════════════════════════════════════
    // Tool: lookup_index — index return lookup (R6)
    // ════════════════════════════════════════════════════════════════

    @Tool(description = "查询指数在报告期内的参考涨跌幅。name 示例：'沪深300'、'科创50指数'。返回指数代码、名称和涨跌幅。")
    public String lookupIndex(
            @ToolParam(name = "name", description = "指数名称，如'沪深300'、'上证指数'")
            String name) {
        String mp = this.marketPath;
        String code = String.format(
                "import sys, json; sys.path.insert(0, '%s'); "
                + "from scripts.tools import lookup_index; "
                + "market_path = '%s'; "
                + "market = json.load(open(market_path)) if market_path and __import__('os').path.exists(market_path) else {}; "
                + "result = lookup_index('%s', market); "
                + "print(json.dumps(result, ensure_ascii=False))",
                escapePy(projectDir),
                escapePy(mp != null ? mp : ""),
                escapePy(name));
        return runPython(code);
    }

    // ════════════════════════════════════════════════════════════════
    // Tool: lookup_industry — industry return lookup (R7)
    // ════════════════════════════════════════════════════════════════

    @Tool(description = "查询行业在报告期内的参考涨跌幅和排名。category 为'申万'或'中信'。")
    public String lookupIndustry(
            @ToolParam(name = "name", description = "行业名称，如'电子'、'医药生物'")
            String name,
            @ToolParam(name = "category", description = "行业分类体系：'申万'或'中信'")
            String category) {
        String mp = this.marketPath;
        String code = String.format(
                "import sys, json; sys.path.insert(0, '%s'); "
                + "from scripts.tools import lookup_industry; "
                + "market_path = '%s'; "
                + "market = json.load(open(market_path)) if market_path and __import__('os').path.exists(market_path) else {}; "
                + "result = lookup_industry('%s', '%s', market); "
                + "print(json.dumps(result, ensure_ascii=False))",
                escapePy(projectDir),
                escapePy(mp != null ? mp : ""),
                escapePy(name), escapePy(category));
        return runPython(code);
    }

    // ════════════════════════════════════════════════════════════════
    // Tool: lookup_stock — public company check (R4)
    // ════════════════════════════════════════════════════════════════

    @Tool(description = "查询公司名是否为上市公司。返回是否上市、所属市场和建议。")
    public String lookupStock(
            @ToolParam(name = "name", description = "公司名称")
            String name) {
        String code = String.format(
                "import sys, json; sys.path.insert(0, '%s'); "
                + "from scripts.tools import lookup_stock; "
                + "result = lookup_stock('%s'); "
                + "print(json.dumps(result, ensure_ascii=False))",
                escapePy(projectDir), escapePy(name));
        return runPython(code);
    }

    // ════════════════════════════════════════════════════════════════
    // Helper: run Python code and return stdout
    // ════════════════════════════════════════════════════════════════

    private String runPython(String code) {
        try {
            ProcessBuilder pb = new ProcessBuilder("python3", "-c", code);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
            }
            int exit = p.waitFor();
            if (exit != 0) {
                log.warn("Python tool exited with code {}: {}", exit, sb);
                return "{\"error\": \"Python tool failed with exit code " + exit + "\"}";
            }
            return sb.toString();
        } catch (Exception e) {
            log.error("Python tool call failed", e);
            return "{\"error\": \"" + escapePy(e.getMessage()) + "\"}";
        }
    }

    public void setPreferredOutputDir(String dir) { this.preferredOutputDir = dir; }
    public String getCurrentDocxPath() { return currentDocxPath; }
    public String getCurrentOutputDir() { return currentOutputDir; }

    /** Escape a string for safe embedding in Python triple-quoted string. */
    private static String escapePy(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("'", "\\'")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    /** Resolve ${ENV_VAR:default} patterns in a path string. */
    private static String resolveEnvVar(String value) {
        if (value == null) return null;
        var pattern = java.util.regex.Pattern.compile("\\$\\{([^}:]+)(?::([^}]*))?}");
        return pattern.matcher(value).replaceAll(match -> {
            String envValue = System.getenv(match.group(1));
            if (envValue != null && !envValue.isEmpty()) return envValue;
            String defaultValue = match.group(2);
            return defaultValue != null ? defaultValue : "";
        });
    }
}
