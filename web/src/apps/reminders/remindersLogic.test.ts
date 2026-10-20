import { expect, test } from "vitest";
import { formatTime } from "@/platform/dates";
import { makeTranslator } from "@/platform/i18n";
import type { Reminder } from "./remindersApi";
import { nextFireText, reminderCardOf, reminderSummary, remindersNotification, repeatSummary } from "./remindersLogic";

const zone = "Asia/Ho_Chi_Minh";
const en = makeTranslator("en");
const vi = makeTranslator("vi");
const reminder = (repeat: Reminder["repeat"], at: string | null = null): Reminder =>
  ({ id: "r1", text: "Gym", at, repeat, next_fire_at: at ?? "2026-09-25T00:00:00Z" });

// ReminderSummaryTest.kt
test("a daily reminder at interval 1 reads as Every day at the localized short time", () => {
  const s = reminderSummary(reminder({ every: "day", interval: 1, time: "07:00", start: "2026-09-24", tz: zone }), en, zone);
  // From the same formatter, not a literal: the space before "AM" has changed between CLDR releases.
  expect(s).toBe(`Every day at ${formatTime("07:00", "en")}`);
});
test("a daily reminder at interval 3 reads as Every 3 days", () => {
  const s = reminderSummary(reminder({ every: "day", interval: 3, time: "07:00", start: "2026-09-24", tz: zone }), en, zone);
  expect(s.startsWith("Every 3 days at")).toBe(true);
});
test("a weekly reminder names its weekdays by their short display name", () => {
  const s = reminderSummary(reminder({ every: "week", interval: 1, time: "07:00", start: "2026-09-24", tz: zone, weekdays: [0, 2] }), en, zone);
  expect(s).toContain("Mon");
  expect(s).toContain("Wed");
});
test("a monthly reminder names its day of month", () => {
  const s = reminderSummary(reminder({ every: "month", interval: 1, time: "09:00", start: "2026-09-15", tz: zone, month_day: 15 }), en, zone);
  expect(s.startsWith("Monthly on day 15 at")).toBe(true);
});
test("repeatSummary says what the list row says", () => {
  const r = reminder({ every: "week", interval: 2, time: "07:00", start: "2026-09-24", tz: zone, weekdays: [0, 2] });
  expect(repeatSummary(en, "week", 2, [0, 2], null, "07:00")).toBe(reminderSummary(r, en, zone));
});
test("a one-shot reminder starts with Once", () => {
  expect(reminderSummary(reminder(null, "2026-09-25T00:00:00Z"), en, zone).startsWith("Once · ")).toBe(true);
});
test("a daily reminder in Vietnamese starts with the Vietnamese phrase", () => {
  expect(reminderSummary(reminder({ every: "day", interval: 1, time: "07:00", start: "2026-09-24", tz: zone }), vi, zone)
    .startsWith("Hàng ngày lúc")).toBe(true);
});
test("nextFireText renders a non-empty localized local date-time", () => {
  expect(nextFireText(reminder(null, "2026-09-25T00:00:00Z"), "en", zone)).toContain("2026");
});

// Web-only: the next fire is read in the given zone, on each side of a New York DST change.
test("nextFireText shows the zone's own wall time either side of a DST change", () => {
  const ny = "America/New_York";
  const nine = formatTime("09:00", "en");
  expect(nextFireText(reminder(null, "2026-03-07T14:00:00Z"), "en", ny)).toContain(nine);
  expect(nextFireText(reminder(null, "2026-03-08T13:00:00Z"), "en", ny)).toContain(nine);
});

// RemindersAppEntryTest.kt
test("a reminder push resolves to the reminder title and the user's own text", () => {
  expect(remindersNotification({ type: "reminder", text: "Đi tắm" })).toEqual({
    titleKey: "reminders_push_title", bodyKey: "reminders_push_body", bodyArgs: ["Đi tắm"], params: {},
  });
});
test("a push of another type is not this plugin's", () => {
  expect(remindersNotification({ type: "todo_due", text: "Đi tắm" })).toBeNull();
});
test("a reminder push with no text is dropped rather than shown blank", () => {
  expect(remindersNotification({ type: "reminder" })).toBeNull();
});

// RemindersChatCardTest.kt
test("params become the card, a repeat included", () => {
  const card = {
    app_id: "reminders", title: "Đi tắm",
    params: { reminderId: "r1", nextFireAt: "1789291800000", every: "week", interval: "2", time: "07:00", weekdays: "0,2" },
  };
  expect(reminderCardOf(card)).toEqual({
    reminderId: "r1", text: "Đi tắm", nextFireAt: 1_789_291_800_000,
    repeat: { every: "week", interval: 2, weekdays: [0, 2], monthDay: null, time: "07:00" }, cardId: null,
  });
  expect(reminderCardOf({ app_id: "reminders", title: "x", params: {} })).toBeNull();
  expect(reminderCardOf({ app_id: "reminders", title: "x", params: { reminderId: "r1" } })).toBeNull();
});
