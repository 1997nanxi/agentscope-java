import React, { useState } from 'react';
import type { HitlConfirmEvent, ToolUseBlockPayload } from '../types/hitl';
import type { ChatEvent } from '../api/chat';
import { streamHitlConfirm } from '../api/chat';

interface Props {
  agentId: string;
  sessionKey: string;
  event: HitlConfirmEvent;
  /** Called for every SSE event from the confirm stream. Dialog closes when this resolves. */
  onStreamEvent: (evt: ChatEvent) => void;
  onResolved: () => void;
}

/**
 * HITL confirmation dialog — displayed when the agent emits
 * RequireUserConfirmEvent (forwarded via HitlEventBus -> SSE).
 *
 * User clicks Approve/Reject -> POST /hitl/confirm/stream -> agent resumes
 * and streams its continued response. Dialog stays open until 'done' event.
 */
export function HitlConfirmDialog({
  agentId, sessionKey, event, onStreamEvent, onResolved,
}: Props) {
  const [loading, setLoading] = useState(false);
  const [comment, setComment] = useState('');
  const [error, setError] = useState<string | null>(null);

  // Parse toolCallsJson to get ToolUseBlock objects for the confirm payload
  const toolCalls: ToolUseBlockPayload[] = (() => {
    if (!event.toolCallsJson) return [];
    try {
      const parsed = JSON.parse(event.toolCallsJson);
      return Array.isArray(parsed) ? parsed : [parsed];
    } catch {
      return [];
    }
  })();

  const toolNamesDisplay = event.toolNames ?? 'tool';

  async function handleResolve(approved: boolean) {
    setLoading(true);
    setError(null);
    try {
      // Ensure each toolCall includes type: "tool_use" for Jackson polymorphic deserialization
      const confirms = toolCalls.map(tc => ({
        confirmed: approved,
        toolCall: {
          ...tc,
          type: 'tool_use' as const,  // Required by @JsonTypeInfo on ContentBlock
        },
      }));

      for await (const evt of streamHitlConfirm(agentId, {
        sessionKey,
        replyId: event.replyId,
        confirms,
      })) {
        if (evt.type === 'error') {
          setError(evt.error ?? 'Unknown error');
          setLoading(false);
          return;
        }
        onStreamEvent(evt);
        if (evt.type === 'done') {
          onResolved();
          return;
        }
      }
      // Stream ended without 'done' — close anyway
      onResolved();
    } catch (err) {
      console.error('HITL confirm stream failed:', err);
      setError(err instanceof Error ? err.message : 'Stream failed');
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
          {!loading && (
            <textarea
              style={S.comment}
              placeholder="Optional comment..."
              value={comment}
              onChange={e => setComment(e.target.value)}
              rows={2}
            />
          )}
          {loading && (
            <div style={S.loading}>Processing{comment ? ` — ${comment}` : ''}...</div>
          )}
          {error && <div style={S.error}>{error}</div>}
        </div>
        <div style={S.actions}>
          <button
            style={S.rejectBtn}
            onClick={() => handleResolve(false)}
            disabled={loading}
          >
            {loading ? 'Wait...' : 'Reject'}
          </button>
          <button
            style={S.approveBtn}
            onClick={() => handleResolve(true)}
            disabled={loading}
          >
            {loading ? 'Processing...' : 'Approve'}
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
  loading: {
    fontSize: '0.85rem', color: '#6366f1', fontStyle: 'italic',
    padding: '4px 0',
  },
  error: {
    fontSize: '0.82rem', color: '#dc2626', background: '#fef2f2',
    border: '1px solid #fecaca', borderRadius: 6, padding: '6px 10px',
    marginTop: 6,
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
