import { expect, test } from "vitest";
import { makeTranslator } from "@/platform/i18n";
import type { AppEntry, AppPrompt } from "@/platform/AppEntry";
import type { StoreAppOut } from "../store/storeApi";
import { INITIAL_CHAT_STATE, type ChatMessage, type ChatUiState } from "./chatLogic";
import {
  appIdOfTool, appsUsed, askStates, chatStatus, dayOfYear, doneStepText, groupHistory, historyBucket, installableEntries, installedEntries,
  partOfDay, quotaLine, readableToolName, relativeTimeOf, retryTexts, shownSuggestions, stepLabel, suggestionState, suggestions, visibleMessages,
} from "./presentation";
import type { components } from "@/generated/api";

const tz = "Asia/Ho_Chi_Minh";
const msg = (fromUser: boolean, steps: ChatMessage["steps"] = []): ChatMessage => ({
  text: fromUser ? "hi" : "", fromUser, id: null, displayKey: "k", cards: [], steps, suggestedApps: [], installedApps: [],
  ask: null, answer: null, at: 0,
});
const state = (over: Partial<ChatUiState>): ChatUiState => ({ ...INITIAL_CHAT_STATE, ...over });
const entry = (
  appId: string,
  labels: Record<string, string> = {},
  prompts: AppPrompt[] = [{ textKey: "p1", sendNow: false }, { textKey: "p2", sendNow: true }],
) => ({ appId, prompts, toolLabel: (tool: string) => labels[tool] ?? null }) as unknown as AppEntry;
const app = (id: string, installed = true): StoreAppOut =>
  ({ id, name: id, icon: "", premium: false, installed, entitled: installed, notifications: false }) as StoreAppOut;

test("parts of day split at five, noon and six", () => {
  expect(partOfDay(4)).toBe("evening");
  expect(partOfDay(5)).toBe("morning");
  expect(partOfDay(11)).toBe("morning");
  expect(partOfDay(12)).toBe("afternoon");
  expect(partOfDay(17)).toBe("afternoon");
  expect(partOfDay(18)).toBe("evening");
  expect(partOfDay(0)).toBe("evening");
});

test("idle reads ready, with no count", () => {
  expect(chatStatus(state({}))).toEqual({ kind: "idle" });
});

test("streaming with nothing running reads thinking", () => {
  const s = state({ messages: [msg(true), msg(false, [{ tool: "todo.add", ok: true }])], streaming: true });
  expect(chatStatus(s)).toEqual({ kind: "thinking" });
});

test("a running step names its tool", () => {
  const s = state({
    messages: [msg(true), msg(false, [{ tool: "todo.add", ok: true }, { tool: "reminders.add", ok: null }])],
    streaming: true,
  });
  expect(chatStatus(s)).toEqual({ kind: "using", tool: "reminders.add" });
});

test("a tool belongs to the longest app id it is prefixed by, in either spelling", () => {
  expect(appIdOfTool("todo.add", ["todo", "notes"])).toBe("todo");
  expect(appIdOfTool("todo__add", ["todo"])).toBe("todo");
  expect(appIdOfTool("my.notes.add", ["my", "my.notes"])).toBe("my.notes");
  expect(appIdOfTool("my__notes__add", ["my", "my.notes"])).toBe("my.notes");
  expect(appIdOfTool("todolist.add", ["todo"])).toBeNull();
  expect(appIdOfTool("web_search", ["todo"])).toBeNull();
});

test("the wire spelling reads as the readable one", () => {
  expect(readableToolName("todo__add")).toBe("todo.add");
  expect(readableToolName("todo.add")).toBe("todo.add");
  expect(readableToolName("web_search")).toBe("web_search");
  expect(readableToolName("my__notes__add")).toBe("my.notes.add");
  expect(readableToolName("todo__set_done")).toBe("todo.set_done");
  expect(readableToolName("todo.set__x")).toBe("todo.set__x");
});

test("a step reads its plugin label, then the app name, then the raw tool", () => {
  const bundled = { todo: entry("todo", { "todo.add": "label_key" }) };
  expect(stepLabel("todo__add", bundled, [])).toEqual({ kind: "known", key: "label_key" });
  expect(stepLabel("todo.archive", bundled, [])).toEqual({ kind: "usedApp", appId: "todo" });
  expect(stepLabel("calendar.add", bundled, ["calendar"])).toEqual({ kind: "usedApp", appId: "calendar" });
  expect(stepLabel("web_search", bundled, ["calendar"])).toEqual({ kind: "raw", tool: "web_search" });
});

