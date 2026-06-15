import React from 'react';
import type { TaskPlan } from '../types/plan';

export function PlanSummary({ plan }: { plan: TaskPlan }) {
  const isFailed = plan.status === 'FAILED';
  const completed = plan.steps.filter(s => s.status === 'COMPLETED').length;
  const failed = plan.steps.filter(s => s.status === 'FAILED').length;
  const skipped = plan.steps.filter(s => s.status === 'SKIPPED').length;

  return (
    <div style={S.root}>
      <div style={{ ...S.header, color: isFailed ? '#991b1b' : '#065f46' }}>
        {isFailed ? 'Plan Failed' : 'Plan Completed'}
      </div>
      <div style={S.stats}>
        <span style={S.stat}>{completed} completed</span>
        {failed > 0 && <span style={{ ...S.stat, color: '#ef4444' }}>{failed} failed</span>}
        {skipped > 0 && <span style={S.stat}>{skipped} skipped</span>}
      </div>
      {plan.steps.some(s => s.result) && (
        <div style={S.results}>
          {plan.steps.filter(s => s.result).map(step => (
            <div key={step.id} style={S.resultRow}>
              <span style={S.resultStep}>{step.order}. {step.title}</span>
              <span style={S.resultText}>{step.result}</span>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}

const S: Record<string, React.CSSProperties> = {
  root: { padding: '12px 16px', borderTop: '1px solid #e2e8f0' },
  header: { fontWeight: 600, fontSize: '0.92rem', marginBottom: 6 },
  stats: { display: 'flex', gap: 12, marginBottom: 8 },
  stat: { fontSize: '0.8rem', color: '#64748b' },
  results: { borderTop: '1px solid #f1f5f9', paddingTop: 8 },
  resultRow: { marginBottom: 6 },
  resultStep: { fontSize: '0.82rem', fontWeight: 500, color: '#0f172a', display: 'block' },
  resultText: { fontSize: '0.78rem', color: '#64748b', marginLeft: 16 },
};
