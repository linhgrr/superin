"use client";
import { useEffect, useEffectEvent, useId, useRef, useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { PlatformContext } from "@/platform/AppEntry";
import { addDays, deviceTimeZone, formatDate, ymdIn } from "@/platform/dates";
import { useT, type Translator } from "@/platform/i18n";
import { useControllerState, usePluginController } from "@/platform/PluginController";
import type { ScreenState } from "@/platform/screenState";
import { Icon } from "@/platform/ui/Icon";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup, Separator } from "@/platform/ui/InsetGroup";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { itemMotion } from "@/platform/ui/motion";
import { AccessoryButton, PluginScaffold } from "@/platform/ui/PluginScaffold";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { SectionHeader } from "@/platform/ui/SectionHeader";
import { useErrorSnackbar, useSnackbar } from "@/platform/ui/Snackbar";
import { draftFrom, draftProblem, draftToInput, newDraft, type ReminderDraft } from "./reminderDraft";
import { ReminderEditorSheet } from "./ReminderEditorSheet";
import { createRemindersApi, type Reminder } from "./remindersApi";
import { RemindersController, type RemindersContent } from "./RemindersController";
import { nextFireText, reminderSummary } from "./remindersLogic";

/** The editor's target while adding: a stored id is a uuid4 hex, never empty (RemindersScreen.kt NEW_REMINDER). */
const NEW_REMINDER = "";

/**
 * The editor (RemindersScreen.kt's `target`, the draft and `actionAttempted`): which reminder (NEW_REMINDER to add
 * one), the fields it opened with (the dirty check), what has been typed since, whether Save was tried in it, and
 * the clock as of the draft's last change, which a one-shot is checked against. Closing keeps it with `open`
 * false, so the sheet slides out still showing what it showed.
 */
export type ReminderEditor = { target: string; seed: ReminderDraft; draft: ReminderDraft; attempted: boolean; open: boolean; now: number };

const sameDraft = (a: ReminderDraft, b: ReminderDraft) =>
  a.text === b.text && a.kind === b.kind && a.interval === b.interval && a.monthDay === b.monthDay && a.date === b.date &&
  a.time === b.time && a.until === b.until && [...a.weekdays].sort().join() === [...b.weekdays].sort().join();

/**
 * Reminders' integration half (RemindersScreen.kt RemindersRoute, RemindersAppEntry.kt Content): the controller's
 * state in, its methods out, so RemindersScreen stays a pure function of its props. It owns what is not the
 * controller's: the editor and the Undo snackbar a delete offers. `params.reminderId` is Reminders' own key, set by
 * the reminders.add tool's card: that reminder's editor opens once it is loaded, once per arrival.
 */
