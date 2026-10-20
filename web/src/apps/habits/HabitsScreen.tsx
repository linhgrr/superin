"use client";
import { useEffect, useRef, useState, type Ref } from "react";
import { AnimatePresence, motion, useIsPresent } from "motion/react";
import type { PlatformContext } from "@/platform/AppEntry";
import { useT } from "@/platform/i18n";
import { useControllerState, usePluginController, useResume } from "@/platform/PluginController";
import type { ScreenState } from "@/platform/screenState";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { fadeMotion, rowMotion } from "@/platform/ui/motion";
import { AccessoryButton, PluginScaffold } from "@/platform/ui/PluginScaffold";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { useErrorSnackbar } from "@/platform/ui/Snackbar";
import { createHabitsApi, type Habit } from "./habitsApi";
import { doneToday, HabitsController, type HabitsContent } from "./HabitsController";
import { HabitEditorSheet } from "./HabitEditorSheet";
import { HabitSheet } from "./HabitSheet";
import { HabitBody } from "./HabitWeek";

/** The editor's target while adding: a stored id is a Mongo ObjectId, never empty (HabitsScreen.kt NEW_HABIT). */
const NEW_HABIT = "";

/** A top-level item of the list: fades in and out, and slides when one above it comes or goes. */
const ITEM = { ...rowMotion, layout: "position" } as const;

/**
 * The name editor (HabitsScreen.kt's `target`, `seed`, `name` and `editAttempted`): which habit (NEW_HABIT to
 * add), the name it opened with (the dirty check), what has been typed since, and whether Save was tried in it.
 * Closing keeps it with `open` false, so the sheet slides out still showing what it showed.
 */
export type HabitEditor = { target: string; seed: string; name: string; attempted: boolean; open: boolean };

/**
 * Habits' integration half (HabitsScreen.kt HabitsRoute, HabitsAppEntry.kt Content): the controller's state in,
 * its methods out, so HabitsScreen stays a pure function of its props. It owns what is not the controller's: the
 * name editor, and whether a Delete was tried in the open sheet. `params.habitId` is Habits' own key, set by its
 * chat card: that habit is scrolled to and opened once it is listed, once per arrival.
 */
export function HabitsRoute({ platform, params }: { platform: PlatformContext; params: Record<string, string> }) {
  const c = usePluginController(() => new HabitsController(createHabitsApi(platform.http)));
  const state = useControllerState(c);
  const [editor, setEditor] = useState<HabitEditor | null>(null);
  // The habit whose sheet tried a Delete; a sheet opened since, or closed, has not.
  const [deleteTried, setDeleteTried] = useState<string | null>(null);
  // On arrival and on every return: a list read yesterday shows yesterday's dots.
  useResume(() => c.refreshIfUnloaded());
  const data = state.kind === "data" ? state : null;
  const habits = data?.value.habits;
  const detail = data?.value.detail ?? null;
  const sheetOpen = detail !== null && habits?.some((h) => h.id === detail.habitId) === true;
  const deleteAttempted = detail !== null && deleteTried === detail.habitId;
  // Once per arrival from a card, so a later reload does not reopen it.
  const pendingOpen = useRef<string | null>(params.habitId ?? null);
  useEffect(() => {
    const id = pendingOpen.current;
    if (id === null || !habits) return;
    // Loaded and not listed (deleted since the card): dropped, or it would linger across reloads.
    pendingOpen.current = null;
    if (habits.some((h) => h.id === id)) c.openHabit(id);
  }, [c, habits]);
  // A sheet draws its own save or delete failure inline; the snackbar would sit behind its scrim.
  useErrorSnackbar({
    error: (editor?.open === true && editor.attempted) || (sheetOpen && deleteAttempted) ? undefined : data?.error,
    reloadFailed: data?.reloadFailed === true,
    onRetry: () => c.refresh(),
    onErrorShown: () => c.errorShown(),
  });
  const openEditor = (target: string, start: string) =>
    setEditor({ target, seed: start, name: start, attempted: false, open: true });
  // Closing forgets a failed attempt's error, so it does not resurface as a snackbar.
  const closeEditor = (attempted: boolean) => {
    if (attempted) c.errorShown();
    setEditor((e) => e && { ...e, open: false });
  };
  const closeSheet = () => {
    c.closeHabit();
    if (deleteAttempted) c.errorShown();
    setDeleteTried(null);
  };
  const save = () => {
    if (!editor) return;
    setEditor({ ...editor, attempted: true });
    const name = editor.name.trim();
    // Closed only once the write's answer is on screen, so a failed save keeps the name in the field.
    if (editor.target === NEW_HABIT) c.create(name, () => closeEditor(true));
    else c.rename(editor.target, name, () => closeEditor(true));
  };
  return (
    <HabitsScreen
      state={state}
      refreshing={data?.refreshing === true}
      scrollToHabitId={params.habitId ?? null}
      editor={editor}
      deleteAttempted={deleteAttempted}
      onRefresh={() => c.refresh()}
      onToggle={(id, day, on) => c.toggle(id, day, on)}
      onOpenHabit={(id) => c.openHabit(id)}
      onCloseSheet={closeSheet}
      onAdd={() => openEditor(NEW_HABIT, "")}
      // Hands over to the name editor rather than stacking a second sheet on this one.
      onRename={(habit) => {
        closeSheet();
        openEditor(habit.id, habit.name);
      }}
      onDelete={(id) => {
        setDeleteTried(id);
        c.delete(id);
      }}
      onName={(name) => setEditor((e) => e && { ...e, name })}
      onSave={save}
      onDismissEditor={() => closeEditor(editor?.attempted === true)}
    />
  );
}

