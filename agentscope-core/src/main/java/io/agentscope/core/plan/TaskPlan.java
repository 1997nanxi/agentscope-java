package io.agentscope.core.plan;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@JsonPropertyOrder({"id", "title", "description", "status", "steps",
        "current_step_index", "created_at", "updated_at"})
public class TaskPlan {
    private String id;
    private String title;
    private String description;
    private PlanStatus status;
    private List<PlanStep> steps;
    private int currentStepIndex;
    private Instant createdAt;
    private Instant updatedAt;

    public TaskPlan() {
        this.id = UUID.randomUUID().toString();
        this.status = PlanStatus.DRAFT;
        this.steps = new ArrayList<>();
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    @JsonCreator
    public TaskPlan(
            @JsonProperty("id") String id,
            @JsonProperty("title") String title,
            @JsonProperty("description") String description,
            @JsonProperty("status") PlanStatus status,
            @JsonProperty("steps") List<PlanStep> steps,
            @JsonProperty("current_step_index") int currentStepIndex) {
        this.id = id != null ? id : UUID.randomUUID().toString();
        this.title = title;
        this.description = description;
        this.status = status != null ? status : PlanStatus.DRAFT;
        this.steps = steps != null ? new ArrayList<>(steps) : new ArrayList<>();
        this.currentStepIndex = currentStepIndex;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    @JsonProperty("id") public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    @JsonProperty("title") public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    @JsonProperty("description") public String getDescription() { return description; }
    public void setDescription(String d) { this.description = d; }
    @JsonProperty("status") public PlanStatus getStatus() { return status; }
    public void setStatus(PlanStatus s) { this.status = s; this.updatedAt = Instant.now(); }
    @JsonProperty("steps") public List<PlanStep> getSteps() { return steps; }
    public void setSteps(List<PlanStep> s) { this.steps = s; }
    @JsonProperty("current_step_index") public int getCurrentStepIndex() { return currentStepIndex; }
    public void setCurrentStepIndex(int i) { this.currentStepIndex = i; }
    @JsonProperty("created_at") public Instant getCreatedAt() { return createdAt; }
    @JsonProperty("updated_at") public Instant getUpdatedAt() { return updatedAt; }

    public PlanStep getCurrentStep() {
        return (currentStepIndex >= 0 && currentStepIndex < steps.size())
                ? steps.get(currentStepIndex) : null;
    }

    public boolean isAllStepsTerminal() {
        return steps.stream().allMatch(s -> {
            StepStatus st = s.getStatus();
            return st == StepStatus.COMPLETED || st == StepStatus.FAILED || st == StepStatus.SKIPPED;
        });
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof TaskPlan other && Objects.equals(id, other.id));
    }
    @Override public int hashCode() { return Objects.hash(id); }
    @Override
    public String toString() {
        return "TaskPlan{id='%s', title='%s', status=%s, steps=%d, currentIndex=%d}"
                .formatted(id, title, status, steps.size(), currentStepIndex);
    }
}
