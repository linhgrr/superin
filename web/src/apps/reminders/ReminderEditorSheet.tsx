"use client";
import { useId, useRef } from "react";
import { AnimatePresence } from "motion/react";
import { firstDayOfWeek, weekdayName } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleChip } from "@/platform/ui/CapsuleChip";
import { CapsuleSegmentedControl } from "@/platform/ui/CapsuleSegmentedControl";
import { DateRow, TimeRow } from "@/platform/ui/DateTimeRows";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { INTERVAL_MAX, type DraftProblem, type ReminderDraft, type RepeatKind } from "./reminderDraft";

// The backend 422s outside these bounds (apps/reminders/service/models.py): the stepper stops at them instead.
const INTERVAL_MIN = 1;
const MONTH_DAY_MIN = 1;
const MONTH_DAY_MAX = 31;

const KINDS = [
  { value: "once", key: "reminders_repeat_once" },
  { value: "day", key: "reminders_repeat_day" },
  { value: "week", key: "reminders_repeat_week" },
  { value: "month", key: "reminders_repeat_month" },
] as const satisfies readonly { value: RepeatKind; key: string }[];

const INTERVAL_KEY = { day: "reminders_interval_days", week: "reminders_interval_weeks", month: "reminders_interval_months" } as const;

/** Blank and over-length read as one message: the field itself shows which (ReminderEditor.kt errorRes). */
const PROBLEM_KEY = {
  empty_text: "reminders_error_text",
  text_too_long: "reminders_error_text",
  in_past: "reminders_error_past",
  no_weekdays: "reminders_error_weekdays",
  ends_before_start: "reminders_error_ends_before_start",
} as const satisfies Record<DraftProblem, string>;

const toggled = (days: readonly number[], day: number) => (days.includes(day) ? days.filter((d) => d !== day) : [...days, day]);

/**
 * The reminder editor (ReminderEditor.kt), one sheet for adding and editing: Cancel, the title and Save, the
 * error lines, the text, the repeat rule, then the date (and a repeat's end) and time. The draft lives in RemindersRoute, which decides
 * what Save calls.
 *
 * @param today the user's day ("YYYY-MM-DD"): no end before it can be picked, nor before the start.
 * @param problem the first rule the draft breaks against the clock as of its last change; Save waits for none.
 * @param error the failure standing over the list, drawn here because the scrim hides the snackbar; passed only
 *   once Save was tried.
 */
