"use client";
import { useEffect, useRef, useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { PlatformContext } from "@/platform/AppEntry";
import { deviceTimeZone, relativeTimeOf } from "@/platform/dates";
import { useT, type Translator } from "@/platform/i18n";
import { useControllerState, usePluginController } from "@/platform/PluginController";
import type { ScreenState } from "@/platform/screenState";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleChip } from "@/platform/ui/CapsuleChip";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup, LoadMoreRow } from "@/platform/ui/InsetGroup";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { fadeMotion, rowMotion } from "@/platform/ui/motion";
import { AccessoryButton, PluginScaffold } from "@/platform/ui/PluginScaffold";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { SearchField } from "@/platform/ui/SearchField";
import { useErrorSnackbar } from "@/platform/ui/Snackbar";
import { createNotesApi } from "./notesApi";
import { NotesController, type NotesContent } from "./NotesController";
import { NotesEditorSheet, NoteTagPill, type NoteDraft } from "./NotesEditorSheet";
import { NOTE_QUERY_MAX, parseTags, type NoteRow } from "./notesLogic";

/** How many tags a card shows before the rest become a "+n". */
const CARD_TAGS = 3; // also the repeat count in NoteTagRow's grid

/** A top-level item of the list: fades in and out, and slides when one above it comes or goes. */
const ITEM = { ...rowMotion, layout: "position" } as const;

/**
 * The editor (NotesScreen.kt's `target`, drafts and `actionAttempted`): which note it opened on ("new" for one
 * the server has not seen), the fields as typed, and whether Save or Delete was tried in it. Closing keeps it
 * with `open` false, so the sheet slides out still showing what it showed.
 */
export type NoteEditor = { target: "new" | NoteRow; draft: NoteDraft; attempted: boolean; open: boolean };

/**
 * The fields as the editor seeds them for `note`, or for a new note when it is null. One function for the
 * seed and the dirty check, so the two cannot disagree. Tags are joined with the separator parseTags splits
 * on, so opening a note and saving it untouched cannot change its tags.
 */
const draftOf = (note: NoteRow | null): NoteDraft => ({
  title: note?.title ?? "",
  body: note?.body ?? "",
  tags: note?.tags.join(", ") ?? "",
});

/**
 * Whether a scrim tap or Escape should ask first. A new note: anything typed. An existing one: the fields
 * against the note as loaded now; a note no longer in the loaded page has nothing to compare with, so it asks.
 */
function isDirty(editor: NoteEditor, notes: readonly NoteRow[]): boolean {
  const { target, draft } = editor;
  if (target === "new") return [draft.title, draft.body, draft.tags].some((v) => v.trim() !== "");
  const note = notes.find((n) => n.id === target.id);
  if (!note) return true;
  const seed = draftOf(note);
  return seed.title !== draft.title || seed.body !== draft.body || seed.tags !== draft.tags;
}

/**
 * Notes' integration half (NotesScreen.kt NotesRoute, NotesAppEntry.kt Content): the controller's state in,
 * its methods out as callbacks, so NotesScreen stays a pure function of its props. It also owns the editor,
 * as the Kotlin screen does: which note is open and what has been typed into it are not the controller's.
 * `params.noteId` is Notes' own key, set by the notes.add tool's card; the platform never reads it.
 */