test("a step reads its plugin's label, then the app's name, then the raw tool", () => {
  const { t } = makeTranslator("en");
  const bundled = { todo: entry("todo", { "todo.add": "activity_title" }) };
  const apps = [{ id: "calendar", name: "Calendar" }];
  expect(doneStepText("todo.add", bundled, apps, t)).toBe("Activity");
  expect(doneStepText("calendar.add", bundled, apps, t)).toBe("Used Calendar");
  expect(doneStepText("web_search", bundled, apps, t)).toBe("Used web_search");
});

test("the trash tools read as platform steps before any app lookup", () => {
  const { t } = makeTranslator("en");
  expect(stepLabel("trash__list", {}, ["trash"])).toEqual({ kind: "known", key: "chat_step_trash_list" });
  expect(doneStepText("trash.restore", {}, [], t)).toBe("Restored from the trash");
});

test("the trash is one named subject for every one of its tools", () => {
  expect(appIdOfTool("trash__restore", ["todo"])).toBe("trash");
  expect(appIdOfTool("trash.list", [])).toBe("trash");
  const steps = [{ tool: "trash.list" }, { tool: "todo.add" }, { tool: "trash.restore" }] as ChatMessage["steps"];
  expect(appsUsed(steps, ["todo"])).toEqual(["trash", "todo"]);
});

test("apps used are distinct and in order of first use", () => {
  const steps = ["reminders.add", "todo.add", "reminders.list", "web_search"].map((tool) => ({ tool, ok: null }));
  expect(appsUsed(steps, ["todo", "reminders"])).toEqual(["reminders", "todo", "web_search"]);
});

test("history buckets follow calendar days in the given zone", () => {
  const at = (day: number, hour: number) => Date.UTC(2026, 9, day, hour - 7);
  const now = at(3, 9);
  expect(historyBucket(at(3, 0), now, tz)).toBe("today");
  expect(historyBucket(at(2, 23), now, tz)).toBe("yesterday");
  expect(historyBucket(at(1, 12), now, tz)).toBe("previous7Days");
  expect(historyBucket(Date.UTC(2026, 8, 26, -7), now, tz)).toBe("previous7Days");
  expect(historyBucket(Date.UTC(2026, 8, 25, 23 - 7), now, tz)).toBe("older");
  // A server clock a little ahead of this device's still reads as today.
  expect(historyBucket(now + 60_000, now, tz)).toBe("today");
});

test("history buckets follow the user's calendar day, not UTC", () => {
  const now = Date.UTC(2026, 9, 19, 1); // 08:00 local on the 19th
  expect(historyBucket(Date.UTC(2026, 9, 18, 18), now, tz)).toBe("today"); // 01:00 local on the 19th
  expect(historyBucket(Date.UTC(2026, 9, 18, 10), now, tz)).toBe("yesterday");
  expect(historyBucket(Date.UTC(2026, 9, 14, 10), now, tz)).toBe("previous7Days");
  expect(historyBucket(Date.UTC(2026, 8, 1), now, tz)).toBe("older");
});

test("grouping keeps bucket order and the rows' own order", () => {
  const now = Date.UTC(2026, 9, 3, 12);
  const day = 86_400_000;
  const row = (id: string, updatedAtMillis: number) => ({ id, title: null, updatedAtMillis });
  const groups = groupHistory(
    [row("a", now - 1_000), row("b", now - 2_000), row("c", now - 30 * day), row("d", now - day)],
    now,
    "UTC",
  );
  expect(groups.map(([b]) => b)).toEqual(["today", "yesterday", "older"]);
  expect(groups[0][1].map((r) => r.id)).toEqual(["a", "b"]);
});

