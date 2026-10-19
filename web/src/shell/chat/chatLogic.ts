import type { components } from "@/generated/api";
import type { ScreenState } from "@/platform/screenState";
import { serverTimeMillis } from "@/platform/serverTime";
import type { UserMessage } from "@/platform/userMessage";

type S = components["schemas"];
export type ChatCard = S["ChatCard"];
/** One tool call inside a turn; `ok === null` while it is still running (ChatViewModel.kt ToolStep). */
export type ToolStep = { tool: string; ok: boolean | null };

/** Resolves the oldest still-running call of `tool`, so interleaved tools cannot resolve the wrong one. */
export function resolveStep(steps: ToolStep[], tool: string, ok: boolean): ToolStep[] {
  const i = steps.findIndex((s) => s.tool === tool && s.ok === null);
  return i < 0 ? steps : steps.map((s, j) => (j === i ? { ...s, ok } : s));
}

/** A stream can die between `tool_started` and `tool_finished`; a spinner that lies is worse than an error. */
export const failUnresolvedSteps = (steps: ToolStep[]): ToolStep[] =>
  steps.map((s) => (s.ok === null ? { ...s, ok: false } : s));

/** The backend emits one whole response per round, so rounds join as paragraphs. */
export const joinReplyChunk = (existing: string, chunk: string): string =>
  existing === "" ? chunk : chunk === "" ? existing : `${existing}\n\n${chunk}`;

/** The stream's own `error_code` vocabulary, kept apart from toUserMessage's HTTP codes. */
export function chatErrorMessage(code: string | null | undefined): UserMessage {
  switch (code) {
    case "llm_unavailable": return { key: "chat_error_llm_unavailable" };
    case "conversation_not_found": return { key: "chat_error_conversation_gone" };
    case "turn_limit_exceeded": return { key: "chat_error_too_many_steps" };
    case "turn_persist_failed": return { key: "chat_error_not_saved" };
    case "turn_lost": return { key: "chat_error_lost" };
    // internal_error falls back on purpose (GENERICALLY_RENDERED_STREAM_CODES in test_error_codes.py).
    default: return { key: "superin_error_server_down" };
  }
}

export type ChatMessage = {
  text: string;
  fromUser: boolean;
  id: string | null;
  displayKey: string;
  cards: ChatCard[];
  steps: ToolStep[];
  suggestedApps: string[];
  at: number;
};

/** A stored message: anything not the user speaking is the assistant's side; the stamp is the server's. */
export const toChatMessage = (m: S["MessageOut"]): ChatMessage => ({
  text: m.content,
  fromUser: m.role === "user",
  id: m.id,
  displayKey: m.id,
  at: serverTimeMillis(m.created_at),
  cards: m.cards ?? [],
  steps: (m.tool_calls ?? []).map((c) => ({ tool: c.tool, ok: c.ok })),
  suggestedApps: m.suggested_apps ?? [],
});

export type ConversationRow = { id: string; title: string | null; updatedAtMillis: number };
export type ChatHistoryContent = { items: ConversationRow[]; nextCursor: string | null };

export const toRows = (page: S["ConversationPage"]): ConversationRow[] =>
  page.items.map((c) => ({ id: c.id, title: c.title ?? null, updatedAtMillis: serverTimeMillis(c.updated_at) }));

export type ChatUiState = {
  messages: ChatMessage[];
  streaming: boolean;
  error: UserMessage | null;
  /** `error` lost a turn's answer rather than refusing it: `retry()` can fetch it. */
  retryable: boolean;
  /** Separate from `error`: an exhausted plan is a paywall, not a failure. */
  quotaExhausted: boolean;
  /** Epoch millis the allowance comes back, or null when the refusal did not say in a parseable shape. */
  quotaResetsAt: number | null;
  /** The history sheet, or null while it is closed. */
  history: ScreenState<ChatHistoryContent> | null;
  messageCursor: string | null;
  loadingOlderMessages: boolean;
  focusComposer: boolean;
  prefill: string | null;
  dismissedSuggestions: string[];
  notice: UserMessage | null;
};

export const INITIAL_CHAT_STATE: ChatUiState = {
  messages: [], streaming: false, error: null, retryable: false, quotaExhausted: false, quotaResetsAt: null,
  history: null, messageCursor: null, loadingOlderMessages: false, focusComposer: false, prefill: null,
  dismissedSuggestions: [], notice: null,
};
