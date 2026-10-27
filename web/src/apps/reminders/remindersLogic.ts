import type { components } from "@/generated/api";
import type { Accent, AppNotification } from "@/platform/AppEntry";
import { dayOrNull, daysBetween, formatDateAbbrev, formatDateTime, formatDayAbbrev, formatTime, hmIn, weekdayName, ymdIn } from "@/platform/dates";
import type { Locale, Translator } from "@/platform/i18n";
import { intOrNull } from "@/platform/numbers";
import type { UserMessage } from "@/platform/userMessage";
import type { Reminder, Repeat } from "./remindersApi";

/** Reminders' hue, one value for the entry, the screen and the card so they cannot drift apart. */
export const REMINDERS_ACCENT: Accent = "teal";

/** Reminders' own error codes and their same-named strings; the platform never learns them. */
export const REMINDERS_MESSAGES: Record<string, UserMessage> = { reminders_not_found: { key: "reminders_not_found" } };

/** The repeat in words, from its fields alone: what both the list row and the chat card show.
 *  "Every 2 weeks on Mon, Wed at 7:00 AM", and " until Oct 31" for a repeat that ends (`until`, its last day);
 *  `today` decides whether that end names its year. `weekdays` are 0 = Monday … 6 = Sunday. */
export function repeatSummary(
  t: Translator,
  every: Repeat["every"],
  interval: number,
  weekdays: readonly number[],
  monthDay: number | null | undefined,
  time: string,
  until: string | null | undefined,
  today: string,
): string {
  const base = repeatBase(t, every, interval, weekdays, monthDay, time);
  return until ? t.t("reminders_repeat_until", base, formatDayAbbrev(until, today, t.locale)) : base;
}

function repeatBase(
  t: Translator,
  every: Repeat["every"],
  n: number,
  weekdays: readonly number[],
  monthDay: number | null | undefined,
  time: string,
): string {
  const at = formatTime(time, t.locale);
  switch (every) {
    case "day":
      return n === 1 ? t.t("reminders_every_day", at) : t.t("reminders_every_n_days", n, at);
    case "week": {
      const days = weekdays.map((d) => weekdayName(d + 1, t.locale, "short")).join(", ");
      return n === 1 ? t.t("reminders_every_week", days, at) : t.t("reminders_every_n_weeks", n, days, at);
    }
    case "month": {
      const day = monthDay ?? 1;
      return n === 1 ? t.t("reminders_every_month", day, at) : t.t("reminders_every_n_months", n, day, at);
    }
  }
}

/** One localized line for the list row: the repeat in words, or "Once · <next fire>". `today` ("YYYY-MM-DD") decides
 *  whether a repeat's end names its year. */
export function reminderSummary(r: Reminder, t: Translator, timeZone: string, today: string): string {
  const repeat = r.repeat;
  if (repeat === null) return t.t("reminders_once", nextFireText(r, t.locale, timeZone));
  return repeatSummary(t, repeat.every, repeat.interval ?? 1, repeat.weekdays ?? [], repeat.month_day, repeat.time, repeat.until, today);
}

/** The next fire as a local date-time in `timeZone`, the year always shown: "Sep 25, 2026, 7:00 AM". */
export const nextFireText = (r: Reminder, locale: Locale, timeZone: string): string =>
  formatDateTime(Date.parse(r.next_fire_at), locale, timeZone);

/** By next fire, a copy; ties keep their order. */
export const soonestFirst = (rs: readonly Reminder[]): Reminder[] =>
  [...rs].sort((a, b) => Date.parse(a.next_fire_at) - Date.parse(b.next_fire_at));