test("relativeTimeOf names the day within a week and dates anything further", () => {
  const now = Date.UTC(2026, 9, 19, 15, 0);
  const at = (days: number) => now + days * 86_400_000 - 2.5 * 3_600_000; // 12:30 UTC
  expect(relativeTimeOf(at(0), now, "en", "UTC")).toMatch(/^Today, 12:30\sPM$/u);
  expect(relativeTimeOf(at(-1), now, "en", "UTC")).toMatch(/^Yesterday, 12:30\sPM$/u);
  expect(relativeTimeOf(at(1), now, "en", "UTC")).toMatch(/^Tomorrow, 12:30\sPM$/u);
  expect(relativeTimeOf(at(-3), now, "en", "UTC")).toMatch(/^3 days ago, 12:30\sPM$/u);
  expect(relativeTimeOf(at(-30), now, "en", "UTC")).toMatch(/^Sep 19, 2026, 12:30\sPM$/u);
  expect(relativeTimeOf(at(0), now, "vi", "UTC")).toBe("Hôm nay, 12:30");
});

test("one installed app gets no cross-app prompt", () => {
  const result = suggestions([entry("todo")], 0, [{ textKey: "cross", sendNow: false }]);
  expect(result.map((s) => s.appId)).toEqual(["todo"]);
});

test("two installed apps lead with a cross-app prompt, rotated by day", () => {
  const cross = [{ textKey: "c0", sendNow: true }, { textKey: "c1", sendNow: true }];
  const installed = [entry("todo"), entry("notes")];
  expect(suggestions(installed, 0, cross)[0].textKey).toBe("c0");
  expect(suggestions(installed, 1, cross)[0].textKey).toBe("c1");
  expect(suggestions(installed, 0, cross)[0].appId).toBeNull();
});

test("each app's prompt rotates by day, and the list never passes four", () => {
  const installed = ["a", "b", "c", "d", "e"].map((id) => entry(id));
  const cross = [{ textKey: "cross", sendNow: false }];
  const day0 = suggestions(installed, 0, cross);
  const day1 = suggestions(installed, 1, cross);
  expect(day0).toHaveLength(4);
  expect(day1.slice(1).map((s) => s.appId)).not.toEqual(day0.slice(1).map((s) => s.appId));
  // Day 0: the app list starts at "a", each app on its first prompt. Day 1: at "b", on its second.
  expect(day0[1]).toEqual({ appId: "a", textKey: "p1", sendNow: false });
  expect(day1[1]).toEqual({ appId: "b", textKey: "p2", sendNow: true });
});

test("installed entries are the entitled bundled apps in catalogue order, unknown while the catalogue is", () => {
  const bundled = { todo: entry("todo"), notes: entry("notes") };
  const apps = [app("notes"), app("calendar"), app("todo")];
  expect(installedEntries(new Set(["todo", "notes", "calendar"]), bundled, apps)?.map((e) => e.appId)).toEqual(["notes", "todo"]);
  expect(installedEntries(null, bundled, apps)).toBeNull();
});

test("installable apps are bundled, not installed, catalogue order, at most two", () => {
  const bundled = { todo: entry("todo"), notes: entry("notes"), reminders: entry("reminders"), x: entry("x") };
  const apps = [app("todo"), app("notes", false), app("calendar", false), app("reminders", false), app("x", false)];
  expect(installableEntries(bundled, apps).map((a) => a.id)).toEqual(["notes", "reminders"]);
});

test("the day of the year follows the calendar day in the given zone", () => {
  expect(dayOfYear(Date.UTC(2026, 0, 1, 12), "UTC")).toBe(1);
  expect(dayOfYear(Date.UTC(2026, 11, 31, 12), "UTC")).toBe(365);
  // 23:00 UTC on Jan 1 is already Jan 2 in Ho Chi Minh City.
  expect(dayOfYear(Date.UTC(2026, 0, 1, 23), tz)).toBe(2);
});

// ChatScreenTest.kt's suggestion turns: "take a note", then a reply that is nothing but an install offer.
const suggestion = (...ids: string[]): ChatMessage[] => [
  { ...msg(true), text: "take a note", id: "u1", displayKey: "u1" },
  { ...msg(false), id: "a1", displayKey: "a1", suggestedApps: ids },
];
const notes = { notes: entry("notes") };

test("a suggestion-only turn for an app this build does not bundle draws no row at all", () => {
  const messages = suggestion("notes");
  expect(shownSuggestions(messages[1], {}, [app("notes", false)], new Set(), false)).toEqual([]);
  expect(visibleMessages(messages, {}, [app("notes", false)], new Set(), false).map((m) => m.displayKey)).toEqual(["u1"]);
  // Bundled, but the catalogue has not answered: no name to show, so no card and no row either.
  expect(visibleMessages(messages, notes, [], new Set(), false).map((m) => m.displayKey)).toEqual(["u1"]);
});