export function RemindersRoute({ platform, params }: { platform: PlatformContext; params: Record<string, string> }) {
  const c = usePluginController(() => new RemindersController(createRemindersApi(platform.http)));
  const state = useControllerState(c);
  const { t } = useT();
  const snackbar = useSnackbar();
  const [timeZone] = useState(deviceTimeZone);
  // What "Today" and "Tomorrow" mean in the day headers (RemindersRoute's LocalDate.now()), re-read on every state
  // change as a recomposition reads it: a list left open past midnight moves on at its next load or write.
  const [now, setNow] = useState(Date.now);
  useEffect(() => c.subscribe(() => setNow(Date.now())), [c]);
  const today = ymdIn(now, timeZone);
  const [editor, setEditor] = useState<ReminderEditor | null>(null);
  useEffect(() => c.refreshIfUnloaded(), [c]);
  const data = state.kind === "data" ? state : null;
  const items = data?.value.items;

  function openEditor(reminder: Reminder | null) {
    const now = Date.now();
    const seed = reminder ? draftFrom(reminder, timeZone) : newDraft(now, timeZone);
    setEditor({ target: reminder?.id ?? NEW_REMINDER, seed, draft: seed, attempted: false, open: true, now });
  }
  // The card's reminder opens once it is loaded, then never again: a later reload does not reopen it, and one not
  // in the list (deleted since the card) opens nothing. A ref, not the effect's re-run, guards the once.
  const pendingEdit = useRef<string | null>(params.reminderId ?? null);
  const openArrived = useEffectEvent((reminder: Reminder) => openEditor(reminder));
  useEffect(() => {
    const id = pendingEdit.current;
    if (id === null || !items) return;
    pendingEdit.current = null;
    const arrived = items.find((r) => r.id === id);
    if (arrived) openArrived(arrived);
  }, [items]);

  // Closing forgets an attempt's failure, so it does not resurface as a snackbar; a failed refresh's Retry was
  // never shown inline and survives.
  const close = (attempted: boolean) => {
    if (attempted) c.errorShown();
    setEditor((e) => e && { ...e, open: false });
  };
  // The sheet draws its own save failure inline; a snackbar would sit behind its scrim, saying it twice.
  useErrorSnackbar({
    error: editor?.open === true && editor.attempted ? undefined : data?.error,
    reloadFailed: data?.reloadFailed === true,
    onRetry: () => c.refresh(),
    onErrorShown: () => c.errorShown(),
  });

  const save = () => {
    if (!editor) return;
    setEditor({ ...editor, attempted: true });
    // Closed only once the write landed, so a failed save keeps the draft in the fields.
    const input = draftToInput(editor.draft, timeZone);
    if (editor.target === NEW_REMINDER) c.create(input, () => close(true));
    else c.update(editor.target, input, () => close(true));
  };
  // Gone at once, then Undo, only on success. Restored exactly as it was, under its own id, its zone and every
  // Repeat field included, not through the draft, which models fewer fields. A new snackbar replaces the one up.
  const remove = (reminder: Reminder) =>
    c.delete(reminder.id, () =>
      snackbar.show({
        text: t("reminders_deleted"),
        action: {
          label: t("reminders_undo"),
          onClick: () => c.restore(reminder.id, { text: reminder.text, at: reminder.at, repeat: reminder.repeat }),
        },
        long: true,
      }),
    );
  return (
    <RemindersScreen
      state={state}
      refreshing={data?.refreshing === true}
      today={today}
      timeZone={timeZone}
      editor={editor}
      onRefresh={() => c.refresh()}
      onOpen={openEditor}
      // The clock is read again with every change, so a one-shot is checked against the time it was picked at.
      onDraft={(draft) => setEditor((e) => e && { ...e, draft, now: Date.now() })}
      onSave={save}
      onDelete={remove}
      onDismissEditor={() => close(editor?.attempted === true)}
    />
  );
}

/**
 * Reminders (RemindersScreen.kt): the large title, then the empty state, or the reminders soonest first, one inset
 * group per day of their next fire. A row opens the editor; its trash deletes it; the accessory adds one.
 *
 * @param today what "Today" and "Tomorrow" mean in the day headers.
 * @param timeZone the zone a reminder's day, summary and next fire are read in, and the editor's.
 * @param editor the editor sheet's state; null until the first open.
 * @param onOpen a reminder to edit, or null for a new one.
 */
export function RemindersScreen({
  state, refreshing, today, timeZone, editor, onRefresh, onOpen, onDraft, onSave, onDelete, onDismissEditor,
}: {
  state: ScreenState<RemindersContent>;
  refreshing: boolean;
  today: string;
  timeZone: string;
  editor: ReminderEditor | null;
  onRefresh(): void;
  onOpen(reminder: Reminder | null): void;
  onDraft(draft: ReminderDraft): void;
  onSave(): void;
  onDelete(reminder: Reminder): void;
  onDismissEditor(): void;
}) {
  const { t } = useT();
  const data = state.kind === "data" ? state : null;
  return (
    <PluginScaffold
      accessory={
        // Present from the start, enabled once a list stands to add to: a first load in flight would offer a dead button.
        <AccessoryButton icon="superin_ic_add_circle" label={t("reminders_add")} onClick={() => onOpen(null)} disabled={!data} />
      }
    >
      <ScreenContent state={state} onRetry={onRefresh} title={t("reminders_title")} inlineError={false}>
        {(content) => (
          <PullToRefresh refreshing={refreshing} onRefresh={onRefresh} className="flex-1">
            <RemindersList items={content.items} today={today} timeZone={timeZone} onOpen={onOpen} onDelete={onDelete} />
          </PullToRefresh>
        )}
      </ScreenContent>
      {editor && (
        <ReminderEditorSheet
          open={editor.open}
          isNew={editor.target === NEW_REMINDER}
          draft={editor.draft}
          today={today}
          dirty={!sameDraft(editor.draft, editor.seed)}
          problem={draftProblem(editor.draft, editor.now, timeZone)}
          // Only once Save was tried in this editor: before that, a standing error is a refresh's.
          error={editor.attempted ? (data?.error ?? null) : null}
          onDraft={onDraft}
          onSave={onSave}
          onDismiss={onDismissEditor}
        />
      )}
    </PluginScaffold>
  );
}

/** A day header's words: "Today", "Tomorrow", or the medium date (RemindersScreen.kt dayLabel). */
function dayLabel(day: string, today: string, { t, locale }: Translator): string {
  if (day === today) return t("reminders_today");
  if (day === addDays(today, 1)) return t("reminders_tomorrow");
  return formatDate(day, locale);
}

