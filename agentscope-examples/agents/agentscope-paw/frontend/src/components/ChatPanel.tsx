import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { AttachmentPayload, currentSession, stream } from '../api/chat';
import type { ChatEvent } from '../api/chat';
import { TurnEntry, turns as fetchTurns } from '../api/sessions';
import ToolCallBlock from './ToolCallBlock';
import ThinkingBlock from './ThinkingBlock';
import MarkdownBubble from './MarkdownBubble';
import { Message, ToolEntry, useChatStore, cacheKey as buildCacheKey } from '../stores/ChatStore';
import { usePlanStore } from '../stores/PlanStore';
import type { TaskPlan, StepStatus } from '../types/plan';
import type { HitlConfirmEvent } from '../types/hitl';
import { PlanCard } from './PlanCard';
import { HitlConfirmDialog } from './HitlConfirmDialog';

/** Extract human-readable result text from the backend's JSON-encoded toolResult payload. */
function extractToolResultText(raw: string): string {
  if (!raw) return '';
  try {
    const parsed = JSON.parse(raw);
    if (typeof parsed === 'string') return parsed;
    if (parsed?.result != null) return String(parsed.result);
    return raw;
  } catch {
    return raw;
  }
}

/** Memoized markdown bubble to skip reconciliation when source hasn't changed */
const MemoMarkdownBubble = React.memo(MarkdownBubble);

/** Memoized message bubble — skips re-render when its content hasn't changed */
const MessageBubble = React.memo(({ m }: { m: Message }) => (
  <div style={{
    ...S.bubble,
    ...(m.role === 'user' ? S.user : m.role === 'system' ? S.system : S.assistant),
  }}>
    {m.thinking && m.thinking.length > 0 && (
      <div style={{ marginBottom: m.text || m.tools.length > 0 ? 10 : 0 }}>
        {m.thinking.map(t => (
          <ThinkingBlock key={t.id} entry={t} />
        ))}
      </div>
    )}
    {m.tools.length > 0 && (
      <div style={{ marginBottom: m.text ? 10 : 0 }}>
        {m.tools.map(t => (
          <ToolCallBlock
            key={t.id}
            toolName={t.name}
            toolCallId={t.id}
            result={t.result}
          />
        ))}
      </div>
    )}
    {m.attachments && m.attachments.length > 0 && (
      <div style={S.bubbleAttBar}>
        {m.attachments.map((att, i) => (
          <span key={i} style={S.bubbleAttChip}>
            {att.mediaType.startsWith('image/') ? (
              <img
                src={`data:${att.mediaType};base64,${att.data}`}
                alt={att.name}
                style={{ ...S.thumb, width: 28, height: 28 }}
              />
            ) : (
              <span>📎</span>
            )}
            {att.name}
          </span>
        ))}
      </div>
    )}
    {m.text ? (
      m.role === 'assistant'
        ? <MemoMarkdownBubble source={m.text} />
        : m.text
    ) : (m.pending ? <span style={{ color: '#94a3b8' }}>…</span> : null)}
  </div>
));

