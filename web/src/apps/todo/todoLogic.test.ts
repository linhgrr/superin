import { expect, test } from "vitest";
import type { components } from "@/generated/api";
import type { TodoTask } from "./todoApi";
import { deadlineFieldValue, todoCardKey, todoCardOf, todoNotification, todoToolLabel, visibleTasks } from "./todoLogic";

const t = (id: string, done: boolean): TodoTask => ({ id, title: id, done, due_at: null, created_at: "now" });
const tasks = [t("1", false), t("2", true), t("3", false)];
const card = (params: Record<string, string>, id?: string): components["schemas"]["ChatCard"] =>
  ({ app_id: "todo", title: "Mua sữa", params, id });

// TodoFilterTest.kt
test("all keeps every task in order", () => {
  expect(visibleTasks(tasks, "all").map((x) => x.id)).toEqual(["1", "2", "3"]);
});
test("open keeps only the unfinished ones", () => {
  expect(visibleTasks(tasks, "open").map((x) => x.id)).toEqual(["1", "3"]);
});
test("done keeps only the finished ones", () => {
  expect(visibleTasks(tasks, "done").map((x) => x.id)).toEqual(["2"]);
});
test("the two halves partition the whole", () => {
  const open = visibleTasks(tasks, "open");
  const done = visibleTasks(tasks, "done");
  expect(open.length + done.length).toBe(tasks.length);
  expect(open.filter((x) => done.includes(x))).toEqual([]);
});
test("an empty list filters to empty rather than throwing", () => {
  expect(visibleTasks([], "open")).toEqual([]);
  expect(visibleTasks([], "done")).toEqual([]);
});

// TodoChatCardTest.kt
test("params become the card, and a card without a task id is not Todo's to draw", () => {
  expect(todoCardOf(card({ taskId: "t1", done: "true", dueAt: "1789291800000", event: "completed" }))).toEqual({
    taskId: "t1", title: "Mua sữa", done: true, dueAt: 1_789_291_800_000, event: "completed", cardId: null,
  });
  expect(todoCardOf(card({ taskId: "t1" }))?.event).toBe("added");
  expect(todoCardOf(card({ taskId: "t1" }, "c1"))?.cardId).toBe("c1");
  expect(todoCardOf(card({}))).toBeNull();
});

// "two cards about the same task and event keep their own state": the key the card cache uses
test("a card's controller key is its card id, else its task and event", () => {
  expect(todoCardKey(todoCardOf(card({ taskId: "t1" }, "c1"))!)).toBe("todo-card:c1");
  expect(todoCardKey(todoCardOf(card({ taskId: "t1" }, "c2"))!)).toBe("todo-card:c2");
  expect(todoCardKey(todoCardOf(card({ taskId: "t1", event: "reopened" }))!)).toBe("todo-card:t1:reopened");
});

// TodoAppEntry.kt toolLabel and notification
test("every todo tool has its own label", () => {
  expect(["todo.add", "todo.list", "todo.update", "todo.delete", "todo.other"].map(todoToolLabel))
    .toEqual(["todo_tool_add", "todo_tool_list", "todo_tool_update", "todo_tool_delete", null]);
});
test("a due push opens its task, and anything else is not Todo's", () => {
  expect(todoNotification({ type: "todo_due", todo_id: "t1", title: "Mua sữa" })).toEqual({
    titleKey: "todo_push_due_title", bodyKey: "todo_push_due_body", bodyArgs: ["Mua sữa"], params: { taskId: "t1" },
  });
  expect(todoNotification({ type: "todo_due", todo_id: "t1" })?.bodyArgs).toEqual([""]);
  expect(todoNotification({ type: "todo_due" })).toBeNull();
  expect(todoNotification({ type: "reminder", todo_id: "t1" })).toBeNull();
});

// The deadline dialog's one field (TodoScreen.kt DeadlinePickerDialog's initial value, as a datetime-local string).
test("the deadline field starts at the task's deadline, else the next whole hour on the zone's clock", () => {
  const now = Date.UTC(2026, 9, 20, 14, 20);
  expect(deadlineFieldValue("2026-10-21T02:30:00Z", now, "Asia/Ho_Chi_Minh")).toBe("2026-10-21T09:30");
  expect(deadlineFieldValue(null, now, "UTC")).toBe("2026-10-20T15:00");
  // A half-hour zone: 19:50 there, so 20:00, not the next whole UTC hour (20:30 there).
  expect(deadlineFieldValue(null, now, "Asia/Kolkata")).toBe("2026-10-20T20:00");
  // Past 23:00 the next hour is tomorrow's midnight.
  expect(deadlineFieldValue(null, Date.UTC(2026, 9, 20, 23, 5), "UTC")).toBe("2026-10-21T00:00");
  // An unreadable deadline falls back as Android's runCatching does.
  expect(deadlineFieldValue("soon", now, "UTC")).toBe("2026-10-20T15:00");
});

// Web-only: the default rounds on the instant line, so the repeated fall-back hour never yields a time already past.
test("the deadline default in the repeated fall-back hour is the next real hour, never one already past", () => {
  expect(deadlineFieldValue(null, Date.UTC(2026, 10, 1, 6, 30), "America/New_York")).toBe("2026-11-01T02:00"); // 01:30 EST
  expect(deadlineFieldValue(null, Date.UTC(2026, 9, 25, 1, 30), "Europe/Berlin")).toBe("2026-10-25T03:00"); // 02:30 CET
  expect(deadlineFieldValue(null, Date.UTC(2026, 10, 1, 5, 30), "America/New_York")).toBe("2026-11-01T01:00"); // 01:30 EDT
});
