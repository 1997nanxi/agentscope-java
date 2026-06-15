import type { TaskPlan, PlanStep } from '../types/plan';

const base = (agentId: string, sessionKey: string) =>
  `/api/agents/${encodeURIComponent(agentId)}/sessions/${encodeURIComponent(sessionKey)}/plan`;

export async function fetchPlans(agentId: string, sessionKey: string): Promise<TaskPlan[]> {
  const res = await fetch(base(agentId, sessionKey));
  if (!res.ok) throw new Error(`fetchPlans failed: ${res.status}`);
  return res.json();
}

export async function fetchPlan(agentId: string, sessionKey: string, planId: string): Promise<TaskPlan> {
  const res = await fetch(`${base(agentId, sessionKey)}/${planId}`);
  if (!res.ok) throw new Error(`fetchPlan failed: ${res.status}`);
  return res.json();
}

export async function approvePlan(agentId: string, sessionKey: string, planId: string): Promise<void> {
  const res = await fetch(`${base(agentId, sessionKey)}/${planId}/approve`, { method: 'POST' });
  if (!res.ok) throw new Error(`approvePlan failed: ${res.status}`);
}

export async function rejectPlan(agentId: string, sessionKey: string, planId: string): Promise<void> {
  const res = await fetch(`${base(agentId, sessionKey)}/${planId}/reject`, { method: 'POST' });
  if (!res.ok) throw new Error(`rejectPlan failed: ${res.status}`);
}

export async function confirmStep(agentId: string, sessionKey: string, planId: string, stepId: string): Promise<void> {
  const res = await fetch(`${base(agentId, sessionKey)}/${planId}/steps/${stepId}/confirm`, { method: 'POST' });
  if (!res.ok) throw new Error(`confirmStep failed: ${res.status}`);
}

export async function skipStep(agentId: string, sessionKey: string, planId: string, stepId: string): Promise<void> {
  const res = await fetch(`${base(agentId, sessionKey)}/${planId}/steps/${stepId}/skip`, { method: 'POST' });
  if (!res.ok) throw new Error(`skipStep failed: ${res.status}`);
}

export async function updatePlanSteps(
  agentId: string, sessionKey: string, planId: string, steps: PlanStep[]
): Promise<TaskPlan> {
  const res = await fetch(`${base(agentId, sessionKey)}/${planId}/steps`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ steps }),
  });
  if (!res.ok) throw new Error(`updatePlanSteps failed: ${res.status}`);
  return res.json();
}
