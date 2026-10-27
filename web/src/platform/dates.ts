import type { Locale } from "./i18n";

// Calendar days are "YYYY-MM-DD", months "YYYY-MM", wall times "HH:mm", instants epoch ms.
// Never `new Date("YYYY-MM-DD")`: date-only math goes through Date.UTC on parsed parts.

export const deviceTimeZone = (): string => Intl.DateTimeFormat().resolvedOptions().timeZone;

const MINUTE = 60_000;
const DAY = 86_400_000;

const utcOf = (ymd: string): number => {
  const [y, m, d] = ymd.split("-").map(Number);
  return Date.UTC(y, m - 1, d);
};
const ymdOfUtc = (ms: number): string => new Date(ms).toISOString().slice(0, 10);

/** The zone's wall clock at `ms`, as the same fields read in UTC. */
function zonedParts(ms: number, timeZone: string) {
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone, year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23",
  }).formatToParts(ms);
  const get = (type: string) => parts.find((p) => p.type === type)?.value ?? "";
  return { y: get("year"), mo: get("month"), d: get("day"), h: get("hour"), mi: get("minute") };
}

export function ymdIn(ms: number, timeZone: string): string {
  const p = zonedParts(ms, timeZone);
  return `${p.y}-${p.mo}-${p.d}`;
}

export function hmIn(ms: number, timeZone: string): string {
  const p = zonedParts(ms, timeZone);
  return `${p.h}:${p.mi}`;
}

/** Epoch ms of the wall time `ymd` `hm` in `timeZone`, resolved as java.time's `ZonedDateTime.of`: an overlap
 *  takes the earlier offset, a gap moves later by its length. Both are the offset in force before the change,
 *  so that goes first; a wall time it does not read back lies past the change, so the offset after is next. */
export function instantOf(ymd: string, hm: string, timeZone: string): number {
  const [h, mi] = hm.split(":").map(Number);
  const wall = utcOf(ymd) + h * 3_600_000 + mi * MINUTE;
  const offsetAt = (ms: number) => {
    const p = zonedParts(ms, timeZone);
    return utcOf(`${p.y}-${p.mo}-${p.d}`) + Number(p.h) * 3_600_000 + Number(p.mi) * MINUTE - Math.floor(ms / MINUTE) * MINUTE;
  };
  const readsBack = (ms: number) => ms + offsetAt(ms) === wall;
  const before = wall - offsetAt(wall - DAY);
  if (readsBack(before)) return before;
  const after = wall - offsetAt(wall + DAY);
  return readsBack(after) ? after : before; // neither reads back: a gap, which java.time moves later
}

/**
 * The next whole hour of `ms`'s wall clock in `timeZone`. Rounded on the instant line, not on date and time
 * separately: 23:30 rolls into tomorrow, and a DST change moves one real hour (01:15 EST on the spring-forward night
 * gives 03:00 EDT; the repeated fall-back hour never yields a time already past), as Kotlin's
 * `truncatedTo(HOURS).plusHours(1)` does. Every zone's offset is a whole number of minutes, so taking the zone's
 * minutes off the floored minute is its hour, and a whole UTC hour is a half hour in +05:30.
 */
export const nextWholeHour = (ms: number, timeZone: string): number =>
  Math.floor(ms / MINUTE) * MINUTE - Number(hmIn(ms, timeZone).slice(3)) * MINUTE + 3_600_000;

export const addDays = (ymd: string, n: number): string => ymdOfUtc(utcOf(ymd) + n * DAY);
/** Kotlin's LocalDate.parse: an ISO day that is on the calendar (no Feb 30th), else null. */
export const dayOrNull = (s: string | undefined): string | null =>
  s !== undefined && /^\d{4}-\d{2}-\d{2}$/.test(s) && addDays(s, 0) === s ? s : null;
export const daysBetween = (from: string, to: string): number => Math.round((utcOf(to) - utcOf(from)) / DAY);
/** 1 Monday … 7 Sunday. */
export const isoWeekday = (ymd: string): number => new Date(utcOf(ymd)).getUTCDay() || 7;
export const monthOf = (ymd: string): string => ymd.slice(0, 7);

export function addMonths(ym: string, n: number): string {
  const [y, m] = ym.split("-").map(Number);
  return ymdOfUtc(Date.UTC(y, m - 1 + n, 1)).slice(0, 7);
}

export function daysInMonth(ym: string): number {
  const [y, m] = ym.split("-").map(Number);
  return new Date(Date.UTC(y, m, 0)).getUTCDate();
}

export type RelativeDay = "today" | "yesterday" | "other";
export const relativeDay = (day: string, today: string): RelativeDay =>
  day === today ? "today" : day === addDays(today, -1) ? "yesterday" : "other";

export const firstDayOfWeek = (locale: Locale): 1 | 7 => (locale === "vi" ? 1 : 7);

/** A day or month formatted in UTC so the device zone cannot shift it. */
const inUtc = (ms: number, locale: Locale, o: Intl.DateTimeFormatOptions) =>
  new Intl.DateTimeFormat(locale, { ...o, timeZone: "UTC" }).format(ms);
