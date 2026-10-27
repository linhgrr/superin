import { expect, test } from "vitest";
import { instantOf } from "@/platform/dates";
import { draftFrom, draftProblem, draftToInput, newDraft, type ReminderDraft } from "./reminderDraft";
import type { Reminder, Repeat } from "./remindersApi";

// ReminderDraftTest.kt

const zone = "Asia/Ho_Chi_Minh";
const at = (day: string, hm: string) => instantOf(day, hm, zone);
const now = at("2026-09-24", "14:15");
const validOnce = (): ReminderDraft => ({ ...newDraft(now, zone), text: "Take pills", kind: "once", date: "2026-09-25", time: "09:00" });
const validDay = (): ReminderDraft => ({ ...newDraft(now, zone), text: "Stretch", kind: "day", time: "07:00" });
const validWeek = (): ReminderDraft => ({ ...newDraft(now, zone), text: "Gym", kind: "week", weekdays: [0] });
const validMonth = (): ReminderDraft => ({ ...newDraft(now, zone), text: "Pay rent", kind: "month", monthDay: 1, time: "09:00" });
const reminderOut = (at: string | null, repeat: Repeat | null): Reminder =>
  ({ id: "1", text: "Shower", at, repeat, next_fire_at: at ?? "2026-09-24T00:00:00Z" });

test("new defaults to a daily repeat starting now, rounded up to the next hour", () => {
  const d = newDraft(now, zone);
  expect(d.kind).toBe("day");
  expect(d.interval).toBe(1);
  expect(d.weekdays).toEqual([3]); // 2026-09-24 is a Thursday
  expect(d.monthDay).toBe(24);
  expect(d.date).toBe("2026-09-24");
  expect(d.time).toBe("15:00");
});

test("new rounds an exact hour up to the next one rather than keeping it", () => {
  expect(newDraft(at("2026-09-24", "14:00"), zone).time).toBe("15:00");
});

test("new at 23h30 rolls the date to tomorrow instead of pairing today's date with midnight", () => {
  const lateNow = at("2026-09-24", "23:30");
  const d = { ...newDraft(lateNow, zone), text: "Take pills", kind: "once" as const };
  expect(d.date).toBe("2026-09-25");
  expect(d.time).toBe("00:00");
  expect(draftProblem(d, lateNow, zone)).toBeNull();
});

test("blank text is a problem even when everything else is valid", () => {
  expect(draftProblem({ ...validOnce(), text: "   " }, now, zone)).toBe("empty_text");
});

test("text over 200 characters is too long", () => {
  expect(draftProblem({ ...validOnce(), text: "a".repeat(201) }, now, zone)).toBe("text_too_long");
});

test("text of exactly 200 characters is not too long", () => {
  expect(draftProblem({ ...validOnce(), text: "a".repeat(200) }, now, zone)).toBeNull();
});

test("a one-shot at or before now is in the past", () => {
  expect(draftProblem({ ...validOnce(), date: "2026-09-24", time: "14:15" }, now, zone)).toBe("in_past");
  expect(draftProblem({ ...validOnce(), date: "2026-09-23", time: "14:15" }, now, zone)).toBe("in_past");
});

test("a one-shot after now is not in the past", () => {
  expect(draftProblem({ ...validOnce(), date: "2026-09-24", time: "15:15" }, now, zone)).toBeNull();
});

test("a weekly repeat with no weekdays chosen is a problem", () => {
  expect(draftProblem({ ...validWeek(), weekdays: [] }, now, zone)).toBe("no_weekdays");
});

test("a valid draft of every kind has no problem", () => {
  expect(draftProblem(validOnce(), now, zone)).toBeNull();
  expect(draftProblem(validDay(), now, zone)).toBeNull();
  expect(draftProblem(validWeek(), now, zone)).toBeNull();
  expect(draftProblem(validMonth(), now, zone)).toBeNull();
});

test("toInput for a one-shot carries the trimmed text and no repeat", () => {
  const d: ReminderDraft = { ...newDraft(now, zone), text: "  Wake up  ", kind: "once", date: "2026-09-25", time: "07:00" };
  const input = draftToInput(d, zone);
  expect(input.text).toBe("Wake up");
  expect(input.repeat ?? null).toBeNull();
  expect(input.at?.endsWith("Z")).toBe(true);
  // 07:00 in Asia/Ho_Chi_Minh (UTC+7, no DST) is 00:00 UTC the same day.
  expect(Date.parse(input.at!)).toBe(Date.parse("2026-09-25T00:00:00Z"));
});