export function NotesRoute({ platform, params }: { platform: PlatformContext; params: Record<string, string> }) {
  const c = usePluginController(() => new NotesController(createNotesApi(platform.http)));
  const state = useControllerState(c);
  const [editor, setEditor] = useState<NoteEditor | null>(null);
  const [timeZone] = useState(deviceTimeZone);
  // What "Yesterday, 2:30 PM" is measured against, re-read on every state change, as Android's
  // getRelativeDateTimeString reads the clock on each recomposition.
  const [now, setNow] = useState(Date.now);
  useEffect(() => c.subscribe(() => setNow(Date.now())), [c]);
  useEffect(() => c.refreshIfUnloaded(), [c]);
  const data = state.kind === "data" ? state : null;
  // The sheet draws its own save or delete failure inline; a snackbar would sit behind its scrim.
  const inlineError = editor?.open === true && editor.attempted;
  useErrorSnackbar({
    error: inlineError ? undefined : data?.error,
    reloadFailed: data?.reloadFailed === true,
    onRetry: () => c.refresh(),
    onErrorShown: () => c.errorShown(),
  });
  // Closing forgets what the editor showed, so a failed attempt does not resurface as a snackbar. Only an
  // attempt's failure: a failed refresh's Retry snackbar was never shown inline and must survive the close.
  const close = (attempted: boolean) => {
    if (attempted) c.errorShown();
    setEditor((e) => e && { ...e, open: false });
  };
  const save = () => {
    if (!editor) return;
    const { target, draft } = editor;
    setEditor({ ...editor, attempted: true });
    const title = draft.title.trim();
    const tags = parseTags(draft.tags);
    // Closed only once the mutation's local update has run, so a failed save keeps the draft in the fields.
    if (target === "new") c.create(title, draft.body, tags, () => close(true));
    else c.update(target.id, title, draft.body, tags, () => close(true));
  };
  const remove = () => {
    if (!editor || editor.target === "new") return;
    setEditor({ ...editor, attempted: true });
    c.delete(editor.target.id, () => close(true));
  };
  return (
    <NotesScreen
      state={state}
      refreshing={data?.refreshing === true}
      highlightedNoteId={params.noteId ?? null}
      now={now}
      timeZone={timeZone}
      editor={editor}
      onRefresh={() => c.refresh()}
      onSearch={(text) => c.search(text)}
      onSelectTag={(tag) => c.selectTag(tag)}
      onOpen={(note) => setEditor({ target: note ?? "new", draft: draftOf(note), attempted: false, open: true })}
      onLoadMore={() => c.loadMore()}
      onDraft={(draft) => setEditor((e) => e && { ...e, draft })}
      onSave={save}
      onDelete={remove}
      onDismissEditor={() => close(editor?.attempted === true)}
    />
  );
}

/**
 * Notes (NotesScreen.kt): one scrolling list under the New note accessory, the large title, the search field
 * and the tag row, then the notes or the empty line, and the editor sheet over it.
 *
 * @param highlightedNoteId the note a tapped chat card was about: that card is tinted and scrolled into view
 *   once, if the loaded page holds it and the filter shows it.
 * @param now what each note's "updated" line is relative to.
 * @param editor the editor sheet's state; null until the first open.
 * @param onOpen a note to edit, or null for a new one.
 */
export function NotesScreen({
  state, refreshing, highlightedNoteId, now, timeZone, editor,
  onRefresh, onSearch, onSelectTag, onOpen, onLoadMore, onDraft, onSave, onDelete, onDismissEditor,
}: {
  state: ScreenState<NotesContent>;
  refreshing: boolean;
  highlightedNoteId: string | null;
  now: number;
  timeZone: string;
  editor: NoteEditor | null;
  onRefresh(): void;
  onSearch(text: string): void;
  onSelectTag(tag: string | null): void;
  onOpen(note: NoteRow | null): void;
  onLoadMore(): void;
  onDraft(draft: NoteDraft): void;
  onSave(): void;
  onDelete(): void;
  onDismissEditor(): void;
}) {
  const { t } = useT();
  const data = state.kind === "data" ? state : null;
  return (
    <PluginScaffold
      accessory={
        // Present from the first frame, enabled once the first load lands: a note created before the list
        // existed would be one this screen then never shows (TodoScreen gates its add the same way).
        <AccessoryButton icon="superin_ic_add_circle" label={t("notes_action_new")} onClick={() => onOpen(null)} disabled={!data} />
      }
    >
      <ScreenContent state={state} onRetry={onRefresh} title={t("notes_title")} inlineError={false}>
        {(content) => (
          <PullToRefresh refreshing={refreshing} onRefresh={onRefresh} className="flex-1">
            <NotesList
              content={content}
              highlightedNoteId={highlightedNoteId}
              now={now}
              timeZone={timeZone}
              onSearch={onSearch}
              onSelectTag={onSelectTag}
              onOpen={onOpen}
              onLoadMore={onLoadMore}
            />
          </PullToRefresh>
        )}
      </ScreenContent>
      {editor && (
        <NotesEditorSheet
          open={editor.open}
          editing={editor.target !== "new"}
          dirty={isDirty(editor, data?.value.notes ?? [])}
          draft={editor.draft}
          // Only once something was tried in this editor: the payload's error may be a refresh's from before
          // the sheet opened, and above the fields it would read as a rejected save.
          error={editor.attempted ? (data?.error ?? null) : null}
          onDraft={onDraft}
          onSave={onSave}
          onDelete={editor.target === "new" ? null : onDelete}
          onDismiss={onDismissEditor}
        />
      )}
    </PluginScaffold>
  );
}