/** What reminders.add puts in its card (apps/reminders/service/tools.py `_card`). */
export type ReminderCard = {
  reminderId: string;
  text: string;
  nextFireAt: number;
  /** `until` is the repeat's last day, "YYYY-MM-DD", or null for no end (and on cards stored before the param). */
  repeat: { every: Repeat["every"]; interval: number; weekdays: number[]; monthDay: number | null; time: string; until: string | null } | null;
  /** A new reminder or a changed one; a card stored before the param existed, or with an unknown one, reads as added. */
  event: "added" | "updated";
  /** The platform's id for this one card; null on cards stored before it existed. */
  cardId: string | null;
};

/** Each reminder card event's headline (RemindersChatCard.kt). */
export const REMINDER_CARD_EVENT_KEYS: Readonly<Record<ReminderCard["event"], string>> = {
  added: "reminders_card_set",
  updated: "reminders_card_updated",
};

const EVERY: readonly Repeat["every"][] = ["day", "week", "month"];

/** null when the card lacks its reminder id or next fire: it is not Reminders' to draw. A repeat whose kind is
 *  unknown or whose time is missing is dropped, not the card. */
export function reminderCardOf(card: components["schemas"]["ChatCard"]): ReminderCard | null {
  const params = card.params ?? {};
  const reminderId = params.reminderId;
  const nextFireAt = intOrNull(params.nextFireAt);
  if (reminderId === undefined || nextFireAt === null) return null;
  const every = EVERY.find((e) => e === params.every);
  const repeat = every === undefined || params.time === undefined ? null : {
    every,
    interval: intOrNull(params.interval) ?? 1,
    weekdays: (params.weekdays?.split(",") ?? []).map((d) => intOrNull(d)).filter((d) => d !== null),
    monthDay: intOrNull(params.monthDay),
    time: params.time,
    // An end that does not parse is dropped, not the card: the repeat line still reads true.
    until: dayOrNull(params.until),
  };
  const event = params.event === "updated" ? "updated" : "added";
  return { reminderId, text: card.title, nextFireAt, repeat, event, cardId: card.id ?? null };
}

const WEEK = 7 * 86_400_000;

/**
 * The card's "Tomorrow · 4:30 PM" (RemindersChatCard.kt): the day relative to `now` (DateUtils' day resolution, so
 * "Today", "Tomorrow", "In 3 days"), then the time. A week of time or more out, or a moment already past (a card
 * reopened from history), reads as its date, the year only when it is not this one, not as "3 days ago" under a
 * label that says it is next.
 */
export function cardWhen(nextFireAt: number, now: number, { t, locale }: Translator, timeZone: string): string {
  let when: string;
  if (nextFireAt < now || nextFireAt - now >= WEEK) when = formatDateAbbrev(nextFireAt, now, locale, timeZone);
  else {
    const days = daysBetween(ymdIn(now, timeZone), ymdIn(nextFireAt, timeZone));
    const relative = new Intl.RelativeTimeFormat(locale, { numeric: "auto" }).format(days, "day");
    when = relative.charAt(0).toLocaleUpperCase(locale) + relative.slice(1);
  }
  return t("reminders_card_when", when, formatTime(hmIn(nextFireAt, timeZone), locale));
}

/** Per card (RemindersChatCard.kt:131); a card stored before ids existed falls back to its reminder. */
export const reminderCardKey = (c: ReminderCard): string => `reminders-card:${c.cardId ?? c.reminderId}`;

export function remindersToolLabel(tool: string): string | null {
  switch (tool) {
    case "reminders.add": return "reminders_tool_add";
    case "reminders.list": return "reminders_tool_list";
    case "reminders.update": return "reminders_tool_update";
    case "reminders.delete": return "reminders_tool_delete";
    default: return null;
  }
}

/** A `reminder` push: the user's own words as the body (the backend wrote no sentence), no route params. */
export function remindersNotification(data: Readonly<Record<string, string>>): AppNotification | null {
  if (data.type !== "reminder") return null;
  const text = data.text;
  if (text === undefined) return null;
  return { titleKey: "reminders_push_title", bodyKey: "reminders_push_body", bodyArgs: [text], params: {} };
}