/**
 * Habits (HabitsScreen.kt, layout A): the large title, how many are done today, then the habits in one inset
 * group, whose dots each toggle their day. A row opens the habit's sheet; the accessory adds one.
 *
 * @param scrollToHabitId the habit a tapped chat card was about: scrolled to once, when it is listed.
 * @param editor the name editor's state; null until the first open.
 * @param deleteAttempted whether the open sheet tried a Delete: only then is the standing error its own.
 */
export function HabitsScreen({
  state, refreshing, scrollToHabitId, editor, deleteAttempted,
  onRefresh, onToggle, onOpenHabit, onCloseSheet, onAdd, onRename, onDelete, onName, onSave, onDismissEditor,
}: {
  state: ScreenState<HabitsContent>;
  refreshing: boolean;
  scrollToHabitId: string | null;
  editor: HabitEditor | null;
  deleteAttempted: boolean;
  onRefresh(): void;
  onToggle(id: string, day: string, checked: boolean): void;
  onOpenHabit(id: string): void;
  onCloseSheet(): void;
  onAdd(): void;
  onRename(habit: Habit): void;
  onDelete(id: string): void;
  onName(name: string): void;
  onSave(): void;
  onDismissEditor(): void;
}) {
  const { t } = useT();
  const data = state.kind === "data" ? state : null;
  const detail = data?.value.detail ?? null;
  const sheetHabit = (detail && data?.value.habits.find((h) => h.id === detail.habitId)) ?? null;
  return (
    <PluginScaffold
      accessory={
        // There from the start, live once the first load lands: a create's result goes into the loaded list.
        <AccessoryButton icon="superin_ic_add_circle" label={t("habits_add")} onClick={onAdd} disabled={!data} />
      }
    >
      <ScreenContent state={state} onRetry={onRefresh} title={t("habits_title")} inlineError={false}>
        {(content) => (
          <PullToRefresh refreshing={refreshing} onRefresh={onRefresh} className="flex-1">
            <HabitList content={content} scrollToHabitId={scrollToHabitId} onOpenHabit={onOpenHabit} onToggle={onToggle} />
          </PullToRefresh>
        )}
      </ScreenContent>
      {editor && (
        <HabitEditorSheet
          open={editor.open}
          editing={editor.target !== NEW_HABIT}
          name={editor.name}
          dirty={editor.name !== editor.seed}
          // Only once Save was tried in this editor: before that, a standing error is a refresh's, not a save's.
          error={editor.attempted ? (data?.error ?? null) : null}
          onName={onName}
          onSave={onSave}
          onDismiss={onDismissEditor}
        />
      )}
      {data && (
        <HabitSheet
          habit={sheetHabit}
          detail={sheetHabit && detail}
          today={data.value.today}
          error={deleteAttempted ? (data.error ?? null) : null}
          onRename={() => sheetHabit && onRename(sheetHabit)}
          onDelete={() => sheetHabit && onDelete(sheetHabit.id)}
          onDismiss={onCloseSheet}
        />
      )}
    </PluginScaffold>
  );
}

