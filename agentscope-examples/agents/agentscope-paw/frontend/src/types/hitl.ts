/** HITL (Human-In-The-Loop) confirmation event from SSE */
export interface HitlConfirmEvent {
  type: 'hitl_require_confirm' | 'hitl_request_stop';
  replyId?: string;
  toolNames?: string;
  toolCallsJson?: string;
}

/** Minimal ToolUseBlock shape for HITL confirm — must include id for agent matching */
export interface ToolUseBlockPayload {
  type?: 'tool_use';
  id: string;
  name: string;
  input?: Record<string, unknown>;
  content?: string;
  metadata?: Record<string, unknown>;
  state?: string;
}

/**
 * Confirm result sent back to agent core via METADATA_CONFIRM_RESULTS metadata.
 * Mirrors io.agentscope.core.event.ConfirmResult.
 */
export interface ConfirmResult {
  confirmed: boolean;
  toolCall: ToolUseBlockPayload;
}

/** Payload for the HITL confirm SSE endpoint */
export interface HitlConfirmRequest {
  sessionKey: string;
  replyId?: string;
  confirms: ConfirmResult[];
}
