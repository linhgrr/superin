import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { expect, test } from "vitest";
import type { components } from "@/generated/api";
import { ApiError, ChatStreamTruncatedError } from "@/platform/errors";
import { memSnapshots, setOnline } from "@/platform/fakeHttp";
import { OFFLINE_WRITE } from "@/platform/online";
import { writeSnapshot } from "@/platform/snapshots";
import type { ChatApi } from "./chatApi";
import { ChatBubble } from "./ChatBubble";
import { ChatController } from "./ChatController";
import { INITIAL_CHAT_STATE, failUnresolvedSteps, stepsOf } from "./chatLogic";
import { askStates } from "./presentation";
import type { ChatEvent } from "./sse";

type Script = (message: string, conversationId: string | null, key: string) => AsyncIterable<ChatEvent>;

type Answer = components["schemas"]["ChatAnswer"] | null;

function fakeApi(script: Script, extra: Partial<ChatApi> = {}): ChatApi & { sends: [string, string | null, string, Answer][] } {
  const sends: [string, string | null, string, Answer][] = [];
  return {
    sends,
    send: (m, c, k, a) => (sends.push([m, c, k, a]), script(m, c, k)),
    conversations: async () => ({ items: [], next_cursor: null }) as never,
    messages: async () => ({ items: [], next_cursor: null }) as never,
    deleteConversation: async () => {},
    report: async () => {},
    ...extra,
  };
}
async function* events(...list: ChatEvent[]) {
  for (const e of list) yield e;
}
const flush = () => new Promise((r) => setTimeout(r, 0));
const make = (api: ChatApi) => {
  let n = 0;
  return new ChatController(api, { now: () => 1000, delay: async () => {}, uuid: () => `k${++n}` });
};

test("returning to Chat restores the draft and reading position only within the same visit", async () => {
  const c = make(fakeApi(() => events()));
  c.loadConversation("first");
  await flush();
  const visit = c.resume();
  visit.remember("first\nsecond", { top: 340, card: "result" });
  expect(c.resume()).toMatchObject({ draft: "first\nsecond", reading: { top: 340, card: "result" } });
  c.loadConversation("second");
  await flush();
  visit.remember("late", { top: 500 });
  expect(c.resume()).toMatchObject({ draft: "", reading: null });
  c.resume().remember("private", { top: 12 });
  c.newConversation();
  expect(c.resume()).toMatchObject({ draft: "", reading: null });
  const last = c.resume();
  c.signOut();
  last.remember("old account", { top: 12 });
  expect(c.resume()).toMatchObject({ draft: "", reading: null });
});

test("the user message appears immediately and the reply accumulates", async () => {
  const c = make(fakeApi(() => events({ type: "text", text: "a" } as ChatEvent, { type: "text", text: "b" } as ChatEvent, { type: "done" } as ChatEvent)));
  c.send("  hi ");
  expect(c.getState().messages[0]).toMatchObject({ text: "hi", fromUser: true, at: 1000 });
  expect(c.getState().streaming).toBe(true);
  await flush();
  expect(c.getState().messages[1].text).toBe("a\n\nb");
  expect(c.getState().streaming).toBe(false);
});

test("a second send while streaming is ignored", async () => {
  const api = fakeApi(() => events({ type: "done" } as ChatEvent));
  const c = make(api);
  c.send("one");
  c.send("two");
  await flush();
  expect(api.sends).toHaveLength(1);
});

test("the conversation id from done is reused on the next turn", async () => {
  // A text event first, as in the Kotlin test: `done` names the reply bubble only once one exists.
  const api = fakeApi(() => events({ type: "text", text: "a" } as ChatEvent, { type: "done", conversation_id: "c1", message_id: "m1" } as ChatEvent));
  const c = make(api);
  c.send("one");
  await flush();
  expect(c.getState().messages[1].id).toBe("m1");
  c.send("two");
  await flush();
  expect(api.sends[1][1]).toBe("c1");
});

test("an exhausted quota sets the paywall flag rather than a generic error", async () => {
  const c = make(fakeApi(() => { throw new ApiError("quota_exceeded", 429, { resets_at: "2026-10-20T00:00:00+00:00" }); }));
  c.send("x");
  await flush();
  expect(c.getState()).toMatchObject({ quotaExhausted: true, quotaResetsAt: Date.UTC(2026, 9, 20), error: null });
});

test("a reset time that does not parse drops the date, not the paywall", async () => {
  const c = make(fakeApi(() => { throw new ApiError("quota_exceeded", 429, { resets_at: "soon" }); }));
  c.send("x");
  await flush();
  expect(c.getState()).toMatchObject({ quotaExhausted: true, quotaResetsAt: null });
});

test("a dropped stream asks again once under the same key and shows the answer", async () => {
  let attempt = 0;
  const api = fakeApi(async function* () {
    attempt++;
    yield { type: "text", text: attempt === 1 ? "half" : "whole" } as ChatEvent;
    if (attempt === 1) throw new ChatStreamTruncatedError();
    yield { type: "done" } as ChatEvent;
  });
  const c = make(api);
  c.send("x");
  await flush();
  await flush();
  expect(api.sends.map((s) => s[2])).toEqual(["k1", "k1"]);
  expect(c.getState().messages.map((m) => m.text)).toEqual(["x", "whole"]);
  expect(c.getState().error).toBeNull();
});

test("when asking again fails too, retry sends the same key and keeps one user bubble", async () => {
  let attempt = 0;
  const api = fakeApi(async function* () {
    attempt++;
    if (attempt <= 2) throw new ChatStreamTruncatedError();
    yield { type: "done" } as ChatEvent;
  });
  const c = make(api);
  c.send("x");
  await flush();
  await flush();
  expect(c.getState()).toMatchObject({ retryable: true, error: { key: "superin_error_network" } });
  c.retry();
  await flush();
  expect(api.sends.map((s) => s[2])).toEqual(["k1", "k1", "k1"]);
  expect(c.getState().messages.filter((m) => m.fromUser)).toHaveLength(1);
});

test("a refusal is not asked again and offers no retry", async () => {
  const api = fakeApi(() => { throw new ApiError("rate_limited", 429); });
  const c = make(api);
  c.send("x");
  await flush();
  expect(api.sends).toHaveLength(1);
  expect(c.getState()).toMatchObject({ retryable: false, error: { key: "superin_error_rate_limited" } });
});

