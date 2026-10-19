import { expect, test } from "vitest";
import type { components } from "@/generated/api";
import type { TodoTask } from "./todoApi";
import { todoCardKey, todoCardOf, todoNotification, todoToolLabel, visibleTasks } from "./todoLogic";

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
  expect(["todo.add", "todo.list", "todo.update", "todo.other"].map(todoToolLabel))
    .toEqual(["todo_tool_add", "todo_tool_list", "todo_tool_update", null]);
});
test("a due push opens its task, and anything else is not Todo's", () => {
  expect(todoNotification({ type: "todo_due", todo_id: "t1", title: "Mua sữa" })).toEqual({
    titleKey: "todo_push_due_title", bodyKey: "todo_push_due_body", bodyArgs: ["Mua sữa"], params: { taskId: "t1" },
  });
  expect(todoNotification({ type: "todo_due", todo_id: "t1" })?.bodyArgs).toEqual([""]);
  expect(todoNotification({ type: "todo_due" })).toBeNull();
  expect(todoNotification({ type: "reminder", todo_id: "t1" })).toBeNull();
});
