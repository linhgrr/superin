import { expect, test } from "vitest";
import type { components } from "@/generated/api";
import { chatNoteOf, NOTE_TAG_LIMIT, NOTE_TAG_MAX, noteRow, notesToolLabel, parseTags } from "./notesLogic";

const card = (title: string, params: Record<string, string>, id?: string): components["schemas"]["ChatCard"] =>
  ({ app_id: "notes", title, params, id });

// NotesEditorTest.kt
test("a comma-separated field becomes trimmed tags", () => {
  expect(parseTags(" work ,  standup")).toEqual(["work", "standup"]);
});

test("blank segments and repeats do not become tags", () => {
  expect(parseTags("work,,  ,")).toEqual(["work"]);
  expect(parseTags("work, work")).toEqual(["work"]);
});

test("the server's tag caps are mirrored rather than discovered by a 422", () => {
  const long = "x".repeat(NOTE_TAG_MAX + 5);
  expect(parseTags(long)).toHaveLength(1);
  expect(parseTags(long)[0]).toHaveLength(NOTE_TAG_MAX);
  const many = Array.from({ length: NOTE_TAG_LIMIT + 5 }, (_, i) => `t${i + 1}`).join(",");
  expect(parseTags(many)).toHaveLength(NOTE_TAG_LIMIT);
});

// NotesChatCardTest.kt
test("params become the card", () => {
  expect(chatNoteOf(card("Ý tưởng", { noteId: "n1", excerpt: "Viết app", tags: "work,ideas" }, "c1"))).toEqual({
    noteId: "n1", title: "Ý tưởng", excerpt: "Viết app", tags: ["work", "ideas"], cardId: "c1",
  });
  expect(chatNoteOf(card("Trống", { noteId: "n1" }))).toEqual({
    noteId: "n1", title: "Trống", excerpt: null, tags: [], cardId: null,
  });
  expect(chatNoteOf(card("x", {}))).toBeNull();
});

test("blank tag segments are dropped", () => {
  const tagsOf = (tags: string) => chatNoteOf(card("x", { noteId: "n1", tags }))?.tags;
  expect(tagsOf("a,,b")).toEqual(["a", "b"]);
  expect(tagsOf("")).toEqual([]);
});

test("every notes tool has its own label", () => {
  expect(["notes.add", "notes.search", "notes.list", "notes.get", "notes.update", "notes.delete", "notes.other"].map(notesToolLabel))
    .toEqual(["notes_tool_add", "notes_tool_search", "notes_tool_list", "notes_tool_get", "notes_tool_update", "notes_tool_delete", null]);
  // A word swapped in the body is an update to the note: the same label says exactly that.
  expect(notesToolLabel("notes.replace")).toBe("notes_tool_update");
});

test("a row carries the server's updated_at as epoch millis, in either offset spelling, and refuses an unparseable one", () => {
  const out = { id: "1", title: "t", body: "b", tags: ["w"], created_at: "x", updated_at: "2026-09-06T09:00:00+00:00" };
  expect(noteRow(out)).toEqual({ id: "1", title: "t", body: "b", tags: ["w"], updatedAtMillis: Date.UTC(2026, 8, 6, 9) });
  expect(noteRow({ ...out, updated_at: "2026-09-06T09:00:00Z" }).updatedAtMillis).toBe(Date.UTC(2026, 8, 6, 9));
  expect(() => noteRow({ ...out, updated_at: "yesterday" })).toThrow();
});
