import type { components } from "@/generated/api";
import type { ScreenState } from "@/platform/screenState";
import { serverTimeMillis } from "@/platform/serverTime";
import type { UserMessage } from "@/platform/userMessage";

type S = components["schemas"];
export type ChatCard = S["ChatCard"];
/**
 * One tool call inside a turn; `ok === null` while it is still running (ChatViewModel.kt ToolStep). `missed` marks a
 * call that answered an error while its turn still streams (tool contract v2 §1.3): it keeps `ok === null`, so the
 * trace draws it running, until a later call of the same tool adopts the row or the turn ends red.
 */
export type ToolStep = { tool: string; ok: boolean | null; missed?: true };

/** A `tool_started`: adopts the same tool's latest missed row in place (a miss and its correction are one row). */
export function startStep(steps: ToolStep[], tool: string): ToolStep[] {
  const i = steps.findLastIndex((s) => s.tool === tool && s.missed === true);
  return i < 0 ? [...steps, { tool, ok: null }] : steps.map((s, j) => (j === i ? { tool, ok: null } : s));
}

/** Resolves the oldest still-running call of `tool`, so interleaved tools cannot resolve the wrong one. */
export function resolveStep(steps: ToolStep[], tool: string, ok: boolean): ToolStep[] {
  const i = steps.findIndex((s) => s.tool === tool && s.ok === null && !s.missed);
  if (i < 0) return steps;
  const resolved: ToolStep = ok ? { tool, ok: true } : { tool, ok: null, missed: true };
  return steps.map((s, j) => (j === i ? resolved : s));
}

/** The turn is over: a running call, or a miss nothing corrected, is failed. A spinner that lies is worse. */
export const failUnresolvedSteps = (steps: ToolStep[]): ToolStep[] =>
  steps.map((s) => (s.ok === null ? { tool: s.tool, ok: false } : s));

/** A stored turn's calls replayed through the live rules, so a reopened conversation shows the rows it streamed. */
export const stepsOf = (calls: S["ToolCallOut"][]): ToolStep[] =>
  failUnresolvedSteps(calls.reduce<ToolStep[]>((steps, c) => resolveStep(startStep(steps, c.tool), c.tool, c.ok), []));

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
  /** Ids of apps the agent installed in this turn (`app_installed`), live or stored. */
  installedApps: string[];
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
  steps: stepsOf(m.tool_calls ?? []),
  suggestedApps: m.suggested_apps ?? [],
  installedApps: m.installed_apps ?? [],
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
