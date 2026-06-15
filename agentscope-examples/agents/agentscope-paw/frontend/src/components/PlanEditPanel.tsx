import React, { useState } from 'react';
import type { TaskPlan, PlanStep } from '../types/plan';
import { updatePlanSteps } from '../api/plan';

interface Props {
  agentId: string;
  sessionKey: string;
  plan: TaskPlan;
  onSaved: () => void;
}

export function PlanEditPanel({ agentId, sessionKey, plan, onSaved }: Props) {
  const [steps, setSteps] = useState<PlanStep[]>(plan.steps);
  const [saving, setSaving] = useState(false);

  function updateStepTitle(idx: number, title: string) {
    setSteps(prev => prev.map((s, i) => i === idx ? { ...s, title } : s));
  }

  function removeStep(idx: number) {
    setSteps(prev => prev.filter((_, i) => i !== idx));
  }

  function moveStep(idx: number, dir: -1 | 1) {
    const target = idx + dir;
    if (target < 0 || target >= steps.length) return;
    setSteps(prev => {
      const next = [...prev];
      [next[idx], next[target]] = [next[target], next[idx]];
      return next.map((s, i) => ({ ...s, order: i + 1 }));
    });
  }

  async function handleSave() {
    setSaving(true);
    try {
      await updatePlanSteps(agentId, sessionKey, plan.id, steps);
      onSaved();
    } catch { /* ignore */ }
    finally { setSaving(false); }
  }

  return (
    <div style={S.root}>
      <div style={S.header}>Edit Plan Steps</div>
      {steps.map((step, idx) => (
        <div key={step.id} style={S.stepRow}>
          <div style={S.stepControls}>
            <button style={S.moveBtn} onClick={() => moveStep(idx, -1)} disabled={idx === 0}>↑</button>
            <button style={S.moveBtn} onClick={() => moveStep(idx, 1)} disabled={idx === steps.length - 1}>↓</button>
          </div>
          <input
            style={S.stepInput}
            value={step.title}
            onChange={e => updateStepTitle(idx, e.target.value)}
          />
          <button style={S.removeBtn} onClick={() => removeStep(idx)} title="Remove step">×</button>
        </div>
      ))}
      <div style={S.footer}>
        <button style={S.saveBtn} onClick={handleSave} disabled={saving}>
          {saving ? 'Saving...' : 'Save Changes'}
        </button>
      </div>
    </div>
  );
}

const S: Record<string, React.CSSProperties> = {
  root: { padding: '8px 16px', borderTop: '1px solid #e2e8f0' },
  header: { fontWeight: 600, fontSize: '0.85rem', color: '#0f172a', marginBottom: 8 },
  stepRow: { display: 'flex', alignItems: 'center', gap: 6, marginBottom: 6 },
  stepControls: { display: 'flex', gap: 2 },
  moveBtn: {
    background: '#f1f5f9', border: '1px solid #e2e8f0', borderRadius: 4,
    cursor: 'pointer', padding: '2px 6px', fontSize: '0.78rem',
  },
  stepInput: {
    flex: 1, padding: '6px 10px', border: '1px solid #cbd5e1',
    borderRadius: 6, fontSize: '0.85rem',
  },
  removeBtn: {
    background: 'transparent', border: 'none', color: '#ef4444',
    cursor: 'pointer', fontSize: '1.1rem', padding: '0 4px',
  },
  footer: { display: 'flex', justifyContent: 'flex-end', marginTop: 8 },
  saveBtn: {
    padding: '6px 14px',
    background: '#6366f1', color: '#ffffff', border: 'none',
    borderRadius: 8, cursor: 'pointer', fontSize: '0.82rem', fontWeight: 600,
  },
};
