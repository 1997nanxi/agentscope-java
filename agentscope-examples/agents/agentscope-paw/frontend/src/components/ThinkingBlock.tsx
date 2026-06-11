import React, { useState } from 'react';
import { ThinkingEntry } from '../stores/ChatStore';

const S: Record<string, React.CSSProperties> = {
  wrapper: {
    marginBottom: 8,
    borderRadius: 10,
    border: '1px solid #e2e8f0',
    background: '#f8fafc',
    overflow: 'hidden',
  },
  header: {
    display: 'flex',
    alignItems: 'center',
    gap: 6,
    padding: '6px 12px',
    cursor: 'pointer',
    fontSize: '0.82rem',
    color: '#64748b',
    background: '#f1f5f9',
    userSelect: 'none',
  },
  chevron: {
    fontSize: '0.7rem',
    transition: 'transform 0.15s ease',
  },
  label: {
    fontWeight: 600,
    letterSpacing: '0.02em',
  },
  badge: {
    fontSize: '0.72rem',
    color: '#94a3b8',
    marginLeft: 'auto',
  },
  body: {
    padding: '8px 12px 10px',
    fontSize: '0.88rem',
    lineHeight: 1.55,
    color: '#475569',
    whiteSpace: 'pre-wrap',
    wordBreak: 'break-word',
    maxHeight: 300,
    overflowY: 'auto',
    borderTop: '1px solid #e2e8f0',
  },
  pending: {
    color: '#94a3b8',
    fontStyle: 'italic',
  },
};

/**
 * Renders a single thinking block as a collapsible panel.
 * Auto-expands while streaming (pending=true), collapses when done.
 */
export default function ThinkingBlock({ entry }: { entry: ThinkingEntry }): React.ReactElement {
  const [expanded, setExpanded] = useState(entry.pending);

  // Auto-expand when streaming starts; user can still collapse manually.
  React.useEffect(() => {
    if (entry.pending) setExpanded(true);
  }, [entry.pending]);

  const hasContent = entry.text.length > 0;

  return (
    <div style={S.wrapper}>
      <div
        style={S.header}
        onClick={() => setExpanded((prev) => !prev)}
        role="button"
        tabIndex={0}
        onKeyDown={(e) => {
          if (e.key === 'Enter' || e.key === ' ') {
            e.preventDefault();
            setExpanded((prev) => !prev);
          }
        }}
      >
        <span
          style={{
            ...S.chevron,
            transform: expanded ? 'rotate(90deg)' : 'rotate(0deg)',
          }}
        >
          ▶
        </span>
        <span style={S.label}>💭 Thinking</span>
        {entry.pending && <span style={S.badge}>streaming…</span>}
        {!entry.pending && hasContent && (
          <span style={S.badge}>{entry.text.length} chars</span>
        )}
      </div>
      {expanded && (
        <div style={S.body}>
          {hasContent ? (
            <>
              {entry.text}
              {entry.pending && <span style={S.pending}>▍</span>}
            </>
          ) : (
            <span style={S.pending}>thinking…</span>
          )}
        </div>
      )}
    </div>
  );
}
