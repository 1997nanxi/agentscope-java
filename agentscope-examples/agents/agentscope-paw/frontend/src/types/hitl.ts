/** HITL (Human-In-The-Loop) confirmation event from SSE */
export interface HitlConfirmEvent {
  type: 'hitl_require_confirm' | 'hitl_request_stop';
  replyId?: string;
  toolNames?: string;
  toolCallsJson?: string;
}

/** Confirm result sent back to agent via chat message metadata */
export interface ConfirmResult {
  confirmId: string;
  toolName: string;
  approved: boolean;
  comment?: string;
}