test("waving off a suggestion-only turn removes its whole row", () => {
  const messages = suggestion("notes");
  const apps = [app("notes", false)];
  expect(shownSuggestions(messages[1], notes, apps, new Set(), false).map((s) => s.app.id)).toEqual(["notes"]);
  expect(visibleMessages(messages, notes, apps, new Set(), false).map((m) => m.displayKey)).toEqual(["u1", "a1"]);
  expect(visibleMessages(messages, notes, apps, new Set(["notes"]), false).map((m) => m.displayKey)).toEqual(["u1"]);
});

test("once the suggested app is installed, try again re-sends the message before it", () => {
  const messages = suggestion("notes");
  // Installed, the card stays (it now says so) and its turn keeps its row.
  expect(shownSuggestions(messages[1], notes, [app("notes", true)], new Set(), false).map((s) => s.app.id)).toEqual(["notes"]);
  expect(retryTexts(messages)).toEqual({ a1: "take a note" });
  // Only a turn with a suggestion has something to try again, and only after a user message.
  expect(retryTexts([messages[1], { ...msg(true), text: "hi", displayKey: "u2" }, { ...msg(false), text: "ok", displayKey: "a2" }])).toEqual({});
});

// ChatSuggestionCardTest.kt's card-state rules.
const row = (id: string, o: Partial<StoreAppOut> = {}): StoreAppOut =>
  ({ id, name: id, icon: "", premium: false, installed: false, entitled: o.installed ?? false, notifications: false, ...o }) as StoreAppOut;
const reply = (suggested: string[] = [], installedApps: string[] = []): ChatMessage =>
  ({ ...msg(false), suggestedApps: suggested, installedApps });

test("an install and a suggestion of one app draw one card, the install", () => {
  const habits = row("habits", { installed: true });
  const shown = shownSuggestions(
    reply(["habits", "todo"], ["habits"]),
    { habits: entry("habits"), todo: entry("todo") },
    [habits, row("todo")],
    new Set(),
    false,
  );
  expect(shown).toEqual([
    { app: habits, origin: "installed" },
    { app: row("todo"), origin: "suggested" },
  ]);
});

test("a dismissal waves off an offer but never an added app", () => {
  const habits = row("habits", { installed: true });
  const shown = shownSuggestions(
    reply(["todo"], ["habits"]),
    { habits: entry("habits"), todo: entry("todo") },
    [habits, row("todo")],
    new Set(["habits", "todo"]),
    false,
  );
  expect(shown).toEqual([{ app: habits, origin: "installed" }]);
});

test("not now after an undo hides the card", () => {
  const shown = shownSuggestions(
    reply([], ["habits"]),
    { habits: entry("habits") },
    [row("habits")],
    new Set(["habits"]),
    false,
  );
  expect(shown).toEqual([]);
});

test("while the plan is unknown no offer or upgrade card draws", () => {
  const installed = row("habits", { installed: true });
  const shown = shownSuggestions(
    reply(["todo", "notes", "habits"], ["habits"]),
    { habits: entry("habits"), todo: entry("todo"), notes: entry("notes") },
    [installed, row("todo"), row("notes", { premium: true })],
    new Set(),
    null,
  );
  expect(shown).toEqual([{ app: installed, origin: "installed" }]);
});

test("a premium app for a free user is an upgrade, installed or not", () => {
  const premiumApp = row("notes", { premium: true });
  expect(suggestionState(premiumApp, "suggested", false)).toBe("upgrade");
  expect(suggestionState({ ...premiumApp, installed: true, entitled: false }, "installed", false)).toBe("upgrade");
});

test("an app the agent added is Added, one the user installed from an offer is Ready", () => {
  const usable = row("todo", { installed: true });
  expect(suggestionState(usable, "installed", false)).toBe("added");
  expect(suggestionState(usable, "suggested", false)).toBe("ready");
});

test("after undo an added app is offered again", () => {
  expect(suggestionState(row("todo"), "installed", false)).toBe("offer");
});

test("Premium active turns an upgrade into an offer", () => {
  const premiumApp = row("notes", { premium: true });
  expect(suggestionState(premiumApp, "suggested", true)).toBe("offer");
  // An installed row that is still locked stays an upgrade: the plan alone does not unlock it.
  expect(suggestionState({ ...premiumApp, installed: true, entitled: false }, "installed", true)).toBe("upgrade");
});