test("a stream that ends mid-tool does not leave a step spinning forever", async () => {
  const c = make(fakeApi(async function* () {
    yield { type: "tool_started", tool: "todo.add" } as ChatEvent;
    yield { type: "error", error_code: "llm_unavailable" } as ChatEvent;
  }));
  c.send("x");
  await flush();
  expect(c.getState().messages[1].steps).toEqual([{ tool: "todo.add", ok: false }]);
  expect(c.getState().error?.key).toBe("chat_error_llm_unavailable");
});

test("a miss the same tool corrects is one row, and an uncorrected one turns red when the turn ends", async () => {
  const resume = Promise.withResolvers<void>();
  const c = make(fakeApi(async function* () {
    yield { type: "tool_started", tool: "expenses.goal_add" } as ChatEvent;
    yield { type: "tool_finished", tool: "expenses.goal_add", ok: false } as ChatEvent;
    await resume.promise;
    yield { type: "tool_started", tool: "expenses.goal_add" } as ChatEvent;
    yield { type: "tool_finished", tool: "expenses.goal_add", ok: true } as ChatEvent;
    yield { type: "tool_started", tool: "expenses.log" } as ChatEvent;
    yield { type: "tool_finished", tool: "expenses.log", ok: false } as ChatEvent;
    yield text("Quỹ nào?");
    yield done("m", "c");
  }));
  c.send("de danh 2tr");
  await flush();
  // While the turn streams, a miss is drawn running, never red.
  expect(c.getState().messages[1].steps.map((s) => s.ok)).toEqual([null]);

  resume.resolve();
  await flush();
  const live = c.getState().messages[1].steps;
  expect(live).toEqual([{ tool: "expenses.goal_add", ok: true }, { tool: "expenses.log", ok: false }]);
  // A reopened conversation draws the same rows from the stored calls.
  const stored = [
    { tool: "expenses.goal_add", ok: false },
    { tool: "expenses.goal_add", ok: true },
    { tool: "expenses.log", ok: false },
  ];
  expect(stepsOf(stored)).toEqual(live);
});

test("an app suggestion lands on the reply once, however often it repeats", async () => {
  const c = make(fakeApi(() => events(
    { type: "app_suggestion", app_id: "notes" } as ChatEvent,
    { type: "app_suggestion", app_id: "notes" } as ChatEvent,
    { type: "done" } as ChatEvent,
  )));
  c.send("x");
  await flush();
  expect(c.getState().messages[1].suggestedApps).toEqual(["notes"]);
});

test("an app_installed event lands on the reply once and tells the store", async () => {
  const installed = { type: "app_installed", app_id: "habits" } as ChatEvent;
  const c = make(fakeApi(() => events(installed, installed, { type: "text", text: "Added Habits." } as ChatEvent, { type: "done" } as ChatEvent)));
  const told: string[] = [];
  c.onAppInstalled((id) => told.push(id));
  c.send("track my habits");
  await flush();
  expect(c.getState().messages[1].installedApps).toEqual(["habits"]);
  expect(told).toEqual(["habits"]);
});

test("a reloaded turn keeps the apps the agent added", async () => {
  const api = fakeApi(() => events(), {
    messages: async () => ({
      items: [{ id: "m2", role: "assistant", content: "Added Habits.", created_at: "2026-10-03T10:00:01Z", installed_apps: ["habits"] }],
      next_cursor: null,
    }) as never,
  });
  const c = make(api);
  const told: string[] = [];
  c.onAppInstalled((id) => told.push(id));
  c.loadConversation("c1");
  await flush();
  expect(c.getState().messages.at(-1)?.installedApps).toEqual(["habits"]);
  expect(told).toEqual([]);
});

test("an install announced before a stream drop is not announced again by the re-attach", async () => {
  const installed = { type: "app_installed", app_id: "habits" } as ChatEvent;
  let attempt = 0;
  const api = fakeApi(async function* () {
    attempt++;
    yield installed;
    if (attempt === 1) throw new ChatStreamTruncatedError();
    yield { type: "text", text: "Added Habits." } as ChatEvent;
    yield { type: "done" } as ChatEvent;
  });
  const c = make(api);
  const told: string[] = [];
  c.onAppInstalled((id) => told.push(id));
  c.send("track my habits");
  await flush();
  await flush();
  expect(api.sends).toHaveLength(2);
  expect(c.getState().messages.at(-1)?.installedApps).toEqual(["habits"]);
  expect(told).toEqual(["habits"]);
});

test("a turn in flight when the account signs out cannot land in the next one", async () => {
  let release!: () => void;
  const gate = new Promise<void>((r) => (release = r));
  const c = make(fakeApi(async function* () {
    await gate;
    yield { type: "text", text: "old account" } as ChatEvent;
    yield { type: "done" } as ChatEvent;
  }));
  c.send("x");
  c.signOut();
  release();
  await flush();
  expect(c.getState().messages).toEqual([]);
  expect(c.getState().streaming).toBe(false);
});

test("a stale turn's reply does not land in the conversation switched to", async () => {
  let release!: () => void;
  const gate = new Promise<void>((r) => (release = r));
  const c = make(fakeApi(async function* () {
    await gate;
    yield { type: "text", text: "late" } as ChatEvent;
    yield { type: "done" } as ChatEvent;
  }));
  c.send("x");
  c.newConversation();
  release();
  await flush();
  expect(c.getState().messages.map((m) => m.text)).not.toContain("late");
  expect(c.getState().streaming).toBe(false);
});

test("history pages by cursor and a double tap does not duplicate a page", async () => {
  const row = (id: string) => ({ id, title: id, updated_at: "2026-10-19T10:00:00+00:00" });
  const c = make(fakeApi(() => events(), {
    conversations: async (cursor) =>
      (cursor ? { items: [row("b")], next_cursor: null } : { items: [row("a")], next_cursor: "p2" }) as never,
  }));
  c.openHistory();
  await flush();
  c.loadMoreHistory();
  c.loadMoreHistory();
  await flush();
  const h = c.getState().history;
  expect(h?.kind === "data" && h.value.items.map((r) => r.id)).toEqual(["a", "b"]);
});

test("a report sends a trimmed note and thanks the user; a blank note is sent as none", async () => {
  const notes: (string | null)[] = [];
  const c = make(fakeApi(() => events(), { report: async (_id, _r, note) => void notes.push(note) }));
  c.report("m1", "other", "  why  ");
  c.report("m1", "other", "   ");
  await flush();
  expect(notes).toEqual(["why", null]);
  expect(c.getState().notice?.key).toBe("chat_report_sent");
});

// --- Ported from ChatViewModelTest.kt: history, loadConversation, loadOlderMessages,
// deleteConversation, newConversation and prefill. Same names, same arrange/act/assert.

