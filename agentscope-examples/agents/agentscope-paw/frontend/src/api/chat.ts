import type { HitlConfirmRequest } from '../types/hitl';

/** Inline base64 attachment matching the backend AttachmentPayload record. */
export interface AttachmentPayload {
  /** Human-readable file name, e.g. "screenshot.png" */
  name: string;
  /** MIME type, e.g. "image/png", "text/plain" */
  mediaType: string;
  /** Base64-encoded file content (no data: URI prefix) */
  data: string;
}

export interface ChatRequest {
  message: string;
  sessionKey?: string;
  /** Optional inline base64 attachments (images or files) */
  attachments?: AttachmentPayload[];
  /** Optional metadata (e.g. HITL confirm results) */
  metadata?: Record<string, unknown>;
}

export interface ChatEvent {
  type: 'token' | 'tool_call' | 'tool_result' | 'done' | 'error'
    | 'thinking_start' | 'thinking_delta' | 'thinking_end'
    | 'plan_created' | 'plan_status_changed' | 'plan_completed' | 'todo_updated'
    | 'hitl_require_confirm' | 'hitl_request_stop' | string;
  data?: string;
  toolName?: string;
  toolInput?: string;
  toolResult?: string;
  error?: string;
  sessionKey?: string;
  blockId?: string;
  delta?: string;
  // Plan event fields (from PlanEventBus SSE)
  planId?: string;
  planTitle?: string;
  planJson?: string;   // JSON-serialized TaskPlan
  stepId?: string;
  stepTitle?: string;
  newStatus?: string;  // StepStatus for plan_status_changed
  summary?: string;    // for plan_completed
  // HITL event fields (from HitlEventBus SSE)
  replyId?: string;
  toolNames?: string;
  toolCallsJson?: string;
}

export interface CurrentSession {
  sessionKey: string | null;
  exists: boolean;
}

export async function currentSession(agentId: string): Promise<CurrentSession> {
  const res = await fetch(`/api/agents/${encodeURIComponent(agentId)}/chat/session`);
  if (!res.ok) throw new Error(`Failed to resolve current session: ${res.status}`);
  return res.json();
}

/**
 * SSE-parse helper shared by stream() and streamHitlConfirm().
 */
async function* parseSSE(reader: ReadableStreamDefaultReader<Uint8Array>): AsyncGenerator<ChatEvent> {
  const dec = new TextDecoder();
  let buf = '';
  while (true) {
    const { value, done } = await reader.read();
    if (done) break;
    buf += dec.decode(value, { stream: true });
    let idx;
    while ((idx = buf.indexOf('\n\n')) >= 0) {
      const evt = buf.slice(0, idx);
      buf = buf.slice(idx + 2);
      const lines = evt.split('\n');
      let data = '';
      for (const ln of lines) if (ln.startsWith('data:')) data += ln.slice(5).trim();
      if (!data) continue;
      try {
        yield JSON.parse(data) as ChatEvent;
      } catch {
        yield { type: 'token', data } as ChatEvent;
      }
    }
  }
}

export async function* stream(agentId: string, req: ChatRequest): AsyncGenerator<ChatEvent> {
  const res = await fetch(`/api/agents/${encodeURIComponent(agentId)}/chat/stream`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(req),
  });
  if (!res.ok || !res.body) throw new Error(`Chat stream failed: ${res.status}`);
  yield* parseSSE(res.body.getReader());
}

/**
 * Send a HITL confirm result and stream the agent's continued response.
 * POST /api/agents/{agentId}/chat/hitl/confirm/stream
 *
 * The agent core reads METADATA_CONFIRM_RESULTS from the message metadata
 * to resume execution from its paused ASKING state.
 */
export async function* streamHitlConfirm(
  agentId: string,
  req: HitlConfirmRequest,
): AsyncGenerator<ChatEvent> {
  const res = await fetch(
    `/api/agents/${encodeURIComponent(agentId)}/chat/hitl/confirm/stream`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(req),
    },
  );
  if (!res.ok || !res.body) {
    throw new Error(`HITL confirm stream failed: ${res.status}`);
  }
  yield* parseSSE(res.body.getReader());
}
