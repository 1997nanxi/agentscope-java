import React from 'react';
import type { TaskPlan, PlanStatus } from '../types/plan';

const STATUS_BADGE: Record<PlanStatus, { label: string; bg: string; fg: string }> = {
  DRAFT:              { label: 'Draft',           bg: '#f1f5f9', fg: '#475569' },
  PENDING_APPROVAL:   { label: 'Pending Review',  bg: '#fef3c7', fg: '#92400e' },
  APPROVED:           { label: 'Approved',        bg: '#d1fae5', fg: '#065f46' },
  EXECUTING:          { label: 'Executing',       bg: '#dbeafe', fg: '#1e40af' },
  COMPLETED:          { label: 'Completed',       bg: '#d1fae5', fg: '#065f46' },
  FAILED:             { label: 'Failed',          bg: '#fee2e2', fg: '#991b1b' },
  REJECTED:           { label: 'Rejected',        bg: '#fee2e2', fg: '#991b1b' },
};

export function PlanCardHeader({ plan }: { plan: TaskPlan }) {
  const badge = STATUS_BADGE[plan.status] ?? STATUS_BADGE.DRAFT;
  const completed = plan.steps.filter(s => s.status === 'COMPLETED').length;
  const total = plan.steps.length;
  const pct = total > 0 ? Math.round((completed / total) * 100) : 0;

  return (
    <div style={S.root}>
      <div style={S.titleRow}>
        <span style={S.title}>{plan.title}</span>
        <span style={{ ...S.badge, background: badge.bg, color: badge.fg }}>
          {badge.label}
        </span>
      </div>
      {plan.description && (
        <div style={S.desc}>{plan.description}</div>
      )}
      <div style={S.progressRow}>
        <div style={S.progressTrack}>
          <div style={{ ...S.progressFill, width: `${pct}%` }} />
        </div>
        <span style={S.progressLabel}>{completed}/{total} steps</span>
      </div>
    </div>
  );
}

const S: Record<string, React.CSSProperties> = {
  root: { padding: '12px 16px', borderBottom: '1px solid #e2e8f0' },
  titleRow: { display: 'flex', alignItems: 'center', gap: 8, marginBottom: 4 },
  title: { fontWeight: 600, fontSize: '0.95rem', color: '#0f172a', flex: 1 },
  badge: {
    fontSize: '0.75rem', fontWeight: 600, padding: '2px 8px',
    borderRadius: 6, whiteSpace: 'nowrap',
  },
  desc: { fontSize: '0.82rem', color: '#64748b', marginBottom: 8 },
  progressRow: { display: 'flex', alignItems: 'center', gap: 10 },
  progressTrack: { flex: 1, height: 6, background: '#e2e8f0', borderRadius: 3, overflow: 'hidden' },
  progressFill: { height: '100%', background: '#6366f1', borderRadius: 3, transition: 'width 0.3s ease' },
  progressLabel: { fontSize: '0.78rem', color: '#64748b', whiteSpace: 'nowrap' },
};