type S = components["schemas"];
const STAMP = "2026-01-05T02:15:00+00:00";
const text = (t: string) => ({ type: "text", text: t }) as ChatEvent;
const done = (messageId?: string, conversationId?: string) =>
  ({ type: "done", message_id: messageId, conversation_id: conversationId }) as ChatEvent;
const conversation = (id: string, updatedAt = STAMP): S["ConversationOut"] =>
  ({ id, title: null, created_at: updatedAt, updated_at: updatedAt });
const message = (id: string, role: string, content: string, createdAt = STAMP): S["MessageOut"] =>
  ({ id, role, content, created_at: createdAt });
const twoRows = (): S["ConversationPage"][] => [{ items: [conversation("c1"), conversation("c2")], next_cursor: null }];
const never = () => new Promise<never>(() => {});

/** Answers the Nth conversations() call with the Nth page, then throws `fail`; records each cursor. */
function pages(list: S["ConversationPage"][], fail: unknown = new Error("no more pages")) {
  const cursors: (string | null | undefined)[] = [];
  let i = 0;
  const conversations = async (cursor?: string | null) => {
    cursors.push(cursor);
    if (i >= list.length) throw fail;
    return list[i++];
  };
  return { conversations, cursors };
}
/** One transcript page per conversation id, or per `${id}|${cursor}` for an older page. */
function transcripts(map: Record<string, S["MessagePage"]>) {
  const cursors: (string | null | undefined)[] = [];
  const messages = async (id: string, cursor?: string | null) => {
    cursors.push(cursor);
    const page = map[cursor ? `${id}|${cursor}` : id];
    if (!page) throw new Error(`no transcript for ${id}`);
    return page;
  };
  return { messages, cursors };
}
const sheet = (c: ChatController) => {
  const h = c.getState().history;
  if (h?.kind !== "data") throw new Error(`history is ${h?.kind ?? "closed"}`);
  return h;
};

test("a turn still streaming when another conversation loads does not move the next send", async () => {
  const gate = Promise.withResolvers<void>();
  let call = 0;
  const api = fakeApi(async function* () {
    if (++call > 1) return;
    await gate.promise;
    yield done("m", "a");
  }, { messages: transcripts({ b: { items: [] } }).messages });
  const c = make(api);
  c.send("first");
  await flush();

  c.loadConversation("b");
  await flush();
  gate.resolve();
  await flush();
  c.send("second");
  await flush();

  expect(api.sends[1][1]).toBe("b");
});

test("the composer is not left streaming after the switch", async () => {
  const gate = Promise.withResolvers<void>();
  const c = make(fakeApi(async function* () {
    await gate.promise;
    yield done("m", "a");
  }, { messages: transcripts({ b: { items: [] } }).messages }));
  c.send("first");
  await flush();
  c.loadConversation("b");
  gate.resolve();
  await flush();

  expect(c.getState().streaming).toBe(false);
});

test("dismissing a suggestion remembers it until the transcript is replaced", async () => {
  const c = make(fakeApi(() => events(), { messages: transcripts({ c1: { items: [message("m1", "user", "x")] } }).messages }));
  c.send("hi");
  await flush();

  c.dismissSuggestion("notes");
  expect(c.getState().dismissedSuggestions).toEqual(["notes"]);

  c.newConversation();
  expect(c.getState().dismissedSuggestions).toEqual([]);

  c.dismissSuggestion("notes");
  c.loadConversation("c1");
  await flush();
  expect(c.getState().dismissedSuggestions).toEqual([]);
});

test("a prompt that is not sent now waits as a prefill until it is consumed", async () => {
  const api = fakeApi(() => events());
  const c = make(api);

  c.requestPrompt("Plan my day", false);
  await flush();

  expect(c.getState().prefill).toBe("Plan my day");
  expect(api.sends).toHaveLength(0);
  c.consumePrefill();
  expect(c.getState().prefill).toBeNull();
});

test("a prompt sent now starts one turn with that text", async () => {
  const api = fakeApi(() => events(text("ok"), done("m", "c")));
  const c = make(api);

  c.requestPrompt("Plan my day", true);
  await flush();

  expect(api.sends).toHaveLength(1);
  expect(c.getState().messages[0].text).toBe("Plan my day");
  expect(c.getState().prefill).toBeNull();
});

test("a prompt sent now during a turn is handed over as a prefill, not a second turn", async () => {
  const api = fakeApi(async function* () {
    yield text("a");
    await never();
  });
  const c = make(api);
  c.send("one");
  await flush();

  c.requestPrompt("Plan my day", true);

  expect(api.sends).toHaveLength(1);
  expect(c.getState().prefill).toBe("Plan my day");
});

test("a loaded transcript takes its roles and its stamps from the server", async () => {
  // now() is 1000 in make(): a bubble stamped 1000 would be history re-stamped with the fetch time.
  const c = make(fakeApi(() => events(), {
    messages: transcripts({
      c1: {
        items: [
          message("m1", "user", "thêm việc", "2026-01-05T02:15:00+00:00"),
          message("m2", "assistant", "đã thêm", "2026-01-05T09:40:00+00:00"),
          // Not a role this screen has a side for: anything not the user speaking is the assistant's side.
          message("m3", "tool", "todo_add ok", "2026-01-05T09:41:00+00:00"),
        ],
      },
    }).messages,
  }));

  c.loadConversation("c1");
  await flush();

  expect(c.getState().messages.map((m) => m.fromUser)).toEqual([true, false, false]);
  expect(c.getState().messages.map((m) => m.at)).toEqual([1767579300000, 1767606000000, 1767606060000]);
});

test("a reopened conversation brings back each turn's cards and steps", async () => {
  const c = make(fakeApi(() => events(), {
    messages: transcripts({
      c1: {
        items: [
          message("m1", "user", "thêm mua sữa", "2026-10-03T10:00:00Z"),
          {
            ...message("m2", "assistant", "Đã thêm", "2026-10-03T10:00:01Z"),
            tool_calls: [{ tool: "todo.add", ok: true }],
            cards: [{ app_id: "todo", title: "Mua sữa", params: { taskId: "t1" } }],
            suggested_apps: ["notes"],
          },
        ],
      },
    }).messages,
  }));

  c.loadConversation("c1");
  await flush();

  const reply = c.getState().messages.at(-1)!;
  expect(reply.steps).toEqual([{ tool: "todo.add", ok: true }]);
  expect(reply.cards.map((card) => card.title)).toEqual(["Mua sữa"]);
  expect(reply.suggestedApps).toEqual(["notes"]);
});

