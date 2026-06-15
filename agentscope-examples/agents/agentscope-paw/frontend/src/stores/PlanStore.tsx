import React, { createContext, useContext, useReducer } from 'react';
import type { TaskPlan, StepStatus } from '../types/plan';

interface PlanState {
  plans: Record<string, TaskPlan>;
  activePlanId: string | null;
}

type PlanAction =
  | { type: 'PLAN_CREATED'; plan: TaskPlan }
  | { type: 'PLAN_STATUS_CHANGED'; planId: string; stepId: string; stepTitle: string; newStatus: StepStatus }
  | { type: 'PLAN_COMPLETED'; planId: string; summary: string }
  | { type: 'SET_ACTIVE_PLAN'; planId: string | null }
  | { type: 'UPDATE_PLAN'; plan: TaskPlan }
  | { type: 'CLEAR' };

function planReducer(state: PlanState, action: PlanAction): PlanState {
  switch (action.type) {
    case 'PLAN_CREATED': {
      const plans = { ...state.plans, [action.plan.id]: action.plan };
      return { plans, activePlanId: action.plan.id };
    }
    case 'PLAN_STATUS_CHANGED': {
      const plan = state.plans[action.planId];
      if (!plan) return state;
      const steps = plan.steps.map(s =>
        s.id === action.stepId ? { ...s, status: action.newStatus } : s
      );
      const currentIdx = steps.findIndex(s => s.id === action.stepId);
      const nextIdx = action.newStatus === 'COMPLETED' || action.newStatus === 'SKIPPED'
        ? Math.min(currentIdx + 1, steps.length - 1)
        : plan.currentStepIndex;
      const updated = { ...plan, steps, currentStepIndex: nextIdx };
      return { ...state, plans: { ...state.plans, [action.planId]: updated } };
    }
    case 'PLAN_COMPLETED': {
      const plan = state.plans[action.planId];
      if (!plan) return state;
      const updated = { ...plan, status: 'COMPLETED' as const };
      return { ...state, plans: { ...state.plans, [action.planId]: updated } };
    }
    case 'SET_ACTIVE_PLAN':
      return { ...state, activePlanId: action.planId };
    case 'UPDATE_PLAN':
      return { ...state, plans: { ...state.plans, [action.plan.id]: action.plan } };
    case 'CLEAR':
      return { plans: {}, activePlanId: null };
    default:
      return state;
  }
}

const PlanContext = createContext<{
  state: PlanState;
  dispatch: React.Dispatch<PlanAction>;
} | null>(null);

export function PlanProvider({ children }: { children: React.ReactNode }) {
  const [state, dispatch] = useReducer(planReducer, {
    plans: {},
    activePlanId: null,
  });
  return (
    <PlanContext.Provider value={{ state, dispatch }}>
      {children}
    </PlanContext.Provider>
  );
}

export function usePlanStore() {
  const ctx = useContext(PlanContext);
  if (!ctx) throw new Error('usePlanStore must be used within PlanProvider');
  return ctx;
}

export function useActivePlan(): TaskPlan | null {
  const { state } = usePlanStore();
  return state.activePlanId ? state.plans[state.activePlanId] ?? null : null;
}
