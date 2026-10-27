import { expect, test } from "vitest";
import type { components } from "@/generated/api";
import { makeTranslator } from "@/platform/strings";
import { HABIT_CARD_EVENT_KEYS, habitCardActionable, habitCardOf, habitsToolLabel, twelveWeeks, weekDays } from "./habitsLogic";

const wednesday = "2026-10-07";

// HabitGridTest.kt
test("twelve weeks end with the week holding today, and the days after today are blank", () => {
  const weeks = twelveWeeks(wednesday, 1);
  expect(weeks).toHaveLength(12);
  expect(weeks.every((w) => w.length === 7)).toBe(true);
  expect(weeks[0][0]).toBe("2026-07-20");
  expect(weeks[11][0]).toBe("2026-10-05");
  expect(weeks[11].slice(2)).toEqual([wednesday, null, null, null, null]);
});

test("rows start on the locale's first day, and every day is inside the 84 the stats route returns", () => {
  const weeks = twelveWeeks(wednesday, 7);
  expect(weeks[11][0]).toBe("2026-10-04");
  expect(weeks[0][0]).toBe("2026-07-19");
  expect(weeks.flat().filter((d): d is string => d !== null).every((d) => d >= "2026-07-16")).toBe(true);
});

const card = (params: Record<string, string>, id?: string): components["schemas"]["ChatCard"] =>
  ({ app_id: "habits", title: "Đọc sách", params, id });
const params = (o: Record<string, string> = {}) =>
  ({ event: "checked_in", habitId: "h1", day: "2026-10-05", streak: "12", week: "1111111", ...o });

// HabitsChatCardTest.kt
test("params become the card, every event parses, and anything malformed is not Habits' to draw", () => {
  expect(habitCardOf(card(params()))).toEqual({
    habitId: "h1", name: "Đọc sách", day: "2026-10-05", streak: 12, week: Array(7).fill(true), event: "checked_in", cardId: null,
  });
  expect(habitCardOf(card(params({ event: "created" })))?.event).toBe("created");
  expect(habitCardOf(card(params({ event: "renamed" })))?.event).toBe("renamed");
  expect(habitCardOf(card(params(), "c1"))?.cardId).toBe("c1");
  const noHabit: Record<string, string> = params();
  delete noHabit.habitId;
  for (const bad of [noHabit, params({ event: "archived" }), params({ event: "toString" }), params({ week: "111111" }), params({ week: "11111x1" }),
    params({ day: "yesterday" }), params({ streak: "many" })]) {
    expect(habitCardOf(card(bad)), JSON.stringify(bad)).toBeNull();
  }
});

test("a card six days old still offers Undo", () => {
  expect(habitCardActionable(habitCardOf(card(params({ day: "2026-10-01" })))!, "2026-10-07")).toBe(true);
});

test("a card older than the 7-day window offers no action, which the server would refuse", () => {
  expect(habitCardActionable(habitCardOf(card(params({ day: "2026-09-30" })))!, "2026-10-07")).toBe(false);
});

test("weekDays are the seven days ending on the anchor, across a month boundary", () => {
  expect(weekDays("2026-10-01")).toEqual(["2026-09-25", "2026-09-26", "2026-09-27", "2026-09-28", "2026-09-29", "2026-09-30", "2026-10-01"]);
});

// Kotlin's LocalDate.parse and toIntOrNull, which the parser stands in for.
test("a day that is not on the calendar and a streak past Int are malformed too", () => {
  expect(habitCardOf(card(params({ day: "2026-02-30" })))).toBeNull();
  expect(habitCardOf(card(params({ streak: "2147483648" })))).toBeNull();
  expect(habitCardOf(card(params({ streak: "+3" })))?.streak).toBe(3);
});

// The card draws HABIT_CARD_EVENT_KEYS[event] as its headline, in either language.
test("a renamed card says the habit was renamed and keeps its streak and toggle", () => {
  const [en, vi] = [makeTranslator("en"), makeTranslator("vi")];
  const renamed = habitCardOf(card(params({ event: "renamed" })))!;
  expect([en.t(HABIT_CARD_EVENT_KEYS[renamed.event]), vi.t(HABIT_CARD_EVENT_KEYS[renamed.event])])
    .toEqual(["Habit renamed", "Đã đổi tên thói quen"]);
  expect([renamed.streak, habitCardActionable(renamed, "2026-10-05")]).toEqual([12, true]);
});

test("habits.update has its own label, in both languages", () => {
  const key = habitsToolLabel("habits.update")!;
  expect([makeTranslator("en").t(key), makeTranslator("vi").t(key)]).toEqual(["Renamed a habit", "Đã đổi tên một thói quen"]);
});
