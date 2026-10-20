import { expect, test } from "vitest";
import type { components } from "@/generated/api";
import { addDays, clampDay } from "@/platform/dates";
import type { Entry } from "./journalApi";
import {
  blankDraft, dominantMood, draftOf, draftToInput, draftToUpdate, draftValid, entryCardOf, MOODS, moodOf, moodScore, relativeDay,
  shownTime, toRestore, trendPoints, type EntryCard,
} from "./journalLogic";

const entry = (day: string, mood: Entry["mood"], created_at = `${day}T09:00:00Z`): Entry =>
  ({ id: `${day}-${mood}`, text: "x", mood, day, created_at, updated_at: created_at });
const day = "2026-10-05";

// JournalFormatTest.kt
test("trendPoints averages one day's entries and skips days with none, in day order", () => {
  const entries = [entry("2026-10-09", "bad"), entry("2026-10-05", "great"), entry("2026-10-05", "low"), entry("2026-10-01", "okay")];
  expect(trendPoints(entries)).toEqual([[1, 3], [5, 3.5], [9, 1]]);
});
test("trendPoints plots by the entry's day, not the UTC date it was written", () => {
  expect(trendPoints([entry("2026-10-01", "great", "2026-09-30T17:30:00Z")])).toEqual([[1, 5]]);
});
test("a month with no entries has no points", () => {
  expect(trendPoints([])).toEqual([]);
});
test("dominantMood is the most frequent mood, a tie goes to the better one, and none without entries", () => {
  expect(dominantMood([entry("2026-10-01", "low"), entry("2026-10-02", "low"), entry("2026-10-03", "great")])).toBe("low");
  expect(dominantMood([entry("2026-10-01", "low"), entry("2026-10-02", "good")])).toBe("good");
  expect(dominantMood([])).toBeNull();
});
test("shownTime is the local time only when the entry was written on its own day", () => {
  const lateNight = entry("2026-10-06", "okay", "2026-10-05T17:30:00Z");
  expect(shownTime(lateNight, "Asia/Ho_Chi_Minh")).toBe("00:30");
  expect(shownTime(lateNight, "UTC")).toBeNull();
  expect(shownTime(entry("2026-10-02", "okay", "2026-10-05T08:00:00Z"), "Asia/Ho_Chi_Minh")).toBeNull();
});
test("shownTime reads the +00 00 offset form that Instant parse refuses on API 26", () => {
  expect(shownTime(entry("2026-10-05", "good", "2026-10-05T09:40:00+00:00"), "UTC")).toBe("09:40");
});
test("relative day", () => {
  expect(relativeDay(day, day)).toBe("today");
  expect(relativeDay(addDays(day, -1), day)).toBe("yesterday");
  expect(relativeDay(addDays(day, -2), day)).toBe("other");
  expect(relativeDay(addDays(day, 1), day)).toBe("other");
});
test("toRestore carries the whole row, its times included", () => {
  const row: Entry = { id: "e1", text: "Hôm nay 🌤️\nrất ổn", mood: "low", day: "2026-10-04",
    created_at: "2026-10-04T21:00:00Z", updated_at: "2026-10-05T08:00:00Z" };
  expect(toRestore(row)).toEqual({ text: row.text, mood: "low", day: "2026-10-04",
    created_at: "2026-10-04T21:00:00Z", updated_at: "2026-10-05T08:00:00Z" });
});
test("every server mood maps to its own entry, scored bad 1 to great 5, and an unknown code to null", () => {
  expect(MOODS).toEqual(["great", "good", "okay", "low", "bad"]);
  expect(MOODS.map(moodScore)).toEqual([5, 4, 3, 2, 1]);
  // A Record over the generated union: a sixth server mood fails to compile here until it is listed.
  const server: Record<Entry["mood"], true> = { great: true, good: true, okay: true, low: true, bad: true };
  for (const wire of Object.keys(server)) expect(moodOf(wire)).toBe(wire);
  expect(moodOf("ecstatic")).toBeNull();
});

// EntryEditorTest.kt
test("blank text cannot be saved, and the 5000 limit counts characters as the server does", () => {
  const d = (text: string) => ({ text, mood: "okay" as const, day });
  expect(draftValid(d(""))).toBe(false);
  expect(draftValid(d(" \n "))).toBe(false);
  expect(draftValid(d("x".repeat(5000)))).toBe(true);
  expect(draftValid(d("x".repeat(5001)))).toBe(false);
  expect(draftValid(d("😀".repeat(5000)))).toBe(true);
  expect(draftValid(d("😀".repeat(5001)))).toBe(false);
});
test("the draft becomes the wire bodies with only outer whitespace trimmed", () => {
  const draft = { text: "  Hôm nay 🌤️\nrất ổn  \n", mood: "great" as const, day };
  expect(draftToInput(draft)).toEqual({ text: "Hôm nay 🌤️\nrất ổn", mood: "great", day: "2026-10-05" });
  expect(draftToUpdate(draft)).toEqual({ text: "Hôm nay 🌤️\nrất ổn", mood: "great", day: "2026-10-05" });
});
test("a blank draft is today and Okay, and an entry reads back into its draft", () => {
  expect(blankDraft(day)).toEqual({ text: "", mood: "okay", day });
  expect(draftOf({ id: "e1", text: "Ran 5k", mood: "low", day: "2026-10-02",
    created_at: "2026-10-05T08:00:00Z", updated_at: "2026-10-05T08:00:00Z" })).toEqual({ text: "Ran 5k", mood: "low", day: "2026-10-02" });
});
// notAfter(day) becomes the clamp DateRow applies to the native picker's value.
test("the picker offers today and earlier, never a later day or year", () => {
  expect(clampDay("2026-10-05", "2026-10-05")).toBe("2026-10-05");
  expect(clampDay("2026-10-04", "2026-10-05")).toBe("2026-10-04");
  expect(clampDay("2026-10-06", "2026-10-05")).toBe("2026-10-05");
  expect(clampDay("2027-01-01", "2026-10-05")).toBe("2026-10-05");
});

// JournalChatCardTest.kt
const SAID = "Great day — finished the project and went for a run";
const SAVED: EntryCard = { entryId: "e1", mood: "great", day, excerpt: SAID, event: "saved", title: SAID, cardId: null };
const PARAMS: Record<string, string> = { entryId: "e1", mood: "great", day: "2026-10-05", excerpt: SAID, event: "saved" };
const without = (p: Record<string, string>, key: string) => Object.fromEntries(Object.entries(p).filter(([k]) => k !== key));

test("params parse into the card, and a missing key, a bad day, an unknown mood or an unknown event give null", () => {
  const card: components["schemas"]["ChatCard"] = { app_id: "journal", title: SAID, params: PARAMS };

  expect(entryCardOf(card)).toEqual(SAVED);
  expect(entryCardOf({ ...card, params: { ...PARAMS, event: "updated" } })?.event).toBe("updated");
  // Strict: an event a newer server added ("deleted") must not read as "Entry saved".
  expect(entryCardOf({ ...card, params: { ...PARAMS, event: "deleted" } })).toBeNull();
  for (const key of Object.keys(PARAMS)) expect(entryCardOf({ ...card, params: without(PARAMS, key) }), key).toBeNull();
  expect(entryCardOf({ ...card, params: { ...PARAMS, day: "yesterday" } })).toBeNull();
  // Strict: a mood a newer server added is not drawn as one of these five.
  expect(entryCardOf({ ...card, params: { ...PARAMS, mood: "ecstatic" } })).toBeNull();
  expect(entryCardOf({ ...card, params: undefined })).toBeNull();
});
