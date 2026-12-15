"use client";
import { useSyncExternalStore } from "react";
import { event } from "@/platform/event";
import { ApiError, toUserMessage } from "@/platform/errors";
import { isOnline, OFFLINE_WRITE } from "@/platform/online";
import { failing, loadFailed, type ScreenState } from "@/platform/screenState";
import { serverTimeMillis } from "@/platform/serverTime";
import { canSnapshot, deleteSnapshot, readSnapshot, snapshotEpoch, writeSnapshot } from "@/platform/snapshots";
import type { UserMessage } from "@/platform/userMessage";
import type { ChatApi, ReportReason } from "./chatApi";
import {
  INITIAL_CHAT_STATE,
  failUnresolvedSteps,
  chatErrorMessage,
  joinReplyChunk,
  resolveStep,
  startStep,
  toChatMessage,
  toRows,
  type ChatAnswer, type ChatHistoryContent, type ChatMessage, type ChatUiState,
} from "./chatLogic";

/** How long a dropped stream waits before asking again: long enough for a network blip to pass. */
const REATTACH_DELAY_MS = 1000;

/** The history sheet's first page, kept for offline (Plan 5). */
const HISTORY_SNAPSHOT = "shell:chat-history";
/** One conversation's transcript, kept for offline: saved when it loads and when a turn in it ends. */
const conversationKey = (id: string) => `shell:chat:${id}`;
type SavedConversation = { messages: ChatMessage[]; cursor: string | null };

type HistoryData = Extract<ScreenState<ChatHistoryContent>, { kind: "data" }>;

/**
 * One user message's turn. `key` is the same on every attempt, so the server never runs it twice;
 * `conversationId` is the turn's own, not the screen's. `replyKey` is the reply bubble's displayKey,
 * not its index: loadOlderMessages prepends to the same list. Null until the first event draws it.
 */
type Turn = {
  text: string;
  key: string;
  conversationId: string | null;
  replyKey: string | null;
  /**
   * Apps already announced to `onAppInstalled` for this message, kept across a re-attach and a retry (they
   * share it): the server replays the turn's events into a fresh bubble, and the store must hear each install once.
   */
  announced: Set<string>;
  /** The tap this message answers an ask with (chat-ask spec §1.4), sent again on every attempt; null when typed. */
  answer: ChatAnswer | null;
  /** The user bubble's displayKey: a refused answer takes it away, so its ask opens again. */
  userKey: string;
};

/**
 * ChatViewModel.kt, framework-free. `viewModelScope` becomes `scope`: every async body captures its
 * signal and checks it before each write after an await, and `signOut` aborts it (Kotlin's
 * `cancelChildren`). `generation` is Kotlin's `conversationGeneration`, unchanged.
 */
export class ChatController {
  // Memory only. An outgoing panel can finish fading after the next conversation opens.
  private visit = 0;
  private draft = "";
  private reading: { top: number; card?: string } | null = null;

  resume() {
    const visit = this.visit;
    return {
      visit, draft: this.draft, reading: this.reading,
      remember: (draft: string, reading: typeof this.reading) => {
        if (this.visit !== visit) return;
        this.draft = draft;
        this.reading = reading;
      },
    };
  }

  private resetVisit(): void {
    this.visit++;
    this.draft = "";
    this.reading = null;
  }

  private state: ChatUiState = INITIAL_CHAT_STATE;
  private listeners = new Set<() => void>();
  private scope = new AbortController();
  private conversationId: string | null = null;
  /** The transcript on screen is the offline copy, not the server's answer: reconnect reads it again. */
  private fromCopy = false;
  private generation = 0;
  /** The turn whose answer was lost, for retry(); null once retried or left. */
  private failedTurn: Turn | null = null;
  private readonly appInstalled = event<string>();
  private readonly now: () => number;
  private readonly delay: (ms: number) => Promise<void>;
  private readonly uuid: () => string;

