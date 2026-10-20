import type { components } from "@/generated/api";
import type { Accent } from "@/platform/AppEntry";
import { addDays, daysBetween, isoWeekday } from "@/platform/dates";
import type { UserMessage } from "@/platform/userMessage";

/** Habits' hue (spec §1), one value for the entry, the screen and the card so they cannot drift apart. */
export const HABITS_ACCENT: Accent = "orange";

/** Habits' own error codes (apps/habits/service/api.py) and their same-named strings. */
export const HABITS_MESSAGES: Record<string, UserMessage> = {
  habits_not_found: { key: "habits_not_found" },
  habits_limit_reached: { key: "habits_limit_reached" },
  habits_bad_day: { key: "habits_bad_day" },
};

/** The server's bound on a name (apps/habits/service/models.py `HabitName`). */
export const HABIT_NAME_MAX = 80;

/** The seven days a row of dots stands for, oldest first: `anchor` - 6 .. `anchor`, as the server's `week`. */
export const weekDays = (anchor: string): string[] => [6, 5, 4, 3, 2, 1, 0].map((back) => addDays(anchor, -back));

/** The grid's span (spec §3.5); all of it lies inside the 84 days the stats route returns. */
const GRID_WEEKS = 12;

/**
 * Twelve columns of seven days, oldest first (HabitSheet.kt). A column is one week starting on `firstDay`
 * (1 Monday, 7 Sunday), and the last one holds `today`. Days after today are null: nothing to draw yet.
 */
export function twelveWeeks(today: string, firstDay: 1 | 7): (string | null)[][] {
  const thisWeek = addDays(today, -((isoWeekday(today) - firstDay + 7) % 7));
  return Array.from({ length: GRID_WEEKS }, (_, i) => {
    const start = addDays(thisWeek, -7 * (GRID_WEEKS - 1 - i));
    return Array.from({ length: 7 }, (_, offset) => {
      const day = addDays(start, offset);
      return day > today ? null : day;
    });
  });
}

/**
 * What habits.check_in and habits.create put in their card (apps/habits/service/tools.py `_card`). `day` is
 * the check-in day and the last dot's; `week` is seven booleans, oldest first, ending at `day`. `cardId` is the
 * platform's id for this one card; null on cards stored before it existed.
 */
export type HabitCard = {
  habitId: string; name: string; day: string; streak: number; week: boolean[];
  event: "checked_in" | "created"; cardId: string | null;
};

const WEEK_BITS = /^[01]{7}$/;
const INT_MIN = -2_147_483_648;
const INT_MAX = 2_147_483_647;

/** Kotlin's LocalDate.parse: an ISO day that is on the calendar (no Feb 30th). */
const isDay = (s: string): boolean => /^\d{4}-\d{2}-\d{2}$/.test(s) && addDays(s, 0) === s;

/** Kotlin's toIntOrNull. */
function intOrNull(s: string | undefined): number | null {
  if (s === undefined || !/^[+-]?\d+$/.test(s)) return null;
  const n = Number(s);
  return n >= INT_MIN && n <= INT_MAX ? n : null;
}

/** null for anything that is not a well-formed Habits card; the caller then draws the default card. */
export function habitCardOf(card: components["schemas"]["ChatCard"]): HabitCard | null {
  const params = card.params ?? {};
  const event = params.event;
  if (event !== "checked_in" && event !== "created") return null;
  const { week, habitId, day } = params;
  const streak = intOrNull(params.streak);
  if (week === undefined || !WEEK_BITS.test(week) || habitId === undefined || day === undefined || !isDay(day) || streak === null) {
    return null;
  }
  return { habitId, name: card.title, day, streak, week: [...week].map((b) => b === "1"), event, cardId: card.id ?? null };
}

/** A card whose day is before today - 6 offers no action: the server would refuse it with habits_bad_day. */
export const habitCardActionable = (card: HabitCard, today: string): boolean => daysBetween(card.day, today) <= 6;

/** Per card, not per habit: two cards about one habit are two cards (spec §1.3). */
export const habitCardKey = (c: HabitCard): string => `habits-card:${c.cardId ?? `${c.habitId}:${c.event}`}`;

/** One label per tool in service/tools.py; the conformance test checks the pair. */
export function habitsToolLabel(tool: string): string | null {
  switch (tool) {
    case "habits.list": return "habits_tool_list";
    case "habits.create": return "habits_tool_create";
    case "habits.check_in": return "habits_tool_check_in";
    case "habits.undo_check_in": return "habits_tool_undo_check_in";
    case "habits.delete": return "habits_tool_delete";
    default: return null;
  }
}
