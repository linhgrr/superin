"use client";
import { addDays } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { DateRow } from "@/platform/ui/DateTimeRows";
import { InsetGroup, InsetRow } from "@/platform/ui/InsetGroup";
import { InlineError } from "@/platform/ui/ScreenContent";
import { Sheet } from "@/platform/ui/Sheet";
import { resolve, type UserMessage } from "@/platform/userMessage";

/**
 * How long to pause (PauseSheet.kt, plan 2c ruling 9): "Until I resume", or "Until a date…", the native day picker of
 * the first day back, from tomorrow on. A picked day relabels the row "Back on" and brings in Pause to confirm it,
 * Android's picker dialog confirm: iOS reports a day as soon as the wheel or calendar settles, so a pick alone must not
 * pause. HabitsRoute closes the sheet once the pause lands.
 *
 * @param backOn the picked first day back, null until one is.
 * @param writing whether the habit has a write in flight: both choices wait for it.
 * @param error a refused pause, drawn here because the scrim hides the screen's snackbar; passed only once a choice
 *   was made.
 */
export function PauseSheet({ open, today, backOn, writing, error, onBackOn, onPause, onDismiss }: {
  open: boolean;
  today: string;
  backOn: string | null;
  writing: boolean;
  error: UserMessage | null;
  onBackOn(day: string): void;
  onPause(resumeOn: string | null): void;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t } = translator;
  return (
    <Sheet open={open} onOpenChange={(o) => !o && onDismiss()} title={t("habits_pause_title")} bare>
      <div className="flex flex-col pb-6">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="px-4 text-title-large text-label">{t("habits_pause_title")}</p>
        {/* What pausing keeps: the reason to pick it over Delete. */}
        <p className="px-4 pt-1 text-body-medium text-label2">{t("habits_pause_body")}</p>
        <InsetGroup className="mt-3">
          <InsetRow title={t("habits_pause_open")} onClick={() => onPause(null)} disabled={writing} />
          <DateRow
            label={t(backOn === null ? "habits_pause_until_date" : "habits_pause_back_on")}
            value={backOn}
            min={addDays(today, 1)}
            onChange={onBackOn}
            separator
          />
        </InsetGroup>
        <AnimatedRow shown={backOn !== null} className="px-4 pt-4">
          <button
            type="button"
            onClick={() => backOn !== null && onPause(backOn)}
            disabled={writing}
            className="h-12 w-full rounded-full bg-tint text-label-large text-grouped transition-opacity duration-200 active:opacity-60 disabled:opacity-38"
          >
            {t("habits_pause")}
          </button>
        </AnimatedRow>
        <AnimatedRow shown={error !== null} className="px-4 pt-3">
          {error && <InlineError text={resolve(translator, error)} />}
        </AnimatedRow>
      </div>
    </Sheet>
  );
}
