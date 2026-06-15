package io.agentscope.core.plan;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum StepStatus {
    PENDING("PENDING"),
    RUNNING("RUNNING"),
    WAITING_CONFIRM("WAITING_CONFIRM"),
    COMPLETED("COMPLETED"),
    FAILED("FAILED"),
    SKIPPED("SKIPPED");

    private final String value;
    StepStatus(String value) { this.value = value; }
    @JsonValue public String getValue() { return value; }

    @JsonCreator
    public static StepStatus fromValue(String raw) {
        for (StepStatus s : values()) if (s.value.equals(raw)) return s;
        throw new IllegalArgumentException("Unknown StepStatus: " + raw);
    }
}