  /**
   * Each app id the agent installs, once per turn, live only (never on a history load): the shell tells the
   * Store so its catalogue follows. An event, not state: a re-subscribe must not replay it.
   */
  onAppInstalled = this.appInstalled.on;

  constructor(
    private api: ChatApi,
    opts: { now?: () => number; delay?: (ms: number) => Promise<void>; uuid?: () => string } = {},
  ) {
    this.now = opts.now ?? Date.now;
    this.delay = opts.delay ?? ((ms) => new Promise((r) => setTimeout(r, ms)));
    this.uuid = opts.uuid ?? (() => crypto.randomUUID());
  }

  getState = (): ChatUiState => this.state;
  subscribe = (fn: () => void): (() => void) => {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  };
  private update(fn: (s: ChatUiState) => ChatUiState): void {
    this.state = fn(this.state);
    this.listeners.forEach((l) => l());
  }
  /** viewModelScope.launch: the body gets the scope's signal as it was when launched. */
  private launch(body: (signal: AbortSignal) => Promise<void>): void {
    void body(this.scope.signal);
  }

  send(text: string): void {
    this.start(text, null);
  }

  /**
   * Answers an ask (chat-ask spec §1.4): the labels, joined by ", ", are the message the user sees and sends;
   * `values` go as the answer to `to`, the asking reply's stored id.
   */
  answer(to: string, labels: string[], values: string[]): void {
    if (labels.length === 0 || values.length === 0) return;
    this.start(labels.join(", "), { to, values });
  }

  private start(text: string, answer: ChatAnswer | null): void {
    // One turn at a time: a second stream would interleave its deltas into the same reply bubble.
    if (this.state.streaming || text.trim() === "") return;
    // Offline is read-only (spec decision 4): nothing is sent and no bubble appears; the error row says why.
    if (!isOnline()) {
      this.update((s) => ({ ...s, error: OFFLINE_WRITE }));
      return;
    }
    const trimmed = text.trim();
    // The turn's key first: tests pin it as the first uuid a send draws.
    const key = this.uuid();
    const mine = this.bubble(trimmed, true, answer);
    // error and the quota flags clear in the same update that starts the turn: the server is the
    // only authority on quota, and the screen never shows last turn's failure under this turn's spinner.
    this.update((s) => ({
      ...s,
      messages: [...s.messages, mine],
      streaming: true, error: null, retryable: false, quotaExhausted: false, quotaResetsAt: null,
    }));
    this.failedTurn = null;
    this.runTurn({
      text: trimmed, key, conversationId: this.conversationId, replyKey: null, announced: new Set(), answer,
      userKey: mine.displayKey,
    });
  }

  /** Sends the failed turn again under its own key; the user's bubble stays, the failed reply goes. */
  retry(): void {
    const turn = this.failedTurn;
    if (!turn || this.state.streaming) return;
    // Offline the turn stays failed, its Retry still offered for when the connection is back.
    if (!isOnline()) {
      this.update((s) => ({ ...s, error: OFFLINE_WRITE }));
      return;
    }
    this.failedTurn = null;
    this.update((s) => ({
      ...s,
      messages: s.messages.filter((m) => m.displayKey !== turn.replyKey),
      streaming: true, error: null, retryable: false,
    }));
    this.runTurn({ ...turn, replyKey: null });
  }

