package io.agentscope.core.plan;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import java.util.List;

class PlanModelTest {

    @Test
    void planStepDefaultsToPending() {
        PlanStep step = new PlanStep();
        step.setTitle("Analyze JWT deps");
        step.setOrder(1);
        assertEquals(StepStatus.PENDING, step.getStatus());
        assertEquals(ConfirmPolicy.ASK, step.getConfirmPolicy());
    }

    @Test
    void taskPlanDefaultsToDraft() {
        TaskPlan plan = new TaskPlan();
        plan.setTitle("Refactor auth");
        assertEquals(PlanStatus.DRAFT, plan.getStatus());
        assertNotNull(plan.getId());
    }

    @Test
    void planWithSteps() {
        PlanStep s1 = new PlanStep();
        s1.setTitle("Step 1"); s1.setOrder(1);
        s1.setConfirmPolicy(ConfirmPolicy.AUTO);
        PlanStep s2 = new PlanStep();
        s2.setTitle("Step 2"); s2.setOrder(2);
        s2.setConfirmPolicy(ConfirmPolicy.ASK);

        TaskPlan plan = new TaskPlan();
        plan.setTitle("Refactor auth");
        plan.setSteps(List.of(s1, s2));
        assertEquals(2, plan.getSteps().size());
        assertEquals("Step 1", plan.getCurrentStep().getTitle());
    }

    @Test
    void currentStepIndexAdvancesCorrectly() {
        TaskPlan plan = new TaskPlan();
        PlanStep s1 = new PlanStep(); s1.setTitle("S1"); s1.setOrder(1);
        PlanStep s2 = new PlanStep(); s2.setTitle("S2"); s2.setOrder(2);
        plan.setSteps(List.of(s1, s2));

        plan.setCurrentStepIndex(0);
        assertEquals("S1", plan.getCurrentStep().getTitle());

        s1.setStatus(StepStatus.COMPLETED);
        plan.setCurrentStepIndex(1);
        assertEquals("S2", plan.getCurrentStep().getTitle());

        s2.setStatus(StepStatus.FAILED);
        // index stays at 1 on failure
        assertEquals(1, plan.getCurrentStepIndex());
    }

    @Test
    void confirmPolicyDefaults() {
        assertEquals(ConfirmPolicy.AUTO, ConfirmPolicyDefaults.forTool("read_file"));
        assertEquals(ConfirmPolicy.ASK, ConfirmPolicyDefaults.forTool("write_file"));
        assertEquals(ConfirmPolicy.DENY, ConfirmPolicyDefaults.forTool("delete_file"));
        assertEquals(ConfirmPolicy.ASK, ConfirmPolicyDefaults.forTool("unknown_tool"));
    }

    @Test
    void planStatusEnumRoundTrip() {
        for (PlanStatus s : PlanStatus.values()) {
            assertEquals(s, PlanStatus.fromValue(s.getValue()));
        }
    }

    @Test
    void stepStatusEnumRoundTrip() {
        for (StepStatus s : StepStatus.values()) {
            assertEquals(s, StepStatus.fromValue(s.getValue()));
        }
    }
}
