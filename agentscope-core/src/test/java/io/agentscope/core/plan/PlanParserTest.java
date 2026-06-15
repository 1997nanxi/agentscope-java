package io.agentscope.core.plan;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class PlanParserTest {

    @Test
    void parseStructuredJson() {
        String json = """
            {
              "title": "Refactor auth",
              "description": "Replace JWT with OAuth2",
              "steps": [
                {"title": "Analyze JWT deps", "tool": "grep_files", "confirm_policy": "AUTO"},
                {"title": "Edit pom.xml", "tool": "edit_file", "confirm_policy": "ASK"}
              ]
            }
            """;
        TaskPlan plan = PlanParser.parsePlan(json);
        assertEquals("Refactor auth", plan.getTitle());
        assertEquals(2, plan.getSteps().size());
        assertEquals("grep_files", plan.getSteps().get(0).getTool());
        assertEquals(ConfirmPolicy.AUTO, plan.getSteps().get(0).getConfirmPolicy());
        assertEquals(1, plan.getSteps().get(0).getOrder());
        assertEquals(2, plan.getSteps().get(1).getOrder());
    }

    @Test
    void parseMarkdownNumberedList() {
        String md = """
            ## Refactor auth module
            1. Analyze existing JWT dependencies
            2. Modify pom.xml to add OAuth2
            3. Create OAuth2Config class
            """;
        TaskPlan plan = PlanParser.parsePlan(md);
        assertEquals("Refactor auth module", plan.getTitle());
        assertEquals(3, plan.getSteps().size());
        assertEquals("Analyze existing JWT dependencies", plan.getSteps().get(0).getTitle());
        assertNull(plan.getSteps().get(0).getTool());
    }

    @Test
    void parseMarkdownTaskList() {
        String md = """
            # Deploy plan
            - [ ] Run tests
            - [ ] Build artifact
            """;
        TaskPlan plan = PlanParser.parsePlan(md);
        assertEquals("Deploy plan", plan.getTitle());
        assertEquals(2, plan.getSteps().size());
    }

    @Test
    void parseFallbackForUnstructured() {
        TaskPlan plan = PlanParser.parsePlan("Just do the thing");
        assertNotNull(plan.getTitle());
        assertFalse(plan.getSteps().isEmpty());
    }
}