const titled = (s: string, locale: Locale) => s.charAt(0).toLocaleUpperCase(locale) + s.slice(1);

export const formatDate = (ymd: string, locale: Locale): string => inUtc(utcOf(ymd), locale, { dateStyle: "medium" });

export function formatTime(hm: string, locale: Locale): string {
  const [h, mi] = hm.split(":").map(Number);
  return inUtc(Date.UTC(1970, 0, 1, h, mi), locale, { timeStyle: "short" });
}

export const formatDateTime = (ms: number, locale: string, timeZone?: string): string =>
  new Intl.DateTimeFormat(locale, { dateStyle: "medium", timeStyle: "short", timeZone }).format(ms);

/**
 * Android's DateUtils.formatDateTime(SHOW_DATE | SHOW_TIME | ABBREV_MONTH): "Oct 21, 9:30 AM", with the year
 * only when it is not `now`'s year in the zone. A deadline's form; `formatDateTime` always prints the year.
 */
export function formatDateTimeAbbrev(ms: number, now: number, locale: string, timeZone: string): string {
  const year = yearUnlessCurrent(ms, now, timeZone);
  return new Intl.DateTimeFormat(locale, { month: "short", day: "numeric", year, hour: "numeric", minute: "2-digit", timeZone }).format(ms);
}

/** formatDateTimeAbbrev without the time, DateUtils.formatDateTime(SHOW_DATE | ABBREV_ALL): "Oct 21", or "Oct 21, 2025". */
export const formatDateAbbrev = (ms: number, now: number, locale: string, timeZone: string): string =>
  new Intl.DateTimeFormat(locale, { month: "short", day: "numeric", year: yearUnlessCurrent(ms, now, timeZone), timeZone }).format(ms);

/** DateUtils' year rule: shown only when it is not `now`'s year in the zone. */
const yearUnlessCurrent = (ms: number, now: number, timeZone: string) =>
  ymdIn(ms, timeZone).slice(0, 4) === ymdIn(now, timeZone).slice(0, 4) ? undefined : "numeric";

export const monthYearLabel = (ym: string, locale: Locale): string =>
  titled(inUtc(utcOf(`${ym}-01`), locale, { month: "long", year: "numeric" }), locale);

export const monthName = (ym: string, locale: Locale): string =>
  titled(inUtc(utcOf(`${ym}-01`), locale, { month: "long" }), locale);

export const weekdayName = (isoDay: number, locale: Locale, style: "short" | "narrow"): string =>
  inUtc(utcOf(addDays("2026-10-05", isoDay - 1)), locale, { weekday: style });

/** A picked day above `max` becomes `max` (ISO strings compare as dates). */
export const clampDay = (day: string, max: string): string => (day > max ? max : day);

/** A native date input's value: a day outside `min`..`max` becomes the nearer bound, and its Clear ("") is null. */
export function pickedDay(value: string, min?: string, max?: string): string | null {
  if (!value) return null;
  const floored = min && value < min ? min : value;
  return max ? clampDay(floored, max) : floored;
}

/** A calendar day, short: "Oct 31" / "31 thg 10" in `today`'s year, "Oct 31, 2027" in another. No zone: a day is a day. */
export const formatDayAbbrev = (ymd: string, today: string, locale: Locale): string =>
  inUtc(utcOf(ymd), locale, { month: "short", day: "numeric", year: ymd.slice(0, 4) === today.slice(0, 4) ? undefined : "numeric" });

// Moved from shell/chat/presentation.ts.

/** Days since the epoch of the calendar day `ms` falls on in `timeZone`. */
export function dayNumber(ms: number, timeZone: string | undefined): number {
  const ymd = new Intl.DateTimeFormat("en-CA", { timeZone, year: "numeric", month: "2-digit", day: "2-digit" }).format(ms);
  const [y, m, d] = ymd.split("-").map(Number);
  return Date.UTC(y, m - 1, d) / DAY;
}

/** Java's LocalDate.dayOfYear for `now` in `timeZone`: 1 on January 1st. */
export function dayOfYear(now: number, timeZone: string): number {
  const day = dayNumber(now, timeZone);
  return day - Date.UTC(new Date(day * DAY).getUTCFullYear(), 0, 1) / DAY + 1;
}

/**
 * "Today, 12:32 PM" (relativeTimeOf in ChatChrome.kt): the day said relative to `now` within a week
 * either way, an absolute date past that, always with the time.
 */
export function relativeTimeOf(at: number, now: number, locale: string, timeZone?: string): string {
  const days = dayNumber(at, timeZone) - dayNumber(now, timeZone);
  if (Math.abs(days) >= 7) {
    return formatDateTime(at, locale, timeZone);
  }
  const day = new Intl.RelativeTimeFormat(locale, { numeric: "auto" }).format(days, "day");
  const time = new Intl.DateTimeFormat(locale, { timeStyle: "short", timeZone }).format(at);
  return `${day.charAt(0).toLocaleUpperCase(locale)}${day.slice(1)}, ${time}`;
}
