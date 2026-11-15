"use client";
import { AnimatePresence, motion } from "motion/react";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleChip } from "@/platform/ui/CapsuleChip";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { GlideHeight } from "@/platform/ui/GlideHeight";
import { InsetRow } from "@/platform/ui/InsetGroup";
import { fast } from "@/platform/ui/motion";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { LAST_DAY, lastDaySelected, monthStartNote, monthStartPreview, monthStartSaveState, monthStartValue } from "./expensesLogic";

/** The days 1 to 31; the grid lays them a week to a row, so they read like a calendar page (spec §5.3). */
const DAYS = Array.from({ length: LAST_DAY }, (_, i) => i + 1);

/**
 * The month-start sheet (MonthStartSheet.kt, pay-period spec §5.3): a "Last day" chip, the days 1 to 31 as a
 * calendar-like grid, a note that names the fallback month for 29 to 31, and a preview of this month's days under the
 * selection. The selection lives in ExpensesRoute, as every editor's draft does; its rules are expensesLogic's pure
 * functions. Save hands it to the route, which PUTs it and closes the sheet once that lands.
 *
 * @param current the stored start day: the selection opens on it, and Save stays disabled while it is still selected.
 * @param today the device's day, which the note's fallback month and the preview count from.
 * @param error a failed Save, drawn here because the scrim hides the screen's snackbar; passed only once one was tried.
 * @param pending a Save is out: Save is dimmed, disabled and busy, the days and "Last day" are dimmed and take no pick,
 *   and dismissing asks nothing (monthStartSaveState).
 */
export function MonthStartSheet({ open, current, selected, pending, today, error, onSelect, onSave, onDismiss }: {
  open: boolean;
  current: number;
  selected: number;
  pending: boolean;
  today: string;
  error: UserMessage | null;
  onSelect(day: number): void;
  onSave(): void;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t } = translator;
  const title = t("expenses_month_start_title");
  const save = monthStartSaveState(selected, current, pending);
  return (
    // A changed pick asks "Discard changes?" on a swipe or a scrim tap, as every editor does; one on its way does not.
    <EditorSheet open={open} title={title} dirty={save.dirty} onDismiss={onDismiss}>
      {/* No gap: a row that comes and goes brings its own, so the gap eases with it. */}
      <div className="flex flex-col pb-8">
        <div className="flex items-center gap-2 px-4">
          {/* The sheet's title already names it for assistive tech. */}
          <p aria-hidden className="min-w-0 flex-1 text-title-large text-label">{title}</p>
          {/* A 40px pill inside a 48px target, as the budget editor's; it eases to and from disabled, which a Save on
              its way also is. */}
          <button
            type="button"
            onClick={onSave}
            disabled={!save.enabled}
            aria-busy={save.busy || undefined}
            className="group flex min-h-12 items-center"
          >
            <span className="flex h-10 items-center rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 group-disabled:opacity-38">
              {t("expenses_save")}
            </span>
          </button>
        </div>
        {/* First: "cuối tháng" is how many people are paid, and it saves them reasoning about 31. A toggle, not a
            second radio group: it is pressed whenever 31, one of the grid's radios, is checked. */}
        <div className="flex px-4 pt-2">
          <CapsuleChip
            selected={lastDaySelected(selected)}
            onClick={() => onSelect(LAST_DAY)}
            label={t("expenses_month_start_last_day")}
            disabled={!save.picking}
          />
        </div>
        <div role="radiogroup" aria-label={title} className="grid grid-cols-7 px-4 pt-1">
          {DAYS.map((day) => (
            <DayCell key={day} day={day} selected={day === selected} disabled={!save.picking} onClick={() => onSelect(day)} />
          ))}
        </div>
        {/* The note names the concrete fallback for 29 to 31, cross-faded as the selection moves in and out of them. */}
        <SwapLine text={monthStartNote(selected, today, translator)} className="px-4 pt-3" />
        <SwapLine text={monthStartPreview(selected, today, translator)} className="px-4 pt-1" />
        <AnimatedRow shown={error !== null} className="px-4 pt-3">
          {error && <InlineError text={resolve(translator, error)} />}
        </AnimatedRow>
      </div>
    </EditorSheet>
  );
}

/**
 * One day: a 40px circle in a 48px row that fills as it is selected and empties as it is left, never snapping. The
 * chip's colours, so 31 and "Last day" read as the one choice they are; disabled, dimmed as the chip is.
 */
function DayCell({ day, selected, disabled, onClick }: { day: number; selected: boolean; disabled: boolean; onClick(): void }) {
  return (
    <button
      type="button"
      role="radio"
      aria-checked={selected}
      disabled={disabled}
      onClick={onClick}
      className="grid min-h-12 place-items-center transition-opacity duration-200 disabled:opacity-38"
    >
      <span
        className={`grid size-10 place-items-center rounded-full text-body-large transition-colors duration-200 ${
          selected ? "bg-tint-soft text-tint" : "bg-transparent text-label"
        }`}
      >
        {day}
      </span>
    </button>
  );
}

/**
 * "Month starts on · 15 ›" (MonthStartSheet.kt MonthStartRow), in the month's foot and in the budget editor; 31 reads
 * as the sheet's "Last day" chip. A new value fades in, as Profile's setting rows do.
 */
export function MonthStartRow({ startDay, separator, onClick }: { startDay: number; separator?: boolean; onClick(): void }) {
  const translator = useT();
  const value = monthStartValue(startDay, translator);
  return (
    <InsetRow
      title={translator.t("expenses_month_start_row")}
      trailing={
        <motion.span key={value} initial={{ opacity: 0 }} animate={{ opacity: 1 }} transition={fast} className="text-body-large text-label2">
          {value}
        </motion.span>
      }
      chevron
      separator={separator}
      onClick={onClick}
    />
  );
}

/** A line under the grid that cross-fades to its next text, its height gliding; only the current text is spoken. */
function SwapLine({ text, className }: { text: string; className: string }) {
  return (
    <div className={className}>
      <GlideHeight>
        <AnimatePresence mode="popLayout" initial={false}>
          <FadeSwap key={text} className="text-body-medium text-label2">{text}</FadeSwap>
        </AnimatePresence>
      </GlideHeight>
    </div>
  );
}