/** The reminders by their next fire's day. The list is soonest first, so both the days and each day's rows keep that order. */
function daysOf(items: readonly Reminder[], timeZone: string): [string, Reminder[]][] {
  const days = new Map<string, Reminder[]>();
  for (const r of items) {
    const day = ymdIn(Date.parse(r.next_fire_at), timeZone);
    days.set(day, [...(days.get(day) ?? []), r]);
  }
  return [...days];
}

/**
 * The loaded list as one column: the large title, then the empty state, or one inset group per day, headed by that
 * day. Every item moves with rowMotion.
 */
function RemindersList({ items, today, timeZone, onOpen, onDelete }: {
  items: readonly Reminder[];
  today: string;
  timeZone: string;
  onOpen(reminder: Reminder): void;
  onDelete(reminder: Reminder): void;
}) {
  const translator = useT();
  const { t } = translator;
  return (
    <div className="relative flex flex-1 flex-col">
      <AnimatePresence initial={false} mode="popLayout">
        <motion.div key="title" {...itemMotion}>
          <LargeTitle companion="reminders">{t("reminders_title")}</LargeTitle>
        </motion.div>
        {items.length === 0 && (
          // Centred in the spare height, and inside the pull, as the shell's empty states are.
          <motion.div key="empty" {...itemMotion} className="flex flex-1 flex-col justify-center">
            <IllustratedState pose="reminders" title={t("reminders_empty")} body={t("reminders_empty_body")} />
          </motion.div>
        )}
        {/* "day-", so a day's key can never equal a reminder's id or the keys above. */}
        {daysOf(items, timeZone).map(([day, rows]) => (
          <motion.div key={`day-${day}`} {...itemMotion}>
            <SectionHeader>{dayLabel(day, today, translator)}</SectionHeader>
            <InsetGroup className="relative">
              <AnimatePresence initial={false} mode="popLayout">
                {rows.map((r, i) => (
                  <motion.div key={r.id} {...itemMotion}>
                    <ReminderRow reminder={r} separator={i > 0} today={today} timeZone={timeZone} onOpen={() => onOpen(r)} onDelete={() => onDelete(r)} />
                  </motion.div>
                ))}
              </AnimatePresence>
            </InsetGroup>
          </motion.div>
        ))}
      </AnimatePresence>
    </div>
  );
}

/**
 * One reminder, a row of its day's inset group: its text, its summary and, for a repeating one, its next fire, with
 * delete beside the whole block. The whole row opens the editor through a button laid under delete (ActionCard's
 * pattern), so a tap anywhere but the trash opens it and the row is one stop: the text names it, the lines describe it.
 */
function ReminderRow({ reminder, separator, today, timeZone, onOpen, onDelete }: {
  reminder: Reminder;
  separator: boolean;
  today: string;
  timeZone: string;
  onOpen(): void;
  onDelete(): void;
}) {
  const translator = useT();
  const { t, locale } = translator;
  const textId = useId();
  const linesId = useId();
  return (
    <div className="relative flex items-center gap-2 p-4">
      {separator && <Separator />}
      <button
        type="button"
        aria-labelledby={textId}
        aria-describedby={linesId}
        onClick={onOpen}
        className="absolute inset-0 transition-colors duration-200 hover:bg-hairline active:bg-hairline"
      />
      <Icon name="reminders_ic_app" size={20} className="me-2 shrink-0 text-tint" />
      <div aria-hidden className="flex min-w-0 flex-1 flex-col gap-1">
        <span id={textId} className="text-title-small break-words text-label">{reminder.text}</span>
        <span id={linesId} className="flex flex-col gap-1">
          <span className="text-body-medium text-label2">{reminderSummary(reminder, translator, timeZone, today)}</span>
          {/* Repeating only: a one-time reminder's summary already carries its moment. */}
          {reminder.repeat !== null && (
            <span className="text-label-small text-label2">{t("reminders_next", nextFireText(reminder, locale, timeZone))}</span>
          )}
        </span>
      </div>
      {/* `relative`, so it sits above the row's open button. Named by the reminder: a column of "Delete"s says nothing. */}
      <button
        type="button"
        aria-label={t("reminders_cd_delete", reminder.text)}
        onClick={onDelete}
        className="relative grid size-12 shrink-0 place-items-center rounded-md text-label2 hover:bg-red-soft hover:text-red"
      >
        <Icon name="superin_ic_delete" />
      </button>
    </div>
  );
}