  private runTurn(turn: Turn): void {
    this.launch(async (signal) => {
      // A turn that outlived its conversation writes nothing into the one on screen; the `finally`
      // is not gated on generation, so `streaming` still clears when it ends.
      const generation = this.generation;
      try {
        try {
          await this.stream(turn, generation, signal);
        } catch (e) {
          // A refusal is the server's answer, not a lost one.
          if (signal.aborted || e instanceof ApiError || this.generation !== generation) throw e;
          // The stream dropped and the server carries on: the same key again brings its answer,
          // never a second run. Once, quietly; a second failure is the user's to retry.
          this.dropReply(turn);
          await this.delay(REATTACH_DELAY_MS);
          if (signal.aborted) return;
          await this.stream(turn, generation, signal);
        }
      } catch (e) {
        if (signal.aborted || this.generation !== generation) {
          // stale turn: its failure belongs to a conversation or account the user left
        } else if (e instanceof ApiError && e.code === "quota_exceeded") {
          this.withdrawAnswer(turn);
          const raw = e.paramString("resets_at");
          let resetsAt: number | null = null;
          try {
            resetsAt = raw === null ? null : serverTimeMillis(raw);
          } catch {
            // an unparseable reset time drops the date, not the paywall
          }
          this.update((s) => ({ ...s, quotaExhausted: true, quotaResetsAt: resetsAt }));
        } else {
          // Only a lost answer is worth the same key again: a refusal would refuse again.
          const lost = !(e instanceof ApiError);
          if (lost) this.failedTurn = turn;
          else this.withdrawAnswer(turn);
          this.update((s) => ({ ...s, error: toUserMessage(e), retryable: lost }));
          // A stale ask (another device answered it, or a later reply superseded it): the server's transcript closes it.
          if (e instanceof ApiError && e.code === "invalid_answer" && turn.conversationId !== null) {
            this.reloadMessages(turn.conversationId, generation);
          }
        }
      } finally {
        // Gated on the scope only: after signOut, `streaming` may already belong to the next account's turn.
        if (!signal.aborted) {
          const key = turn.replyKey;
          this.update((s) => ({
            ...s,
            streaming: false,
            messages: key === null
              ? s.messages
              : s.messages.map((m) => (m.displayKey === key ? { ...m, steps: failUnresolvedSteps(m.steps, m.ask !== null) } : m)),
          }));
          // The transcript as it now stands is its conversation's offline copy, unless the turn failed (its error
          // row or the quota row is up): an unsent message must not be saved as if it were sent.
          const id = this.conversationId;
          const failed = this.state.error !== null || this.state.quotaExhausted;
          if (id !== null && !failed && this.generation === generation) {
            void writeSnapshot(conversationKey(id), { messages: this.state.messages, cursor: this.state.messageCursor });
          }
        }
      }
    });
  }

  /** One attempt at the turn's stream, written into its reply bubble. */
  private async stream(turn: Turn, generation: number, signal: AbortSignal): Promise<void> {
    for await (const event of this.api.send(turn.text, turn.conversationId, turn.key, turn.answer)) {
      // Kotlin cancels the request on signOut; leaving the loop releases the HTTP body (sse.ts).
      if (signal.aborted) return;
      if (this.generation !== generation) continue;
      switch (event.type) {
        case "text":
          this.updateReply(this.replyBubble(turn), (m) => ({ ...m, text: joinReplyChunk(m.text, event.text ?? "") }));
          break;
        case "card": {
          const card = event.card;
          if (card) this.updateReply(this.replyBubble(turn), (m) => ({ ...m, cards: [...m.cards, card] }));
          break;
        }
        case "app_suggestion": {
          const id = event.app_id;
          if (id) {
            this.updateReply(this.replyBubble(turn), (m) =>
              m.suggestedApps.includes(id) ? m : { ...m, suggestedApps: [...m.suggestedApps, id] });
          }
          break;
        }
        case "app_installed": {
          const id = event.app_id;
          if (id) {
            this.updateReply(this.replyBubble(turn), (m) =>
              m.installedApps.includes(id) ? m : { ...m, installedApps: [...m.installedApps, id] });
            // From the turn's own set: a replayed event after a re-attach must not tell the store twice.
            if (!turn.announced.has(id)) {
              turn.announced.add(id);
              this.appInstalled.emit(id);
            }
          }
          break;
        }
        case "ask": {
          const ask = event.ask;
          if (ask) this.updateReply(this.replyBubble(turn), (m) => ({ ...m, ask }));
          break;
        }
        case "done": {
          this.conversationId = event.conversation_id ?? this.conversationId;
          // The stored reply's id: what a report of this bubble names, before any reload.
          const id = event.message_id;
          const key = turn.replyKey;
          if (id && key) this.updateReply(key, (m) => ({ ...m, id }));
          break;
        }
        case "error":
          this.update((s) => ({ ...s, error: chatErrorMessage(event.error_code) }));
          break;
        case "tool_started": {
          const tool = event.tool;
          if (tool) this.updateReply(this.replyBubble(turn), (m) => ({ ...m, steps: startStep(m.steps, tool) }));
          break;
        }
        case "tool_finished": {
          const tool = event.tool;
          const key = turn.replyKey;
          if (tool && key) this.updateReply(key, (m) => ({ ...m, steps: resolveStep(m.steps, tool, event.ok ?? false) }));
          break;
        }
      }
    }
  }

