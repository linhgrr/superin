import { hmIn, instantOf, isoWeekday, ymdIn } from "@/platform/dates";
import type { Reminder, ReminderIn, Repeat } from "./remindersApi";

export type RepeatKind = "once" | "day" | "week" | "month";

/**
 * What the reminder form edits (ReminderDraft.kt). `weekdays` uses the server's numbering, 0 = Monday … 6 = Sunday;
 * `date` ("YYYY-MM-DD") is the day of a one-time reminder and the start of a repeating one; `time` is "HH:mm".
 */
export type ReminderDraft = {
  text: string;
  kind: RepeatKind;
  interval: number;
  weekdays: number[];
  monthDay: number;
  date: string;
  time: string;
};

export type DraftProblem = "empty_text" | "text_too_long" | "in_past" | "no_weekdays";

export const TEXT_MAX = 200;
export const INTERVAL_MAX = 99;

const MINUTE = 60_000;
const HOUR = 3_600_000;

/**
 * A daily repeat from the next whole hour of `nowMs`'s wall clock. Rounded on the instant line, not on date and
 * time separately: 23:30 rolls into tomorrow, and a DST change moves one real hour (01:15 EST on the spring-forward
 * night gives 03:00 EDT), as Kotlin's `truncatedTo(HOURS).plusHours(1)` does. Every zone's offset is a whole
 * number of minutes, so taking the zone's minutes off the floored minute is its hour.
 */
export function newDraft(nowMs: number, timeZone: string): ReminderDraft {
  const next = Math.floor(nowMs / MINUTE) * MINUTE - Number(hmIn(nowMs, timeZone).slice(3)) * MINUTE + HOUR;
  const date = ymdIn(next, timeZone);
  return {
    text: "",
    kind: "day",
    interval: 1,
    weekdays: [isoWeekday(date) - 1],
    monthDay: Number(date.slice(8)),
    date,
    time: hmIn(next, timeZone),
  };
}

/** The first rule the draft breaks, in the order the editor reports them, or null. Length is UTF-16 units, as
 *  Kotlin's `String.length`. */
export function draftProblem(d: ReminderDraft, nowMs: number, timeZone: string): DraftProblem | null {
  const text = d.text.trim();
  if (text === "") return "empty_text";
  if (text.length > TEXT_MAX) return "text_too_long";
  if (d.kind === "once" && instantOf(d.date, d.time, timeZone) <= nowMs) return "in_past";
  if (d.kind === "week" && d.weekdays.length === 0) return "no_weekdays";
  return null;
}

/** The body for create, update and restore. Keys that do not apply to the kind are absent, never null. */
export function draftToInput(d: ReminderDraft, timeZone: string): ReminderIn {
  const text = d.text.trim();
  if (d.kind === "once") return { text, at: new Date(instantOf(d.date, d.time, timeZone)).toISOString() };
  const repeat: Repeat = { every: d.kind, interval: d.interval, time: d.time, start: d.date, tz: timeZone };
  if (d.kind === "week") repeat.weekdays = [...d.weekdays].sort((a, b) => a - b);
  if (d.kind === "month") repeat.month_day = d.monthDay;
  return { text, repeat };
}

/** The draft that edits `r`. A field an older row lacks takes the server's own default: interval 1, the start's
 *  weekday, the start's day of month. */
export function draftFrom(r: Reminder, timeZone: string): ReminderDraft {
  const repeat = r.repeat;
  if (repeat === null) {
    // Kotlin's requireNotNull(r.at): a row with neither is not a reminder the server sends.
    const at = Date.parse(r.at!);
    const date = ymdIn(at, timeZone);
    return {
      text: r.text, kind: "once", interval: 1, weekdays: [], monthDay: 1, date, time: hmIn(at, timeZone),
    };
  }
  const start = repeat.start;
  return {
    text: r.text,
    kind: repeat.every,
    interval: repeat.interval ?? 1,
    weekdays: repeat.weekdays ?? [isoWeekday(start) - 1],
    monthDay: repeat.month_day ?? Number(start.slice(8)),
    date: start,
    time: repeat.time.slice(0, 5), // Kotlin re-formats LocalTime.parse(time) as "HH:mm"
  };
}
