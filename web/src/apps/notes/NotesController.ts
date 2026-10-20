import { PluginController } from "@/platform/PluginController";
import { refreshing } from "@/platform/screenState";
import type { NotesApi } from "./notesApi";
import { noteRow, NOTES_MESSAGES, type NoteRow } from "./notesLogic";

/**
 * @param hasMore the one bit of paging state the payload carries; the cursor stays private.
 * @param query the live search text, published at once while the request it triggers is debounced.
 * @param tag the tag filtered on, or null; it combines with `query` on the server.
 * @param tags the chip row's vocabulary (see `tagsOf`).
 */
export type NotesContent = { notes: NoteRow[]; hasMore: boolean; query: string; tag: string | null; tags: string[] };

/**
 * Every tag seen on a note loaded so far, sorted. Accumulated over `known`, because a tag filter narrows the
 * loaded notes to that one tag and recomputing would collapse the row to the selected chip.
 * ponytail: no tags endpoint, so a tag only on an unloaded page is missing and a tag edited away lingers
 * until the plugin reopens; a `GET /notes/tags` closes both.
 */
const tagsOf = (known: readonly string[], notes: readonly NoteRow[]): string[] =>
  [...new Set([...known, ...notes.flatMap((n) => n.tags)])].sort();

/**
 * NotesViewModel.kt, line for line. `refresh` is the one list load (search, the chips, Retry and the pull all
 * go through it) and supersedes the load before it via `launchLoad`; mutations apply the result they already
 * have instead of reloading page one, which would drop every page loaded after it.
 */
export class NotesController extends PluginController<NotesContent> {
  // The server-issued cursor for the next page. Not part of NotesContent: only the Boolean it implies goes out.
  private cursor: string | null = null;
  // Which cursor chain `cursor` belongs to, bumped by every completed reload. A load-more compares this, not the
  // cursor value: a cursor encodes only the last row, so two chains ending on the same row spell it identically.
  private chain = 0;
  // The list parameters, here rather than only in the payload so a reload knows them from any state.
  private query = "";
  private tag: string | null = null;
  // The pending debounced reload; only the timer, so clearing it stops nothing once the request is out.
  private searchTimer: ReturnType<typeof setTimeout> | null = null;

  constructor(
    private readonly api: NotesApi,
    private readonly debounceMs = 300,
  ) {
    super(NOTES_MESSAGES);
  }

  /** Only the unfiltered list is kept for offline: a search or a tag must not stand in for it on the next open. */
  protected override snapshotKey(): string | null {
    return this.query === "" && this.tag === null ? "notes" : null;
  }

  /** Saved without Load more, since its cursor is not kept, and without the filter: the key already says the rows are
   *  unfiltered, while a search typed during the debounce is already in `query` when such a load lands. */
  protected override snapshotOf(content: NotesContent): NotesContent {
    return { ...content, hasMore: false, query: "", tag: null };
  }

  private get knownTags(): string[] {
    return this.state.kind === "data" ? this.state.value.tags : [];
  }

  refresh(): void {
    // Only refresh, not the mutations: each of those applies a result it already has and shows no indicator.
    this.updateState(refreshing);
    void this.launchLoad(
      async (signal) => {
        const page = await this.api.list({ cursor: null, q: this.query, tag: this.tag });
        if (signal.aborted) return;
        // Parsed before the cursor moves, so a bad stamp fails the load without advancing the chain.
        const notes = page.items.map(noteRow);
        this.cursor = page.next_cursor ?? null;
        this.chain++;
        const value = { notes, hasMore: this.cursor !== null, query: this.query, tag: this.tag, tags: tagsOf(this.knownTags, notes) };
        this.set({ kind: "data", value });
      },
      { reload: true },
    );
  }

  /** Records the search text now and asks the server `debounceMs` later: one `$text` query per settled search,
   *  not one per prefix. `refresh`'s own supersede, not this timer, keeps a slow early response from landing last. */
  search(text: string): void {
    this.query = text;
    this.showParameters();
    this.cancelSearch();
    this.searchTimer = setTimeout(() => {
      this.searchTimer = null;
      this.refresh();
    }, this.debounceMs);
  }

  /** Reloads at once: a chip tap is one deliberate act. The pending debounce goes, since this reload already
   *  carries the newest text. */
  selectTag(tag: string | null): void {
    this.tag = tag;
    this.showParameters();
    this.cancelSearch();
    this.refresh();
  }

