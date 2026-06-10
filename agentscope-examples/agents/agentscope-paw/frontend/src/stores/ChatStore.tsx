import React, { createContext, useContext, useReducer } from 'react';
import { AttachmentPayload } from '../api/chat';

/** Role of a chat message. */
export type Role = 'user' | 'assistant' | 'system';

/** A tool call made by the assistant, with optional result. */
export interface ToolEntry {
  id: string;
  name: string;
  input?: string;
  result?: string;
}

/** A single message in a chat conversation. */
export interface Message {
  id: string;
  role: Role;
  text: string;
  tools: ToolEntry[];
  pending?: boolean;
  attachments?: AttachmentPayload[];
}

/** Cache key = `${agentId}:${sessionKey}` */
type CacheKey = string;

interface ChatStoreState {
  /** Multi-session message cache: cacheKey → messages */
  sessions: Record<CacheKey, Message[]>;
  /** Per-session loading state: cacheKey → loading */
  loading: Record<CacheKey, boolean>;
}

type ChatAction =
  | { type: 'SET_MESSAGES'; cacheKey: CacheKey; messages: Message[] }
  | { type: 'APPEND_MESSAGES'; cacheKey: CacheKey; messages: Message[] }
  | {
      type: 'UPDATE_MESSAGE';
      cacheKey: CacheKey;
      messageId: string;
      patch: Partial<Message>;
    }
  | {
      type: 'TOOL_RESULT';
      cacheKey: CacheKey;
      messageId: string;
      toolName: string;
      toolResult: string;
    }
  | { type: 'SET_LOADING'; cacheKey: CacheKey; loading: boolean }
  | { type: 'CLEAR_SESSION'; cacheKey: CacheKey };

const initialState: ChatStoreState = {
  sessions: {},
  loading: {},
};

function chatReducer(state: ChatStoreState, action: ChatAction): ChatStoreState {
  switch (action.type) {
    case 'SET_MESSAGES':
      return {
        ...state,
        sessions: { ...state.sessions, [action.cacheKey]: action.messages },
      };

    case 'APPEND_MESSAGES': {
      const existing = state.sessions[action.cacheKey] ?? [];
      return {
        ...state,
        sessions: {
          ...state.sessions,
          [action.cacheKey]: [...existing, ...action.messages],
        },
      };
    }

    case 'UPDATE_MESSAGE': {
      const msgs = state.sessions[action.cacheKey];
      if (!msgs) return state;
      return {
        ...state,
        sessions: {
          ...state.sessions,
          [action.cacheKey]: msgs.map((m) =>
            m.id === action.messageId ? { ...m, ...action.patch } : m,
          ),
        },
      };
    }

    case 'TOOL_RESULT': {
      const msgs = state.sessions[action.cacheKey];
      if (!msgs) return state;
      return {
        ...state,
        sessions: {
          ...state.sessions,
          [action.cacheKey]: msgs.map((m) => {
            if (m.id !== action.messageId) return m;
            const tools = [...m.tools];
            // Find the last unmatched tool with the same name (LIFO order).
            for (let i = tools.length - 1; i >= 0; i--) {
              if (tools[i].name === action.toolName && !tools[i].result) {
                tools[i] = { ...tools[i], result: action.toolResult };
                return { ...m, tools };
              }
            }
            // No match — append an orphan tool-result entry.
            tools.push({
              id: `${action.toolName}-${Date.now()}`,
              name: action.toolName,
              result: action.toolResult,
            });
            return { ...m, tools };
          }),
        },
      };
    }

    case 'SET_LOADING':
      return {
        ...state,
        loading: { ...state.loading, [action.cacheKey]: action.loading },
      };

    case 'CLEAR_SESSION': {
      const nextSessions = { ...state.sessions };
      delete nextSessions[action.cacheKey];
      const nextLoading = { ...state.loading };
      delete nextLoading[action.cacheKey];
      return { ...state, sessions: nextSessions, loading: nextLoading };
    }

    default:
      return state;
  }
}

interface ChatStoreContextValue {
  state: ChatStoreState;
  dispatch: React.Dispatch<ChatAction>;
}

const ChatStoreContext = createContext<ChatStoreContextValue | null>(null);

/** Provides multi-session message cache for the entire app. */
export function ChatProvider({ children }: { children: React.ReactNode }): React.ReactElement {
  const [state, dispatch] = useReducer(chatReducer, initialState);
  return (
    <ChatStoreContext.Provider value={{ state, dispatch }}>
      {children}
    </ChatStoreContext.Provider>
  );
}

/**
 * Hook to access the chat store.
 * Must be used within a `<ChatProvider>`.
 */
export function useChatStore(): ChatStoreContextValue {
  const ctx = useContext(ChatStoreContext);
  if (!ctx) {
    throw new Error('useChatStore must be used within a <ChatProvider>');
  }
  return ctx;
}

/** Helper to build a cache key from agent + session. */
export function cacheKey(agentId: string, sessionKey: string | null): string {
  return sessionKey ? `${agentId}:${sessionKey}` : `${agentId}:__pending__`;
}
