package io.agentscope.fundreview;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class AuditResult {

    private String status;
    private String summary;
    private List<Map<String, Object>> issues = new ArrayList<>();
    private String error;
    private String rawOutput;
    private String annotatedDocxPath;
    private String issuesReportMdPath;

    public static AuditResult error(String message) {
        var r = new AuditResult();
        r.setStatus("error");
        r.setError(message);
        return r;
    }

    public String getStatus() { return status; }
    public void setStatus(String v) { this.status = v; }
    public String getSummary() { return summary; }
    public void setSummary(String v) { this.summary = v; }
    public List<Map<String, Object>> getIssues() { return issues; }
    public void setIssues(List<Map<String, Object>> v) { this.issues = v; }
    public String getError() { return error; }
    public void setError(String v) { this.error = v; }
    public String getRawOutput() { return rawOutput; }
    public void setRawOutput(String v) { this.rawOutput = v; }
    public String getAnnotatedDocxPath() { return annotatedDocxPath; }
    public void setAnnotatedDocxPath(String v) { this.annotatedDocxPath = v; }
    public String getIssuesReportMdPath() { return issuesReportMdPath; }
    public void setIssuesReportMdPath(String v) { this.issuesReportMdPath = v; }
}