  /**
   * A refused answer (a stale or spent ask, the quota) stored nothing, so its bubble goes: left standing, it would
   * draw the ask as answered and locked, and a delete would look confirmed. The ask opens again, and the error or
   * quota row says why. A lost answer keeps its bubble for Retry; a typed message keeps it too.
   */
  private withdrawAnswer(turn: Turn): void {
    if (turn.answer === null) return;
    this.update((s) => ({ ...s, messages: s.messages.filter((m) => m.displayKey !== turn.userKey) }));
  }

  /**
   * Reads the open conversation's latest page again after an answer to a stale ask was refused, so the ask shows as
   * the server has it (closed or answered) instead of open for another tap that would be refused too. The refusal's
   * error row stays. Skipped when the user moved to another conversation or started a turn meanwhile.
   */
  private reloadMessages(id: string, generation: number): void {
    this.launch(async (signal) => {
      try {
        const page = await this.api.messages(id);
        const loaded = page.items.map(toChatMessage);
        if (signal.aborted || this.generation !== generation || this.conversationId !== id || this.state.streaming) return;
        this.update((s) => ({ ...s, messages: loaded, messageCursor: page.next_cursor ?? null, loadingOlderMessages: false }));
        void writeSnapshot(conversationKey(id), { messages: loaded, cursor: page.next_cursor ?? null });
      } catch {
        // The error row already says the answer was refused; the next load shows the ask as it stands.
      }
    });
  }

  /** Takes a lost attempt's half-drawn reply away; the next attempt draws all of it again. */
  private dropReply(turn: Turn): void {
    const key = turn.replyKey;
    if (key === null) return;
    turn.replyKey = null;
    this.update((s) => ({ ...s, messages: s.messages.filter((m) => m.displayKey !== key) }));
  }

  /** Opens the history sheet on its first page; also the retry path out of its error state. The list saved last
   *  time shows at once; offline it is the list. */
  openHistory(): void {
    this.update((s) => ({ ...s, history: { kind: "loading" } }));
    this.launch(async (signal) => {
      if (canSnapshot()) {
        const saved = await readSnapshot<ChatHistoryContent>(HISTORY_SNAPSHOT);
        if (signal.aborted) return;
        if (saved !== undefined) {
          this.update((s) => (s.history?.kind === "loading" ? { ...s, history: { kind: "data", value: saved } } : s));
        }
      }
      let next: (h: ScreenState<ChatHistoryContent>) => ScreenState<ChatHistoryContent>;
      let loaded: ChatHistoryContent | null = null;
      try {
        const page = await this.api.conversations();
        const content: ChatHistoryContent = { items: toRows(page), nextCursor: page.next_cursor ?? null };
        loaded = content;
        next = () => ({ kind: "data", value: content });
      } catch (e) {
        // From loading this is the sheet's error state; over the saved list, its error line, or nothing offline.
        const message = toUserMessage(e);
        next = (h) => loadFailed(h, message, !isOnline(), false);
      }
      if (signal.aborted) return;
      // A sheet closed while the page was in flight stays closed.
      this.update((s) => (s.history === null ? s : { ...s, history: next(s.history) }));
      if (loaded !== null) void writeSnapshot(HISTORY_SNAPSHOT, loaded);
    });
  }

