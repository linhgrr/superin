import type { components } from "@/generated/api";
import type { Accent } from "@/platform/AppEntry";
import type { UserMessage } from "@/platform/userMessage";
import type { Note } from "./notesApi";

/** Notes' hue, one value for the entry, the screen and the card so they cannot drift apart. */
export const NOTES_ACCENT: Accent = "violet";

/** Notes' own error codes and their same-named strings; the platform never learns them. */
export const NOTES_MESSAGES: Record<string, UserMessage> = { notes_note_not_found: { key: "notes_note_not_found" } };

/** The server's caps (apps/notes/service/models.py), mirrored so the editor never discovers them by a 422.
 *  NOTE_QUERY_MAX is the list route's `q`, kept here so all the bounds read as one set. */
export const NOTE_TITLE_MAX = 200;
export const NOTE_BODY_MAX = 20_000;
export const NOTE_QUERY_MAX = 200;
export const NOTE_TAG_MAX = 40;
export const NOTE_TAG_LIMIT = 20;

/**
 * The tags a comma-separated field means (NotesEditor.kt). Each tag is cut at NOTE_TAG_MAX and the list at
 * NOTE_TAG_LIMIT rather than refused, because the editor renders this list back as chips: what the user sees
 * is what is stored. Distinct after the cut, since two tags differing only past the cap are stored as one.
 */
export function parseTags(field: string): string[] {
  const tags = field.split(",").map((s) => s.trim().slice(0, NOTE_TAG_MAX)).filter((s) => s.length > 0);
  return [...new Set(tags)].slice(0, NOTE_TAG_LIMIT);
}

/** One row of the list, and the whole of what the editor edits; `updated_at` parsed where a bad value can fail a load. */
export type NoteRow = { id: string; title: string; body: string; tags: string[]; updatedAtMillis: number };

/** Strict, with no fallback (NotesViewModel.kt serverTimeMillis): `now` or epoch 0 would both lie about the note.
 *  Every caller is inside a guarded block, so the throw fails the request that carried the bad stamp. */
export function noteRow(n: Note): NoteRow {
  const updatedAtMillis = Date.parse(n.updated_at);
  if (Number.isNaN(updatedAtMillis)) throw new Error(`unparseable updated_at: ${n.updated_at}`);
  return { id: n.id, title: n.title, body: n.body, tags: n.tags, updatedAtMillis };
}

/** What notes.add puts in its card (apps/notes/service/tools.py). `excerpt` is null when the note has no body. */
export type ChatNote = { noteId: string; title: string; excerpt: string | null; tags: string[]; cardId: string | null };

/** null when the card carries no note id: it is not Notes' to draw. */
export function chatNoteOf(card: components["schemas"]["ChatCard"]): ChatNote | null {
  const params = card.params ?? {};
  const noteId = params.noteId;
  if (noteId === undefined) return null;
  return {
    noteId,
    title: card.title,
    excerpt: params.excerpt ?? null,
    tags: params.tags?.split(",").filter((s) => s.trim() !== "") ?? [],
    cardId: card.id ?? null,
  };
}

export function notesToolLabel(tool: string): string | null {
  switch (tool) {
    case "notes.add": return "notes_tool_add";
    case "notes.search": return "notes_tool_search";
    case "notes.list": return "notes_tool_list";
    case "notes.get": return "notes_tool_get";
    case "notes.update": return "notes_tool_update";
    // A word swapped in the body is an update to the note: the same label says exactly that.
    case "notes.replace": return "notes_tool_update";
    case "notes.delete": return "notes_tool_delete";
    default: return null;
  }
}
