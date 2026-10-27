import { expect, test } from "vitest";
import {
  addDays, addMonths, clampDay, dayOrNull, daysBetween, daysInMonth, firstDayOfWeek, formatDate, formatDateAbbrev, formatDayAbbrev, formatDateTimeAbbrev, formatTime, hmIn, instantOf, isoWeekday,
  monthName, monthOf, monthYearLabel, nextWholeHour, pickedDay, relativeDay, weekdayName, ymdIn,
} from "./dates";

const sp = (s: string) => s.replace(/\s/g, " ");

test("a wall day and time are read in the zone, not in UTC", () => {
  const ms = Date.UTC(2026, 9, 19, 18, 0); // 01:00 on the 20th in Ho Chi Minh City
  expect(ymdIn(ms, "Asia/Ho_Chi_Minh")).toBe("2026-10-20");
  expect(hmIn(ms, "Asia/Ho_Chi_Minh")).toBe("01:00");
  expect(ymdIn(ms, "UTC")).toBe("2026-10-19");
});

test("a wall time in a zone is the instant it names", () => {
  expect(instantOf("2026-10-20", "09:00", "Asia/Ho_Chi_Minh")).toBe(Date.UTC(2026, 9, 20, 2, 0));
  expect(instantOf("2026-07-01", "09:30", "America/New_York")).toBe(Date.UTC(2026, 6, 1, 13, 30));
  expect(ymdIn(instantOf("2026-12-31", "23:59", "Asia/Ho_Chi_Minh"), "Asia/Ho_Chi_Minh")).toBe("2026-12-31");
});

test("daylight saving resolves as java.time does: an overlap takes the earlier offset, a gap moves later", () => {
  expect(instantOf("2026-11-01", "01:30", "America/New_York")).toBe(Date.UTC(2026, 10, 1, 5, 30)); // EDT, first 01:30
  expect(instantOf("2026-11-01", "02:30", "America/New_York")).toBe(Date.UTC(2026, 10, 1, 7, 30)); // EST
  expect(instantOf("2026-03-08", "03:00", "America/New_York")).toBe(Date.UTC(2026, 2, 8, 7, 0));
  expect(instantOf("2026-03-08", "02:30", "America/New_York")).toBe(Date.UTC(2026, 2, 8, 7, 30)); // 03:30 EDT
  expect(instantOf("2026-10-25", "02:30", "Europe/Berlin")).toBe(Date.UTC(2026, 9, 25, 0, 30)); // CEST, first 02:30
  expect(instantOf("2026-03-29", "02:30", "Europe/Berlin")).toBe(Date.UTC(2026, 2, 29, 1, 30)); // 03:30 CEST
});

test("the next whole hour is the zone's, rounded on the instant line", () => {
  expect(nextWholeHour(Date.UTC(2026, 9, 20, 2, 15, 30), "Asia/Ho_Chi_Minh")).toBe(Date.UTC(2026, 9, 20, 3, 0));
  expect(nextWholeHour(Date.UTC(2026, 9, 20, 3, 45), "Asia/Kolkata")).toBe(Date.UTC(2026, 9, 20, 4, 30)); // 09:15 -> 10:00 IST
  expect(ymdIn(nextWholeHour(Date.UTC(2026, 9, 20, 16, 30), "Asia/Ho_Chi_Minh"), "Asia/Ho_Chi_Minh")).toBe("2026-10-21");
  expect(nextWholeHour(Date.UTC(2026, 2, 8, 6, 15), "America/New_York")).toBe(Date.UTC(2026, 2, 8, 7, 0)); // 01:15 EST -> 03:00 EDT
  expect(nextWholeHour(Date.UTC(2026, 10, 1, 5, 30), "America/New_York")).toBe(Date.UTC(2026, 10, 1, 6, 0)); // 01:30 EDT -> 01:00 EST
  expect(nextWholeHour(Date.UTC(2026, 10, 1, 6, 30), "America/New_York")).toBe(Date.UTC(2026, 10, 1, 7, 0)); // 01:30 EST -> 02:00 EST
});

test("a day parses as Kotlin's LocalDate.parse: ISO and on the calendar", () => {
  expect(dayOrNull("2026-10-05")).toBe("2026-10-05");
  expect(dayOrNull("2028-02-29")).toBe("2028-02-29");
  for (const bad of [undefined, "", "2026-02-30", "2026-13-01", "2026-1-05", "2026-10-05T00:00", "05/10/2026"]) expect(dayOrNull(bad)).toBeNull();
});

test("calendar arithmetic crosses months and years", () => {
  expect(addDays("2026-10-31", 1)).toBe("2026-11-01");
  expect(addDays("2026-03-01", -1)).toBe("2026-02-28");
  expect(daysBetween("2026-10-01", "2026-10-06")).toBe(5);
  expect(isoWeekday("2026-10-05")).toBe(1);
  expect(isoWeekday("2026-10-04")).toBe(7);
  expect(monthOf("2026-10-05")).toBe("2026-10");
  expect(addMonths("2026-01", -1)).toBe("2025-12");
  expect(addMonths("2026-12", 1)).toBe("2027-01");
  expect(daysInMonth("2026-02")).toBe(28);
  expect(daysInMonth("2028-02")).toBe(29);
});

