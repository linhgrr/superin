"use client";
import { useEffect, useRef, useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { PlatformContext } from "@/platform/AppEntry";
import { deviceTimeZone, formatDate, formatTime, monthOf, ymdIn } from "@/platform/dates";
import { useT, type Translator } from "@/platform/i18n";
import { useControllerState, usePluginController } from "@/platform/PluginController";
import type { ScreenState } from "@/platform/screenState";
import { Icon } from "@/platform/ui/Icon";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { rowMotion } from "@/platform/ui/motion";
import { MonthSwitcher } from "@/platform/ui/MonthSwitcher";
import { AccessoryButton, PluginScaffold } from "@/platform/ui/PluginScaffold";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { useErrorSnackbar, useSnackbar } from "@/platform/ui/Snackbar";
import { createJournalApi, type Entry } from "./journalApi";
import { canGoNext, JournalController, type JournalContent } from "./JournalController";
import { EntryEditorSheet } from "./EntryEditorSheet";
import {
  blankDraft, dayOrNull, draftOf, draftToInput, draftToUpdate, moodHeadingKey, moodIcon, moodTileClass, relativeDay,
  shownTime, type EntryDraft, type Mood,
} from "./journalLogic";
import { MoodTrendCard } from "./MoodTrendCard";

/** The editor's target while writing: a stored id is a Mongo ObjectId, never empty (JournalScreen.kt NEW_ENTRY). */
const NEW_ENTRY = "";

/** A top-level item of the list: fades in and out, and slides when one above it comes or goes. */
const ITEM = { ...rowMotion, layout: "position" } as const;

/** Where a row's text starts: the row's 16px inset, the 40px mood tile, the 12px gap. The separator lines up on it. */
const TEXT_INDENT = 68;

/**
 * The editor (JournalScreen.kt's `target`, `seed`, `draft` and `actionAttempted`): which entry (NEW_ENTRY to write
 * one), the fields it opened with (the dirty check), what has been typed since, and whether Save or Delete was tried
 * in it. Closing keeps it with `open` false, so the sheet slides out still showing what it showed.
 */
export type EntryEditor = { target: string; seed: EntryDraft; draft: EntryDraft; attempted: boolean; open: boolean };

const sameDraft = (a: EntryDraft, b: EntryDraft) => a.text === b.text && a.mood === b.mood && a.day === b.day;

/**
 * Journal's integration half (JournalScreen.kt JournalRoute, JournalAppEntry.kt Content): the controller's state in,
 * its methods out, so JournalScreen stays a pure function of its props. It owns what is not the controller's: the
 * editor and the Undo snackbar a delete offers. `params.day` and `params.entryId` are Journal's own keys, set by its
 * chat card (apps/journal/service/tools.py `_card`): that day's month is shown once, then that entry is scrolled to
 * once it is loaded.
 */
export function JournalRoute({ platform, params }: { platform: PlatformContext; params: Record<string, string> }) {
  const c = usePluginController(() => new JournalController(createJournalApi(platform.http)));
  const state = useControllerState(c);
  const { t } = useT();
  const snackbar = useSnackbar();
  const [today] = useState(() => ymdIn(Date.now(), deviceTimeZone()));
  const [timeZone] = useState(deviceTimeZone);
  const [editor, setEditor] = useState<EntryEditor | null>(null);
  // The card's month, shown once per arrival (a ref, not the effect's re-run).
  const [focusMonth] = useState(() => {
    const day = dayOrNull(params.day);
    return day === null ? null : monthOf(day);
  });
  const pendingMonth = useRef(focusMonth);
  useEffect(() => {
    const month = pendingMonth.current;
    pendingMonth.current = null;
    if (month !== null) c.showMonth(month);
    else c.refreshIfUnloaded();
  }, [c]);
  // Spent by the Screen once the card's month is in, found or not: a later reload does not scroll there again.
  const [pendingFocus, setPendingFocus] = useState<string | null>(params.entryId ?? null);
  const data = state.kind === "data" ? state : null;

  // Closing forgets an attempt's failure, so it does not resurface as a snackbar; a failed refresh's Retry was
  // never shown inline and survives.
  const close = (attempted: boolean) => {
    if (attempted) c.errorShown();
    setEditor((e) => e && { ...e, open: false });
  };
  // The sheet draws its own save or delete failure inline; a snackbar would sit behind its scrim, saying it twice.
  useErrorSnackbar({
    error: editor?.open === true && editor.attempted ? undefined : data?.error,
    reloadFailed: data?.reloadFailed === true,
    onRetry: () => c.refresh(),
    onErrorShown: () => c.errorShown(),
  });

  const save = () => {
    if (!editor) return;
    setEditor({ ...editor, attempted: true });
    // Closed only once the write landed, so a failed save keeps the draft in the fields. Save is enabled only for
    // a valid draft (EntryEditorSheet).
    if (editor.target === NEW_ENTRY) c.create(draftToInput(editor.draft), () => close(true));
    else c.update(editor.target, draftToUpdate(editor.draft), () => close(true));
  };
  // Gone at once, then Undo, which restores the row DELETE returned; only on success. A new snackbar replaces the one up.
  const remove = (entry: Entry) => {
    setEditor((e) => e && { ...e, attempted: true });
    c.delete(entry, (row) => {
      close(true);
      snackbar.show({ text: t("journal_deleted"), action: { label: t("journal_undo"), onClick: () => c.restore(row) }, long: true });
    });
  };
  return (
    <JournalScreen
      state={state}
      refreshing={data?.refreshing === true}
      today={today}
      timeZone={timeZone}
      editor={editor}
      focusEntryId={pendingFocus}
      focusMonth={focusMonth}
      onFocusConsumed={() => setPendingFocus(null)}
      onRefresh={() => c.refresh()}
      onPreviousMonth={() => c.previousMonth()}
      onNextMonth={() => c.nextMonth()}
      onOpen={(entry) => {
        const seed = entry ? draftOf(entry) : blankDraft(today);
        setEditor({ target: entry?.id ?? NEW_ENTRY, seed, draft: seed, attempted: false, open: true });
      }}
      onDraft={(draft) => setEditor((e) => e && { ...e, draft })}
      onSave={save}
      onDelete={remove}
      onDismissEditor={() => close(editor?.attempted === true)}
    />
  );
}

/**
 * Journal (JournalScreen.kt, layout B): the large title, the month, its mood trend, then the entries newest first in
 * one inset group. Rows open the editor; the accessory writes a new entry.
 *
 * @param today what "Today" and "Yesterday" mean, a new entry's date and the picker's last day.
 * @param timeZone the zone a row's written time is read in.
 * @param editor the editor sheet's state; null until the first open.
 * @param focusEntryId an entry to scroll to once `focusMonth` is the month loaded; the Screen calls
 *   `onFocusConsumed` then, found or not, so a later reload does not scroll there again.
 * @param onOpen an entry to edit, or null for a new one.
 */
export function JournalScreen({
  state, refreshing, today, timeZone, editor, focusEntryId, focusMonth,
  onFocusConsumed, onRefresh, onPreviousMonth, onNextMonth, onOpen, onDraft, onSave, onDelete, onDismissEditor,
}: {
  state: ScreenState<JournalContent>;
  refreshing: boolean;
  today: string;
  timeZone: string;
  editor: EntryEditor | null;
  focusEntryId: string | null;
  focusMonth: string | null;
  onFocusConsumed(): void;
  onRefresh(): void;
  onPreviousMonth(): void;
  onNextMonth(): void;
  onOpen(entry: Entry | null): void;
  onDraft(draft: EntryDraft): void;
  onSave(): void;
  onDelete(entry: Entry): void;
  onDismissEditor(): void;
}) {
  const { t } = useT();
  const data = state.kind === "data" ? state : null;
  const loaded = data?.value;
  // Only an entry still in the loaded month can be deleted and put back.
  const editing = editor && editor.target !== NEW_ENTRY ? loaded?.entries.find((e) => e.id === editor.target) : undefined;
  return (
    <PluginScaffold
      accessory={
        // Present from the start, enabled once a month stands: a first load in flight has no month to write in.
        <AccessoryButton icon="superin_ic_add_circle" label={t("journal_add")} onClick={() => onOpen(null)} disabled={!data} />
      }
    >
      <ScreenContent state={state} onRetry={onRefresh} title={t("journal_title")} inlineError={false}>
        {(content) => (
          <PullToRefresh refreshing={refreshing} onRefresh={onRefresh} className="flex-1">
            <JournalList
              content={content}
              focusEntryId={focusEntryId}
              focusMonth={focusMonth}
              onFocusConsumed={onFocusConsumed}
              today={today}
              timeZone={timeZone}
              onPreviousMonth={onPreviousMonth}
              onNextMonth={onNextMonth}
              onOpen={onOpen}
            />
          </PullToRefresh>
        )}
      </ScreenContent>
      {editor && (
        <EntryEditorSheet
          open={editor.open}
          editing={editor.target !== NEW_ENTRY}
          draft={editor.draft}
          dirty={!sameDraft(editor.draft, editor.seed)}
          today={today}
          // Only once Save or Delete was tried in this editor: before that, a standing error is a refresh's.
          error={editor.attempted ? (data?.error ?? null) : null}
          onDraft={onDraft}
          onSave={onSave}
          onDelete={editing ? () => onDelete(editing) : null}
          onDismiss={onDismissEditor}
        />
      )}
    </PluginScaffold>
  );
}

/** "Today", "Yesterday", else the medium date (JournalScreen.kt dayLabel); shared with the chat card. */
export function dayLabel(day: string, today: string, { t, locale }: Translator): string {
  switch (relativeDay(day, today)) {
    case "today": return t("journal_today");
    case "yesterday": return t("journal_yesterday");
    default: return formatDate(day, locale);
  }
}

/** A mood's glyph on its colour (Mood.kt MoodTile). Decorative: the heading beside it names the mood. */
export function MoodTile({ mood, className }: { mood: Mood; className: string }) {
  return (
    <span aria-hidden className={`grid shrink-0 place-items-center rounded-md ${moodTileClass(mood)} ${className}`}>
      <Icon name={moodIcon(mood)} />
    </span>
  );
}

/**
 * The loaded month as one column: the large title, the month capsule, then the empty state, or the trend card and
 * the month's entries in one inset group. Every item moves with rowMotion: a month step fades one month's rows out
 * and the next one's in.
 */
function JournalList({
  content, focusEntryId, focusMonth, onFocusConsumed, today, timeZone, onPreviousMonth, onNextMonth, onOpen,
}: {
  content: JournalContent;
  focusEntryId: string | null;
  focusMonth: string | null;
  onFocusConsumed(): void;
  today: string;
  timeZone: string;
  onPreviousMonth(): void;
  onNextMonth(): void;
  onOpen(entry: Entry): void;
}) {
  const { t } = useT();
  const { entries } = content;
  const list = useRef<HTMLDivElement>(null);
  // Here, not in the Screen: the list mounts only once ScreenContent's cross-fade into data is done, and its rows
  // must be on the page to be scrolled to.
  useEffect(() => {
    if (focusEntryId === null) return;
    // Until the card's month is in, the list may still be the month shown before the jump (clamped to the current
    // month, as the controller clamps it).
    if (focusMonth !== null && content.month !== (focusMonth < content.currentMonth ? focusMonth : content.currentMonth)) return;
    const row = list.current?.querySelector(`[data-entry-id="${CSS.escape(focusEntryId)}"]`);
    // Animated so the move is legible (animateScrollToItem), unless the user asked for less motion.
    const reduce = matchMedia("(prefers-reduced-motion: reduce)").matches;
    row?.scrollIntoView({ block: "center", behavior: reduce ? "auto" : "smooth" });
    // Spent either way: an entry deleted since the card must not linger across reloads.
    onFocusConsumed();
  }, [focusEntryId, focusMonth, content, onFocusConsumed]);
  return (
    <div ref={list} className="relative flex flex-1 flex-col">
      <AnimatePresence initial={false} mode="popLayout">
        <motion.div key="title" {...ITEM}>
          <LargeTitle>{t("journal_title")}</LargeTitle>
        </motion.div>
        {/* There on an empty month too: one the user can step back from. */}
        <motion.div key="month" {...ITEM} className="px-4">
          <MonthSwitcher month={content.month} canGoNext={canGoNext(content)} onPrevious={onPreviousMonth} onNext={onNextMonth} />
        </motion.div>
        {entries.length === 0 && (
          // Centred in the spare height, and inside the pull, as the shell's empty states are.
          <motion.div key="empty" {...ITEM} className="flex flex-1 flex-col justify-center">
            <IllustratedState pose="rest" title={t("journal_empty_title")} body={t("journal_empty_body")} />
          </motion.div>
        )}
        {entries.length > 0 && (
          // Kept through a month step, so its one summary is all a screen reader hears.
          <motion.div key="trend" {...ITEM} className="px-4 py-2">
            <MoodTrendCard month={content.month} entries={entries} />
          </motion.div>
        )}
        {entries.length > 0 && (
          // One inset group (flat-frosted, JournalScreen.kt insetGroupItem), its rows moving inside it.
          <motion.div key="entries" {...ITEM}>
            <InsetGroup className="relative">
              <AnimatePresence initial={false} mode="popLayout">
                {entries.map((entry, i) => (
                  <motion.div key={entry.id} {...ITEM}>
                    <EntryRow entry={entry} separator={i > 0} today={today} timeZone={timeZone} onOpen={() => onOpen(entry)} />
                  </motion.div>
                ))}
              </AnimatePresence>
            </InsetGroup>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}

/** One entry, a row of the month's inset group: the whole row opens the editor, this screen's route to editing and deleting. */
function EntryRow({ entry, separator, today, timeZone, onOpen }: {
  entry: Entry;
  separator: boolean;
  today: string;
  timeZone: string;
  onOpen(): void;
}) {
  const translator = useT();
  const { t, locale } = translator;
  const day = dayLabel(entry.day, today, translator);
  const time = shownTime(entry, timeZone);
  return (
    <div className="relative">
      {separator && <div aria-hidden className="pointer-events-none absolute end-0 top-0 h-px bg-hairline" style={{ insetInlineStart: TEXT_INDENT }} />}
      <button
        type="button"
        data-entry-id={entry.id}
        onClick={onOpen}
        className="flex w-full items-start gap-3 px-4 py-3 text-start transition-colors duration-200 active:bg-hairline"
      >
        <MoodTile mood={entry.mood} className="size-10" />
        <span className="flex min-w-0 flex-1 flex-col gap-1">
          <span className="text-title-small text-label">{t(moodHeadingKey(entry.mood))}</span>
          {/* "Today · 9:40 PM", or the day alone when the entry was written on another day (spec §5.4). */}
          <span className="text-body-small text-label2">{time === null ? day : t("journal_day_time", day, formatTime(time, locale))}</span>
          <span className="line-clamp-4 text-body-medium break-words whitespace-pre-line text-label">{entry.text}</span>
        </span>
      </button>
    </div>
  );
}