const deleteAsk = (): components["schemas"]["ChatAsk"] => ({
  question: "Xoa Luong?",
  // Every field as the wire carries it: the server always sends the defaults.
  options: [{ label: "Xoa", value: "tok", destructive: true }, { label: "Thoi", value: "keep", destructive: false }],
  multi: false,
});

test("an ask event lands on the reply and its unresolved steps end waiting, not failed", async () => {
  const c = make(fakeApi(() => events(
    { type: "tool_started", tool: "expenses.income_delete" } as ChatEvent,
    { type: "tool_finished", tool: "expenses.income_delete", ok: false } as ChatEvent,
    { type: "text", text: "Xoa Luong?" } as ChatEvent,
    { type: "ask", ask: deleteAsk() } as ChatEvent,
    { type: "done", conversation_id: "c1", message_id: "m2" } as ChatEvent,
  )));
  c.send("xoa luong");
  await flush();
  const reply = c.getState().messages.at(-1)!;
  expect(reply.ask).toEqual(deleteAsk());
  expect(reply.steps).toEqual([{ tool: "expenses.income_delete", ok: null, waiting: true }]);
});

test("answering sends the labels as the message and the values as the answer to the ask", async () => {
  const api = fakeApi(() => events({ type: "done", conversation_id: "c1", message_id: "m3" } as ChatEvent));
  const c = make(api);
  c.answer("m2", ["Xoa"], ["tok"]);
  await flush();
  expect(api.sends).toEqual([["Xoa", null, "k1", { to: "m2", values: ["tok"] }]]);
  expect(c.getState().messages[0]).toMatchObject({ text: "Xoa", fromUser: true, answer: { to: "m2", values: ["tok"] } });
});

test("a multi answer joins the labels with a comma", async () => {
  const api = fakeApi(() => events({ type: "done" } as ChatEvent));
  const c = make(api);
  c.answer("m2", ["Sua", "Trung"], ["i1", "i2"]);
  await flush();
  expect(api.sends[0][0]).toBe("Sua, Trung");
  expect(api.sends[0][3]).toEqual({ to: "m2", values: ["i1", "i2"] });
});

test("a retry of an answer sends the same answer again", async () => {
  let attempt = 0;
  const api = fakeApi(async function* () {
    attempt++;
    if (attempt <= 2) throw new ChatStreamTruncatedError();
    yield { type: "done" } as ChatEvent;
  });
  const c = make(api);
  c.answer("m2", ["Xoa"], ["tok"]);
  await flush();
  await flush();
  c.retry();
  await flush();
  expect(api.sends.map((s) => s[3])).toEqual(Array(3).fill({ to: "m2", values: ["tok"] }));
  expect(c.getState().messages.filter((m) => m.fromUser)).toHaveLength(1);
});

test("a refused answer leaves its ask open", async () => {
  for (const refusal of [new ApiError("invalid_answer", 422), new ApiError("quota_exceeded", 429)]) {
    const c = make(fakeApi(() => { throw refusal; }, {
      messages: transcripts({
        c1: {
          items: [
            message("m1", "user", "xoa luong", "2026-10-26T10:00:00Z"),
            { ...message("m2", "assistant", "Xoa Luong?", "2026-10-26T10:00:01Z"), ask: deleteAsk() },
          ],
        },
      }).messages,
    }));
    c.loadConversation("c1");
    await flush();
    c.answer("m2", ["Xoa"], ["tok"]);
    await flush();
    const state = c.getState();
    // The tap is gone, not shown as sent: the ask is open again, and the error or quota row says why.
    expect(state.messages.map((m) => m.text)).toEqual(["xoa luong", "Xoa Luong?"]);
    expect(askStates(state.messages)).toEqual({ m2: { kind: "open" } });
    expect(state.error !== null || state.quotaExhausted).toBe(true);
    expect(state.retryable).toBe(false);
  }
});

test("an answer to a stale ask reloads the conversation", async () => {
  // Another device answered the ask, so the server refuses this tap; the transcript it now has closes the ask.
  const asking = (): S["MessagePage"] => ({
    items: [
      message("m1", "user", "xoa luong", "2026-10-26T10:00:00Z"),
      { ...message("m2", "assistant", "Xoa Luong?", "2026-10-26T10:00:01Z"), ask: deleteAsk() },
    ],
    next_cursor: null,
  });
  const answered: S["MessagePage"] = {
    items: [
      ...asking().items,
      { ...message("m3", "user", "Thoi", "2026-10-26T10:00:05Z"), answer: { to: "m2", values: ["keep"] } },
      message("m4", "assistant", "Da giu Luong.", "2026-10-26T10:00:06Z"),
    ],
    next_cursor: null,
  };
  const reads: string[] = [];
  const pagesInOrder = [asking(), answered];
  const c = make(fakeApi(() => { throw new ApiError("invalid_answer", 422); }, {
    messages: async (id) => (reads.push(id), pagesInOrder[Math.min(reads.length - 1, 1)]),
  }));
  c.loadConversation("c1");
  await flush();
  c.answer("m2", ["Xoa"], ["tok"]);
  await flush();
  await flush();
  const state = c.getState();
  expect(reads).toEqual(["c1", "c1"]);
  expect(state.messages.map((m) => m.text)).toEqual(["xoa luong", "Xoa Luong?", "Thoi", "Da giu Luong."]);
  expect(askStates(state.messages)).toEqual({ m2: { kind: "answered", values: ["keep"] } });
  // The refusal's error row stays up.
  expect(state.error).not.toBeNull();
});

test("a refusal other than a stale ask does not reload the conversation", async () => {
  const reads: string[] = [];
  // A refusal that takes the same branch as invalid_answer (withdrawn, error row), so only the code tells them apart.
  const c = make(fakeApi(() => { throw new ApiError("validation_error", 422); }, {
    messages: async (id) => (reads.push(id), {
      items: [{ ...message("m2", "assistant", "Xoa Luong?", "2026-10-26T10:00:01Z"), ask: deleteAsk() }],
      next_cursor: null,
    }),
  }));
  c.loadConversation("c1");
  await flush();
  c.answer("m2", ["Xoa"], ["tok"]);
  await flush();
  await flush();
  expect(reads).toEqual(["c1"]);
  expect(c.getState().error).not.toBeNull();
});