// ExpenseFormatTest / JournalFormatTest "relative day"
test("relative day", () => {
  expect(relativeDay("2026-10-05", "2026-10-05")).toBe("today");
  expect(relativeDay("2026-10-04", "2026-10-05")).toBe("yesterday");
  expect(relativeDay("2026-10-03", "2026-10-05")).toBe("other");
  expect(relativeDay("2026-10-06", "2026-10-05")).toBe("other");
});

// MonthSwitcherTest
test("the label reads the Vietnamese way", () => {
  expect(monthYearLabel("2026-10", "vi")).toBe("Tháng 10 năm 2026");
});

test("the label reads the English way", () => {
  expect(monthYearLabel("2026-10", "en")).toBe("October 2026");
});

test("dates, times, month names and weekdays follow the app language", () => {
  expect(sp(formatDate("2026-10-05", "en"))).toBe("Oct 5, 2026");
  expect(sp(formatDate("2026-10-05", "vi"))).toBe("5 thg 10, 2026");
  expect(sp(formatTime("14:30", "en"))).toBe("2:30 PM");
  expect(formatTime("14:30", "vi")).toBe("14:30");
  expect(monthName("2026-10", "en")).toBe("October");
  expect(monthName("2026-10", "vi")).toBe("Tháng 10");
  expect(weekdayName(1, "en", "short")).toBe("Mon");
  expect(weekdayName(7, "en", "narrow")).toBe("S");
  expect(firstDayOfWeek("vi")).toBe(1);
  expect(firstDayOfWeek("en")).toBe(7);
});

test("a picked day never passes the latest allowed one", () => {
  expect(clampDay("2026-10-06", "2026-10-05")).toBe("2026-10-05");
  expect(clampDay("2026-10-04", "2026-10-05")).toBe("2026-10-04");
});

test("a native date input's value becomes the nearer bound outside min..max, and its Clear becomes null", () => {
  expect(pickedDay("2026-10-03", "2026-10-04", "2026-10-06")).toBe("2026-10-04");
  expect(pickedDay("2026-10-07", "2026-10-04", "2026-10-06")).toBe("2026-10-06");
  expect(pickedDay("2026-10-05", "2026-10-04", "2026-10-06")).toBe("2026-10-05");
  expect(pickedDay("2026-10-05")).toBe("2026-10-05");
  expect(pickedDay("", "2026-10-04")).toBeNull();
});

// A calendar day, so no zone: Reminders' "until Oct 31", the year only when it is not today's.
test("an abbreviated day drops the year only when it is today's year", () => {
  expect(formatDayAbbrev("2026-10-31", "2026-01-01", "en")).toBe("Oct 31");
  expect(formatDayAbbrev("2027-01-02", "2026-12-31", "en")).toBe("Jan 2, 2027");
  expect(formatDayAbbrev("2026-10-31", "2026-01-01", "vi")).toBe("31 thg 10");
});

// Android's DateUtils.formatDateTime(SHOW_DATE | SHOW_TIME | ABBREV_MONTH): the year only when it is not this one.
test("an abbreviated date and time drops the year only when it is the current one, in the zone", () => {
  const now = Date.UTC(2026, 9, 20, 5);
  expect(formatDateTimeAbbrev(Date.UTC(2026, 9, 21, 2, 30), now, "en", "Asia/Ho_Chi_Minh")).toBe("Oct 21, 9:30 AM");
  expect(formatDateTimeAbbrev(Date.UTC(2000, 0, 2, 3, 4), now, "en", "UTC")).toBe("Jan 2, 2000, 3:04 AM");
  // 2026-12-31T20:00Z is already 2027 in Ho Chi Minh City: a year that is not the current one there.
  expect(formatDateTimeAbbrev(Date.UTC(2026, 11, 31, 20), now, "en", "Asia/Ho_Chi_Minh")).toBe("Jan 1, 2027, 3:00 AM");
});
// Android's DateUtils.formatDateTime(SHOW_DATE | ABBREV_ALL): the same year rule, no time.
test("an abbreviated date drops the year only when it is the current one, in the zone", () => {
  const now = Date.UTC(2026, 9, 20, 5);
  expect(formatDateAbbrev(Date.UTC(2026, 9, 17, 2, 30), now, "en", "Asia/Ho_Chi_Minh")).toBe("Oct 17");
  expect(formatDateAbbrev(Date.UTC(2025, 9, 17, 2, 30), now, "en", "Asia/Ho_Chi_Minh")).toBe("Oct 17, 2025");
  expect(formatDateAbbrev(Date.UTC(2026, 11, 31, 20), now, "en", "Asia/Ho_Chi_Minh")).toBe("Jan 1, 2027");
});