  closeHistory(): void {
    this.update((s) => ({ ...s, history: null }));
  }

  /** Appends the next page by cursor, de-duplicated by id inside update: two taps otherwise append it twice. */
  loadMoreHistory(): void {
    const history = this.state.history;
    const cursor = history?.kind === "data" ? history.value.nextCursor : null;
    if (cursor === null) return;
    this.launch(async (signal) => {
      try {
        const page = await this.api.conversations(cursor);
        const fetched = toRows(page);
        if (signal.aborted) return;
        this.update((s) => {
          if (s.history?.kind !== "data") return s;
          const items = s.history.value.items;
          const known = new Set(items.map((r) => r.id));
          return {
            ...s,
            history: {
              kind: "data",
              value: { items: [...items, ...fetched.filter((r) => !known.has(r.id))], nextCursor: page.next_cursor ?? null },
            },
          };
        });
      } catch (e) {
        // failing(), not an error state: this failure is over rows already standing.
        if (!signal.aborted) this.showHistoryError(e);
      }
    });
  }

  /**
   * Deletes one conversation from the history sheet. Gone-elsewhere counts as done. The conversation
   * on screen is forgotten when it is the one deleted, so the next turn is not sent into a dead id.
   */
  deleteConversation(id: string): void {
    // Offline the row stays, and the sheet says why over its list, as a failed delete does.
    if (!isOnline()) {
      this.update((s) => (s.history?.kind === "data" ? { ...s, history: failing(s.history, OFFLINE_WRITE) } : s));
      return;
    }
    this.launch(async (signal) => {
      try {
        await this.api.deleteConversation(id);
      } catch (e) {
        if (signal.aborted) return;
        if (!(e instanceof ApiError && e.code === "conversation_not_found")) {
          this.showHistoryError(e);
          return;
        }
      }
      if (signal.aborted) return;
      this.update((s) =>
        s.history?.kind !== "data"
          ? s
          : { ...s, history: { ...s.history, value: { ...s.history.value, items: s.history.value.items.filter((r) => r.id !== id) } } });
      // The saved list loses the row too, sheet open or closed, or an offline open would offer it. The epoch is taken
      // now: a sign-out during the read must not see this write land after its wipe.
      const since = snapshotEpoch();
      void readSnapshot<ChatHistoryContent>(HISTORY_SNAPSHOT).then((h) =>
        h && writeSnapshot(HISTORY_SNAPSHOT, { ...h, items: h.items.filter((r) => r.id !== id) }, since));
      // and its transcript's copy: the user asked for it to be gone.
      void deleteSnapshot(conversationKey(id));
      if (this.conversationId === id) this.newConversation();
    });
  }

  /**
   * Replaces the transcript with a stored conversation and adopts its id for the next turn. Offline, the copy saved
   * when it last loaded or last had a turn stands in (Plan 5). Online the server's answer is awaited, as before, so
   * a conversation deleted on another device is never shown back.
   */
  loadConversation(id: string): void {
    const generation = ++this.generation;
    // The sheet closes now, not on success; its rows are kept to put back if the load fails.
    const kept = this.state.history?.kind === "data" ? this.state.history : null;
    this.update((s) => ({ ...s, loadingOlderMessages: false, history: null }));
    this.launch(async (signal) => {
      const current = () => !signal.aborted && this.generation === generation;
      const saved = canSnapshot() && !isOnline() ? await readSnapshot<SavedConversation>(conversationKey(id)) : undefined;
      if (saved !== undefined && current()) this.showConversation(id, saved.messages, saved.cursor, true);
      try {
        const page = await this.api.messages(id);
        const loaded = page.items.map(toChatMessage);
        if (!current()) return;
        this.showConversation(id, loaded, page.next_cursor ?? null, false);
        void writeSnapshot(conversationKey(id), { messages: loaded, cursor: page.next_cursor ?? null });
      } catch (e) {
        // The transcript on screen stays exactly as it was: a 404 here is a normal outcome. Offline over the saved
        // copy there is nothing to add: the shell's offline note says why.
        if (current() && !(saved !== undefined && !isOnline())) this.showHistoryError(e, kept, id);
      }
    });
  }

