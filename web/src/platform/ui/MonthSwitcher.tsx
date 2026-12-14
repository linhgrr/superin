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
 *
 * @param label shown in place of the month's name (a range of days); none keeps the name.
 * @param onLabelClick makes the label a button: a 32px pill with a trailing expand-more, inside a 48px target.
 * @param labelDescription what the button says it does; the label's text when none.
 */
export function MonthSwitcher({ month, canGoNext, onPrevious, onNext, label, onLabelClick, labelDescription }: {
  month: string;
  canGoNext: boolean;
  onPrevious(): void;
  onNext(): void;
  label?: string | null;
  onLabelClick?: (() => void) | null;
  labelDescription?: string;
}) {
  const { t, locale } = useT();
  const shown = label ?? monthYearLabel(month, locale);
  const tappable = onLabelClick != null;
  return (
    <div className="flex min-h-12 items-center">
      <div className="flex h-9 w-full items-center paper-card rounded-md bg-card">
        <button type="button" aria-label={t("superin_month_previous")} onClick={onPrevious} className={CHEVRON}>
          <Icon name="superin_ic_chevron_left" />
        </button>
        {/* A month or label change cross-fades the label, so stepping reads as a move, not a redraw; the expand-more
            comes and goes with it. */}
        <div className="relative grid min-w-0 flex-1 place-items-center">
          <AnimatePresence mode="popLayout" initial={false}>
            {/* One month spoken, and only it is the heading. */}
            <FadeSwap
              key={`${shown}|${tappable}`}
              presentProps={{ role: "heading" }}
              className={`${tappable ? "min-w-0 max-w-full " : ""}text-center text-title-small text-label`}
            >
              {tappable ? (
                // A 48px touch box overhanging the 36px capsule by 6px a side, around a 32px pill (MonthSwitcher.kt labelButton).
                <button
                  type="button"
                  onClick={onLabelClick}
                  aria-label={labelDescription}
                  className="-my-1.5 flex min-h-12 max-w-full items-center"
                >
                  <span className="flex h-8 min-w-0 items-center gap-1 rounded-xs ps-3 pe-2 transition-colors duration-200 active:bg-hairline">
                    <span className="truncate">{shown}</span>
                    {/* Decorative: the button's label says what it opens. */}
                    <Icon name="superin_ic_expand_more" size={18} className="shrink-0 text-label2" />
                  </span>
                </button>
              ) : (
                shown
              )}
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
