import type { components } from "@/generated/api";
import type { IconName } from "@/generated/icons";
import type { Accent } from "@/platform/AppEntry";
import { addDays, hmIn, ymdIn } from "@/platform/dates";
import { serverTimeMillis } from "@/platform/serverTime";
import type { UserMessage } from "@/platform/userMessage";
import type { Entry } from "./journalApi";

export { relativeDay } from "@/platform/dates";

/** Journal's hue (spec §1), one value for the entry, the screen and the card so they cannot drift apart. */
export const JOURNAL_ACCENT: Accent = "indigo";

/** Journal's own error codes (apps/journal/service/api.py) and their same-named strings. */
export const JOURNAL_MESSAGES: Record<string, UserMessage> = {
  journal_not_found: { key: "journal_not_found" },
};

/** The server's mood codes (apps/journal/service/models.py `Mood`), best first, which is also the editor's order (Mood.kt). */
export type Mood = Entry["mood"];
export const MOODS: readonly Mood[] = ["great", "good", "okay", "low", "bad"];

/** The score the trend plots (spec §5.4): great 5 … bad 1. */
export const moodScore = (m: Mood): number => 5 - MOODS.indexOf(m);

/** null for a code this build does not know: the chat card falls back rather than draw another mood. */
export const moodOf = (wire: string): Mood | null => MOODS.find((m) => m === wire) ?? null;

/** The mood's one name: the chip, the trend summary and the chat card's subline all read it. */
export const moodLabelKey = (m: Mood): string => `journal_mood_${m}`;
export const moodHeadingKey = (m: Mood): string => `journal_heading_${m}`;
export const moodIcon = (m: Mood): IconName => `journal_ic_${m}`;

/**
 * A mood's tile fill and glyph (Mood.kt colors): two hues for the good end, the neutral fill for Okay, a hue and the
 * error red for the bad end. Bad's glyph is `text-grouped`, Android's onError: white on dark `--c-red` is ~2.3:1.
 */
const TILE: Record<Mood, string> = {
  great: "bg-accent-green text-white",
  good: "bg-accent-sky text-white",
  okay: "bg-gray-fill text-label",
  low: "bg-accent-orange text-white",
  bad: "bg-red text-grouped",
};
export const moodTileClass = (m: Mood): string => TILE[m];

/**
 * The mood-trend line (spec §5.4): [day of the month, mood score]. A day with several entries plots their average,
 * and a day with none is no point, so the line joins the logged days. By the entry's own day, never when it was
 * written; in day order, whatever order `entries` came in.
 */
export function trendPoints(entries: readonly Entry[]): [number, number][] {
  const byDay = new Map<number, number[]>();
  for (const e of entries) {
    const d = Number(e.day.slice(8, 10));
    byDay.set(d, [...(byDay.get(d) ?? []), moodScore(e.mood)]);
  }
  return [...byDay]
    .map(([d, scores]): [number, number] => [d, scores.reduce((a, b) => a + b, 0) / scores.length])
    .sort((a, b) => a[0] - b[0]);
}

/** The "mostly {mood}" of the trend's screen-reader line: the mood with the most entries, a tie going to the better one. */
export function dominantMood(entries: readonly Entry[]): Mood | null {
  const counts = new Map<Mood, number>();
  for (const e of entries) counts.set(e.mood, (counts.get(e.mood) ?? 0) + 1);
  let best: Mood | null = null;
  let top = 0;
  for (const [m, n] of counts) {
    if (n > top || (n === top && moodScore(m) > moodScore(best!))) [best, top] = [m, n];
  }
  return best;
}

/**
 * When `e` was written ("HH:mm" in `timeZone`), but only if that was on the entry's own day (spec §5.4): a
 * back-dated entry's time is when it was written, not a time on that day. Date.parse reads the "+00:00" form.
 */
export function shownTime(e: Entry, timeZone: string): string | null {
  const ms = serverTimeMillis(e.created_at);
  return ymdIn(ms, timeZone) === e.day ? hmIn(ms, timeZone) : null;
}

/** The whole row as the restore body: Undo puts back exactly what DELETE returned, its times included. */
export const toRestore = (e: Entry): components["schemas"]["EntryRestore"] =>
  ({ text: e.text, mood: e.mood, day: e.day, created_at: e.created_at, updated_at: e.updated_at });

/** What the editor's fields hold, as typed (EntryEditor.kt EntryDraft). `day` is "YYYY-MM-DD". */
export type EntryDraft = { text: string; mood: Mood; day: string };

/** The server's bound (apps/journal/service/models.py `EntryText`), in characters as Python counts them. */
const MAX_TEXT = 5000;

/** A manual entry starts on today and Okay (spec §5.4), so a mood is always picked. */
export const blankDraft = (today: string): EntryDraft => ({ text: "", mood: "okay", day: today });
export const draftOf = (e: Entry): EntryDraft => ({ text: e.text, mood: e.mood, day: e.day });

/** Code points, not UTF-16 units: Python counts an emoji once, where `length` counts it twice. */
export const draftValid = (d: EntryDraft): boolean => {
  const n = [...d.text.trim()].length;
  return n >= 1 && n <= MAX_TEXT;
};

/** Outer whitespace trimmed, as the server trims it; every character inside goes as typed. */
export const draftToInput = (d: EntryDraft): components["schemas"]["EntryIn"] =>
  ({ text: d.text.trim(), mood: d.mood, day: d.day });

/** Every field, so an edit is one PATCH; the server only sets what it is given. */
export const draftToUpdate = (d: EntryDraft): components["schemas"]["EntryUpdate"] => draftToInput(d);

/**
 * What journal.write / journal.update put in their card (apps/journal/service/tools.py `_card`). Display data only:
 * Open navigates by `entryId` and `day`, and nothing is sent back. `cardId` is the platform's id for this card, null
 * on cards stored before it existed.
 */
export type EntryCard = {
  entryId: string; mood: Mood; day: string; excerpt: string; event: "saved" | "updated"; title: string; cardId: string | null;
};

/** Kotlin's LocalDate.parse: an ISO day that is on the calendar (no Feb 30th). */
export const dayOrNull = (s: string | undefined): string | null =>
  s !== undefined && /^\d{4}-\d{2}-\d{2}$/.test(s) && addDays(s, 0) === s ? s : null;

/** null for anything that is not a well-formed Journal card; the caller then draws the default card. */
export function entryCardOf(card: components["schemas"]["ChatCard"]): EntryCard | null {
  const p = card.params ?? {};
  const { entryId, excerpt, event } = p;
  // Strict: a mood a newer server added falls back to DefaultChatCard rather than read as another.
  const mood = p.mood === undefined ? null : moodOf(p.mood);
  const day = dayOrNull(p.day);
  // Strict, like mood: an event this build does not know must not read as "Entry saved".
  if (entryId === undefined || mood === null || day === null || excerpt === undefined
    || (event !== "saved" && event !== "updated")) {
    return null;
  }
  return { entryId, mood, day, excerpt, event, title: card.title, cardId: card.id ?? null };
}

/** One label per tool in service/tools.py; the conformance test checks the pair. */
export function journalToolLabel(tool: string): string | null {
  switch (tool) {
    case "journal.write": return "journal_tool_write";
    case "journal.list": return "journal_tool_list";
    case "journal.update": return "journal_tool_update";
    case "journal.delete": return "journal_tool_delete";
    default: return null;
  }
}
