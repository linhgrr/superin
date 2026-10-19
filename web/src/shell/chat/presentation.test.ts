import { expect, test } from "vitest";
import { makeTranslator } from "@/platform/i18n";
import type { AppEntry } from "@/platform/AppEntry";
import { INITIAL_CHAT_STATE, type ChatMessage, type ChatUiState } from "./chatLogic";
import {
  appIdOfTool, appsUsed, chatStatus, doneStepText, groupHistory, historyBucket, partOfDay, readableToolName, relativeTimeOf, stepLabel,
} from "./presentation";

const tz = "Asia/Ho_Chi_Minh";
const msg = (fromUser: boolean, steps: ChatMessage["steps"] = []): ChatMessage => ({
  text: fromUser ? "hi" : "", fromUser, id: null, displayKey: "k", cards: [], steps, suggestedApps: [], at: 0,
});
const state = (over: Partial<ChatUiState>): ChatUiState => ({ ...INITIAL_CHAT_STATE, ...over });
const entry = (appId: string, labels: Record<string, string> = {}) =>
  ({ appId, toolLabel: (tool: string) => labels[tool] ?? null }) as unknown as AppEntry;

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
