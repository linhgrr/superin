import type { components } from "@/generated/api";
import type { Accent, AppNotification } from "@/platform/AppEntry";
import { hmIn, ymdIn } from "@/platform/dates";
import type { UserMessage } from "@/platform/userMessage";
import type { TodoTask } from "./todoApi";

/** Todo's hue, one value for the entry, the screen and the card so they cannot drift apart. */
export const TODO_ACCENT: Accent = "green";

/** Todo's own error codes and their same-named strings; the platform never learns them. */
export const TODO_MESSAGES: Record<string, UserMessage> = { todo_task_not_found: { key: "todo_task_not_found" } };

export type TodoFilter = "all" | "open" | "done";

/** The tasks a chip shows: client-side over what is loaded, since the list endpoint takes no `done` filter
 *  and the chip counts must describe the list under them (TodoScreen.kt). */
export function visibleTasks(tasks: readonly TodoTask[], filter: TodoFilter): TodoTask[] {
  switch (filter) {
    case "all": return [...tasks];
    case "open": return tasks.filter((t) => !t.done);
    case "done": return tasks.filter((t) => t.done);
  }
}

const MINUTE = 60_000;
const HOUR = 3_600_000;

/**
 * The deadline dialog's `datetime-local` value: the task's deadline, else the next whole hour on the
 * zone's own clock (a whole UTC hour is a half hour in +05:30). Rounded on the instant line (the zone's
 * minutes off the floored minute, plus an hour), so the repeated fall-back hour never yields a time
 * already past. An unreadable deadline falls back too, as TodoScreen.kt's runCatching does.
 */
export function deadlineFieldValue(dueAt: string | null, now: number, zone: string): string {
  const due = dueAt === null ? NaN : Date.parse(dueAt);
  const nextHour = Math.floor(now / MINUTE) * MINUTE - Number(hmIn(now, zone).slice(3)) * MINUTE + HOUR;
  const ms = Number.isNaN(due) ? nextHour : due;
  return `${ymdIn(ms, zone)}T${hmIn(ms, zone)}`;
}

export type TodoCardEvent = "added" | "completed" | "reopened";

/** What todo.add / todo.update put in their card (apps/todo/service/tools.py `_card`). */
export type TodoCard = {
  taskId: string;
  title: string;
  done: boolean;
  dueAt: number | null;
  event: TodoCardEvent;
  /** The platform's id for this one card; null on cards stored before it existed. */
  cardId: string | null;
};

/** null when the card carries no task id: it is not Todo's to draw. */
export function todoCardOf(card: components["schemas"]["ChatCard"]): TodoCard | null {
  const params = card.params ?? {};
  const taskId = params.taskId;
  if (taskId === undefined) return null;
  const event: TodoCardEvent = params.event === "completed" || params.event === "reopened" ? params.event : "added";
  // Kotlin's toLongOrNull: an integer, else null.
  const parsed = params.dueAt !== undefined && /^[+-]?\d+$/.test(params.dueAt) ? Number(params.dueAt) : NaN;
  const dueAt = Number.isSafeInteger(parsed) ? parsed : null;
  return { taskId, title: card.title, done: params.done === "true", dueAt, event, cardId: card.id ?? null };
}

/** Per card, not per task: a later card about the same task and event is a new state. A card stored
 *  before ids existed falls back to its task and event. */
export const todoCardKey = (c: TodoCard): string => `todo-card:${c.cardId ?? `${c.taskId}:${c.event}`}`;

export function todoToolLabel(tool: string): string | null {
  switch (tool) {
    case "todo.add": return "todo_tool_add";
    case "todo.list": return "todo_tool_list";
    case "todo.update": return "todo_tool_update";
    default: return null;
  }
}

export function todoNotification(data: Readonly<Record<string, string>>): AppNotification | null {
  if (data.type !== "todo_due") return null;
  const taskId = data.todo_id;
  if (taskId === undefined) return null;
  return {
    titleKey: "todo_push_due_title",
    bodyKey: "todo_push_due_body",
    bodyArgs: [data.title ?? ""],
    params: { taskId },
  };
}
