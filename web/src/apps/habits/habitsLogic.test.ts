import { expect, test } from "vitest";
import type { components } from "@/generated/api";
import { makeTranslator } from "@/platform/strings";
import {
  HABIT_CARD_EVENT_KEYS, habitCardActionable, habitCardOf, habitsToolLabel, pausedLabel, twelveWeeks, weekDays,
} from "./habitsLogic";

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
    weekPaused: Array(7).fill(false),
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

test("paused and resumed events parse, and a missing week_paused reads as all false", () => {
  const paused = habitCardOf(card(params({ event: "paused", week_paused: "0000011" })));
  expect(paused?.event).toBe("paused");
  expect(paused?.weekPaused).toEqual([false, false, false, false, false, true, true]);
  expect(habitCardOf(card(params({ event: "resumed" })))?.event).toBe("resumed");
  expect(habitCardOf(card(params()))?.weekPaused).toEqual(Array(7).fill(false));
  // Present but malformed is as malformed as a bad week: not Habits' to draw.
  expect(habitCardOf(card(params({ week_paused: "00011" })))).toBeNull();
  expect(habitCardOf(card(params({ week_paused: "00000x1" })))).toBeNull();
});

// Plan 2c ruling 7: the two new headlines, in either language.
test("a paused or resumed card says so, in both languages", () => {
  const [en, vi] = [makeTranslator("en"), makeTranslator("vi")];
  expect([en.t(HABIT_CARD_EVENT_KEYS.paused), vi.t(HABIT_CARD_EVENT_KEYS.paused)]).toEqual(["Paused", "Đã tạm dừng"]);
  expect([en.t(HABIT_CARD_EVENT_KEYS.resumed), vi.t(HABIT_CARD_EVENT_KEYS.resumed)]).toEqual(["Resumed", "Đã tiếp tục"]);
});

// HabitWeek.kt pausedSubtitle: the locale's weekday-short and month-day.
test("a paused habit reads Paused with its day back, or Paused alone, and an active one reads nothing", () => {
  const en = makeTranslator("en");
  const habit = (paused: boolean, resume_on: string | null) => ({ paused, resume_on });
  expect(pausedLabel(habit(true, "2026-11-03"), en)).toBe("Paused · back Tue, Nov 3");
  expect(pausedLabel(habit(true, null), en)).toBe("Paused");
  expect(pausedLabel(habit(false, null), en)).toBeNull();
  expect(pausedLabel(habit(true, "2026-11-03"), makeTranslator("vi"))).toBe("Đang tạm dừng · tiếp tục Thứ 3, 3 thg 11");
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
test("a renamed card says the habit was renamed and keeps its streak", () => {
  const [en, vi] = [makeTranslator("en"), makeTranslator("vi")];
  const renamed = habitCardOf(card(params({ event: "renamed" })))!;
  expect([en.t(HABIT_CARD_EVENT_KEYS[renamed.event]), vi.t(HABIT_CARD_EVENT_KEYS[renamed.event])])
    .toEqual(["Habit renamed", "Đã đổi tên thói quen"]);
  expect([renamed.streak, habitCardActionable(renamed, "2026-10-05")]).toEqual([12, false]);
});

test("a paused card offers no Undo or Check in", () => {
  expect(habitCardActionable(habitCardOf(card(params({ event: "paused" })))!, "2026-10-05")).toBe(false);
});

test("a renamed card offers no Undo or Check in", () => {
  expect(habitCardActionable(habitCardOf(card(params({ event: "renamed" })))!, "2026-10-05")).toBe(false);
});

// Fable gate 2c item 6: habits.update renames, pauses and resumes.
test("habits.update has its own label, in both languages", () => {
  const key = habitsToolLabel("habits.update")!;
  expect([makeTranslator("en").t(key), makeTranslator("vi").t(key)]).toEqual(["Updated a habit", "Đã cập nhật thói quen"]);
});
