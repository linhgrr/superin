"use client";
import { useState, type ReactNode, type Ref } from "react";
import { AnimatePresence, motion, useIsPresent } from "motion/react";
import { firstDayOfWeek } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { ConfirmDialog } from "@/platform/ui/Dialog";
import { Icon } from "@/platform/ui/Icon";
import { fadeMotion } from "@/platform/ui/motion";
import { InlineError } from "@/platform/ui/ScreenContent";
import { SectionHeader } from "@/platform/ui/SectionHeader";
import { Sheet } from "@/platform/ui/Sheet";
import { resolve, type UserMessage } from "@/platform/userMessage";
import type { Habit, HabitStats } from "./habitsApi";
import type { HabitDetail } from "./HabitsController";
import { twelveWeeks } from "./habitsLogic";

/**
 * A habit's detail (HabitSheet.kt): its streak, best streak and total, the last twelve weeks, Rename and Delete.
 * Delete asks first: a habit's history cannot be brought back.
 *
 * @param habit the open habit and `detail` its sheet, both null once it closed. The sheet keeps drawing the last
 *   ones while it slides out.
 * @param error a failed Delete standing over the list, drawn here because the scrim hides the screen's snackbar;
 *   HabitsScreen passes it only once Delete was tried.
 */
export function HabitSheet({ habit, detail, today, error, onRename, onDelete, onDismiss }: {
  habit: Habit | null;
  detail: HabitDetail | null;
  today: string;
  error: UserMessage | null;
  onRename(): void;
  onDelete(): void;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t } = translator;
  const [confirmDelete, setConfirmDelete] = useState(false);
  // What the sheet last showed, so it slides out still showing it.
  const [shown, setShown] = useState(habit && detail && { habit, detail });
  if (habit && detail && (shown?.habit !== habit || shown.detail !== detail)) setShown({ habit, detail });
  if (!shown) return null;
  const { stats } = shown.detail;
  const inlineError = shown.detail.error ?? error;
  // Stats that failed to load leave only the error: the block shrinks away, its gap with it.
  const statsShown = stats !== null || shown.detail.error === null;
  return (
    <Sheet
      open={habit !== null}
      onOpenChange={(o) => !o && onDismiss()}
      title={shown.habit.name}
      bare
      // While the confirm is up, Escape is the dialog's, and reads as Cancel.
      onEscapeKeyDown={(e) => {
        if (!confirmDelete) return;
        e.preventDefault();
        setConfirmDelete(false);
      }}
    >
      <div className="flex flex-col px-4 pb-6">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="line-clamp-2 text-title-large break-words text-label">{shown.habit.name}</p>
        <AnimatedRow shown={statsShown} className="pt-3">
          {/* The stats land after the sheet opens: the spinner cross-fades into them, keyed on whether they have
              arrived, so a refetch updates in place. No initial={false}: a spinner mounted under it never turns. */}
          <AnimatePresence mode="popLayout">
            {stats ? (
              <Faded key="stats">
                <StatsBlock stats={stats} today={today} />
              </Faded>
            ) : (
              <Faded key="loading">
                <span role="progressbar" aria-label={t("superin_cd_loading")} className="grid place-items-center py-4 text-tint">
                  <Icon name="superin_ic_progress_activity" size={32} className="animate-spin" />
                </span>
              </Faded>
            )}
          </AnimatePresence>
        </AnimatedRow>
        <AnimatedRow shown={inlineError !== null} className="pt-3">
          {inlineError && <InlineError text={resolve(translator, inlineError)} />}
        </AnimatedRow>
        {/* Slides as the blocks above grow and shrink. */}
        <motion.div layout="position" className="flex items-center pt-3">
          <button
            type="button"
            onClick={() => setConfirmDelete(true)}
            className="-ms-3 min-h-12 rounded-full px-3 text-label-large text-red"
          >
            {t("habits_delete")}
          </button>
          <span className="flex-1" />
          <button
            type="button"
            onClick={onRename}
            className="min-h-10 rounded-full border border-outline px-5 text-label-large text-tint"
          >
            {t("habits_rename")}
          </button>
        </motion.div>
      </div>
      {/* Inside the sheet's DOM, so a tap on the dialog is not a press outside the sheet. */}
      <ConfirmDialog
        open={confirmDelete}
        title={t("habits_delete_title")}
        body={t("habits_delete_body")}
        confirmLabel={t("habits_delete_confirm")}
        cancelLabel={t("habits_cancel")}
        destructive
        onConfirm={() => {
          setConfirmDelete(false);
          onDelete();
        }}
        onCancel={() => setConfirmDelete(false)}
      />
    </Sheet>
  );
}

/** A cross-fading child: the outgoing one only fades on screen, so the spinner and the stats are never spoken
 *  together. `ref` is popLayout's, which measures the outgoing child to pop it out of the flow. */
function Faded({ children, ref }: { children: ReactNode; ref?: Ref<HTMLDivElement> }) {
  const present = useIsPresent();
  return (
    <motion.div ref={ref} {...fadeMotion} aria-hidden={present ? undefined : true}>
      {children}
    </motion.div>
  );
}

function StatsBlock({ stats, today }: { stats: HabitStats; today: string }) {
  const { t } = useT();
  return (
    <div className="flex flex-col">
      <div className="flex gap-2">
        <StatTile value={stats.streak} label={t("habits_stat_streak")} />
        <StatTile value={stats.best_streak} label={t("habits_stat_best")} />
        <StatTile value={stats.total} label={t("habits_stat_total")} />
      </div>
      <SectionHeader>{t("habits_last_12_weeks")}</SectionHeader>
      <CheckInGrid days={stats.days} today={today} />
    </div>
  );
}

/** "12 / Current streak" on the sheet's card colour: the label2 caption on gray-fill fails AA. */
function StatTile({ value, label }: { value: number; label: string }) {
  return (
    <div className="flex min-w-0 flex-1 flex-col gap-1 rounded-md bg-card p-3">
      <span className="text-headline-small text-label">{value}</span>
      <span className="text-label-medium text-label2">{label}</span>
    </div>
  );
}

/** Twelve week columns, the app language's first weekday on top. One description for the whole grid: 84 squares
 *  read one by one would be noise. */
function CheckInGrid({ days, today }: { days: readonly string[]; today: string }) {
  const { plural, locale } = useT();
  const weeks = twelveWeeks(today, firstDayOfWeek(locale));
  const checked = new Set(days);
  // The drawn days only: the stats route's 84 can reach up to six days before the first column.
  const shown = weeks.flat().filter((d) => d !== null && checked.has(d)).length;
  return (
    <div role="img" aria-label={plural("habits_grid_description", shown, shown)} className="flex gap-1">
      {weeks.map((week) => (
        <div key={week[0]} className="flex min-w-0 flex-1 flex-col gap-1">
          {week.map((day, i) => (
            <div
              key={i}
              className={`aspect-square w-full rounded-xs ${day === null ? "" : checked.has(day) ? "bg-tint" : "bg-gray-fill"}`}
            />
          ))}
        </div>
      ))}
    </div>
  );
}