test("a reopened conversation brings back an ask, its answer and its waiting steps", async () => {
  const c = make(fakeApi(() => events(), {
    messages: transcripts({
      c1: {
        items: [
          message("m1", "user", "xoa luong", "2026-10-26T10:00:00Z"),
          {
            ...message("m2", "assistant", "Xoa Luong?", "2026-10-26T10:00:01Z"),
            tool_calls: [{ tool: "expenses.income_delete", ok: false }],
            ask: deleteAsk(),
          },
          { ...message("m3", "user", "Xoa", "2026-10-26T10:00:05Z"), answer: { to: "m2", values: ["tok"] } },
        ],
      },
    }).messages,
  }));
  c.loadConversation("c1");
  await flush();
  const [, asking, answering] = c.getState().messages;
  expect(asking.ask).toEqual(deleteAsk());
  expect(asking.steps).toEqual([{ tool: "expenses.income_delete", ok: null, waiting: true }]);
  expect(answering.answer).toEqual({ to: "m2", values: ["tok"] });
});

test("older transcript pages prepend without replacing the latest page", async () => {
  const t = transcripts({
    c1: { items: [message("m3", "user", "three"), message("m4", "assistant", "four")], next_cursor: "older" },
    "c1|older": { items: [message("m1", "user", "one"), message("m2", "assistant", "two")] },
  });
  const c = make(fakeApi(() => events(), { messages: t.messages }));

  c.loadConversation("c1");
  await flush();
  c.loadOlderMessages();
  await flush();

  expect(c.getState().messages.map((m) => m.text)).toEqual(["one", "two", "three", "four"]);
  expect(t.cursors).toEqual([undefined, "older"]);
  expect(c.getState().messageCursor).toBeNull();
});

test("an older page arriving mid-turn leaves history alone and keeps the reply in its own bubble", async () => {
  // loadOlderMessages prepends a page while the turn writes into the bubble it created: named by
  // position, every later event of the turn would rewrite one of the prepended messages.
  const resume = Promise.withResolvers<void>();
  const c = make(fakeApi(async function* () {
    yield text("Đang tìm...");
    yield { type: "tool_started", tool: "todo.list" } as ChatEvent;
    await resume.promise;
    yield { type: "tool_finished", tool: "todo.list", ok: true } as ChatEvent;
    yield text("Xong.");
    yield done("m9", "c1");
  }, {
    messages: transcripts({
      c1: { items: [message("m3", "user", "three"), message("m4", "assistant", "four")], next_cursor: "older" },
      "c1|older": { items: [message("m1", "user", "one"), message("m2", "assistant", "two")] },
    }).messages,
  }));
  c.loadConversation("c1");
  await flush();

  c.send("còn gì nữa");
  await flush(); // the reply bubble and its running tool step now exist

  c.loadOlderMessages();
  await flush(); // two more messages in front of it; every index has moved

  resume.resolve();
  await flush();

  const messages = c.getState().messages;
  expect(messages.map((m) => m.text)).toEqual(["one", "two", "three", "four", "còn gì nữa", "Đang tìm...\n\nXong."]);
  expect(messages.slice(0, 4).every((m) => m.steps.length === 0)).toBe(true);
  expect(messages.at(-1)!.steps).toEqual([{ tool: "todo.list", ok: true }]);
  expect(c.getState().streaming).toBe(false);
});

test("a failed stale conversation load cannot report over the newer transcript", async () => {
  const oldAnswer = Promise.withResolvers<S["MessagePage"]>();
  const newAnswer = Promise.withResolvers<S["MessagePage"]>();
  const c = make(fakeApi(() => events(), {
    conversations: pages([{ items: [conversation("new")] }]).conversations,
    messages: (id) => (id === "old" ? oldAnswer.promise : newAnswer.promise),
  }));
  c.loadConversation("old");
  c.loadConversation("new");
  newAnswer.resolve({ items: [message("m-new", "assistant", "new transcript", "2026-01-05T02:15:00Z")] });
  await flush();

  // A sheet opened since, which is where a stale failure would actually land.
  c.openHistory();
  await flush();

  oldAnswer.reject(new ApiError("conversation_not_found", 404));
  await flush();

  expect(c.getState().messages.map((m) => m.text)).toEqual(["new transcript"]);
  expect(sheet(c).error).toBeUndefined();
  expect(c.getState().error).toBeNull();
});

test("a loaded conversation is the one the next turn continues", async () => {
  const api = fakeApi(() => events(done()), {
    messages: transcripts({ c1: { items: [message("m1", "user", "thêm việc")] } }).messages,
  });
  const c = make(api);

  c.loadConversation("c1");
  await flush();
  c.send("còn gì nữa");
  await flush();

  expect(api.sends[0][1]).toBe("c1");
});

test("a conversation deleted elsewhere is an error, not a blanked transcript", async () => {
  const c = make(fakeApi(() => events(text("Đã thêm việc."), done("m1", "c9")), {
    conversations: pages(twoRows()).conversations,
    messages: async () => { throw new ApiError("conversation_not_found", 404); },
  }));
  c.send("thêm việc");
  await flush();
  c.openHistory();
  await flush();

  c.loadConversation("c1");
  await flush();

  expect(c.getState().messages.map((m) => m.text)).toEqual(["thêm việc", "Đã thêm việc."]);
  // Its own message, not toUserMessage's generic not-found: deleted from another device.
  expect(sheet(c).error).toEqual({ key: "chat_error_conversation_gone" });
  // The row the server no longer has leaves with its failed tap; the rest survive.
  expect(sheet(c).value.items.map((r) => r.id)).toEqual(["c2"]);
});

test("a failed load with no sheet open says so on the chat screen", async () => {
  const c = make(fakeApi(() => events(), { messages: async () => { throw new ApiError("conversation_not_found", 404); } }));

  c.loadConversation("c1");
  await flush();

  expect(c.getState().history).toBeNull();
  expect(c.getState().error).toEqual({ key: "chat_error_conversation_gone" });
});

test("deleting a conversation drops its row from the open sheet", async () => {
  const deleted: string[] = [];
  const c = make(fakeApi(() => events(), {
    conversations: pages(twoRows()).conversations,
    deleteConversation: async (id) => void deleted.push(id),
  }));
  c.openHistory();
  await flush();

  c.deleteConversation("c1");
  await flush();

  expect(deleted).toEqual(["c1"]);
  expect(sheet(c).value.items.map((r) => r.id)).toEqual(["c2"]);
});

test("deleting the conversation on screen starts a fresh one", async () => {
  const api = fakeApi(() => events(done("m", "c9")), {
    conversations: pages(twoRows()).conversations,
    messages: transcripts({ c1: { items: [message("m1", "user", "hi")] } }).messages,
  });
  const c = make(api);
  c.openHistory();
  await flush();
  c.loadConversation("c1");
  await flush();
  expect(c.getState().messages.map((m) => m.text)).toEqual(["hi"]);

  c.deleteConversation("c1");
  await flush();
  expect(c.getState().messages).toEqual([]);

  c.send("next");
  await flush();
  expect(api.sends[0][1]).toBeNull();
});