type EntitlementOut = components["schemas"]["EntitlementOut"];
const NOW = Date.UTC(2026, 9, 20, 12);
const FAR = "2099-01-01T00:00:00Z";
const plan = ({ premium = false, used = 0, limit = 100, resetAt = FAR } = {}): EntitlementOut => ({
  premium_active: premium, premium_until: null, messages_used: used, messages_limit: limit, messages_reset_at: resetAt,
});
const quota = (over: Partial<ChatUiState>, e: EntitlementOut | null) => quotaLine(state(over), e, NOW);

test("an exhausted plan with no reset time falls back to the plain message", () => {
  expect(quota({ quotaExhausted: true }, plan())).toEqual({ out: true, resetsAt: null });
});

test("a reset that has already passed hides the row", () => {
  expect(quota({ quotaExhausted: true, quotaResetsAt: 0 }, plan())).toBeNull();
});

test("eleven percent left is not low yet", () => {
  expect(quota({}, plan({ used: 89, limit: 100 }))).toBeNull();
});

test("a tenth left warns with the count and when it resets, politely", () => {
  expect(quota({}, plan({ used: 90, limit: 100 }))).toEqual({ out: false, remaining: 10, resetsAt: Date.parse(FAR) });
});

test("none left says so before any send is refused, and the composer stays open", () => {
  expect(quota({}, plan({ used: 100, limit: 100 }))).toEqual({ out: true, resetsAt: Date.parse(FAR) });
});

test("used past the limit after a downgrade reads as none left, not as a negative count", () => {
  expect(quota({}, plan({ used: 150, limit: 100 }))).toEqual({ out: true, resetsAt: Date.parse(FAR) });
});

test("the low row offers Premium nothing to upgrade to", () => {
  // Premium's 2,000 warns from 200 left; the row drops Upgrade for premium_active.
  expect(quota({}, plan({ premium: true, used: 1800, limit: 2000 }))).toEqual({ out: false, remaining: 200, resetsAt: Date.parse(FAR) });
  expect(quota({}, plan({ premium: true, used: 1799, limit: 2000 }))).toBeNull();
});

test("the low row is gone once its window has reset", () => {
  expect(quota({}, plan({ used: 90, limit: 100, resetAt: "2000-01-01T00:00:00Z" }))).toBeNull();
  expect(quota({}, plan({ used: 100, limit: 100, resetAt: "not a date" }))).toBeNull();
});

test("a refused send's row outranks the plan's count", () => {
  const refusedUntil = Date.parse("2099-11-30T08:00:00Z");
  expect(quota({ quotaExhausted: true, quotaResetsAt: refusedUntil }, plan({ used: 90, limit: 100 })))
    .toEqual({ out: true, resetsAt: refusedUntil });
});

const asking: ChatMessage = {
  ...msg(false),
  text: "Ghi 14 bang tien nao?",
  id: "m2",
  displayKey: "a",
  ask: {
    question: "Ghi 14 bang tien nao?",
    options: [{ label: "VND", value: "VND", destructive: false }, { label: "USD", value: "USD", destructive: false }],
    multi: false,
  },
};
const said = (text: string, answer: ChatMessage["answer"] = null): ChatMessage => ({ ...msg(true), text, displayKey: `u-${text}`, answer });

test("a waiting step does not read as running", () => {
  const s = state({ messages: [msg(true), msg(false, [{ tool: "todo.delete", ok: null, waiting: true }])], streaming: true });
  expect(chatStatus(s)).toEqual({ kind: "thinking" });
});

test("an ask that is the latest message is open", () => {
  expect(askStates([said("lunch 14"), asking])).toEqual({ a: { kind: "open" } });
});

test("an ask the next user message answers is answered with its values", () => {
  expect(askStates([asking, said("USD", { to: "m2", values: ["USD"] })]).a).toEqual({ kind: "answered", values: ["USD"] });
});

test("a typed reply, another ask's answer or a newer turn closes an ask", () => {
  for (const next of [said("usd di"), said("USD", { to: "m9", values: ["USD"] }), { ...msg(false), id: "m3", displayKey: "r" }]) {
    expect(askStates([asking, next]).a).toEqual({ kind: "closed" });
  }
});

test("an ask without a stored id is not drawn yet", () => {
  expect(askStates([{ ...asking, id: null }])).toEqual({});
});
