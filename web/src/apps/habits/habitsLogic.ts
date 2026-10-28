import type { components } from "@/generated/api";
import type { Accent } from "@/platform/AppEntry";
import { addDays, dayOrNull, daysBetween, isoWeekday } from "@/platform/dates";
import { INT_MAX, intOrNull } from "@/platform/numbers";
import type { Translator } from "@/platform/strings";
import type { UserMessage } from "@/platform/userMessage";
import type { Habit } from "./habitsApi";

/** Habits' hue (spec §1), one value for the entry, the screen and the card so they cannot drift apart. */
export const HABITS_ACCENT: Accent = "orange";

/** Habits' own error codes (apps/habits/service/api.py) and their same-named strings. */
export const HABITS_MESSAGES: Record<string, UserMessage> = {
  habits_not_found: { key: "habits_not_found" },
  habits_limit_reached: { key: "habits_limit_reached" },
  habits_bad_day: { key: "habits_bad_day" },
  habits_not_paused: { key: "habits_not_paused" },
  habits_invalid_resume_on: { key: "habits_invalid_resume_on" },
  habits_nothing_to_change: { key: "habits_nothing_to_change" },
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

/** A row of seven days none of which is paused: what a card stored before plan 2c reads as (HabitWeek.kt NOT_PAUSED). */
export const NOT_PAUSED: readonly boolean[] = Array(7).fill(false);

/**
 * A paused habit's subtitle (HabitWeek.kt pausedSubtitle): "Paused · back Tue, Nov 3" with the locale's weekday-short
 * and month-day, or "Paused" while open-ended. Null while the habit is active.
 */
export function pausedLabel(habit: Pick<Habit, "paused" | "resume_on">, { t, locale }: Translator): string | null {
  if (!habit.paused) return null;
  const back = dayOrNull(habit.resume_on ?? undefined);
  if (back === null) return t("habits_paused");
  // UTC on the day's own midnight, so the device zone cannot shift it.
  const shown = new Intl.DateTimeFormat(locale, { weekday: "short", month: "short", day: "numeric", timeZone: "UTC" })
    .format(Date.parse(`${back}T00:00:00Z`));
  return t("habits_paused_until", shown);
}

/**
 * What habits.check_in, habits.create and habits.update put in their card (apps/habits/service/tools.py `_card`). `day` is
 * the check-in day and the last dot's; `week` is seven booleans, oldest first, ending at `day`. `cardId` is the
 * platform's id for this one card; null on cards stored before it existed. `weekPaused` is aligned with `week`, true
 * where the day was paused, fixed at the card's creation; all false on cards stored before plan 2c.
 */
export type HabitCard = {
  habitId: string; name: string; day: string; streak: number; week: boolean[];
  event: HabitCardEvent; cardId: string | null; weekPaused: readonly boolean[];
};

type HabitCardEvent = "checked_in" | "created" | "renamed" | "paused" | "resumed";

/** Each habit card event's headline (HabitsChatCard.kt); its keys are the card's own events. */
export const HABIT_CARD_EVENT_KEYS: Readonly<Record<HabitCardEvent, string>> = {
  checked_in: "habits_card_checked_in",
  created: "habits_card_created",
  renamed: "habits_card_renamed",
  paused: "habits_card_paused",
  resumed: "habits_card_resumed",
};

const isHabitCardEvent = (e: string | undefined): e is HabitCardEvent => e !== undefined && Object.hasOwn(HABIT_CARD_EVENT_KEYS, e);

const WEEK_BITS = /^[01]{7}$/;
const bitsOf = (bits: string): boolean[] => [...bits].map((b) => b === "1");

/** null for anything that is not a well-formed Habits card; the caller then draws the default card. */
export function habitCardOf(card: components["schemas"]["ChatCard"]): HabitCard | null {
  const params = card.params ?? {};
  const event = params.event;
  if (!isHabitCardEvent(event)) return null;
  const { week, habitId, week_paused: weekPaused } = params;
  const day = dayOrNull(params.day);
  const streak = intOrNull(params.streak, INT_MAX);
  if (week === undefined || !WEEK_BITS.test(week) || habitId === undefined || day === null || streak === null) {
    return null;
  }
  // Missing is all false (Fable gate 2c item 5); present and malformed is as bad as a malformed week.
  if (weekPaused !== undefined && !WEEK_BITS.test(weekPaused)) return null;
  return {
    habitId, name: card.title, day, streak, week: bitsOf(week), event, cardId: card.id ?? null,
    weekPaused: weekPaused === undefined ? NOT_PAUSED : bitsOf(weekPaused),
  };
}

/**
 * A card whose day is before today - 6 offers no action: the server would refuse it with habits_bad_day. Only a
 * check-in or created card has a check-in to undo or make: Undo under Paused, Resumed or Renamed would delete
 * today's check-in and leave the pause as it was.
 */
export const habitCardActionable = (card: HabitCard, today: string): boolean =>
  (card.event === "checked_in" || card.event === "created") && daysBetween(card.day, today) <= 6;

/** Per card, not per habit: two cards about one habit are two cards (spec §1.3). */
export const habitCardKey = (c: HabitCard): string => `habits-card:${c.cardId ?? `${c.habitId}:${c.event}`}`;

/** One label per tool in service/tools.py; the conformance test checks the pair. */
export function habitsToolLabel(tool: string): string | null {
  switch (tool) {
    case "habits.list": return "habits_tool_list";
    case "habits.stats": return "habits_tool_stats";
    case "habits.create": return "habits_tool_create";
    case "habits.update": return "habits_tool_update";
    case "habits.check_in": return "habits_tool_check_in";
    case "habits.undo_check_in": return "habits_tool_undo_check_in";
    case "habits.delete": return "habits_tool_delete";
    default: return null;
  }
}