  /**
   * Back online: a transcript painted from the offline copy reads the server again, so a message added on another
   * device shows. Not while the history sheet is open (a load closes it): the user's pick there reads the server.
   */
  refreshIfFromCopy(): void {
    if (this.fromCopy && this.conversationId !== null && this.state.history === null && !this.state.streaming) {
      this.loadConversation(this.conversationId);
    }
  }

  private showConversation(id: string, messages: ChatMessage[], cursor: string | null, fromCopy: boolean): void {
    if (this.conversationId !== id) this.resetVisit();
    this.conversationId = id;
    this.fromCopy = fromCopy;
    this.failedTurn = null;
    this.update((s) => ({
      ...s,
      messages,
      error: null,
      retryable: false,
      history: null,
      messageCursor: cursor,
      loadingOlderMessages: false,
      dismissedSuggestions: [],
    }));
  }

  /** Prepends one older page while preserving messages already received live. */
  loadOlderMessages(): void {
    const id = this.conversationId;
    const cursor = this.state.messageCursor;
    if (id === null || cursor === null || this.state.loadingOlderMessages) return;
    const generation = this.generation;
    this.update((s) => ({ ...s, loadingOlderMessages: true }));
    // A conversation switch while the request is in flight must not prepend one transcript into another.
    const current = (signal: AbortSignal) =>
      !signal.aborted && this.conversationId === id && this.generation === generation;
    this.launch(async (signal) => {
      try {
        const page = await this.api.messages(id, cursor);
        const fetched = page.items.map(toChatMessage);
        if (!current(signal)) return;
        this.update((s) => {
          const known = new Set(s.messages.flatMap((m) => (m.id === null ? [] : [m.id])));
          return {
            ...s,
            messages: [...fetched.filter((m) => m.id === null || !known.has(m.id)), ...s.messages],
            messageCursor: page.next_cursor ?? null,
            loadingOlderMessages: false,
          };
        });
      } catch (e) {
        if (current(signal)) this.update((s) => ({ ...s, error: toUserMessage(e), loadingOlderMessages: false }));
      }
    });
  }

  /**
   * Starts a fresh conversation. Sends nothing: the next send creates one server-side. A no-op when
   * there is neither a transcript to clear nor a conversation to forget. Leaves the quota flags alone.
   */
  newConversation(): void {
    if (this.conversationId === null && this.state.messages.length === 0) return;
    this.generation++;
    this.resetVisit();
    this.conversationId = null;
    this.fromCopy = false;
    this.failedTurn = null;
    this.update((s) => ({
      ...s,
      messages: [],
      error: null,
      retryable: false,
      messageCursor: null,
      loadingOlderMessages: false,
      dismissedSuggestions: [],
    }));
  }

  dismissSuggestion(appId: string): void {
    // A set in Kotlin: waving the same card off twice changes nothing.
    this.update((s) =>
      s.dismissedSuggestions.includes(appId) ? s : { ...s, dismissedSuggestions: [...s.dismissedSuggestions, appId] });
  }

  /** Drops a failed turn's message when the screen showing it goes away; quota is not conversation state. */
  clearError(): void {
    this.update((s) => ({ ...s, error: null, retryable: false }));
  }

  /** Reports an assistant reply (Play's AI-content policy); the outcome comes back as `notice`. */
  report(messageId: string, reason: ReportReason, note: string): void {
    // Offline nothing is sent; the outcome line says why.
    if (!isOnline()) {
      this.update((s) => ({ ...s, notice: OFFLINE_WRITE }));
      return;
    }
    this.launch(async (signal) => {
      let notice: UserMessage;
      try {
        await this.api.report(messageId, reason, note.trim() || null);
        notice = { key: "chat_report_sent" };
      } catch (e) {
        notice = toUserMessage(e);
      }
      if (signal.aborted) return;
      this.update((s) => ({ ...s, notice }));
    });
  }

