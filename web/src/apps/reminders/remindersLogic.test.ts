import { expect, test } from "vitest";
import { formatTime } from "@/platform/dates";
import { makeTranslator } from "@/platform/i18n";
import type { Reminder } from "./remindersApi";
import {
  cardWhen, nextFireText, REMINDER_CARD_EVENT_KEYS, reminderCardOf, reminderSummary, remindersNotification, remindersToolLabel,
  repeatSummary,
} from "./remindersLogic";

const zone = "Asia/Ho_Chi_Minh";
const DAY = 86_400_000;
const HOUR = 3_600_000;
const TODAY = "2026-09-24";
const en = makeTranslator("en");
const vi = makeTranslator("vi");
const reminder = (repeat: Reminder["repeat"], at: string | null = null): Reminder =>
  ({ id: "r1", text: "Gym", at, repeat, next_fire_at: at ?? "2026-09-25T00:00:00Z" });

// ReminderSummaryTest.kt
test("a daily reminder at interval 1 reads as Every day at the localized short time", () => {
  const s = reminderSummary(reminder({ every: "day", interval: 1, time: "07:00", start: "2026-09-24", tz: zone }), en, zone, TODAY);
  // From the same formatter, not a literal: the space before "AM" has changed between CLDR releases.
  expect(s).toBe(`Every day at ${formatTime("07:00", "en")}`);
});
test("a daily reminder at interval 3 reads as Every 3 days", () => {
  const s = reminderSummary(reminder({ every: "day", interval: 3, time: "07:00", start: "2026-09-24", tz: zone }), en, zone, TODAY);
  expect(s.startsWith("Every 3 days at")).toBe(true);
});
test("a weekly reminder names its weekdays by their short display name", () => {
  const s = reminderSummary(reminder({ every: "week", interval: 1, time: "07:00", start: "2026-09-24", tz: zone, weekdays: [0, 2] }), en, zone, TODAY);
  expect(s).toContain("Mon");
  expect(s).toContain("Wed");
});
test("a monthly reminder names its day of month", () => {
  const s = reminderSummary(reminder({ every: "month", interval: 1, time: "09:00", start: "2026-09-15", tz: zone, month_day: 15 }), en, zone, TODAY);
  expect(s.startsWith("Monthly on day 15 at")).toBe(true);
});
test("repeatSummary says what the list row says", () => {
  const r = reminder({ every: "week", interval: 2, time: "07:00", start: "2026-09-24", tz: zone, weekdays: [0, 2], until: "2026-10-31" });
  expect(repeatSummary(en, "week", 2, [0, 2], null, "07:00", "2026-10-31", TODAY)).toBe(reminderSummary(r, en, zone, TODAY));
});
test("an end in this year reads as the repeat until the month and day", () => {
  const base = repeatSummary(en, "day", 1, [], null, "07:00", null, TODAY);
  expect(repeatSummary(en, "day", 1, [], null, "07:00", "2026-10-31", TODAY)).toBe(`${base} until Oct 31`);
});
test("an end in this year reads in Vietnamese as den het the day and month", () => {
  const viBase = repeatSummary(vi, "day", 1, [], null, "07:00", null, TODAY);
  expect(repeatSummary(vi, "day", 1, [], null, "07:00", "2026-10-31", TODAY)).toBe(`${viBase}, đến hết 31 thg 10`);
});
test("an end in another year names its year", () => {
  const base = repeatSummary(en, "day", 1, [], null, "07:00", null, TODAY);
  expect(repeatSummary(en, "day", 1, [], null, "07:00", "2027-10-31", TODAY)).toBe(`${base} until Oct 31, 2027`);
});
test("an end in another year reads in Vietnamese with its year", () => {
  const viBase = repeatSummary(vi, "day", 1, [], null, "07:00", null, TODAY);
  expect(repeatSummary(vi, "day", 1, [], null, "07:00", "2027-10-31", TODAY)).toBe(`${viBase}, đến hết 31 thg 10, 2027`);
});
test("the list row names a repeat's end", () => {
  const r = reminder({ every: "day", interval: 1, time: "07:00", start: "2026-09-24", tz: zone, until: "2026-10-31" });
  expect(reminderSummary(r, en, zone, TODAY).endsWith(" until Oct 31")).toBe(true);
});
test("a one-shot reminder starts with Once", () => {
  expect(reminderSummary(reminder(null, "2026-09-25T00:00:00Z"), en, zone, TODAY).startsWith("Once · ")).toBe(true);
});
test("a daily reminder in Vietnamese starts with the Vietnamese phrase", () => {
  expect(reminderSummary(reminder({ every: "day", interval: 1, time: "07:00", start: "2026-09-24", tz: zone }), vi, zone, TODAY)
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
    repeat: { every: "week", interval: 2, weekdays: [0, 2], monthDay: null, time: "07:00", until: null }, event: "added", cardId: null,
  });
  expect(reminderCardOf({ app_id: "reminders", title: "x", params: {} })).toBeNull();
  expect(reminderCardOf({ app_id: "reminders", title: "x", params: { reminderId: "r1" } })).toBeNull();
});
test("the until param becomes the card's end and is shown on its repeat line", () => {
  const untilOf = (until: string) => reminderCardOf({
    app_id: "reminders", title: "Đi tắm",
    params: { reminderId: "r1", nextFireAt: "1789291800000", every: "day", time: "07:00", until },
  })?.repeat?.until;
  expect(untilOf("2026-10-31")).toBe("2026-10-31");
  expect(untilOf("2026-02-30")).toBeNull();
  expect(untilOf("soon")).toBeNull();
});
test("the event param tells a changed reminder from a new one, and an old or unknown one reads as new", () => {
  const eventOf = (extra: Record<string, string>) => reminderCardOf({
    app_id: "reminders", title: "Đi tắm", params: { reminderId: "r1", nextFireAt: "1789291800000", ...extra },
  })?.event;
  expect(eventOf({ event: "updated" })).toBe("updated");
  expect(eventOf({ event: "added" })).toBe("added");
  // A card stored before the param existed.
  expect(eventOf({})).toBe("added");
  // An event this build does not know still draws the card.
  expect(eventOf({ event: "snoozed" })).toBe("added");
});
// The card draws REMINDER_CARD_EVENT_KEYS[event] as its headline, in either language.
test("an updated card's headline says the reminder was updated", () => {
  const [en, vi] = [makeTranslator("en"), makeTranslator("vi")];
  const both = (key: string) => [en.t(key), vi.t(key)];
  expect(both(REMINDER_CARD_EVENT_KEYS.updated)).toEqual(["Reminder updated", "Đã sửa lời nhắc"]);
  expect(both(REMINDER_CARD_EVENT_KEYS.added)).toEqual(["Reminder set", "Đã đặt lời nhắc"]);
});
test("reminders.update has its own label, in both languages", () => {
  const key = remindersToolLabel("reminders.update")!;
  expect([makeTranslator("en").t(key), makeTranslator("vi").t(key)]).toEqual(["Updated a reminder", "Đã sửa lời nhắc"]);
});
// The when line of RemindersChatCardTest.kt's two rendering titles; the card draws exactly this string.
test("the card shows when it fires next and how it repeats", () => {
  const now = 1_789_200_000_000; // 2026-09-12 15:00 in Ho Chi Minh
  const next = 1_789_291_800_000; // 2026-09-13 16:30
  expect(cardWhen(next, now, en, zone)).toBe(en.t("reminders_card_when", "Tomorrow", formatTime("16:30", "en")));
  expect(cardWhen(next, now, vi, zone)).toBe(vi.t("reminders_card_when", "Ngày mai", formatTime("16:30", "vi")));
  expect(cardWhen(next + 2 * DAY, now, en, zone)).toBe(en.t("reminders_card_when", "In 3 days", formatTime("16:30", "en")));
  // DateUtils' cutoff is a week of time, not of calendar days: 6 days 19 hours on is still "In 7 days".
  const sep19at10 = now + 6 * DAY + 19 * HOUR;
  expect(cardWhen(sep19at10, now, en, zone)).toBe(en.t("reminders_card_when", "In 7 days", formatTime("10:00", "en")));
  // A week or more on, the date, without this year.
  expect(cardWhen(next + 7 * DAY, now, en, zone)).toBe(en.t("reminders_card_when", "Sep 20", formatTime("16:30", "en")));
});
test("a moment already past shows its date, not a relative span", () => {
  const next = 1_789_291_800_000;
  expect(cardWhen(next, next + 3 * DAY, en, zone)).toBe(en.t("reminders_card_when", "Sep 13", formatTime("16:30", "en")));
  // Another year's moment keeps its year.
  expect(cardWhen(next, next + 365 * DAY, en, zone)).toBe(en.t("reminders_card_when", "Sep 13, 2026", formatTime("16:30", "en")));
});
