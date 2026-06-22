package io.agentscope.fundreview;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Request body for the audit API.
 * All paths default to the configured values in application.yml if null.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AuditRequest {

    /** Path to the original .docx file. */
    @JsonProperty("docx_path")
    private String docxPath;

    /** Path to section_text.json (preprocessed by Python). */
    @JsonProperty("section_text_path")
    private String sectionTextPath;

    /** Path to market.json (preprocessed by Python). */
    @JsonProperty("market_path")
    private String marketPath;

    /** Path to rules_template.json. Default: from config. */
    @JsonProperty("rules_path")
    private String rulesPath;

    /** Output directory. Default: same as docx directory. */
    @JsonProperty("output_dir")
    private String outputDir;

    /** Suffix for output files to distinguish different runs. */
    @JsonProperty("output_suffix")
    private String outputSuffix = "agentscope";

    // ── Preprocessing parameters (optional) ──────────────────────────

    /** Excel file with industry/market reference data. */
    @JsonProperty("excel_path")
    private String excelPath;

    /** Report period start date (YYYY-MM-DD). Auto-inferred from filename if omitted. */
    @JsonProperty("start_date")
    private String startDate;

    /** Report period end date (YYYY-MM-DD). Auto-inferred from filename if omitted. */
    @JsonProperty("end_date")
    private String endDate;

    /** Use only Excel cache, skip baostock (for V1 test cases). */
    @JsonProperty("excel_only")
    private boolean excelOnly;

    // ── 自然语言模式 ──────────────────────────────────────────

    /** 自然语言问题（如「审核 V1 的 2024年第三季度报」）。不为空时走 Agent 自主取数链路。 */
    @JsonProperty("question")
    private String question;

    public String getDocxPath() { return docxPath; }
    public void setDocxPath(String v) { this.docxPath = v; }
    public String getSectionTextPath() { return sectionTextPath; }
    public void setSectionTextPath(String v) { this.sectionTextPath = v; }
    public String getMarketPath() { return marketPath; }
    public void setMarketPath(String v) { this.marketPath = v; }
    public String getRulesPath() { return rulesPath; }
    public void setRulesPath(String v) { this.rulesPath = v; }
    public String getOutputDir() { return outputDir; }
    public void setOutputDir(String v) { this.outputDir = v; }
    public String getOutputSuffix() { return outputSuffix; }
    public void setOutputSuffix(String v) { this.outputSuffix = v; }
    public String getExcelPath() { return excelPath; }
    public void setExcelPath(String v) { this.excelPath = v; }
    public String getStartDate() { return startDate; }
    public void setStartDate(String v) { this.startDate = v; }
    public String getEndDate() { return endDate; }
    public void setEndDate(String v) { this.endDate = v; }
    public boolean isExcelOnly() { return excelOnly; }
    public void setExcelOnly(boolean v) { this.excelOnly = v; }
    public String getQuestion() { return question; }
    public void setQuestion(String v) { this.question = v; }
}