  clearNotice(): void {
    this.update((s) => ({ ...s, notice: null }));
  }

  /** Asks the Chat screen to focus its composer once ("Ask Superin" from a plugin screen). */
  requestComposerFocus(): void {
    this.update((s) => ({ ...s, focusComposer: true }));
  }

  /** A prompt from another tab. Sent now unless a turn is streaming, when it waits in the composer. */
  requestPrompt(text: string, sendNow: boolean): void {
    if (sendNow && !this.state.streaming) this.send(text);
    else this.update((s) => ({ ...s, prefill: text }));
  }

  consumePrefill(): void {
    this.update((s) => ({ ...s, prefill: null }));
  }

  composerFocusHandled(): void {
    this.update((s) => ({ ...s, focusComposer: false }));
  }

  /** The plan changed, so the exhausted row described the old one. Cleared, not re-asked. */
  clearQuota(): void {
    this.update((s) => ({ ...s, quotaExhausted: false, quotaResetsAt: null }));
  }

  /**
   * Drops everything the signed-out account left behind. Every async body launched so far is
   * cancelled (its writes skipped, its stream released), so the old reply cannot land in the next
   * account's transcript. Not newConversation: here every field goes, quota included.
   */
  signOut(): void {
    this.scope.abort();
    this.scope = new AbortController();
    this.generation++;
    this.resetVisit();
    this.conversationId = null;
    this.fromCopy = false;
    this.failedTurn = null;
    this.update(() => INITIAL_CHAT_STATE);
  }

  /**
   * Surfaces a history failure inside the sheet, over the list rather than instead of it.
   * `conversation_not_found` is mapped here, not through chatErrorMessage (the stream's vocabulary).
   * `fallback` is the rows to bring a closed sheet back with; `loadingId` the conversation a failed
   * loadConversation was opening.
   */
  private showHistoryError(e: unknown, fallback: HistoryData | null = null, loadingId: string | null = null): void {
    const gone = e instanceof ApiError && e.code === "conversation_not_found";
    const message: UserMessage = gone ? { key: "chat_error_conversation_gone" } : toUserMessage(e);
    this.update((s) => {
      // The sheet reopened since (current history) wins over the rows kept at the tap.
      const history = s.history ?? fallback;
      // A load opened with no sheet has nothing to carry the line; the chat's own error row does.
      if (history?.kind !== "data") return loadingId !== null ? { ...s, error: message } : s;
      // A row the server no longer has leaves with its failed tap, or the next tap fails the same way.
      const items = history.value.items.filter((r) => !(gone && r.id === loadingId));
      return { ...s, history: failing({ ...history, value: { ...history.value, items } }, message) };
    });
  }

  private bubble(text: string, fromUser: boolean, answer: ChatAnswer | null = null): ChatMessage {
    return {
      text, fromUser, id: null, displayKey: this.uuid(), cards: [], steps: [], suggestedApps: [], installedApps: [],
      ask: null, answer, at: this.now(),
    };
  }

  /** displayKey of the bubble the turn's reply grows in, appending it on first use. */
  private replyBubble(turn: Turn): string {
    if (turn.replyKey !== null) return turn.replyKey;
    const b = this.bubble("", false);
    this.update((s) => ({ ...s, messages: [...s.messages, b] }));
    turn.replyKey = b.displayKey;
    return b.displayKey;
  }

  /** Rewrites the one bubble `key` names, wherever the list moved it; a no-op once it is gone. */
  private updateReply(key: string, fn: (m: ChatMessage) => ChatMessage): void {
    this.update((s) => ({ ...s, messages: s.messages.map((m) => (m.displayKey === key ? fn(m) : m)) }));
  }
}

export const useChatState = (c: ChatController): ChatUiState => useSyncExternalStore(c.subscribe, c.getState, c.getState);
