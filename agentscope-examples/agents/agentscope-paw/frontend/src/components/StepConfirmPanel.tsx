import React, { useState } from 'react';
import type { PlanStep } from '../types/plan';
import { confirmStep, skipStep } from '../api/plan';

interface Props {
  agentId: string;
  sessionKey: string;
  step: PlanStep;
  planId: string;
}

export function StepConfirmPanel({ agentId, sessionKey, step, planId }: Props) {
  const [loading, setLoading] = useState(false);

  async function handleConfirm() {
    setLoading(true);
    try { await confirmStep(agentId, sessionKey, planId, step.id); }
    catch { /* toast or ignore */ }
    finally { setLoading(false); }
  }

  async function handleSkip() {
    setLoading(true);
    try { await skipStep(agentId, sessionKey, planId, step.id); }
    catch { /* toast or ignore */ }
    finally { setLoading(false); }
  }

  return (
    <div style={S.root}>
      <div style={S.header}>
        <span style={S.icon}>⏳</span>
        <span style={S.title}>Step {step.order} requires confirmation</span>
      </div>
      <div style={S.desc}>{step.title}</div>
      {step.tool && <div style={S.tool}>Tool: {step.tool}</div>}
      <div style={S.actions}>
        <button style={S.skipBtn} onClick={handleSkip} disabled={loading}>
          Skip
        </button>
        <button style={S.confirmBtn} onClick={handleConfirm} disabled={loading}>
          {loading ? 'Confirming...' : 'Confirm & Continue'}
        </button>
      </div>
    </div>
  );
}

const S: Record<string, React.CSSProperties> = {
  root: {
    margin: '8px 16px', padding: 12,
    background: '#fffbeb', border: '1px solid #fde68a', borderRadius: 10,
  },
  header: { display: 'flex', alignItems: 'center', gap: 6, marginBottom: 4 },
  icon: { fontSize: '1rem' },
  title: { fontWeight: 600, fontSize: '0.88rem', color: '#92400e' },
  desc: { fontSize: '0.82rem', color: '#78350f', marginBottom: 4 },
  tool: { fontSize: '0.78rem', color: '#64748b', marginBottom: 8 },
  actions: { display: 'flex', gap: 8, justifyContent: 'flex-end' },
  skipBtn: {
    padding: '6px 14px', background: '#ffffff', border: '1px solid #d1d5db',
    borderRadius: 8, cursor: 'pointer', fontSize: '0.82rem', color: '#475569',
  },
  confirmBtn: {
    padding: '6px 14px',
    background: 'linear-gradient(135deg,#6366f1 0%,#8b5cf6 100%)',
    color: '#ffffff', border: 'none', borderRadius: 8,
    cursor: 'pointer', fontSize: '0.82rem', fontWeight: 600,
  },
};
