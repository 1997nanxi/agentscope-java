import React, { useState } from 'react';
import { useActivePlan } from '../stores/PlanStore';
import { PlanCardHeader } from './PlanCardHeader';
import { PlanStepItem } from './PlanStepItem';
import { PlanActionBar } from './PlanActionBar';
import { StepConfirmPanel } from './StepConfirmPanel';
import { PlanSummary } from './PlanSummary';
import { PlanEditPanel } from './PlanEditPanel';

interface Props {
  agentId: string;
  sessionKey: string;
}

export function PlanCard({ agentId, sessionKey }: Props) {
  const plan = useActivePlan();
  const [editing, setEditing] = useState(false);

  if (!plan) return null;

  return (
    <div style={S.card}>
      <PlanCardHeader plan={plan} />

      {plan.status === 'PENDING_APPROVAL' && !editing && (
        <>
          {plan.steps.map(step => (
            <PlanStepItem key={step.id} step={step} />
          ))}
          <PlanActionBar agentId={agentId} sessionKey={sessionKey} plan={plan} />
        </>
      )}

      {plan.status === 'PENDING_APPROVAL' && editing && (
        <PlanEditPanel
          agentId={agentId}
          sessionKey={sessionKey}
          plan={plan}
          onSaved={() => setEditing(false)}
        />
      )}

      {plan.status === 'EXECUTING' && (
        <>
          {plan.steps.map(step =>
            step.status === 'WAITING_CONFIRM'
              ? <StepConfirmPanel key={step.id} agentId={agentId} sessionKey={sessionKey} step={step} planId={plan.id} />
              : <PlanStepItem key={step.id} step={step} />
          )}
        </>
      )}

      {(plan.status === 'COMPLETED' || plan.status === 'FAILED') && (
        <>
          {plan.steps.map(step => (
            <PlanStepItem key={step.id} step={step} />
          ))}
          <PlanSummary plan={plan} />
        </>
      )}

      {(plan.status === 'DRAFT' || plan.status === 'APPROVED') && (
        plan.steps.map(step => (
          <PlanStepItem key={step.id} step={step} />
        ))
      )}
    </div>
  );
}

const S: Record<string, React.CSSProperties> = {
  card: {
    margin: '8px 0',
    background: '#ffffff',
    border: '1px solid #e2e8f0',
    borderRadius: 12,
    overflow: 'hidden',
    boxShadow: '0 1px 3px rgba(15,23,42,0.06)',
  },
};
