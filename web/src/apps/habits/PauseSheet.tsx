"use client";
import { AnimatePresence, motion } from "motion/react";
import { addDays } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { DateRow } from "@/platform/ui/DateTimeRows";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup, InsetRow } from "@/platform/ui/InsetGroup";
import { fadeMotion } from "@/platform/ui/motion";
import { InlineError } from "@/platform/ui/ScreenContent";
import { Sheet } from "@/platform/ui/Sheet";
import { resolve, type UserMessage } from "@/platform/userMessage";

/** "Until I resume" or "Until a date…": which of the two shows the spinner while its write is in flight. */
export type PauseKind = "open" | "date";

/**
 * How long to pause `name` (PauseSheet.kt, plan 2c ruling 9): "Until I resume", or "Until a date…", the native day
 * picker of the first day back, from tomorrow on. A picked day relabels the row "Back on" and brings in Pause to
 * confirm it, Android's picker dialog confirm: iOS reports a day as soon as the wheel or calendar settles, so a pick
 * alone must not pause. HabitsRoute closes the sheet once the pause lands.
 *
 * Every choice is inert while a write on the habit is in flight, the chosen one showing a spinner, and while the
 * sheet slides out, when a tap would pause behind the user's back.
 *
 * @param backOn the picked first day back, null until one is.
 * @param chosen the last choice made here, null until one is.
 * @param error a refused pause, drawn here because the scrim hides the screen's snackbar; passed only once a choice
 *   was made.
 */
export function PauseSheet({ open, name, today, backOn, writing, chosen, error, onBackOn, onPause, onDismiss }: {
  open: boolean;
  name: string;
  today: string;
  backOn: string | null;
  writing: boolean;
  chosen: PauseKind | null;
  error: UserMessage | null;
  onBackOn(day: string): void;
  onPause(resumeOn: string | null): void;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t } = translator;
  const title = t("habits_pause_title", name);
  const idle = !writing && open;
  return (
    <Sheet open={open} onOpenChange={(o) => !o && onDismiss()} title={title} bare>
      <div className="flex flex-col pb-6">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="line-clamp-2 px-4 text-title-large break-words text-label">{title}</p>
        {/* What pausing keeps: the reason to pick it over Delete. */}
        <p className="px-4 pt-1 text-body-medium text-label2">{t("habits_pause_body")}</p>
        <InsetGroup className="mt-3">
          <InsetRow
            title={t("habits_pause_open")}
            trailing={<Busy shown={writing && chosen === "open"} />}
            onClick={() => onPause(null)}
            disabled={!idle}
          />
          {/* DateRow has no disabled state of its own: inert takes its taps and focus, the fade says so. */}
          <div inert={!idle} className={`transition-opacity duration-200 ${idle ? "" : "opacity-50"}`}>
            <DateRow
              label={t(backOn === null ? "habits_pause_until_date" : "habits_pause_back_on")}
              value={backOn}
              min={addDays(today, 1)}
              onChange={onBackOn}
              separator
            />
          </div>
        </InsetGroup>
        <AnimatedRow shown={backOn !== null} className="px-4 pt-4">
          <button
            type="button"
            onClick={() => backOn !== null && onPause(backOn)}
            disabled={!idle}
            className="flex h-12 w-full items-center justify-center gap-2 rounded-full bg-tint text-label-large text-grouped transition-opacity duration-200 active:opacity-60 disabled:opacity-38"
          >
            {/* Beside the label, not instead of it: a spinner-only button has no accessible name. */}
            {t("habits_pause")}
            <Busy shown={writing && chosen === "date"} />
          </button>
        </AnimatedRow>
        <AnimatedRow shown={error !== null} className="px-4 pt-3">
          {error && <InlineError text={resolve(translator, error)} />}
        </AnimatedRow>
      </div>
    </Sheet>
  );
}

/** The busy choice's spinner (Dialog.tsx's): fades in and out. No initial={false}: a spinner mounted under it never turns. */
function Busy({ shown }: { shown: boolean }) {
  return (
    <AnimatePresence>
      {shown && (
        <motion.span key="spinner" aria-hidden {...fadeMotion} className="grid shrink-0">
          <Icon name="superin_ic_progress_activity" size={20} className="animate-spin" />
        </motion.span>
      )}
    </AnimatePresence>
  );
}