/** Isolated composer sub-component so textarea input doesn't re-render the message thread */
function Composer({
  agentId,
  sessionKey,
  busy,
  restoring,
  canSend,
  onSend,
  inputRef,
}: {
  agentId: string;
  sessionKey: string | null;
  busy: boolean;
  restoring: boolean;
  canSend: boolean;
  onSend: (text: string, attachments?: AttachmentPayload[]) => void;
  inputRef: React.RefObject<HTMLTextAreaElement | null>;
}) {
  const [input, setInput] = useState('');
  const [attachments, setAttachments] = useState<AttachmentPayload[]>([]);

  // 挂载后聚焦输入框（避免 autoFocus 在 Strict Mode 下双次 focus 破坏键盘输入）
  useEffect(() => {
    if (!restoring) {
      inputRef.current?.focus();
    }
  }, [restoring]);

  const addAttachments = useCallback((newAtts: AttachmentPayload[]) => {
    setAttachments(prev => {
      const remaining = MAX_ATTACHMENTS - prev.length;
      if (remaining <= 0) return prev;
      return [...prev, ...newAtts.slice(0, remaining)];
    });
  }, []);

  const removeAttachment = useCallback((index: number) => {
    setAttachments(prev => prev.filter((_, i) => i !== index));
  }, []);

  const handleSendInternal = useCallback(() => {
    if (input.trim() || attachments.length > 0) {
      onSend(input, attachments.length > 0 ? attachments : undefined);
      setInput('');
      setAttachments([]);
    }
  }, [input, attachments, onSend]);

  function handleKeyDown(e: React.KeyboardEvent<HTMLTextAreaElement>) {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      handleSendInternal();
    }
  }

  function handlePaste(e: React.ClipboardEvent<HTMLTextAreaElement>) {
    const items = e.clipboardData?.items;
    if (!items) return;
    const fileItems: DataTransferItem[] = [];
    for (const item of Array.from(items)) {
      if (item.kind === 'file') fileItems.push(item);
    }
    if (fileItems.length === 0) return;
    e.preventDefault();
    const files = fileItems.map(item => item.getAsFile()).filter((f): f is File => f != null);
    Promise.all(files.map(fileToAttachment))
      .then(atts => addAttachments(atts))
      .catch(() => {});
  }

  function handleAttachClick() {
    const inputEl = document.createElement('input');
    inputEl.type = 'file';
    inputEl.multiple = true;
    inputEl.style.display = 'none';
    inputEl.onchange = () => {
      const files = Array.from(inputEl.files ?? []);
      Promise.all(files.map(fileToAttachment))
        .then(atts => addAttachments(atts))
        .catch(() => {})
        .finally(() => inputEl.remove());
    };
    document.body.appendChild(inputEl);
    inputEl.click();
  }

  // Sync local canSend based on local input state
  const localCanSend = !busy && !restoring && (input.trim().length > 0 || attachments.length > 0);

  return (
    <div style={S.composer}>
      {attachments.length > 0 && (
        <div style={S.attachmentBar}>
          {attachments.map((att, i) => (
            <div key={i} style={S.attachmentChip}>
              {att.mediaType.startsWith('image/') ? (
                <img
                  src={`data:${att.mediaType};base64,${att.data}`}
                  alt={att.name}
                  style={S.thumb}
                />
              ) : (
                <span>📎</span>
              )}
              <span title={att.name}>
                {att.name.length > 20 ? att.name.slice(0, 18) + '…' : att.name}
              </span>
              <button
                type="button"
                style={S.attachmentRemove}
                onClick={() => removeAttachment(i)}
                title="Remove"
              >
                ×
              </button>
            </div>
          ))}
        </div>
      )}
      <button
        type="button"
        style={S.attachBtn}
        onClick={handleAttachClick}
        disabled={busy || restoring || attachments.length >= MAX_ATTACHMENTS}
        title="Attach file"
      >
        📎
      </button>
      <textarea
        ref={inputRef as React.Ref<HTMLTextAreaElement>}
        style={S.textarea}
        value={input}
        onChange={e => setInput(e.target.value)}
        onKeyDown={handleKeyDown}
        onPaste={handlePaste}
        placeholder={restoring ? 'Loading…' : `Message ${agentId}… (paste image with Ctrl+V)`}
        rows={1}
        disabled={restoring}
      />
      <button
        style={{ ...S.send, ...(localCanSend ? {} : S.sendDisabled) }}
        onClick={handleSendInternal}
        disabled={!localCanSend}
      >
        {busy ? '…' : 'Send'}
      </button>
    </div>
  );
}

