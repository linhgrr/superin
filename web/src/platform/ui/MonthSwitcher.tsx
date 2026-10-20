"use client";
import { AnimatePresence } from "motion/react";
import { monthYearLabel } from "../dates";
import { useT } from "../i18n";
import { Icon } from "./Icon";
import { FadeSwap } from "./FadeSwap";

const CHEVRON = "grid size-12 shrink-0 place-items-center text-label transition-opacity duration-200 disabled:opacity-38";

/**
 * "‹ October 2026 ›" in a gray capsule (MonthSwitcher.kt), for a screen that reads one month at a
 * time. The caller owns the month and whether a later one exists; this draws it and forwards the
 * taps. The capsule is 36px tall; the chevrons keep their 48px targets.
 */
export function MonthSwitcher({ month, canGoNext, onPrevious, onNext }: {
  month: string;
  canGoNext: boolean;
  onPrevious(): void;
  onNext(): void;
}) {
  const { t, locale } = useT();
  return (
    <div className="flex min-h-12 items-center">
      <div className="flex h-9 w-full items-center rounded-full bg-gray-fill">
        <button type="button" aria-label={t("superin_month_previous")} onClick={onPrevious} className={CHEVRON}>
          <Icon name="superin_ic_chevron_left" />
        </button>
        {/* A month change cross-fades the label, so stepping reads as a move, not a redraw. */}
        <div className="relative grid min-w-0 flex-1 place-items-center">
          <AnimatePresence mode="popLayout" initial={false}>
            {/* One month spoken, and only it is the heading. */}
            <FadeSwap key={month} presentProps={{ role: "heading" }} className="text-center text-title-small text-label">
              {monthYearLabel(month, locale)}
            </FadeSwap>
          </AnimatePresence>
        </div>
        <button type="button" aria-label={t("superin_month_next")} disabled={!canGoNext} onClick={onNext} className={CHEVRON}>
          <Icon name="superin_ic_chevron_right" />
        </button>
      </div>
    </div>
  );
}
