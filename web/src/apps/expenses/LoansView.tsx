"use client";
import { useId } from "react";
import { motion, useIsPresent } from "motion/react";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { Icon } from "@/platform/ui/Icon";
import { Separator } from "@/platform/ui/InsetGroup";
import { medium } from "@/platform/ui/motion";
import type { LoanOut } from "./expensesApi";
import { dueState, formatMoney, initialOf, LENT, partlyRepaid, repaidOf, type DueState } from "./expensesLogic";

/** Where a row's text starts: the row's 16px inset, the 40px tile, the 12px gap (AssetsView.tsx TEXT_INDENT). */
const LOAN_TEXT_INDENT = 68;

/** "Nam owes you" / "You owe Lan"; once settled, "Nam paid you back" / "You paid Lan back" (deviation 8). */
function titleKeyOf(loan: LoanOut): string {
  const lent = loan.direction === LENT;
  if (loan.settled) return lent ? "expenses_loan_paid_you_back" : "expenses_loan_you_paid_back";
  return lent ? "expenses_loan_owes_you" : "expenses_loan_you_owe";
}

/**
 * One loan (LoansView.kt LoanRow, spec §4.2): the person's initial, who owes whom, "repaid X of Y" once partly repaid,
 * the due pill, what remains, and the one-tap "Repaid". A settled row says who paid whom back, with the loan's amount
 * and no button. The whole row opens the sheet. Repaid is its own button laid over it, never inside it, because a
 * button may not hold another. The row's button is named by the row's own lines. The repaid line and the Repaid
 * button open and close with the row's state, and the amount's colour fades to a settled row's (spec §4.6).
 *
 * @param onRepay null on a settled row, which has no Repaid.
 */
export function LoanRow({ loan, today, separator, onOpen, onRepay }: {
  loan: LoanOut;
  today: string;
  separator: boolean;
  onOpen(): void;
  onRepay: (() => void) | null;
}) {
  const { t, locale } = useT();
  const id = useId();
  const state = dueState(loan, today);
  const shown = loan.settled ? loan.amount : loan.remaining;
  // Borrowed in the error colour, as a debt (deviation 8); a settled row in the secondary colour.
  const tone = loan.settled ? "text-label2" : loan.direction === LENT ? "text-label" : "text-red";
  const repay = onRepay !== null && !loan.settled ? onRepay : null;
  return (
    <div className="relative">
      {separator && <Separator indent={LOAN_TEXT_INDENT} />}
      <button
        type="button"
        onClick={onOpen}
        aria-labelledby={`${id}-title ${id}-repaid ${id}-due ${id}-amount`}
        className="absolute inset-0 size-full transition-colors duration-200 active:bg-hairline"
      />
      {/* Taps pass through to the row's button, except on Repaid. */}
      <div className="pointer-events-none relative flex min-h-12 items-center gap-3 px-4 py-2">
        {/* Decorative: the name is in the first line. */}
        <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-full bg-tint-soft text-title-medium text-label">
          {initialOf(loan.person, locale)}
        </span>
        <span aria-hidden className="flex min-w-0 flex-1 flex-col">
          <span id={`${id}-title`} className="truncate text-title-small text-label">{t(titleKeyOf(loan), loan.person)}</span>
          <AnimatedRow shown={partlyRepaid(loan)}>
            {partlyRepaid(loan) && (
              <span id={`${id}-repaid`} className="block text-body-medium text-label2">
                {t(
                  "expenses_loan_repaid_of",
                  formatMoney(repaidOf(loan), loan.currency, locale),
                  formatMoney(loan.amount, loan.currency, locale),
                )}
              </span>
            )}
          </AnimatedRow>
          <AnimatedRow shown={state !== null} className="pt-1">
            {state && <DuePill id={`${id}-due`} state={state} />}
          </AnimatedRow>
        </span>
        <span className="flex shrink-0 flex-col items-end">
          <span aria-hidden id={`${id}-amount`} className={`text-title-small transition-colors duration-200 ${tone}`}>
            {formatMoney(shown, loan.currency, locale)}
          </span>
          <AnimatedRow shown={repay !== null}>
            {repay && <RepaidButton loan={loan} onRepay={repay} />}
          </AnimatedRow>
        </span>
      </div>
    </div>
  );
}

/** Repaid, named for whose loan it settles ("Nam owes you: Repaid"); once its row settles it fades out, and is no
 *  longer tappable while it does. */
function RepaidButton({ loan, onRepay }: { loan: LoanOut; onRepay(): void }) {
  const { t } = useT();
  const present = useIsPresent();
  return (
    <button
      type="button"
      onClick={onRepay}
      aria-label={t("expenses_loan_repaid_for", t(titleKeyOf(loan), loan.person))}
      tabIndex={present ? undefined : -1}
      style={present ? undefined : { pointerEvents: "none" }}
      className="pointer-events-auto -me-3 flex min-h-12 items-center rounded-full px-3 text-label-large text-tint"
    >
      {t("expenses_loan_repaid")}
    </button>
  );
}

/** Neutral while days are left, the tint on the day, red once overdue; the colours fade between them (spec §4.6). */
function DuePill({ id, state }: { id: string; state: DueState }) {
  const { t, plural } = useT();
  const text = state.kind === "today"
    ? t("expenses_loan_due_today")
    : plural(state.kind === "daysLeft" ? "expenses_loan_due_in" : "expenses_loan_overdue", state.days, state.days);
  const colors = state.kind === "daysLeft" ? "bg-gray-fill text-label" : state.kind === "today" ? "bg-tint-soft text-tint" : "bg-red-soft text-red";
  return (
    <span id={id} className={`block w-fit rounded-full px-2 py-1 text-label-medium whitespace-nowrap transition-colors duration-300 ${colors}`}>
      {text}
    </span>
  );
}

/** "Done (N)", opening and closing the settled rows (LoansView.kt DoneToggle); its chevron turns with it (spec §4.6). */
export function DoneToggle({ count, open, onToggle }: { count: number; open: boolean; onToggle(): void }) {
  const { t } = useT();
  return (
    // aria-expanded is the web's own word for Kotlin's "Shown" / "Hidden" state description.
    <button type="button" onClick={onToggle} aria-expanded={open} className="mx-4 flex min-h-12 w-[calc(100%-2rem)] items-center px-4">
      <span className="flex-1 text-start text-title-small text-label2">{t("expenses_loans_done", count)}</span>
      <motion.span aria-hidden animate={{ rotate: open ? 180 : 0 }} transition={medium} className="grid text-label2">
        <Icon name="superin_ic_expand_more" />
      </motion.span>
    </button>
  );
}