test("toInput for a daily repeat sends every, time, start and tz but no weekdays or month_day", () => {
  const d: ReminderDraft = {
    text: "  Stretch  ", kind: "day", interval: 3, weekdays: [3], monthDay: 24, date: "2026-09-24", time: "07:05", until: null,
  };
  const input = draftToInput(d, zone);
  expect(input.text).toBe("Stretch");
  expect(input.repeat).toEqual({ every: "day", interval: 3, time: "07:05", start: "2026-09-24", tz: "Asia/Ho_Chi_Minh" });
});

test("toInput for a weekly repeat sends sorted weekdays and no month_day", () => {
  const repeat = draftToInput({ ...validWeek(), weekdays: [3, 1] }, zone).repeat!;
  expect(repeat.every).toBe("week");
  expect(repeat.weekdays).toEqual([1, 3]);
  expect(repeat.month_day ?? null).toBeNull();
});

test("toInput for a monthly repeat sends month_day and no weekdays", () => {
  const repeat = draftToInput({ ...validMonth(), monthDay: 15 }, zone).repeat!;
  expect(repeat.every).toBe("month");
  expect(repeat.month_day).toBe(15);
  expect(repeat.weekdays ?? null).toBeNull();
});

test("from round-trips a one-shot reminder's instant through toInput", () => {
  const instant = "2026-09-25T00:00:00Z";
  const out = reminderOut(instant, null);
  const roundTripped = draftToInput(draftFrom(out, zone), zone);
  expect(roundTripped.text).toBe(out.text);
  expect(roundTripped.repeat ?? null).toBeNull();
  expect(Date.parse(roundTripped.at!)).toBe(Date.parse(instant));
});

test("from round-trips a daily repeat through toInput", () => {
  const repeat: Repeat = { every: "day", time: "07:00", start: "2026-09-24", tz: zone, interval: 3 };
  expect(draftToInput(draftFrom(reminderOut(null, repeat), zone), zone).repeat).toEqual(repeat);
});

test("from round-trips a weekly repeat through toInput", () => {
  const repeat: Repeat = { every: "week", time: "18:30", start: "2026-09-24", tz: zone, interval: 2, weekdays: [0, 2] };
  expect(draftToInput(draftFrom(reminderOut(null, repeat), zone), zone).repeat).toEqual(repeat);
});

test("from round-trips a monthly repeat through toInput", () => {
  const repeat: Repeat = { every: "month", time: "09:00", start: "2026-09-24", tz: zone, interval: 1, month_day: 15 };
  expect(draftToInput(draftFrom(reminderOut(null, repeat), zone), zone).repeat).toEqual(repeat);
});

test("from defaults a missing interval and weekdays to the server's own defaults", () => {
  // An older row may lack interval; the generated type says it is required, hence the cast.
  const r = { id: "r1", text: "Gym", at: null, next_fire_at: "2026-09-28T00:00:00Z",
    repeat: { every: "week", time: "07:00", start: "2026-09-21", tz: zone, weekdays: null } } as unknown as Reminder;
  const d = draftFrom(r, zone);
  expect(d.interval).toBe(1);
  expect(d.weekdays).toEqual([0]);
});

test("a new draft has no end", () => {
  expect(newDraft(now, zone).until).toBeNull();
});

test("from round-trips a repeat's end through toInput", () => {
  const repeat: Repeat = { every: "day", time: "07:00", start: "2026-09-24", tz: zone, interval: 1, until: "2026-10-31" };
  const d = draftFrom(reminderOut(null, repeat), zone);
  expect(d.until).toBe("2026-10-31");
  expect(draftToInput(d, zone).repeat).toEqual(repeat);
});

test("a repeat with no end sends no until, and a one-shot reads back with none", () => {
  expect("until" in draftToInput(validDay(), zone).repeat!).toBe(false);
  expect(draftFrom(reminderOut("2026-09-25T00:00:00Z", null), zone).until).toBeNull();
});

test("a one-shot keeps its end in the draft but never sends it", () => {
  const input = draftToInput({ ...validOnce(), until: "2026-10-31" }, zone);
  expect(input.repeat ?? null).toBeNull();
  expect(JSON.stringify(input)).not.toContain("until");
});

