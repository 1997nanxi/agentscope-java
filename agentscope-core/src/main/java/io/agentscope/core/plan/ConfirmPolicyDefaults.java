package io.agentscope.core.plan;

import java.util.Map;

public final class ConfirmPolicyDefaults {
    private static final Map<String, ConfirmPolicy> POLICIES = Map.ofEntries(
        Map.entry("read_file",       ConfirmPolicy.AUTO),
        Map.entry("grep_files",      ConfirmPolicy.AUTO),
        Map.entry("glob_files",      ConfirmPolicy.AUTO),
        Map.entry("list_files",      ConfirmPolicy.AUTO),
        Map.entry("fetch_url",       ConfirmPolicy.AUTO),
        Map.entry("search_memory",   ConfirmPolicy.AUTO),
        Map.entry("load_skill",      ConfirmPolicy.AUTO),
        Map.entry("write_file",      ConfirmPolicy.ASK),
        Map.entry("edit_file",       ConfirmPolicy.ASK),
        Map.entry("execute",         ConfirmPolicy.ASK),
        Map.entry("agent_spawn",     ConfirmPolicy.ASK),
        Map.entry("todo_write",      ConfirmPolicy.ASK),
        Map.entry("delete_file",     ConfirmPolicy.DENY)
    );
    private ConfirmPolicyDefaults() {}
    public static ConfirmPolicy forTool(String toolName) {
        return POLICIES.getOrDefault(toolName, ConfirmPolicy.ASK);
    }
}
