import React from 'react';
import type { PlanStep, StepStatus } from '../types/plan';

const STATUS_ICON: Record<StepStatus, string> = {
  PENDING: '○',
  RUNNING: '◉',
  WAITING_CONFIRM: '⏳',
  COMPLETED: '✓',
  FAILED: '✗',
  SKIPPED: '⊘',
};

const STATUS_COLOR: Record<StepStatus, string> = {
  PENDING: '#94a3b8',
  RUNNING: '#3b82f6',
  WAITING_CONFIRM: '#f59e0b',
  COMPLETED: '#22c55e',
  FAILED: '#ef4444',
  SKIPPED: '#94a3b8',
};

const POLICY_TAG: Record<string, { label: string; bg: string; fg: string }> = {
  ASK:  { label: 'ASK',  bg: '#fef3c7', fg: '#92400e' },
  DENY: { label: 'DENY', bg: '#fee2e2', fg: '#991b1b' },
  AUTO: { label: 'AUTO', bg: '#f1f5f9', fg: '#475569' },
};

export function PlanStepItem({ step }: { step: PlanStep }) {
  const policy = POLICY_TAG[step.confirmPolicy];

  return (
    <div style={S.row}>
      <span style={{ ...S.icon, color: STATUS_COLOR[step.status] }}>
        {STATUS_ICON[step.status]}
      </span>
      <div style={S.content}>
        <span style={{
          ...S.title,
          textDecoration: step.status === 'SKIPPED' ? 'line-through' : 'none',
          color: step.status === 'SKIPPED' ? '#94a3b8' : '#0f172a',
        }}>
          {step.order}. {step.title}
        </span>
        {step.tool && (
          <span style={S.tool}>{step.tool}</span>
        )}
      </div>
      {policy && step.confirmPolicy !== 'AUTO' && (
        <span style={{ ...S.policyTag, background: policy.bg, color: policy.fg }}>
          {policy.label}
        </span>
      )}
      {step.errorMessage && step.status === 'FAILED' && (
        <div style={S.error}>{step.errorMessage}</div>
      )}
    </div>
  );
}

const S: Record<string, React.CSSProperties> = {
  row: {
    display: 'flex', alignItems: 'center', gap: 8,
    padding: '8px 16px', borderBottom: '1px solid #f1f5f9',
  },
  icon: { fontSize: '1rem', flexShrink: 0, width: 20, textAlign: 'center' },
  content: { flex: 1, display: 'flex', alignItems: 'center', gap: 6, minWidth: 0 },
  title: { fontSize: '0.88rem', lineHeight: 1.4 },
  tool: {
    fontSize: '0.72rem', background: '#f1f5f9', color: '#64748b',
    padding: '1px 6px', borderRadius: 4, whiteSpace: 'nowrap',
  },
  policyTag: {
    fontSize: '0.68rem', fontWeight: 700, padding: '1px 5px',
    borderRadius: 4, whiteSpace: 'nowrap',
  },
  error: {
    fontSize: '0.78rem', color: '#ef4444', marginTop: 2,
    padding: '2px 0',
  },
};