export function ReminderEditorSheet({ open, isNew, draft, today, dirty, problem, error, onDraft, onSave, onDismiss }: {
  open: boolean;
  isNew: boolean;
  draft: ReminderDraft;
  today: string;
  dirty: boolean;
  problem: DraftProblem | null;
  error: UserMessage | null;
  onDraft(d: ReminderDraft): void;
  onSave(): void;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t, locale } = translator;
  const heading = t(isNew ? "reminders_add" : "reminders_edit");
  const text = useRef<HTMLInputElement>(null);
  const monthDayId = useId();
  // Blank text is not shown: a just-opened form is blank by construction, and "Write 1–200 characters" before
  // anything was typed reads as a rejection of nothing. Save stays disabled either way.
  const message = problem !== null && problem !== "empty_text" ? t(PROBLEM_KEY[problem]) : null;
  // The server's numbering, 0 = Monday … 6 = Sunday, from the app language's first day of the week.
  const first = firstDayOfWeek(locale) - 1;
  const week = Array.from({ length: 7 }, (_, i) => (first + i) % 7);
  return (
    <EditorSheet open={open} title={heading} dirty={dirty} onDismiss={onDismiss}>
      <div className="flex flex-col gap-3 pb-8">
        {/* No gap here: the error rows bring their own, so it opens and closes with them. */}
        <div className="flex flex-col">
          <div className="flex items-center px-4">
            <button type="button" onClick={onDismiss} className="-ms-3 min-h-12 shrink-0 rounded-full px-3 text-label-large text-tint">
              {t("reminders_cancel")}
            </button>
            {/* The sheet's title already names it for assistive tech. */}
            <p aria-hidden className="min-w-0 flex-1 px-2 text-center text-title-medium text-label">{heading}</p>
            {/* A 40px pill inside a 48px target, as Material's Button in its touch box. */}
            <button type="button" onClick={onSave} disabled={problem !== null} className="group flex min-h-12 shrink-0 items-center">
              <span className="flex h-10 items-center rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 group-disabled:opacity-38">
                {t("reminders_save")}
              </span>
            </button>
          </div>
          <AnimatedRow shown={error !== null} className="px-4 pt-3">
            {error && <InlineError text={resolve(translator, error)} />}
          </AnimatedRow>
          {/* A new problem cross-fades in place; one with the same words does not flicker. */}
          <AnimatedRow shown={message !== null} className="relative grid px-4 pt-3">
            <AnimatePresence mode="popLayout" initial={false}>
              <FadeSwap key={message}>
                <InlineError text={message ?? ""} />
              </FadeSwap>
            </AnimatePresence>
          </AnimatedRow>
        </div>
        <InsetGroup>
          {/* ImeAction.Done on a single line: Return puts the keyboard away. */}
          <InsetTextField
            label={t("reminders_field_text")}
            value={draft.text}
            onChange={(value) => onDraft({ ...draft, text: value })}
            autoCapitalize="sentences"
            enterKeyHint="done"
            onEnter={() => text.current?.blur()}
            inputRef={text}
          />
        </InsetGroup>
        {/* The repeat rule in one column; each row a kind brings in eases in and out with its own gap. */}
        <div className="flex flex-col px-4">
          <CapsuleSegmentedControl
            role="radio"
            options={KINDS.map((k) => ({ value: k.value, label: t(k.key) }))}
            selected={draft.kind}
            onSelect={(kind) => onDraft({ ...draft, kind })}
          />
          {/* The exiting row keeps the last repeating kind, so the stepper never says "Once". */}
          <AnimatedRow shown={draft.kind !== "once"} className="pt-3">
            {draft.kind !== "once" && (
              <Stepper
                label={t(INTERVAL_KEY[draft.kind], draft.interval)}
                value={draft.interval}
                min={INTERVAL_MIN}
                max={INTERVAL_MAX}
                onChange={(interval) => onDraft({ ...draft, interval })}
              />
            )}
          </AnimatedRow>
          {/* Wrapping, not scrolling: a scrolled row hid the weekend off-screen. */}
          <AnimatedRow shown={draft.kind === "week"} className="flex flex-wrap gap-1 pt-3">
            {week.map((day) => (
              <CapsuleChip
                key={day}
                selected={draft.weekdays.includes(day)}
                onClick={() => onDraft({ ...draft, weekdays: toggled(draft.weekdays, day) })}
                label={weekdayName(day + 1, locale, "short")}
              />
            ))}
          </AnimatedRow>
          <AnimatedRow shown={draft.kind === "month"} className="flex flex-col gap-3 pt-3">
            <span id={monthDayId} className="text-label-large text-label">{t("reminders_field_month_day")}</span>
            <Stepper
              label={String(draft.monthDay)}
              value={draft.monthDay}
              min={MONTH_DAY_MIN}
              max={MONTH_DAY_MAX}
              describedBy={monthDayId}
              onChange={(monthDay) => onDraft({ ...draft, monthDay })}
            />
          </AnimatedRow>
        </div>
        <InsetGroup>
          {/* "Date" for a one-off, "Starts on" for a rule: the label cross-fades as the kind changes. */}
          <DateRow
            label={t(draft.kind === "once" ? "reminders_field_date" : "reminders_field_start")}
            value={draft.date}
            onChange={(date) => onDraft({ ...draft, date })}
          />
          {/* Directly under Start, so the two read as one date range (iOS Calendar's End Repeat). A repeat's row only:
              it eases in and out with the kind, its separator inside, so a one-time draft shows exactly Date and Time.
              No day before the start, or before today, can be picked (an end already past would leave nothing to send);
              the remove button, or the picker's own Clear, goes back to "Never". A start since moved past the end shows
              the problem line instead. */}
          <AnimatedRow shown={draft.kind !== "once"}>
            <DateRow
              label={t("reminders_field_ends")}
              value={draft.until}
              min={draft.date > today ? draft.date : today}
              placeholder={t("reminders_ends_never")}
              onChange={(until) => onDraft({ ...draft, until })}
              onClear={() => onDraft({ ...draft, until: null })}
              clearLabel={t("reminders_cd_clear_end")}
              separator
            />
          </AnimatedRow>
          <TimeRow label={t("reminders_field_time")} value={draft.time} onChange={(time) => onDraft({ ...draft, time })} separator />
        </InsetGroup>
      </div>
    </EditorSheet>
  );
}

/**
 * A `− value +` row (ReminderEditor.kt StepperRow), shared by the interval and the day of month: Android's plain
 * IconButtons, inert at the bounds. Each button is described by what it changes, so two Increases on one sheet
 * say which is which.
 */
function Stepper({ label, value, min, max, describedBy, onChange }: {
  label: string;
  value: number;
  min: number;
  max: number;
  describedBy?: string;
  onChange(v: number): void;
}) {
  const { t } = useT();
  const valueId = useId();
  const described = describedBy ? `${describedBy} ${valueId}` : valueId;
  // aria-disabled, not disabled, as CardAction: a button disabled under the finger at its bound would drop focus.
  const step = (label: string, icon: "superin_ic_remove" | "superin_ic_add", off: boolean, to: number) => (
    <button
      type="button"
      aria-label={label}
      aria-describedby={described}
      aria-disabled={off || undefined}
      onClick={() => !off && onChange(to)}
      className="grid size-12 shrink-0 place-items-center text-tint transition-opacity duration-200 aria-disabled:opacity-38"
    >
      <Icon name={icon} />
    </button>
  );
  return (
    <div className="flex items-center">
      {step(t("reminders_decrease"), "superin_ic_remove", value <= min, value - 1)}
      <div id={valueId} className="relative grid min-w-0 flex-1 justify-items-center">
        <AnimatePresence mode="popLayout" initial={false}>
          <FadeSwap key={label} className="text-center text-body-large text-label">{label}</FadeSwap>
        </AnimatePresence>
      </div>
      {step(t("reminders_increase"), "superin_ic_add", value >= max, value + 1)}
    </div>
  );
}
