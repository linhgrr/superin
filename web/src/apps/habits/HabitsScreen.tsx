"use client";
import { useEffect, useRef, useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { PlatformContext } from "@/platform/AppEntry";
import { useT } from "@/platform/i18n";
import { useControllerState, usePluginController, useResume } from "@/platform/PluginController";
import type { ScreenState } from "@/platform/screenState";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup, Separator } from "@/platform/ui/InsetGroup";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { itemMotion } from "@/platform/ui/motion";
import { AccessoryButton, PluginScaffold } from "@/platform/ui/PluginScaffold";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { useRevealOnce } from "@/platform/ui/scroll";
import { useErrorSnackbar } from "@/platform/ui/Snackbar";
import { createHabitsApi, type Habit } from "./habitsApi";
import { activeCount, doneToday, HabitsController, isWriting, type HabitsContent } from "./HabitsController";
import { HabitEditorSheet } from "./HabitEditorSheet";
import { HabitSheet } from "./HabitSheet";
import { pausedLabel } from "./habitsLogic";
import { HabitBody } from "./HabitWeek";
import { PauseSheet, type PauseKind } from "./PauseSheet";

/** The editor's target while adding: a stored id is a Mongo ObjectId, never empty (HabitsScreen.kt NEW_HABIT). */
const NEW_HABIT = "";

/**
 * The name editor (HabitsScreen.kt's `target`, `seed`, `name` and `editAttempted`): which habit (NEW_HABIT to
 * add), the name it opened with (the dirty check), what has been typed since, and whether Save was tried in it.
 * Closing keeps it with `open` false, so the sheet slides out still showing what it showed.
 */
export type HabitEditor = { target: string; seed: string; name: string; attempted: boolean; open: boolean };

/**
 * The pause sheet (HabitsScreen.kt's `pausing` and `pauseAttempted`): which habit and its name (taken as it opens,
 * so the title survives the slide-out), the first day back picked so far, and the last choice made in it (null:
 * none yet, so a standing error is not its own). Closing keeps it with `open` false, so the sheet slides out still
 * showing it.
 */
export type PauseChoice = {
  habitId: string;
  name: string;
  backOn: string | null;
  chosen: PauseKind | null;
  open: boolean;
};

/**
 * Habits' integration half (HabitsScreen.kt HabitsRoute, HabitsAppEntry.kt Content): the controller's state in,
 * its methods out, so HabitsScreen stays a pure function of its props. It owns what is not the controller's: the
 * name editor, the pause sheet, and whether a Delete or a Resume was tried in the open sheet. `params.habitId` is
 * Habits' own key, set by its chat card: that habit is scrolled to and opened once it is listed, once per arrival.
 */
