"use client";
import { AnimatePresence } from "motion/react";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { GlideHeight } from "@/platform/ui/GlideHeight";
import { RaisedCard } from "@/platform/ui/InsetGroup";
import type { MonthCardState } from "./ExpensesController";
import { formatMoney } from "./expensesLogic";

/**
 * The month card for the ring's currency (IncomeViews.kt MonthCard, spec §4.2): the four figures with an income this
 * month, else the one quiet "＋ Add income" line. The two states cross-fade with the height gliding; within the
 * figures, each changed number cross-fades (ruling 3).
 */
export function MonthCard({ state, currency, onAddIncome }: { state: MonthCardState; currency: string; onAddIncome(): void }) {
  const { t, locale } = useT();
  const money = (amount: string) => formatMoney(amount, currency, locale);
  return (
    <GlideHeight>
      <AnimatePresence mode="popLayout" initial={false}>
        {state.kind === "figures" ? (
          <FadeSwap key="figures" className="pt-4">
            {/* No gap: the fund line must leave none when it is closed, so each line carries its own. */}
            <RaisedCard className="flex flex-col px-4 pt-4">
              <FigureLine label={t("expenses_figure_income")} value={money(state.income)} />
              <FigureLine label={t("expenses_figure_spent")} value={money(state.spent)} className="pt-2" />
              {/* Only when funds paid for something this month, so two "spent" figures never go unexplained. */}
              <AnimatedRow shown={state.fundSpent !== null}>
                {state.fundSpent !== null && (
                  <span className="block text-body-small text-label2">{t("expenses_figure_fund_spent", money(state.fundSpent))}</span>
                )}
              </AnimatedRow>
              <FigureLine label={t("expenses_figure_into_funds")} value={money(state.intoFunds)} className="pt-2" />
              <FigureLine
                label={t("expenses_figure_left")}
                value={state.over ? t("expenses_figure_over", money(state.left)) : money(state.left)}
                over={state.over}
                emphasised
                className="pt-2"
              />
              <button type="button" onClick={onAddIncome} className="-ms-3 min-h-12 w-fit rounded-full px-3 text-label-large text-tint">
                {t("expenses_income_add")}
              </button>
            </RaisedCard>
          </FadeSwap>
        ) : (
          <FadeSwap key="prompt" className="pt-4">
            <RaisedCard>
              <button type="button" onClick={onAddIncome} className="flex min-h-12 w-full items-center px-4 py-2 text-start text-body-medium text-tint">
                {t("expenses_income_prompt")}
              </button>
            </RaisedCard>
          </FadeSwap>
        )}
      </AnimatePresence>
    </GlideHeight>
  );
}

/**
 * A label left, its figure right, announced as one unit (label plus value). A changed figure cross-fades, its colour
 * with it; the visual pieces are hidden from assistive tech, so only the live value is read, never the outgoing one.
 */
function FigureLine({ label, value, over = false, emphasised = false, className = "" }: {
  label: string;
  value: string;
  over?: boolean;
  emphasised?: boolean;
  className?: string;
}) {
  const type = emphasised ? "text-title-medium" : "text-body-large";
  return (
    <div role="group" aria-label={`${label}: ${value}`} className={`flex flex-wrap items-center gap-x-3 gap-y-1 ${className}`}>
      <span aria-hidden className={`flex-[1_1_5em] ${type} text-label`}>{label}</span>
      <span aria-hidden className="relative ms-auto grid max-w-full text-end">
        <AnimatePresence mode="popLayout" initial={false}>
          <FadeSwap key={value} className={`${type} ${over ? "text-red" : "text-label"}`}>
            {value}
          </FadeSwap>
        </AnimatePresence>
      </span>
    </div>
  );
}
