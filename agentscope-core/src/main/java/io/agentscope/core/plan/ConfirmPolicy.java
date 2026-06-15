package io.agentscope.core.plan;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum ConfirmPolicy {
    AUTO("AUTO"),
    ASK("ASK"),
    DENY("DENY");

    private final String value;
    ConfirmPolicy(String value) { this.value = value; }
    @JsonValue public String getValue() { return value; }

    @JsonCreator
    public static ConfirmPolicy fromValue(String raw) {
        for (ConfirmPolicy p : values()) if (p.value.equals(raw)) return p;
        throw new IllegalArgumentException("Unknown ConfirmPolicy: " + raw);
    }
}
