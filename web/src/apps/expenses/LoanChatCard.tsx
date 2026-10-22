"use client";
import { useId } from "react";
import { useT } from "@/platform/i18n";
import { ActionCard, CardAction } from "@/platform/ui/ActionCard";
import { amountLess, EXPENSES_ACCENT, formatMoney, isPositive, LENT, shortDate, type LoanCard } from "./expensesLogic";

const ICON = { kind: "glyph", name: "expenses_ic_app" } as const;

/**
 * A loan after a chat write (ExpensesChatCard.kt LoanChatCard, spec §5.2): who owes whom and what remains, "repaid X
 * of Y" once partly repaid, and the due date; a settled loan says who paid whom back. Open lands on the Assets view
 * with the loan's sheet open. Nothing on it writes, so it has no controller.
 */
export function LoanChatCard({ card, onOpen }: { card: LoanCard; onOpen: (() => void) | null }) {
  const { t, locale } = useT();
  const titleId = useId();
  const money = (amount: string) => formatMoney(amount, card.currency, locale);
  const lent = card.direction === LENT;
  const settled = !isPositive(card.remaining);
  const who = settled
    ? (lent ? "expenses_loan_paid_you_back" : "expenses_loan_you_paid_back")
    : (lent ? "expenses_loan_owes_you" : "expenses_loan_you_owe");
  const repaid = amountLess(card.amount, card.remaining);
  return (
    <ActionCard
      icon={ICON}
      accent={EXPENSES_ACCENT}
      appName={t("expenses_title")}
      event={t(card.event === "repaid" ? "expenses_card_loan_repaid" : "expenses_card_loan_added")}
      onClick={onOpen}
      actions={onOpen && <CardAction label={t("expenses_card_open_assets")} onClick={onOpen} describedBy={titleId} />}
    >
      <span id={titleId} className="text-title-medium text-label">{t(who, card.person)}</span>
      <span className="text-headline-small text-label">{money(settled ? card.amount : card.remaining)}</span>
      {!settled && isPositive(repaid) && (
        <span className="text-body-medium text-label2">{t("expenses_loan_repaid_of", money(repaid), money(card.amount))}</span>
      )}
      {!settled && card.due !== null && (
        <span className="text-body-medium text-label2">{t("expenses_card_loan_due", shortDate(card.due, locale))}</span>
      )}
    </ActionCard>
  );
}
