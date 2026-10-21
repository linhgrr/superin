/** What one Escape on an editor sheet does (EditorSheet). */
export type EditorEscape = "keepEditing" | "caller" | "askDiscard" | "close";

/**
 * The order an editor sheet hears Escape in. Its own "Discard changes?" first: while that is up the Escape is its
 * Keep editing, and the caller never sees it, so a caller's page change cannot strand the question over another
 * page. Then the caller (`callerTakes` runs only now, and says whether it took the Escape). Then the sheet: ask on a
 * dirty one, close a clean one.
 */
export function editorEscape(confirmDiscard: boolean, dirty: boolean, callerTakes: () => boolean): EditorEscape {
  if (confirmDiscard) return "keepEditing";
  if (callerTakes()) return "caller";
  return dirty ? "askDiscard" : "close";
}