/**
 * The line an empty list shows, three different sentences: "no notes" and "your search found none" call for
 * different next actions. The search text wins over the tag: it is the more specific thing just typed.
 */
function emptyLine(content: NotesContent, t: Translator["t"]): [string, string | undefined] {
  if (content.query.trim() !== "") return [t("notes_empty_search", content.query.trim()), undefined];
  if (content.tag !== null) return [t("notes_empty_tag", content.tag), undefined];
  return [t("notes_empty"), t("notes_empty_body")];
}

function NotesList({
  content, highlightedNoteId, now, timeZone, onSearch, onSelectTag, onOpen, onLoadMore,
}: {
  content: NotesContent;
  highlightedNoteId: string | null;
  now: number;
  timeZone: string;
  onSearch(text: string): void;
  onSelectTag(tag: string | null): void;
  onOpen(note: NoteRow): void;
  onLoadMore(): void;
}) {
  const { t } = useT();
  const { notes, tags, tag: selected } = content;
  const [emptyTitle, emptyBody] = emptyLine(content, t);
  // Once per screen: a create or an edit moves rows to the head, and a filter round trip remounts the row;
  // neither pulls the viewport back to the deep-linked note, away from the one just written.
  const scrolled = useRef(false);
  const scrollOnce = (el: HTMLElement | null) => {
    if (!el || scrolled.current) return;
    scrolled.current = true;
    // Animated so the move is legible (animateScrollToItem), unless the user asked for less motion.
    const reduce = matchMedia("(prefers-reduced-motion: reduce)").matches;
    el.scrollIntoView({ block: "center", behavior: reduce ? "auto" : "smooth" });
  };
  return (
    <div className="relative flex flex-1 flex-col">
      <AnimatePresence initial={false} mode="popLayout">
        <motion.div key="title" {...ITEM}>
          <LargeTitle>{t("notes_title")}</LargeTitle>
        </motion.div>
        {/* Every keystroke goes out; the debounce is the controller's, a fact about the request. */}
        <motion.div key="search" {...ITEM} className="px-4 py-2">
          <SearchField value={content.query} onChange={onSearch} placeholder={t("notes_search_placeholder")} maxLength={NOTE_QUERY_MAX} />
        </motion.div>
        {/* Always an item, so the row's arrival moves the notes down rather than jumping them. Scrolls
            sideways rather than wrapping: a note may carry twenty tags. Padded inside the scroll, so a chip
            scrolls out to the screen's edge. */}
        <motion.div key="tags" {...ITEM}>
          <AnimatedRow shown={tags.length > 0}>
            <div role="radiogroup" className="flex gap-2 overflow-x-auto px-4 pb-2">
              <CapsuleChip single selected={selected === null} onClick={() => onSelectTag(null)} label={t("notes_filter_all")} />
              <AnimatePresence initial={false}>
                {tags.map((tag) => (
                  <motion.div key={tag} {...fadeMotion} layout="position" className="shrink-0">
                    {/* Tapping the selected chip clears the filter, so the row needs no second control. */}
                    <CapsuleChip single selected={selected === tag} onClick={() => onSelectTag(tag === selected ? null : tag)} label={tag} />
                  </motion.div>
                ))}
              </AnimatePresence>
            </div>
          </AnimatedRow>
        </motion.div>
        {notes.length === 0 && (
          // Keyed on the sentence, so a search miss and a tag miss cross-fade; centred in the spare height,
          // and inside the pull, as the shell's empty states are.
          <motion.div key={`empty:${emptyTitle}`} {...ITEM} className="flex flex-1 flex-col justify-center">
            <IllustratedState pose="rest" title={emptyTitle} body={emptyBody} />
          </motion.div>
        )}
        {notes.length > 0 && (
          // One inset group (flat-frosted, NotesScreen.kt insetGroupItem), its rows moving inside it.
          <motion.div key="notes" {...ITEM}>
            <InsetGroup className="relative">
              <AnimatePresence initial={false} mode="popLayout">
                {notes.map((note, i) => {
                  // Against the loaded, filtered rows: a filter that hides the note neither tints nor scrolls to it.
                  const highlighted = note.id === highlightedNoteId;
                  return (
                    <motion.div key={note.id} {...ITEM}>
                      <NoteListRow
                        note={note}
                        separator={i > 0}
                        highlighted={highlighted}
                        scrollRef={highlighted ? scrollOnce : undefined}
                        now={now}
                        timeZone={timeZone}
                        onOpen={() => onOpen(note)}
                      />
                    </motion.div>
                  );
                })}
              </AnimatePresence>
            </InsetGroup>
          </motion.div>
        )}
        {/* The client half of the cursor paging: without it the screen shows the first page, for good. */}
        {notes.length > 0 && content.hasMore && (
          <motion.div key="more" {...ITEM}>
            <LoadMoreRow onClick={onLoadMore} />
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}

/** One note, a row of the notes' inset group: its title and when it changed, a two-line excerpt, its first
 *  tags. The whole row opens the editor, which is also this plugin's only route to editing and deleting. */
function NoteListRow({ note, separator, highlighted, scrollRef, now, timeZone, onOpen }: {
  note: NoteRow;
  separator: boolean;
  highlighted: boolean;
  scrollRef?: (el: HTMLElement | null) => void;
  now: number;
  timeZone: string;
  onOpen(): void;
}) {
  const { locale } = useT();
  return (
    // The tint is drawn under the group's clip, so it keeps the group's corners.
    <div className={`relative transition-colors duration-200 ${highlighted ? "bg-tint-soft" : "bg-transparent"}`}>
      {separator && <div aria-hidden className="absolute start-4 end-0 top-0 h-px bg-hairline" />}
      <button
        ref={scrollRef}
        type="button"
        onClick={onOpen}
        className="flex w-full flex-col gap-1 p-4 text-start"
      >
        <span className="flex w-full items-start gap-2">
          {/* The title takes the slack and clamps, so a long one never pushes the time off the row. */}
          <span className="line-clamp-2 min-w-0 flex-1 text-title-small break-words text-label">{note.title}</span>
          <span className="shrink-0 text-label-small text-label2">{relativeTimeOf(note.updatedAtMillis, now, locale, timeZone)}</span>
        </span>
        {note.body.trim() !== "" && (
          <span className="line-clamp-2 text-body-medium break-words whitespace-pre-line text-label2">{note.body}</span>
        )}
        {note.tags.length > 0 && <NoteTagRow tags={note.tags} />}
      </button>
    </div>
  );
}

/**
 * A note's first tags as pills, then "+n" for the rest. Shared by the list and the chat card, so a tag looks
 * like the same thing in both. `minmax(0, max-content)` tracks fill water-level: short tags keep their width
 * and only a long one ellipsizes (Kotlin's `weight(1f, fill = false)`).
 */
export function NoteTagRow({ tags }: { tags: readonly string[] }) {
  const { t } = useT();
  return (
    <span className="grid grid-cols-[repeat(3,minmax(0,max-content))_auto] items-center gap-1">
      {tags.slice(0, CARD_TAGS).map((tag) => (
        <NoteTagPill key={tag} tag={tag} />
      ))}
      {tags.length > CARD_TAGS && (
        <span className="shrink-0 text-label-small text-label2">{t("notes_tags_more", tags.length - CARD_TAGS)}</span>
      )}
    </span>
  );
}
