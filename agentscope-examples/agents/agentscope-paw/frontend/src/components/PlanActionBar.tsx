import React, { useState } from 'react';
import type { TaskPlan } from '../types/plan';
import { approvePlan, rejectPlan } from '../api/plan';

interface Props {
  agentId: string;
  sessionKey: string;
  plan: TaskPlan;
}

export function PlanActionBar({ agentId, sessionKey, plan }: Props) {
  const [loading, setLoading] = useState(false);

  async function handleApprove() {
    setLoading(true);
    try { await approvePlan(agentId, sessionKey, plan.id); }
    catch { /* ignore */ }
    finally { setLoading(false); }
  }

  async function handleReject() {
    setLoading(true);
    try { await rejectPlan(agentId, sessionKey, plan.id); }
    catch { /* ignore */ }
    finally { setLoading(false); }
  }

  return (
    <div style={S.root}>
      <span style={S.hint}>Review the plan above, then approve or reject.</span>
      <div style={S.actions}>
        <button style={S.rejectBtn} onClick={handleReject} disabled={loading}>
          Reject
        </button>
        <button style={S.approveBtn} onClick={handleApprove} disabled={loading}>
          {loading ? 'Processing...' : 'Approve Plan'}
        </button>
      </div>
    </div>
  );
}

const S: Record<string, React.CSSProperties> = {
  root: {
    display: 'flex', alignItems: 'center', gap: 12,
    padding: '10px 16px', borderTop: '1px solid #e2e8f0',
  },
  hint: { flex: 1, fontSize: '0.82rem', color: '#64748b' },
  actions: { display: 'flex', gap: 8 },
  rejectBtn: {
    padding: '7px 16px', background: '#ffffff', border: '1px solid #d1d5db',
    borderRadius: 8, cursor: 'pointer', fontSize: '0.85rem', color: '#475569',
  },
  approveBtn: {
    padding: '7px 16px',
    background: 'linear-gradient(135deg,#6366f1 0%,#8b5cf6 100%)',
    color: '#ffffff', border: 'none', borderRadius: 8,
    cursor: 'pointer', fontSize: '0.85rem', fontWeight: 600,
  },
};
