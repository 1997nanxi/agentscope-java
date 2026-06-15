package io.agentscope.core.plan;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PlanParser {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private static final Pattern TITLE = Pattern.compile("^#{1,2}\\s+(.+)$", Pattern.MULTILINE);
    private static final Pattern ORDERED = Pattern.compile("^\\d+\\.\\s+(.+)$", Pattern.MULTILINE);
    private static final Pattern TASK = Pattern.compile("^- \\[[ x]\\]\\s+(.+)$", Pattern.MULTILINE);
    private static final Pattern ARROW = Pattern.compile("^(?:→|->)\\s+(.+)$", Pattern.MULTILINE);

    private PlanParser() {}

    public static TaskPlan parsePlan(String content) {
        if (content == null || content.isBlank()) return emptyPlan();
        String trimmed = content.trim();
        if (trimmed.startsWith("{")) return parseJson(trimmed);
        return parseMarkdown(trimmed);
    }

    private static TaskPlan parseJson(String json) {
        try {
            TaskPlan plan = MAPPER.readValue(json, TaskPlan.class);
            for (int i = 0; i < plan.getSteps().size(); i++) {
                if (plan.getSteps().get(i).getOrder() <= 0)
                    plan.getSteps().get(i).setOrder(i + 1);
            }
            return plan;
        } catch (Exception e) {
            return parseMarkdown(json);
        }
    }

    static TaskPlan parseMarkdown(String text) {
        TaskPlan plan = new TaskPlan();
        Matcher tm = TITLE.matcher(text);
        plan.setTitle(tm.find() ? tm.group(1).trim()
                : text.length() > 100 ? text.substring(0, 100) : text);

        List<String> stepTexts = extract(text, ORDERED);
        if (stepTexts.isEmpty()) stepTexts = extract(text, TASK);
        if (stepTexts.isEmpty()) stepTexts = extract(text, ARROW);

        List<PlanStep> steps = new ArrayList<>();
        if (stepTexts.isEmpty()) {
            PlanStep s = new PlanStep();
            s.setTitle(text.length() > 100 ? text.substring(0, 100) : text);
            s.setOrder(1);
            s.setConfirmPolicy(ConfirmPolicy.AUTO);
            steps.add(s);
        } else {
            for (int i = 0; i < stepTexts.size(); i++) {
                PlanStep s = new PlanStep();
                s.setTitle(stepTexts.get(i));
                s.setOrder(i + 1);
                s.setConfirmPolicy(ConfirmPolicy.AUTO);
                steps.add(s);
            }
        }
        plan.setSteps(steps);
        return plan;
    }

    private static List<String> extract(String text, Pattern p) {
        List<String> r = new ArrayList<>();
        Matcher m = p.matcher(text);
        while (m.find()) r.add(m.group(1).trim());
        return r;
    }

    private static TaskPlan emptyPlan() {
        TaskPlan p = new TaskPlan();
        p.setTitle("Empty plan");
        return p;
    }
}