test("a conversation already gone elsewhere still leaves the sheet", async () => {
  const c = make(fakeApi(() => events(), {
    conversations: pages(twoRows()).conversations,
    deleteConversation: async () => { throw new ApiError("conversation_not_found", 404); },
  }));
  c.openHistory();
  await flush();

  c.deleteConversation("c1");
  await flush();

  expect(sheet(c).value.items.map((r) => r.id)).toEqual(["c2"]);
  expect(sheet(c).error).toBeUndefined();
});

test("a failed delete keeps the row and says why", async () => {
  const c = make(fakeApi(() => events(), {
    conversations: pages(twoRows()).conversations,
    deleteConversation: async () => { throw new TypeError("offline"); },
  }));
  c.openHistory();
  await flush();

  c.deleteConversation("c1");
  await flush();

  expect(sheet(c).value.items.map((r) => r.id)).toEqual(["c1", "c2"]);
  expect(sheet(c).error).toEqual({ key: "superin_error_network" });
});

test("a stamp the client cannot parse fails the load instead of the screen", async () => {
  const c = make(fakeApi(() => events(), {
    conversations: pages([{ items: [conversation("c1", "hôm qua")], next_cursor: null }]).conversations,
  }));

  c.openHistory();
  await flush();

  expect(c.getState().history?.kind).toBe("error");
});

test("a failed first page of history is an error state, not an empty list", async () => {
  const c = make(fakeApi(() => events(), { conversations: pages([]).conversations }));

  c.openHistory();
  await flush();

  expect(c.getState().history?.kind).toBe("error");
});

test("choosing a conversation closes the sheet at once, before the answer arrives", async () => {
  const c = make(fakeApi(() => events(), {
    conversations: pages([{ items: [conversation("c1")] }]).conversations,
    messages: never,
  }));
  c.openHistory();
  await flush();

  c.loadConversation("c1");

  expect(c.getState().history).toBeNull();
});

test("a failed conversation load brings the sheet back with its rows and the error, every time", async () => {
  const c = make(fakeApi(() => events(), {
    conversations: pages([{ items: [conversation("c1"), conversation("c2")] }]).conversations,
    messages: async () => { throw new ApiError("internal_error", 500); },
  }));
  c.openHistory();
  await flush();

  for (let i = 0; i < 2; i++) {
    c.loadConversation("c1");
    expect(c.getState().history).toBeNull();
    await flush();

    expect(sheet(c).value.items.map((r) => r.id)).toEqual(["c1", "c2"]);
    expect(sheet(c).error).toEqual({ key: "superin_error_server_down" });
  }
});

test("a successful conversation load leaves the sheet closed", async () => {
  const c = make(fakeApi(() => events(), {
    conversations: pages([{ items: [conversation("c1")] }]).conversations,
    messages: transcripts({ c1: { items: [message("m1", "user", "hi")] } }).messages,
  }));
  c.openHistory();
  await flush();

  c.loadConversation("c1");
  await flush();

  expect(c.getState().history).toBeNull();
  expect(c.getState().messages.map((m) => m.text)).toEqual(["hi"]);
});

test("a failed load-more keeps the rows already on screen", async () => {
  const p = pages([{ items: [conversation("c1")], next_cursor: "cur1" }], new ApiError("internal_error", 500));
  const c = make(fakeApi(() => events(), { conversations: p.conversations }));
  c.openHistory();
  await flush();

  c.loadMoreHistory();
  await flush();

  expect(sheet(c).value.items.map((r) => r.id)).toEqual(["c1"]);
  expect(sheet(c).error).toEqual({ key: "superin_error_server_down" });
  expect(p.cursors).toEqual([undefined, "cur1"]);
});

test("a new conversation clears the transcript and the id, without a request", async () => {
  const api = fakeApi(() => events(text("Đã thêm việc."), done("m1", "c9")));
  const c = make(api);
  c.send("thêm việc");
  await flush();

  c.newConversation();

  expect(c.getState().messages).toEqual([]);
  // One call, from the send: the next send is what creates a conversation server-side.
  expect(api.sends).toHaveLength(1);

  c.send("việc mới");
  await flush();

  expect(api.sends[1][1]).toBeNull();
});

test("a new conversation with nothing to clear changes nothing", () => {
  const c = make(fakeApi(() => events()));

  c.newConversation();

  expect(c.getState()).toBe(INITIAL_CHAT_STATE);
});

test("signing out leaves nothing of the account behind", async () => {
  const api = fakeApi(() => events(text("Đã thêm việc."), done("m1", "c9")));
  const c = make(api);
  c.send("thêm việc");
  await flush();

  c.signOut();

  expect(c.getState()).toEqual(INITIAL_CHAT_STATE);

  c.send("việc mới");
  await flush();

  // The next turn must open a new conversation rather than resume the last one.
  expect(api.sends[1][1]).toBeNull();
});

test("asking again goes to the turn's own conversation, not the one loaded meanwhile", async () => {
  const wait = Promise.withResolvers<void>();
  let attempt = 0;
  const api = fakeApi(async function* () {
    attempt++;
    if (attempt === 2) throw new TypeError("reset");
    yield done(`m${attempt}`, "a");
  });
  let n = 0;
  const c = new ChatController(api, { now: () => 1000, delay: () => wait.promise, uuid: () => `k${++n}` });
  c.send("one");
  await flush();

  c.send("two");
  // The first attempt fails; the re-attach waits out its delay. A new conversation starts inside it.
  await flush();
  c.newConversation();
  wait.resolve();
  await flush();

  expect(api.sends.map((s) => s[1])).toEqual([null, "a", "a"]);
});

test("a new conversation forgets the failed turn", async () => {
  const api = fakeApi(() => { throw new ChatStreamTruncatedError(); });
  const c = make(api);
  c.send("x");
  await flush();

  c.newConversation();
  c.retry();
  await flush();

  expect(api.sends).toHaveLength(2);
  expect(c.getState().retryable).toBe(false);
  expect(c.getState().streaming).toBe(false);
});

// --- Web-only: Kotlin's signOut cancels every child coroutine; here each write checks the scope.

test("signing out releases the stream in flight", async () => {
  const gate = Promise.withResolvers<void>();
  let released = false;
  const c = make(fakeApi(async function* () {
    try {
      yield text("old account");
      await gate.promise;
      yield text("still old");
      await never(); // the old account's stream would hang on; only leaving the loop releases it
    } finally {
      released = true;
    }
  }));
  c.send("x");
  await flush();
  c.signOut();
  gate.resolve();
  await flush();

  expect(released).toBe(true);
  expect(c.getState()).toEqual(INITIAL_CHAT_STATE);
});

