package io.agentscope.core.plan;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@JsonPropertyOrder({"id", "order", "title", "tool", "status", "confirm_policy",
        "depends_on", "result", "error_message", "started_at", "completed_at"})
public class PlanStep {
    private String id;
    private int order;
    private String title;
    private String tool;
    private StepStatus status;
    private ConfirmPolicy confirmPolicy;
    private List<String> dependsOn;
    private String result;
    private String errorMessage;
    private Instant startedAt;
    private Instant completedAt;

    public PlanStep() {
        this.id = UUID.randomUUID().toString();
        this.status = StepStatus.PENDING;
        this.confirmPolicy = ConfirmPolicy.ASK;
        this.dependsOn = new ArrayList<>();
    }

    @JsonCreator
    public PlanStep(
            @JsonProperty("id") String id,
            @JsonProperty("order") int order,
            @JsonProperty("title") String title,
            @JsonProperty("tool") String tool,
            @JsonProperty("status") StepStatus status,
            @JsonProperty("confirm_policy") ConfirmPolicy confirmPolicy,
            @JsonProperty("depends_on") List<String> dependsOn,
            @JsonProperty("result") String result,
            @JsonProperty("error_message") String errorMessage) {
        this.id = id != null ? id : UUID.randomUUID().toString();
        this.order = order;
        this.title = title;
        this.tool = tool;
        this.status = status != null ? status : StepStatus.PENDING;
        this.confirmPolicy = confirmPolicy != null ? confirmPolicy : ConfirmPolicy.ASK;
        this.dependsOn = dependsOn != null ? new ArrayList<>(dependsOn) : new ArrayList<>();
        this.result = result;
        this.errorMessage = errorMessage;
    }

    @JsonProperty("id") public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    @JsonProperty("order") public int getOrder() { return order; }
    public void setOrder(int order) { this.order = order; }
    @JsonProperty("title") public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    @JsonProperty("tool") public String getTool() { return tool; }
    public void setTool(String tool) { this.tool = tool; }
    @JsonProperty("status") public StepStatus getStatus() { return status; }
    public void setStatus(StepStatus status) { this.status = status; }
    @JsonProperty("confirm_policy") public ConfirmPolicy getConfirmPolicy() { return confirmPolicy; }
    public void setConfirmPolicy(ConfirmPolicy p) { this.confirmPolicy = p; }
    @JsonProperty("depends_on") public List<String> getDependsOn() { return dependsOn; }
    public void setDependsOn(List<String> d) { this.dependsOn = d; }
    @JsonProperty("result") public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }
    @JsonProperty("error_message") public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String e) { this.errorMessage = e; }
    @JsonProperty("started_at") public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant t) { this.startedAt = t; }
    @JsonProperty("completed_at") public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant t) { this.completedAt = t; }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof PlanStep other && Objects.equals(id, other.id));
    }
    @Override public int hashCode() { return Objects.hash(id); }
    @Override
    public String toString() {
        return "PlanStep{id='%s', order=%d, title='%s', status=%s, policy=%s}"
                .formatted(id, order, title, status, confirmPolicy);
    }
}