const S: Record<string, React.CSSProperties> = {
  root: { display: 'flex', flexDirection: 'column', height: '100%', minHeight: 0, background: '#f8fafc' },
  header: {
    display: 'flex', alignItems: 'center', gap: 10,
    padding: '10px 28px', borderBottom: '1px solid #e2e8f0', background: '#ffffff',
    fontSize: '0.82rem', color: '#64748b', flexShrink: 0,
  },
  sessionTag: {
    fontFamily: 'ui-monospace, SFMono-Regular, Menlo, monospace', fontSize: '0.78rem',
    background: '#f1f5f9', color: '#475569', padding: '2px 8px', borderRadius: 6,
  },
  iconBtn: {
    background: '#ffffff', border: '1px solid #e2e8f0', color: '#475569',
    padding: '5px 12px', borderRadius: 7, cursor: 'pointer', fontSize: '0.82rem', fontWeight: 500,
  },
  thread: { flex: 1, overflowY: 'auto', padding: '28px 36px', display: 'flex', flexDirection: 'column', gap: 18 },
  empty: { color: '#94a3b8', fontSize: '0.95rem', textAlign: 'center', marginTop: 100 },
  bubble: {
    maxWidth: '78%', padding: '14px 18px', borderRadius: 14,
    fontSize: '0.95rem', lineHeight: 1.6, wordBreak: 'break-word',
  },
  user: {
    alignSelf: 'flex-end', whiteSpace: 'pre-wrap',
    background: 'linear-gradient(135deg,#6366f1 0%,#8b5cf6 100%)',
    color: '#ffffff',
    boxShadow: '0 2px 6px rgba(99,102,241,0.25)',
  },
  assistant: {
    alignSelf: 'flex-start', background: '#ffffff', color: '#0f172a',
    border: '1px solid #e2e8f0',
    boxShadow: '0 1px 2px rgba(15,23,42,0.04)',
  },
  system: {
    alignSelf: 'center', background: 'transparent', color: '#94a3b8',
    fontSize: '0.85rem', fontStyle: 'italic',
  },
  composer: {
    borderTop: '1px solid #e2e8f0', padding: '18px 28px',
    display: 'flex', gap: 12, background: '#ffffff',
  },
  textarea: {
    flex: 1, padding: '12px 16px',
    background: '#ffffff', border: '1px solid #cbd5e1', borderRadius: 10,
    color: '#0f172a', fontSize: '0.95rem', resize: 'none',
    minHeight: 48, maxHeight: 200, lineHeight: 1.55,
  },
  send: {
    padding: '0 24px',
    background: 'linear-gradient(135deg,#6366f1 0%,#8b5cf6 100%)',
    color: '#ffffff', border: 'none',
    borderRadius: 10, cursor: 'pointer', fontSize: '0.95rem', fontWeight: 600,
    boxShadow: '0 2px 6px rgba(99,102,241,0.35), inset 0 1px 0 rgba(255,255,255,0.18)',
  },
  sendDisabled: { background: '#e2e8f0', color: '#94a3b8', cursor: 'not-allowed', boxShadow: 'none' },
  attachmentBar: {
    display: 'flex', flexWrap: 'wrap', gap: 8,
    padding: '10px 28px 0', background: '#ffffff',
  },
  attachmentChip: {
    display: 'flex', alignItems: 'center', gap: 6,
    background: '#f1f5f9', border: '1px solid #e2e8f0',
    borderRadius: 8, padding: '4px 8px', fontSize: '0.82rem', color: '#475569',
  },
  attachmentRemove: {
    background: 'transparent', border: 'none', color: '#94a3b8',
    cursor: 'pointer', fontSize: '1rem', lineHeight: 1, padding: '0 2px',
  },
  thumb: {
    width: 36, height: 36, objectFit: 'cover' as const,
    borderRadius: 4, border: '1px solid #e2e8f0',
  },
  attachBtn: {
    background: '#ffffff', border: '1px solid #cbd5e1', color: '#64748b',
    borderRadius: 10, cursor: 'pointer', padding: '0 12px',
    fontSize: '1.1rem', display: 'flex', alignItems: 'center',
  },
  bubbleAttBar: {
    display: 'flex', flexWrap: 'wrap', gap: 6, marginBottom: 8,
  },
  bubbleAttChip: {
    display: 'flex', alignItems: 'center', gap: 4,
    background: 'rgba(255,255,255,0.18)', borderRadius: 6, padding: '3px 8px',
    fontSize: '0.8rem',
  },
};

let counter = 0;
const nextId = () => `m${Date.now().toString(36)}-${counter++}`;

/** Max single-file size: 10 MB */
const MAX_FILE_SIZE = 10 * 1024 * 1024;
/** Max attachments per message */
const MAX_ATTACHMENTS = 5;

/**
 * Reads a File as a base64 AttachmentPayload.
 * Rejects with a user-friendly error when the file exceeds MAX_FILE_SIZE.
 */
function fileToAttachment(file: File): Promise<AttachmentPayload> {
  if (file.size > MAX_FILE_SIZE) {
    return Promise.reject(
      new Error(`"${file.name}" exceeds 10 MB limit (${(file.size / 1024 / 1024).toFixed(1)} MB)`)
    );
  }
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => {
      const result = reader.result as string;
      const commaIdx = result.indexOf(',');
      resolve({
        name: file.name || 'pasted-image.png',
        mediaType: file.type || 'application/octet-stream',
        data: result.slice(commaIdx + 1),
      });
    };
    reader.onerror = () => reject(reader.error ?? new Error('FileReader failed'));
    reader.readAsDataURL(file);
  });
}