  loadMore(): void {
    const requestCursor = this.cursor;
    if (requestCursor === null) return;
    const requestChain = this.chain;
    void this.guarded(async (signal) => {
      const page = await this.api.list({ cursor: requestCursor, q: this.query, tag: this.tag });
      // A refresh started a new chain meanwhile: appending would leave a hole in the list.
      if (signal.aborted || this.chain !== requestChain) return;
      // Read fresh, after the await, so a mutation racing this load is not clobbered by a stale snapshot.
      const current = this.state.kind === "data" ? this.state.value.notes : [];
      // De-duped by id: a note created or edited between the requests shifts the keyset window.
      const known = new Set(current.map((n) => n.id));
      const merged = [...current, ...page.items.map(noteRow).filter((n) => !known.has(n.id))];
      this.cursor = page.next_cursor ?? null;
      // A spread, not a fresh data state: a refresh in flight keeps its indicator and an error stays.
      this.updateState((s) =>
        s.kind !== "data"
          ? s
          : { ...s, value: { notes: merged, hasMore: this.cursor !== null, query: this.query, tag: this.tag, tags: tagsOf(s.value.tags, merged) } },
      );
    });
  }

  /** Prepended (a new note is the newest), and left out when the tag filter in force excludes it. */
  create(title: string, body: string, tags: string[], onSuccess?: () => void): void {
    this.mutate(async (signal) => {
      const created = noteRow(await this.api.create(title, body, tags));
      if (!signal.aborted) this.applyNotes((notes) => (this.matchesFilter(created) ? [created, ...notes] : notes));
    }, onSuccess);
  }

  /** Moved to the front, where the server's -updated_at order puts it, or dropped when it no longer matches the tag. */
  update(id: string, title: string, body: string, tags: string[], onSuccess?: () => void): void {
    this.mutate(async (signal) => {
      const updated = noteRow(await this.api.update(id, title, body, tags));
      if (signal.aborted) return;
      this.applyNotes((notes) => {
        const without = notes.filter((n) => n.id !== id);
        return this.matchesFilter(updated) ? [updated, ...without] : without;
      });
    }, onSuccess);
  }

  /** By id rather than by reloading: the note may sit on a later page that page one alone would drop. */
  delete(id: string, onSuccess?: () => void): void {
    this.mutate(async (signal) => {
      await this.api.delete(id);
      if (!signal.aborted) this.applyNotes((notes) => notes.filter((n) => n.id !== id));
    }, onSuccess);
  }

  /** Also stops a pending search: its timer belongs to the scope being torn down. */
  override dispose(): void {
    this.cancelSearch();
    super.dispose();
  }

  private cancelSearch(): void {
    if (this.searchTimer !== null) clearTimeout(this.searchTimer);
    this.searchTimer = null;
  }

  /**
   * Exact for the tag (the same clause `list_notes` applies).
   * ponytail: `q` is not evaluated, since a `$text` match cannot be reproduced client-side, so a note saved
   * during a search stays in the list until the next refresh; reload instead while `query` is non-blank if
   * that ever matters more than the pages loaded after the first.
   */
  private matchesFilter(row: NoteRow): boolean {
    return this.tag === null || row.tags.includes(this.tag);
  }

  /** Publishes the parameters into the payload at once, ahead of the reload they trigger. */
  private showParameters(): void {
    this.updateState((s) => (s.kind === "data" ? { ...s, value: { ...s.value, query: this.query, tag: this.tag } } : s));
  }

  /** `onSuccess` runs only after the block succeeded, so a caller clearing its draft never does so for a failure. */
  private mutate(block: (signal: AbortSignal) => Promise<void>, onSuccess?: () => void): void {
    void this.guarded(block).then((ok) => {
      if (ok) onSuccess?.();
    });
  }

  /**
   * Maps a mutation's known result into the standing payload, folds the kept rows' tags into the chip row and
   * clears the error a previous attempt left. Any state but data is left alone: a mutation only runs from a
   * rendered row or an editor opened over data. A load issued before this mutation answers from pre-mutation
   * server state and would land over the row just applied, so ask again: `refresh` supersedes it.
   */
  private applyNotes(transform: (notes: NoteRow[]) => NoteRow[]): void {
    this.updateState((s) => {
      if (s.kind !== "data") return s;
      const notes = transform(s.value.notes);
      return { ...s, value: { ...s.value, notes, tags: tagsOf(s.value.tags, notes) }, error: undefined };
    });
    if (this.loadInFlight) this.refresh();
  }
}