test("an end before the start is a problem, on the start day is not", () => {
  expect(draftProblem({ ...validDay(), date: "2026-09-24", until: "2026-09-23" }, now, zone)).toBe("ends_before_start");
  expect(draftProblem({ ...validDay(), date: "2026-09-24", until: "2026-09-24" }, now, zone)).toBeNull();
});

test("a one-shot's kept end is never a problem", () => {
  expect(draftProblem({ ...validOnce(), until: "2026-09-01" }, now, zone)).toBeNull();
});

test("an end before the start is reported after the missing weekdays", () => {
  const d: ReminderDraft = { ...validWeek(), weekdays: [], date: "2026-09-24", until: "2026-09-23" };
  expect(draftProblem(d, now, zone)).toBe("no_weekdays");
});

// Web-only: the limit counts UTF-16 units, as Kotlin's String.length does, so an emoji counts twice.
test("the 200 limit counts UTF-16 units, as Kotlin's String length does", () => {
  expect(draftProblem({ ...validOnce(), text: "🔔".repeat(100) }, now, zone)).toBeNull();
  expect(draftProblem({ ...validOnce(), text: `${"🔔".repeat(100)}a` }, now, zone)).toBe("text_too_long");
});

// Web-only: across a daylight-saving change, in a zone that has one.
const ny = "America/New_York";

test("new on the spring-forward night moves one real hour on, past the missing hour", () => {
  const d = newDraft(instantOf("2026-03-08", "01:15", ny), ny);
  expect([d.date, d.time]).toEqual(["2026-03-08", "03:00"]);
});

test("new in the repeated fall-back hour moves one real hour on, as java time does", () => {
  // 01:30 EDT, the first one: an hour on from 01:00 EDT is 01:00 EST.
  const d = newDraft(Date.UTC(2026, 10, 1, 5, 30), ny);
  expect([d.date, d.time]).toEqual(["2026-11-01", "01:00"]);
  expect(newDraft(Date.UTC(2026, 10, 1, 6, 30), ny).time).toBe("02:00"); // 01:30 EST, the second one
});

test("a one-shot either side of a New York DST change sends its own wall time's instant", () => {
  const once = (date: string): ReminderDraft => ({ ...validOnce(), date, time: "09:00" });
  expect(draftToInput(once("2026-03-07"), ny).at).toBe("2026-03-07T14:00:00.000Z"); // EST
  expect(draftToInput(once("2026-03-08"), ny).at).toBe("2026-03-08T13:00:00.000Z"); // EDT
  expect(draftToInput(once("2026-11-01"), ny).at).toBe("2026-11-01T14:00:00.000Z"); // EST again
});

test("a one-shot later on the spring-forward day is not in the past, an earlier one is", () => {
  const before = instantOf("2026-03-08", "01:45", ny);
  expect(draftProblem({ ...validOnce(), date: "2026-03-08", time: "03:00" }, before, ny)).toBeNull();
  expect(draftProblem({ ...validOnce(), date: "2026-03-08", time: "01:30" }, before, ny)).toBe("in_past");
});

test("a one-shot inside the spring-forward gap fires after it, as java time does", () => {
  const gap: ReminderDraft = { ...validOnce(), date: "2026-03-08", time: "02:30" };
  expect(draftToInput(gap, ny).at).toBe("2026-03-08T07:30:00.000Z");
  expect(draftProblem(gap, instantOf("2026-03-08", "01:45", ny), ny)).toBeNull();
});

test("from reads a New York one-shot back to its wall time on each side of the change", () => {
  expect(draftFrom(reminderOut("2026-03-07T14:00:00Z", null), ny)).toMatchObject({ date: "2026-03-07", time: "09:00" });
  expect(draftFrom(reminderOut("2026-03-08T13:00:00Z", null), ny)).toMatchObject({ date: "2026-03-08", time: "09:00" });
});

test("a repeat's time is the wall time, sent as is, never shifted by the change", () => {
  const repeat: Repeat = { every: "day", time: "09:00", start: "2026-03-07", tz: ny, interval: 1 };
  expect(draftToInput(draftFrom(reminderOut(null, repeat), ny), ny).repeat).toEqual(repeat);
});