export function HabitsRoute({ platform, params }: { platform: PlatformContext; params: Record<string, string> }) {
  const c = usePluginController(() => new HabitsController(createHabitsApi(platform.http)));
  const state = useControllerState(c);
  const [editor, setEditor] = useState<HabitEditor | null>(null);
  const [pause, setPause] = useState<PauseChoice | null>(null);
  // The habit whose sheet tried a Delete or a Resume; a sheet opened since, or closed, has not.
  const [sheetTried, setSheetTried] = useState<string | null>(null);
  // On arrival and on every return: a list read yesterday shows yesterday's dots.
  useResume(() => c.refreshIfUnloaded());
  const data = state.kind === "data" ? state : null;
  const habits = data?.value.habits;
  const detail = data?.value.detail ?? null;
  const sheetOpen = detail !== null && habits?.some((h) => h.id === detail.habitId) === true;
  const sheetAttempted = detail !== null && sheetTried === detail.habitId;
  // Once per arrival from a card, so a later reload does not reopen it.
  const pendingOpen = useRef<string | null>(params.habitId ?? null);
  useEffect(() => {
    const id = pendingOpen.current;
    if (id === null || !habits) return;
    // Loaded and not listed (deleted since the card): dropped, or it would linger across reloads.
    pendingOpen.current = null;
    if (habits.some((h) => h.id === id)) c.openHabit(id);
  }, [c, habits]);
  // A sheet draws its own save, delete, resume or pause failure inline; the snackbar would sit behind its scrim.
  const inlineError = (editor?.open === true && editor.attempted) || (sheetOpen && sheetAttempted) ||
    (pause?.open === true && pause.chosen !== null);
  useErrorSnackbar({
    error: inlineError ? undefined : data?.error,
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
    if (sheetAttempted) c.errorShown();
    setSheetTried(null);
  };
  // As closeEditor: a failed choice's error does not resurface as a snackbar.
  const closePause = (attempted: boolean) => {
    if (attempted) c.errorShown();
    setPause((p) => p && { ...p, open: false });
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
      pause={pause}
      sheetAttempted={sheetAttempted}
      onRefresh={() => c.refresh()}
      onToggle={(id, day, on) => c.toggle(id, day, on)}
      onResume={(id) => c.resume(id)}
      onOpenHabit={(id) => c.openHabit(id)}
      onCloseSheet={closeSheet}
      onAdd={() => openEditor(NEW_HABIT, "")}
      // Hands over to the name editor rather than stacking a second sheet on this one.
      onRename={(habit) => {
        closeSheet();
        openEditor(habit.id, habit.name);
      }}
      onDelete={(id) => {
        setSheetTried(id);
        c.delete(id);
      }}
      // Hands over to the pause sheet, as Rename to the editor, rather than stacking a second sheet.
      onPause={(habit) => {
        closeSheet();
        setPause({ habitId: habit.id, name: habit.name, backOn: null, chosen: null, open: true });
      }}
      // In the sheet, which stays open: the button turns into Pause once it lands, or the error shows there.
      onSheetResume={(id) => {
        setSheetTried(id);
        c.resume(id);
      }}
      onBackOn={(day) => setPause((p) => p && { ...p, backOn: day })}
      // Closed only once the pause lands, so a refused one keeps the choices and says why.
      // Nothing once the sheet is sliding out: a choice tapped then would pause behind the user's back.
      onPauseChoice={(resumeOn) => {
        if (!pause?.open) return;
        setPause({ ...pause, chosen: resumeOn === null ? "open" : "date" });
        c.pause(pause.habitId, resumeOn, () => closePause(true));
      }}
      onDismissPause={() => closePause(pause !== null && pause.chosen !== null)}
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
 * @param pause the pause sheet's state; null until the first open.
 * @param sheetAttempted whether the open sheet tried a Delete or a Resume: only then is the standing error its own.
 * @param onResume a row's Resume; `onSheetResume` the sheet's, whose failure the sheet draws.
 */
export function HabitsScreen({
  state, refreshing, scrollToHabitId, editor, pause, sheetAttempted,
  onRefresh, onToggle, onResume, onOpenHabit, onCloseSheet, onAdd, onRename, onDelete, onPause, onSheetResume,
  onBackOn, onPauseChoice, onDismissPause, onName, onSave, onDismissEditor,
}: {
  state: ScreenState<HabitsContent>;
  refreshing: boolean;
  scrollToHabitId: string | null;
  editor: HabitEditor | null;
  pause: PauseChoice | null;
  sheetAttempted: boolean;
  onRefresh(): void;
  onToggle(id: string, day: string, checked: boolean): void;
  onResume(id: string): void;
  onOpenHabit(id: string): void;
  onCloseSheet(): void;
  onAdd(): void;
  onRename(habit: Habit): void;
  onDelete(id: string): void;
  onPause(habit: Habit): void;
  onSheetResume(id: string): void;
  onBackOn(day: string): void;
  onPauseChoice(resumeOn: string | null): void;
  onDismissPause(): void;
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
            <HabitList
              content={content}
              scrollToHabitId={scrollToHabitId}
              onOpenHabit={onOpenHabit}
              onToggle={onToggle}
              onResume={onResume}
            />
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
          error={sheetAttempted ? (data.error ?? null) : null}
          writing={sheetHabit !== null && isWriting(data.value, sheetHabit.id)}
          onPause={() => sheetHabit && onPause(sheetHabit)}
          onResume={() => sheetHabit && onSheetResume(sheetHabit.id)}
          onRename={() => sheetHabit && onRename(sheetHabit)}
          onDelete={() => sheetHabit && onDelete(sheetHabit.id)}
          onDismiss={onCloseSheet}
        />
      )}
      {data && pause && (
        <PauseSheet
          open={pause.open}
          name={pause.name}
          today={data.value.today}
          backOn={pause.backOn}
          // While a write on the habit is in flight both choices wait, and the one made shows a spinner.
          writing={isWriting(data.value, pause.habitId)}
          chosen={pause.chosen}
          // Only once a choice was made in it: before that, a standing error is not its own.
          error={pause.chosen !== null ? (data.error ?? null) : null}
          onBackOn={onBackOn}
          onPause={onPauseChoice}
          onDismiss={onDismissPause}
        />
      )}
    </PluginScaffold>
  );
}

/**
 * The loaded list as one column: the large title, then the empty state, or the done-today line and the habits in
 * one inset group. Every row moves with rowMotion.
 */
function HabitList({ content, scrollToHabitId, onOpenHabit, onToggle, onResume }: {
  content: HabitsContent;
  scrollToHabitId: string | null;
  onOpenHabit(id: string): void;
  onToggle(id: string, day: string, checked: boolean): void;
  onResume(id: string): void;
}) {
  const { t, plural } = useT();
  const { habits, today } = content;
  // Once per screen: a reload that remounts the row does not pull the list back to it.
  const scrollOnce = useRevealOnce("start");
  // Paused habits are out of both numbers (plan 2c ruling 9).
  const active = activeCount(content);
  const line = plural("habits_done_today", active, doneToday(content), active);
  return (
    <div className="relative flex flex-1 flex-col">
      <AnimatePresence initial={false} mode="popLayout">
        <motion.div key="title" {...itemMotion}>
          <LargeTitle companion="habits">{t("habits_title")}</LargeTitle>
        </motion.div>
        {habits.length === 0 && (
          // Centred in the spare height, and inside the pull, as the shell's empty states are.
          <motion.div key="empty" {...itemMotion} className="flex flex-1 flex-col justify-center">
            <IllustratedState pose="habits" title={t("habits_empty_title")} body={t("habits_empty_body")} />
          </motion.div>
        )}
        {active > 0 && (
          // A check-in changes the count: the line cross-fades rather than snapping. With every habit paused there is
          // no line, never "0 of 0" (Fable gate 2c item 8): it fades out and the habits slide up.
          <motion.div key="done" {...itemMotion} className="relative grid px-4 py-3">
            <AnimatePresence mode="popLayout" initial={false}>
              {/* Only the incoming count is spoken. */}
              <FadeSwap key={line} presentProps={{ "aria-live": "polite" }} className="text-title-medium text-label">
                {line}
              </FadeSwap>
            </AnimatePresence>
          </motion.div>
        )}
        {habits.length > 0 && (
          // One inset group (flat-frosted, HabitsScreen.kt insetGroupItem), its rows moving inside it.
          <motion.div key="habits" {...itemMotion}>
            <InsetGroup className="relative">
              <AnimatePresence initial={false} mode="popLayout">
                {habits.map((habit, i) => (
                  <motion.div key={habit.id} {...itemMotion}>
                    <HabitRow
                      habit={habit}
                      today={today}
                      separator={i > 0}
                      writing={isWriting(content, habit.id)}
                      scrollRef={habit.id === scrollToHabitId ? scrollOnce : undefined}
                      onOpen={() => onOpenHabit(habit.id)}
                      onToggle={(day, on) => onToggle(habit.id, day, on)}
                      onResume={() => onResume(habit.id)}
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

/**
 * One habit, a row of its inset group. The row opens the habit through a button laid under its dots (ActionCard's
 * pattern: buttons never nest), and each dot is its own toggle above it. Scrolled to, it stops under the floating
 * back button rather than behind it. Paused, its name and streak dim, it says when it is back under the name, and
 * offers Resume at the end of the streak; its dots stay at full strength and toggleable, since a check-in on a paused
 * day counts (Fable gate 2c item 3).
 */
function HabitRow({ habit, today, separator, writing, scrollRef, onOpen, onToggle, onResume }: {
  habit: Habit;
  today: string;
  separator: boolean;
  writing: boolean;
  scrollRef?: (el: HTMLElement | null) => void;
  onOpen(): void;
  onToggle(day: string, checked: boolean): void;
  onResume(): void;
}) {
  const translator = useT();
  return (
    <div ref={scrollRef} className="relative scroll-mt-[calc(env(safe-area-inset-top)+62px)]">
      {separator && <Separator />}
      <button
        type="button"
        aria-label={habit.name}
        onClick={onOpen}
        className="absolute inset-0 transition-colors duration-200 active:bg-hairline"
      />
      <div className="p-4">
        <HabitBody
          name={habit.name}
          streak={habit.streak}
          week={habit.week}
          anchor={today}
          weekPaused={habit.week_paused}
          pausedLabel={pausedLabel(habit, translator)}
          onResume={onResume}
          resumeDisabled={writing}
          onToggle={onToggle}
        />
      </div>
    </div>
  );
}