/**
 * The loaded list as one column: the large title, then the empty state, or the done-today line and the habits in
 * one inset group. Every row moves with rowMotion.
 */
function HabitList({ content, scrollToHabitId, onOpenHabit, onToggle }: {
  content: HabitsContent;
  scrollToHabitId: string | null;
  onOpenHabit(id: string): void;
  onToggle(id: string, day: string, checked: boolean): void;
}) {
  const { t, plural } = useT();
  const { habits, today } = content;
  // Once per screen: a reload that remounts the row does not pull the list back to it.
  const scrolled = useRef(false);
  const scrollOnce = (el: HTMLElement | null) => {
    if (!el || scrolled.current) return;
    scrolled.current = true;
    // Animated so the move is legible (animateScrollToItem), unless the user asked for less motion.
    const reduce = matchMedia("(prefers-reduced-motion: reduce)").matches;
    el.scrollIntoView({ block: "start", behavior: reduce ? "auto" : "smooth" });
  };
  const line = plural("habits_done_today", habits.length, doneToday(content), habits.length);
  return (
    <div className="relative flex flex-1 flex-col">
      <AnimatePresence initial={false} mode="popLayout">
        <motion.div key="title" {...ITEM}>
          <LargeTitle>{t("habits_title")}</LargeTitle>
        </motion.div>
        {habits.length === 0 && (
          // Centred in the spare height, and inside the pull, as the shell's empty states are.
          <motion.div key="empty" {...ITEM} className="flex flex-1 flex-col justify-center">
            <IllustratedState pose="rest" title={t("habits_empty_title")} body={t("habits_empty_body")} />
          </motion.div>
        )}
        {habits.length > 0 && (
          // A check-in changes the count: the line cross-fades rather than snapping.
          <motion.div key="done" {...ITEM} className="relative grid px-4 py-3">
            <AnimatePresence mode="popLayout" initial={false}>
              <DoneLine key={line} text={line} />
            </AnimatePresence>
          </motion.div>
        )}
        {habits.length > 0 && (
          // One inset group (flat-frosted, HabitsScreen.kt insetGroupItem), its rows moving inside it.
          <motion.div key="habits" {...ITEM}>
            <InsetGroup className="relative">
              <AnimatePresence initial={false} mode="popLayout">
                {habits.map((habit, i) => (
                  <motion.div key={habit.id} {...ITEM}>
                    <HabitRow
                      habit={habit}
                      today={today}
                      separator={i > 0}
                      scrollRef={habit.id === scrollToHabitId ? scrollOnce : undefined}
                      onOpen={() => onOpenHabit(habit.id)}
                      onToggle={(day, on) => onToggle(habit.id, day, on)}
                    />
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

/** The outgoing count only fades on screen: only the incoming one is spoken. `ref` is popLayout's. */
function DoneLine({ text, ref }: { text: string; ref?: Ref<HTMLSpanElement> }) {
  const present = useIsPresent();
  return (
    <motion.span
      ref={ref}
      {...fadeMotion}
      aria-live={present ? "polite" : undefined}
      aria-hidden={present ? undefined : true}
      className="text-title-medium text-label"
    >
      {text}
    </motion.span>
  );
}

/**
 * One habit, a row of its inset group. The row opens the habit through a button laid under its dots (ActionCard's
 * pattern: buttons never nest), and each dot is its own toggle above it. Scrolled to, it stops under the floating
 * back button rather than behind it.
 */
function HabitRow({ habit, today, separator, scrollRef, onOpen, onToggle }: {
  habit: Habit;
  today: string;
  separator: boolean;
  scrollRef?: (el: HTMLElement | null) => void;
  onOpen(): void;
  onToggle(day: string, checked: boolean): void;
}) {
  return (
    <div ref={scrollRef} className="relative scroll-mt-[calc(env(safe-area-inset-top)+62px)]">
      {separator && <div aria-hidden className="absolute start-4 end-0 top-0 h-px bg-hairline" />}
      <button
        type="button"
        aria-label={habit.name}
        onClick={onOpen}
        className="absolute inset-0 transition-colors duration-200 active:bg-hairline"
      />
      <div className="p-4">
        <HabitBody name={habit.name} streak={habit.streak} week={habit.week} anchor={today} onToggle={onToggle} />
      </div>
    </div>
  );
}