const STORAGE_PREFIX = 'claw_chat_session:';
const storageKey = (agentId: string) => `${STORAGE_PREFIX}${agentId}`;

function turnsToMessages(turns: TurnEntry[]): Message[] {
  const out: Message[] = [];
  for (const t of turns) {
    const role = String(t.role).toUpperCase();
    if (role === 'USER') {
      out.push({ id: t.id, role: 'user', text: t.content ?? '', tools: [] });
    } else if (role === 'ASSISTANT') {
      out.push({ id: t.id, role: 'assistant', text: t.content ?? '', tools: [] });
    } else if (role === 'TOOL') {
      const last = out.length > 0 ? out[out.length - 1] : null;
      const tool: ToolEntry = {
        id: t.id,
        name: t.toolName ?? 'tool',
        input: t.toolInput ?? undefined,
        result: t.toolResult ?? undefined,
      };
      if (last && last.role === 'assistant') {
        last.tools = [...last.tools, tool];
      } else {
        out.push({ id: `${t.id}-host`, role: 'assistant', text: '', tools: [tool] });
      }
    }
  }
  return out;
}

export default function ChatPanel({ agentId }: { agentId: string }) {
  const [searchParams, setSearchParams] = useSearchParams();
  const navigate = useNavigate();
  const { state: chatState, dispatch } = useChatStore();
  const [busy, setBusy] = useState(false);
  const [restoring, setRestoring] = useState(true);
  const [sessionKey, setSessionKey] = useState<string | null>(null);
  const threadRef = useRef<HTMLDivElement | null>(null);
  const inputRef = useRef<HTMLTextAreaElement | null>(null);
  const { dispatch: planDispatch } = usePlanStore();
  const [hitlPending, setHitlPending] = useState<HitlConfirmEvent | null>(null);

  // Refs for accumulating HITL confirm stream events into a reply message
  const hitlReplyIdRef = useRef<string | null>(null);
  const hitlAccTextRef = useRef('');
  const hitlAccToolsRef = useRef<ToolEntry[]>([]);

  // Derive messages from the shared cache, keyed by agentId + sessionKey.
  const ck = buildCacheKey(agentId, sessionKey);
  const messages = chatState.sessions[ck] ?? [];

  const persistSession = useCallback((key: string | null) => {
    if (key) {
      try { localStorage.setItem(storageKey(agentId), key); } catch { /* ignore quota */ }
    } else {
      try { localStorage.removeItem(storageKey(agentId)); } catch { /* ignore */ }
    }
  }, [agentId]);

  // On agent change: pick a session (URL > localStorage > backend default) and rehydrate.
  // Cached messages are shown immediately (no flash), then refreshed from backend.
  useEffect(() => {
    let cancelled = false;
    setRestoring(true);

    const urlKey = searchParams.get('session');
    const stored = (() => { try { return localStorage.getItem(storageKey(agentId)); } catch { return null; } })();
    const initialKey = urlKey || stored || null;

    async function run() {
      let key: string | null = initialKey;
      let exists = false;
      try {
        if (!key) {
          const cur = await currentSession(agentId);
          key = cur.sessionKey;
          exists = cur.exists;
        } else {
          // We have a candidate from localStorage/URL; check whether the backend confirms.
          const cur = await currentSession(agentId);
          if (cur.exists) {
            // Backend resolved a session — sync the key (handles gateKey drift after restart).
            key = cur.sessionKey;
            exists = true;
            if (key) { try { localStorage.setItem(storageKey(agentId), key); } catch { /* ignore */ } }
          } else if (key) {
            // Fallback: backend doesn't confirm, but the stored key may still be valid
            // (e.g. session persisted but routing map not fully restored after restart).
            // Try fetching turns directly — if it succeeds the session is usable.
            try {
              await fetchTurns(agentId, key);
              exists = true;
            } catch {
              exists = false;
            }
          }
        }
      } catch {
        // ignore — a missing session is fine, we just start empty
      }
      if (cancelled) return;
      setSessionKey(key);

      // If backend has turns, fetch and update cache (cached messages shown instantly via derive).
      if (key && exists) {
        const fetchKey = buildCacheKey(agentId, key);
        dispatch({ type: 'SET_LOADING', cacheKey: fetchKey, loading: true });
        try {
          const list = await fetchTurns(agentId, key);
          if (cancelled) return;
          dispatch({ type: 'SET_MESSAGES', cacheKey: fetchKey, messages: turnsToMessages(list) });
        } catch {
          // tolerate failure: cached or empty thread
        }
        if (!cancelled) {
          dispatch({ type: 'SET_LOADING', cacheKey: fetchKey, loading: false });
        }
      }
      if (cancelled) return;
      setRestoring(false);
      // Reflect the resolved key in the URL (replace so we don't pollute history).
      if (key && key !== urlKey) {
        const next = new URLSearchParams(searchParams);
        next.set('session', key);
        setSearchParams(next, { replace: true });
      }
    }
    run();
    return () => { cancelled = true; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [agentId]);

  useEffect(() => {
    threadRef.current?.scrollTo({ top: threadRef.current.scrollHeight });
  }, [messages]);

  const canSend = useMemo(
    () => !busy && !restoring,
    [busy, restoring],
  );

  async function handleSend(text: string, sentAttachments?: AttachmentPayload[]) {
    if (!canSend) return;
    text = text.trim();
    if (!text && (!sentAttachments || sentAttachments.length === 0)) return;
    setBusy(true);
    const userMsg: Message = {
      id: nextId(), role: 'user', text, tools: [],
      attachments: sentAttachments,
    };
    const replyMsg: Message = { id: nextId(), role: 'assistant', text: '', tools: [], pending: true };
    dispatch({ type: 'APPEND_MESSAGES', cacheKey: ck, messages: [userMsg, replyMsg] });

    // Local accumulators so SSE handlers can build the next static patch
    // without needing functional updates on the shared store.
    let accText = '';
    let accTools: ToolEntry[] = [];
    let accPending = true;

    try {
      for await (const evt of stream(agentId, {
        message: text,
        sessionKey: sessionKey ?? undefined,
        attachments: sentAttachments,
      })) {
        if (evt.type === 'token') {
          accText += evt.data ?? '';
          dispatch({
            type: 'UPDATE_MESSAGE', cacheKey: ck, messageId: replyMsg.id,
            patch: { text: accText },
          });
        } else if (evt.type === 'tool_call') {
          const entry: ToolEntry = {
            id: `${evt.toolName ?? 'tool'}-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
            name: evt.toolName ?? 'tool',
            input: evt.toolInput,
          };
          accTools = [...accTools, entry];
          dispatch({
            type: 'UPDATE_MESSAGE', cacheKey: ck, messageId: replyMsg.id,
            patch: { tools: accTools },
          });
        } else if (evt.type === 'tool_result') {
          dispatch({
            type: 'TOOL_RESULT', cacheKey: ck, messageId: replyMsg.id,
            toolName: evt.toolName ?? 'tool',
            toolResult: extractToolResultText(evt.toolResult ?? ''),
          });
        } else if (evt.type === 'thinking_start') {
          if (evt.blockId) {
            dispatch({
              type: 'THINKING_START', cacheKey: ck, messageId: replyMsg.id,
              blockId: evt.blockId,
            });
          }
        } else if (evt.type === 'thinking_delta') {
          if (evt.blockId && evt.delta) {
            dispatch({
              type: 'THINKING_DELTA', cacheKey: ck, messageId: replyMsg.id,
              blockId: evt.blockId, delta: evt.delta,
            });
          }
        } else if (evt.type === 'thinking_end') {
          if (evt.blockId) {
            dispatch({
              type: 'THINKING_END', cacheKey: ck, messageId: replyMsg.id,
              blockId: evt.blockId,
            });
          }
        } else if (evt.type === 'done') {
          accPending = false;
          if (evt.sessionKey) {
            setSessionKey(evt.sessionKey);
            persistSession(evt.sessionKey);
            const next = new URLSearchParams(searchParams);
            if (next.get('session') !== evt.sessionKey) {
              next.set('session', evt.sessionKey);
              setSearchParams(next, { replace: true });
            }
          }
          dispatch({
            type: 'UPDATE_MESSAGE', cacheKey: ck, messageId: replyMsg.id,
            patch: { pending: accPending },
          });
        } else if (evt.type === 'error') {
          accPending = false;
          accText += (accText ? '\n' : '') + `[error] ${evt.error ?? 'unknown'}`;
          dispatch({
            type: 'UPDATE_MESSAGE', cacheKey: ck, messageId: replyMsg.id,
            patch: { pending: accPending, text: accText },
          });
        } else if (evt.type === 'plan_created') {
          if (evt.planJson) {
            try {
              const plan: TaskPlan = JSON.parse(evt.planJson);
              planDispatch({ type: 'PLAN_CREATED', plan });
            } catch { /* ignore parse error */ }
          }
        } else if (evt.type === 'plan_status_changed') {
          if (evt.planId && evt.stepId && evt.newStatus) {
            planDispatch({
              type: 'PLAN_STATUS_CHANGED',
              planId: evt.planId,
              stepId: evt.stepId,
              stepTitle: evt.stepTitle ?? '',
              newStatus: evt.newStatus as StepStatus,
            });
          }
        } else if (evt.type === 'plan_completed') {
          if (evt.planId) {
            planDispatch({
              type: 'PLAN_COMPLETED',
              planId: evt.planId,
              summary: evt.summary ?? '',
            });
          }
        } else if (evt.type === 'hitl_require_confirm') {
          setHitlPending({
            type: 'hitl_require_confirm',
            replyId: evt.replyId,
            toolNames: evt.toolNames,
            toolCallsJson: evt.toolCallsJson,
          });
        }
      }
    } catch (e: unknown) {
      const msg = e instanceof Error ? e.message : 'stream failed';
      accPending = false;
      accText += (accText ? '\n' : '') + `[error] ${msg}`;
      dispatch({
        type: 'UPDATE_MESSAGE', cacheKey: ck, messageId: replyMsg.id,
        patch: { pending: accPending, text: accText },
      });
    } finally {
      setBusy(false);
      inputRef.current?.focus();
    }
  }

  function handleNewChat() {
    if (busy) return;
    if (messages.length > 0 && !confirm('Start a new chat? The current thread will be cleared (a /reset will be sent to the agent).')) {
      return;
    }
    const newChatKey = buildCacheKey(agentId, sessionKey);
    dispatch({
      type: 'SET_MESSAGES', cacheKey: newChatKey,
      messages: [{
        id: nextId(),
        role: 'system',
        text: 'New chat started. Previous turns have been cleared.',
        tools: [],
      }],
    });
    // Send /reset in the background so the harness clears its in-memory turn history too.
    (async () => {
      try {
        for await (const _ of stream(agentId, { message: '/reset', sessionKey: sessionKey ?? undefined })) {
          // drain
        }
      } catch {
        // best-effort
      }
    })();
  }

  /**
   * Handles SSE events from the HITL confirm stream (HitlConfirmDialog).
   * Builds a reply message in ChatStore just like handleSend() does for the
   * main chat stream.
   */
  function handleConfirmStreamEvent(evt: ChatEvent) {
    // Lazily create the assistant reply message on first event
    if (!hitlReplyIdRef.current) {
      const id = nextId();
      hitlReplyIdRef.current = id;
      dispatch({
        type: 'APPEND_MESSAGES', cacheKey: ck,
        messages: [{ id, role: 'assistant', text: '', tools: [], pending: true }],
      });
    }
    const replyId = hitlReplyIdRef.current;

    if (evt.type === 'token') {
      hitlAccTextRef.current += evt.data ?? '';
      dispatch({
        type: 'UPDATE_MESSAGE', cacheKey: ck, messageId: replyId,
        patch: { text: hitlAccTextRef.current },
      });
    } else if (evt.type === 'tool_call') {
      const entry: ToolEntry = {
        id: `${evt.toolName ?? 'tool'}-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
        name: evt.toolName ?? 'tool',
        input: evt.toolInput,
      };
      hitlAccToolsRef.current = [...hitlAccToolsRef.current, entry];
      dispatch({
        type: 'UPDATE_MESSAGE', cacheKey: ck, messageId: replyId,
        patch: { tools: hitlAccToolsRef.current },
      });
    } else if (evt.type === 'tool_result') {
      dispatch({
        type: 'TOOL_RESULT', cacheKey: ck, messageId: replyId,
        toolName: evt.toolName ?? 'tool',
        toolResult: extractToolResultText(evt.toolResult ?? ''),
      });
    } else if (evt.type === 'thinking_start' && evt.blockId) {
      dispatch({ type: 'THINKING_START', cacheKey: ck, messageId: replyId, blockId: evt.blockId });
    } else if (evt.type === 'thinking_delta' && evt.blockId && evt.delta) {
      dispatch({ type: 'THINKING_DELTA', cacheKey: ck, messageId: replyId, blockId: evt.blockId, delta: evt.delta });
    } else if (evt.type === 'thinking_end' && evt.blockId) {
      dispatch({ type: 'THINKING_END', cacheKey: ck, messageId: replyId, blockId: evt.blockId });
    } else if (evt.type === 'done') {
      dispatch({
        type: 'UPDATE_MESSAGE', cacheKey: ck, messageId: replyId,
        patch: { pending: false },
      });
      if (evt.sessionKey) {
        setSessionKey(evt.sessionKey);
        persistSession(evt.sessionKey);
        const next = new URLSearchParams(searchParams);
        if (next.get('session') !== evt.sessionKey) {
          next.set('session', evt.sessionKey);
          setSearchParams(next, { replace: true });
        }
      }
      // Reset HITL accumulators for next HITL round
      hitlReplyIdRef.current = null;
      hitlAccTextRef.current = '';
      hitlAccToolsRef.current = [];
    } else if (evt.type === 'plan_created' && evt.planJson) {
      try {
        const plan: TaskPlan = JSON.parse(evt.planJson);
        planDispatch({ type: 'PLAN_CREATED', plan });
      } catch { /* ignore parse error */ }
    } else if (evt.type === 'plan_status_changed' && evt.planId && evt.stepId && evt.newStatus) {
      planDispatch({
        type: 'PLAN_STATUS_CHANGED', planId: evt.planId, stepId: evt.stepId,
        stepTitle: evt.stepTitle ?? '', newStatus: evt.newStatus as StepStatus,
      });
    } else if (evt.type === 'plan_completed' && evt.planId) {
      planDispatch({ type: 'PLAN_COMPLETED', planId: evt.planId, summary: evt.summary ?? '' });
    } else if (evt.type === 'hitl_require_confirm') {
      // Nested HITL — close current dialog, show new one
      setHitlPending({
        type: 'hitl_require_confirm',
        replyId: evt.replyId,
        toolNames: evt.toolNames,
        toolCallsJson: evt.toolCallsJson,
      });
    }
  }

  return (
    <div style={S.root}>
      <div style={S.header}>
        <span>Session</span>
        {sessionKey ? (
          <span style={S.sessionTag} title={sessionKey}>{sessionKey.slice(0, 24)}{sessionKey.length > 24 ? '…' : ''}</span>
        ) : restoring ? (
          <span style={{ ...S.sessionTag, opacity: 0.6 }}>resolving…</span>
        ) : (
          <span style={{ ...S.sessionTag, opacity: 0.6 }}>new — send to start</span>
        )}
        <span style={{ flex: 1 }} />
        <button
          type="button"
          style={S.iconBtn}
          onClick={() => navigate(`/agents/${encodeURIComponent(agentId)}/sessions`)}
          title="View all sessions for this agent"
        >
          📋 All sessions
        </button>
        <button
          type="button"
          style={S.iconBtn}
          onClick={handleNewChat}
          disabled={busy}
          title="Clear this thread and start fresh"
        >
          ✨ New chat
        </button>
      </div>
      <div style={S.thread} ref={threadRef}>
        {restoring && messages.length === 0 && (
          <div style={S.empty}>Loading conversation…</div>
        )}
        {!restoring && messages.length === 0 && (
          <div style={S.empty}>
            Start a new conversation. Try <code style={{ background: '#e2e8f0', padding: '1px 6px', borderRadius: 4 }}>/reset</code> to clear the session.
          </div>
        )}
        {messages.map(m => (
          <MessageBubble key={m.id} m={m} />
        ))}
        {sessionKey && <PlanCard agentId={agentId} sessionKey={sessionKey} />}
      </div>
      <Composer
        agentId={agentId}
        sessionKey={sessionKey}
        busy={busy}
        restoring={restoring}
        canSend={!!canSend}
        onSend={handleSend}
        inputRef={inputRef}
      />
      {hitlPending && sessionKey && (
        <HitlConfirmDialog
          agentId={agentId}
          sessionKey={sessionKey}
          event={hitlPending}
          onStreamEvent={handleConfirmStreamEvent}
          onResolved={() => setHitlPending(null)}
        />
      )}
    </div>
  );
}