test("a turn cancelled by sign-out does not end the next account's turn", async () => {
  const gate = Promise.withResolvers<void>();
  let call = 0;
  const c = make(fakeApi(async function* () {
    if (++call > 1) return await never();
    await gate.promise;
    yield text("old account");
  }));
  c.send("old");
  c.signOut();
  c.send("new");
  gate.resolve();
  await flush();

  expect(c.getState().streaming).toBe(true);
  expect(c.getState().messages.map((m) => m.text)).toEqual(["new"]);
});

test("a history page in flight when the account signs out cannot land in the next one", async () => {
  const answer = Promise.withResolvers<S["ConversationPage"]>();
  const reported = Promise.withResolvers<void>();
  const c = make(fakeApi(() => events(), { conversations: () => answer.promise, report: () => reported.promise }));
  c.openHistory();
  c.report("m1", "other", "");
  c.signOut();
  answer.resolve({ items: [conversation("c1")] });
  reported.resolve();
  await flush();

  expect(c.getState()).toEqual(INITIAL_CHAT_STATE);
});

test("a history page that lands after the sheet was closed does not reopen it", async () => {
  const answer = Promise.withResolvers<S["ConversationPage"]>();
  const c = make(fakeApi(() => events(), { conversations: () => answer.promise }));
  c.openHistory();
  c.closeHistory();
  answer.resolve({ items: [conversation("c1")] });
  await flush();

  expect(c.getState().history).toBeNull();
});

test("a failed history page that lands after the sheet was closed does not reopen it", async () => {
  const answer = Promise.withResolvers<S["ConversationPage"]>();
  const c = make(fakeApi(() => events(), { conversations: () => answer.promise }));
  c.openHistory();
  c.closeHistory();
  answer.reject(new ApiError("internal_error", 500));
  await flush();

  expect(c.getState().history).toBeNull();
});

test("a load-more page that lands after the sheet was closed does not reopen it", async () => {
  const more = Promise.withResolvers<S["ConversationPage"]>();
  const c = make(fakeApi(() => events(), {
    conversations: (cursor) => (cursor ? more.promise : Promise.resolve({ items: [conversation("c1")], next_cursor: "p2" })),
  }));
  c.openHistory();
  await flush();
  c.loadMoreHistory();
  c.closeHistory();
  more.resolve({ items: [conversation("c2")] });
  await flush();

  expect(c.getState().history).toBeNull();
});

test("offline, a send sends nothing, adds no bubble, and says it needs a connection", async () => {
  const api = fakeApi(() => events({ type: "done" } as ChatEvent));
  const c = make(api);
  setOnline(false);
  c.send("hi");
  await flush();
  expect(api.sends).toHaveLength(0);
  expect(c.getState().messages).toEqual([]);
  expect(c.getState().streaming).toBe(false);
  expect(c.getState().error).toEqual(OFFLINE_WRITE);
});

test("offline, Retry sends nothing and stays offered for when the connection is back", async () => {
  let attempt = 0;
  const api = fakeApi(async function* () {
    attempt++;
    if (attempt <= 2) throw new ChatStreamTruncatedError();
    yield { type: "done" } as ChatEvent;
  });
  const c = make(api);
  c.send("x");
  await flush();
  await flush();
  setOnline(false);
  c.retry();
  await flush();
  expect(api.sends).toHaveLength(2);
  expect(c.getState()).toMatchObject({ retryable: true, error: OFFLINE_WRITE });
  setOnline(true);
  c.retry();
  await flush();
  expect(api.sends).toHaveLength(3);
  expect(api.sends[2][2]).toBe(api.sends[0][2]);
});

test("offline, a report and a delete send nothing and say they need a connection", async () => {
  let reports = 0;
  let deletes = 0;
  const api = fakeApi(() => events(), {
    conversations: async () => ({ items: [{ id: "c1", title: "Milk", updated_at: "2026-10-04T01:00:00Z" }], next_cursor: null }) as never,
    report: async () => void reports++,
    deleteConversation: async () => void deletes++,
  });
  const c = make(api);
  c.openHistory();
  await flush();
  setOnline(false);
  c.report("m1", "other", "");
  c.deleteConversation("c1");
  await flush();
  expect([reports, deletes]).toEqual([0, 0]);
  expect(c.getState().notice).toEqual(OFFLINE_WRITE);
  expect(c.getState().history).toMatchObject({ kind: "data", value: { items: [{ id: "c1" }] }, error: OFFLINE_WRITE });
});

test("the history saved last time shows at once; offline it stays, quietly", async () => {
  const saved = memSnapshots();
  const rows = { items: [{ id: "c1", title: "Milk", updated_at: "2026-10-04T01:00:00Z" }], next_cursor: null };
  const first = make(fakeApi(() => events(), { conversations: async () => rows as never }));
  first.openHistory();
  await flush();
  expect(saved.get("shell:chat-history")).toMatchObject({ value: { items: [{ id: "c1", title: "Milk" }], nextCursor: null } });
  setOnline(false);
  const cold = make(fakeApi(() => events(), { conversations: () => Promise.reject(new TypeError("Failed to fetch")) }));
  cold.openHistory();
  await flush();
  expect(cold.getState().history).toMatchObject({ kind: "data", value: { items: [{ id: "c1", title: "Milk" }] } });
  expect(cold.getState().history).not.toHaveProperty("error");
});

test("offline, a conversation opened before shows its saved transcript", async () => {
  const saved = memSnapshots();
  const stored = { items: [{ id: "m1", role: "user", content: "hi", created_at: "2026-10-04T01:00:00Z" }], next_cursor: null };
  const first = make(fakeApi(() => events(), { messages: async () => stored as never }));
  first.loadConversation("c1");
  await flush();
  expect(saved.get("shell:chat:c1")).toMatchObject({ value: { messages: [{ id: "m1", text: "hi" }], cursor: null } });
  setOnline(false);
  const cold = make(fakeApi(() => events(), { messages: () => Promise.reject(new TypeError("Failed to fetch")) }));
  cold.loadConversation("c1");
  await flush();
  expect(cold.getState().messages.map((m) => m.text)).toEqual(["hi"]);
  expect(cold.getState().error).toBeNull();
  expect(cold.getState().history).toBeNull();
});

