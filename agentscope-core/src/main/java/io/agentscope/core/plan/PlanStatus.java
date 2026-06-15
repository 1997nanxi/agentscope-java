package io.agentscope.core.plan;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum PlanStatus {
    DRAFT("DRAFT"),
    PENDING_APPROVAL("PENDING_APPROVAL"),
    APPROVED("APPROVED"),
    EXECUTING("EXECUTING"),
    COMPLETED("COMPLETED"),
    FAILED("FAILED"),
    REJECTED("REJECTED");

    private final String value;
    PlanStatus(String value) { this.value = value; }
    @JsonValue public String getValue() { return value; }

    @JsonCreator
    public static PlanStatus fromValue(String raw) {
        for (PlanStatus s : values()) if (s.value.equals(raw)) return s;
        throw new IllegalArgumentException("Unknown PlanStatus: " + raw);
    }
}
