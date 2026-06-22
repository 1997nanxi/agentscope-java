package io.agentscope.fundreview;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
@ConfigurationProperties(prefix = "fund-review")
public class AuditConfig {

    private McpServer mcpServer = new McpServer();
    private Paths paths = new Paths();
    private Llm llm = new Llm();
    private List<ReportEntry> reports = List.of();

    public McpServer getMcpServer() { return mcpServer; }
    public void setMcpServer(McpServer v) { this.mcpServer = v; }
    public Paths getPaths() { return paths; }
    public void setPaths(Paths v) { this.paths = v; }
    public Llm getLlm() { return llm; }
    public void setLlm(Llm v) { this.llm = v; }
    public List<ReportEntry> getReports() { return reports; }
    public void setReports(List<ReportEntry> v) { this.reports = v; }

    public static class McpServer {
        private String command;
        private List<String> args;
        private String workDir;
        private Map<String, String> env;
        public String getCommand() { return command; }
        public void setCommand(String v) { this.command = v; }
        public List<String> getArgs() { return args; }
        public void setArgs(List<String> v) { this.args = v; }
        public String getWorkDir() { return workDir; }
        public void setWorkDir(String v) { this.workDir = v; }
        public Map<String, String> getEnv() { return env; }
        public void setEnv(Map<String, String> v) { this.env = v; }
    }

    public static class Paths {
        private String rules;
        private String sectionText;
        private String market;
        public String getRules() { return rules; }
        public void setRules(String v) { this.rules = v; }
        public String getSectionText() { return sectionText; }
        public void setSectionText(String v) { this.sectionText = v; }
        public String getMarket() { return market; }
        public void setMarket(String v) { this.market = v; }
    }

    public static class Llm {
        private String provider = "dashscope";
        private String apiKey;
        private String model = "qwen-max";
        private String baseUrl;
        public String getProvider() { return provider; }
        public void setProvider(String v) { this.provider = v; }
        public String getApiKey() { return apiKey; }
        public void setApiKey(String v) { this.apiKey = v; }
        public String getModel() { return model; }
        public void setModel(String v) { this.model = v; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String v) { this.baseUrl = v; }
    }

    /** 可审核报告条目。用于 loadReportData 工具根据 reportId 定位文件。 */
    public static class ReportEntry {
        private String id;
        private String docxPath;
        private String excelPath;
        private String startDate;
        private String endDate;
        private boolean excelOnly;

        public String getId() { return id; }
        public void setId(String v) { this.id = v; }
        public String getDocxPath() { return docxPath; }
        public void setDocxPath(String v) { this.docxPath = v; }
        public String getExcelPath() { return excelPath; }
        public void setExcelPath(String v) { this.excelPath = v; }
        public String getStartDate() { return startDate; }
        public void setStartDate(String v) { this.startDate = v; }
        public String getEndDate() { return endDate; }
        public void setEndDate(String v) { this.endDate = v; }
        public boolean isExcelOnly() { return excelOnly; }
        public void setExcelOnly(boolean v) { this.excelOnly = v; }
    }
}