test("a finished turn saves the transcript under its conversation", async () => {
  const saved = memSnapshots();
  const c = make(fakeApi(() =>
    events({ type: "text", text: "a" } as ChatEvent, { type: "done", conversation_id: "c9", message_id: "m2" } as ChatEvent)));
  c.send("hi");
  await flush();
  expect(saved.get("shell:chat:c9")).toMatchObject({ value: { messages: [{ text: "hi" }, { text: "a", id: "m2" }] } });
});

test("online, a saved conversation waits for the server: one deleted elsewhere is never shown back", async () => {
  memSnapshots();
  const first = make(fakeApi(() => events(), {
    messages: async () => ({ items: [{ id: "m1", role: "user", content: "hi", created_at: "2026-10-04T01:00:00Z" }], next_cursor: null }) as never,
  }));
  first.loadConversation("c1");
  await flush();
  const cold = make(fakeApi(() => events(), { messages: () => new Promise(() => {}) }));
  cold.loadConversation("c1");
  await flush();
  expect(cold.getState().messages).toEqual([]);
});

test("a failed turn leaves the saved transcript as it was: an unsent message is never saved as sent", async () => {
  const saved = memSnapshots();
  const stored = { items: [{ id: "m1", role: "user", content: "hi", created_at: "2026-10-04T01:00:00Z" }], next_cursor: null };
  const c = make(fakeApi(() => {
    throw new TypeError("Failed to fetch");
  }, { messages: async () => stored as never }));
  c.loadConversation("c1");
  await flush();
  c.send("lost");
  await flush();
  expect(c.getState().retryable).toBe(true);
  expect(saved.get("shell:chat:c1")).toMatchObject({ value: { messages: [{ text: "hi" }] } });
  expect((saved.get("shell:chat:c1") as { value: { messages: unknown[] } }).value.messages).toHaveLength(1);
});

test("deleting a conversation forgets its saved transcript and its row in the saved list, even with the sheet closed", async () => {
  const saved = memSnapshots();
  const rows = {
    items: [
      { id: "c1", title: "Milk", updated_at: "2026-10-04T01:00:00Z" },
      { id: "c2", title: "Eggs", updated_at: "2026-10-04T00:00:00Z" },
    ],
    next_cursor: null,
  };
  const stored = { items: [{ id: "m1", role: "user", content: "hi", created_at: "2026-10-04T01:00:00Z" }], next_cursor: null };
  const gate = Promise.withResolvers<void>();
  const c = make(fakeApi(() => events(), {
    conversations: async () => rows as never,
    messages: async () => stored as never,
    deleteConversation: () => gate.promise,
  }));
  c.loadConversation("c1");
  c.openHistory();
  await flush();
  expect(saved.has("shell:chat:c1")).toBe(true);
  c.deleteConversation("c1");
  c.closeHistory();
  gate.resolve();
  await flush();
  expect(saved.has("shell:chat:c1")).toBe(false);
  expect(saved.get("shell:chat-history")).toMatchObject({ value: { items: [{ id: "c2" }] } });
  expect((saved.get("shell:chat-history") as { value: { items: unknown[] } }).value.items).toHaveLength(1);
});

test("back online, a transcript shown from the saved copy reads the server again; one the server sent does not", async () => {
  memSnapshots();
  const msg = (id: string, content: string) => ({ id, role: "user", content, created_at: "2026-10-04T01:00:00Z" });
  let server = [msg("m1", "hi")];
  let reads = 0;
  const c = make(fakeApi(() => events(), {
    messages: async () => {
      reads++;
      if (navigator.onLine === false) throw new TypeError("Failed to fetch");
      return { items: server, next_cursor: null } as never;
    },
  }));
  c.loadConversation("c1");
  await flush();
  setOnline(false);
  c.loadConversation("c1");
  await flush();
  // Meanwhile the owner's Android added a message.
  server = [msg("m1", "hi"), msg("m2", "from the phone")];
  setOnline(true);
  c.refreshIfFromCopy();
  await flush();
  expect(c.getState().messages.map((m) => m.text)).toEqual(["hi", "from the phone"]);
  expect(reads).toBe(3);
  c.refreshIfFromCopy();
  await flush();
  expect(reads).toBe(3);
});

test("a turn that ended on a question leaves its unresolved steps waiting, its finished ones as they were", () => {
  const steps = [{ tool: "a", ok: null }, { tool: "b", ok: true }, { tool: "c", ok: null, missed: true as const }];
  expect(failUnresolvedSteps(steps, true)).toEqual([
    { tool: "a", ok: null, waiting: true },
    { tool: "b", ok: true },
    { tool: "c", ok: null, waiting: true },
  ]);
  // Waiting is settled: ending the turn again does not turn it red.
  expect(failUnresolvedSteps(failUnresolvedSteps(steps, true))).toEqual(failUnresolvedSteps(steps, true));
});

test("a conversation saved before asks existed loads offline and draws without an ask", async () => {
  memSnapshots();
  // The shape an offline copy had before this deploy: no `ask`, no `answer` (SNAPSHOT_VERSION drops such copies; this
  // proves a stray one still cannot crash the screen).
  const old = (id: string, fromUser: boolean, text: string) =>
    ({ text, fromUser, id, displayKey: id, cards: [], steps: fromUser ? [] : [{ tool: "todo.add", ok: true }], suggestedApps: [], installedApps: [], at: 0 });
  await writeSnapshot("shell:chat:c1", { messages: [old("m1", true, "hi"), old("m2", false, "hello")], cursor: null });
  setOnline(false);
  const c = make(fakeApi(() => events(), { messages: () => Promise.reject(new TypeError("Failed to fetch")) }));
  c.loadConversation("c1");
  await flush();
  const messages = c.getState().messages;
  expect(messages.map((m) => m.text)).toEqual(["hi", "hello"]);
  const asks = askStates(messages);
  expect(asks).toEqual({});
  for (const m of messages) {
    const html = renderToStaticMarkup(createElement(ChatBubble, {
      message: m, platform: {} as never, apps: [], entitledAppIds: null, dismissed: new Set<string>(), pendingInstalls: new Set<string>(),
      retry: null, thinking: false, timeOf: () => "10:00", onCopy: async () => true, onReport: () => {}, onOpenCard: () => {},
      onInstall: () => {}, onDismissSuggestion: () => {}, premiumActive: null, turnRunning: false, onUpgrade: () => {},
      onUninstall: () => {}, onOpenApp: () => {}, askState: asks[m.displayKey] ?? null, askEnabled: true, onAnswer: () => {},
      onOther: () => {},
    }));
    expect(html).toContain(m.text);
    expect(html).not.toContain('role="group"');
  }
});
