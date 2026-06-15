import React, { useState } from 'react';
import type { HitlConfirmEvent, ConfirmResult } from '../types/hitl';
import { sendConfirmResult } from '../api/chat';

interface Props {
  agentId: string;
  sessionKey: string;
  event: HitlConfirmEvent;
  onResolved: () => void;
}

/**
 * HITL confirmation dialog — displayed when the agent emits
 * RequireUserConfirmEvent (forwarded via HitlEventBus → SSE).
 *
 * User clicks Approve/Reject → sends ConfirmResult via chat message
 * with METADATA_CONFIRM_RESULTS → Agent core resumes execution.
 */
export function HitlConfirmDialog({ agentId, sessionKey, event, onResolved }: Props) {
  const [loading, setLoading] = useState(false);
  const [comment, setComment] = useState('');

  const toolNamesDisplay = event.toolNames ?? 'tool';

  async function handleResolve(approved: boolean) {
    setLoading(true);
    try {
      const result: ConfirmResult = {
        confirmId: event.replyId ?? toolNamesDisplay,
        toolName: toolNamesDisplay,
        approved,
        comment: comment || undefined,
      };
      await sendConfirmResult(agentId, sessionKey, result);
      onResolved();
    } catch (err) {
      console.error('Failed to send confirm result:', err);
    } finally {
      setLoading(false);
    }
  }

  return (
    <div style={S.overlay}>
      <div style={S.dialog}>
        <div style={S.header}>
          <span style={S.lockIcon}>🔒</span>
          <span style={S.headerText}>Agent requires your confirmation</span>
        </div>
        <div style={S.body}>
          <div style={S.toolLabel}>Tool: <strong>{toolNamesDisplay}</strong></div>
          {event.toolCallsJson && (
            <details style={S.details}>
              <summary style={S.detailsSummary}>View tool call details</summary>
              <pre style={S.pre}>{formatJson(event.toolCallsJson)}</pre>
            </details>
          )}
          <textarea
            style={S.comment}
            placeholder="Optional comment..."
            value={comment}
            onChange={e => setComment(e.target.value)}
            rows={2}
          />
        </div>
        <div style={S.actions}>
          <button
            style={S.rejectBtn}
            onClick={() => handleResolve(false)}
            disabled={loading}
          >
            Reject
          </button>
          <button
            style={S.approveBtn}
            onClick={() => handleResolve(true)}
            disabled={loading}
          >
            {loading ? 'Sending...' : 'Approve'}
          </button>
        </div>
      </div>
    </div>
  );
}

function formatJson(raw: string): string {
  try { return JSON.stringify(JSON.parse(raw), null, 2); }
  catch { return raw; }
}

const S: Record<string, React.CSSProperties> = {
  overlay: {
    position: 'fixed', inset: 0,
    background: 'rgba(15,23,42,0.4)',
    display: 'flex', alignItems: 'center', justifyContent: 'center',
    zIndex: 1000,
  },
  dialog: {
    background: '#ffffff', borderRadius: 14,
    boxShadow: '0 8px 30px rgba(15,23,42,0.18)',
    width: '90%', maxWidth: 440, overflow: 'hidden',
  },
  header: {
    display: 'flex', alignItems: 'center', gap: 8,
    padding: '14px 18px', borderBottom: '1px solid #e2e8f0',
    background: '#fefce8',
  },
  lockIcon: { fontSize: '1.1rem' },
  headerText: { fontWeight: 600, fontSize: '0.92rem', color: '#713f12' },
  body: { padding: '14px 18px' },
  toolLabel: { fontSize: '0.88rem', color: '#0f172a', marginBottom: 8 },
  details: { marginBottom: 8 },
  detailsSummary: { fontSize: '0.78rem', color: '#6366f1', cursor: 'pointer' },
  pre: {
    fontSize: '0.72rem', background: '#f8fafc', border: '1px solid #e2e8f0',
    borderRadius: 6, padding: 8, overflow: 'auto', maxHeight: 120,
    marginTop: 4,
  },
  comment: {
    width: '100%', padding: '8px 12px', border: '1px solid #cbd5e1',
    borderRadius: 8, fontSize: '0.85rem', resize: 'vertical',
    boxSizing: 'border-box',
  },
  actions: {
    display: 'flex', gap: 8, justifyContent: 'flex-end',
    padding: '12px 18px', borderTop: '1px solid #e2e8f0',
  },
  rejectBtn: {
    padding: '8px 16px', background: '#ffffff', border: '1px solid #d1d5db',
    borderRadius: 8, cursor: 'pointer', fontSize: '0.85rem', color: '#475569',
  },
  approveBtn: {
    padding: '8px 16px',
    background: 'linear-gradient(135deg,#6366f1 0%,#8b5cf6 100%)',
    color: '#ffffff', border: 'none', borderRadius: 8,
    cursor: 'pointer', fontSize: '0.85rem', fontWeight: 600,
  },
};
