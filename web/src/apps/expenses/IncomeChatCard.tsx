"use client";
import { useId } from "react";
import { useT } from "@/platform/i18n";
import { ActionCard, CardAction } from "@/platform/ui/ActionCard";
import { EXPENSES_ACCENT, formatMoney, incomeAmountText, ringFigureOf, type IncomeCard } from "./expensesLogic";

const ICON = { kind: "glyph", name: "expenses_ic_app" } as const;

/**
 * An income after a chat write (ExpensesChatCard.kt IncomeChatCard, spec §5.2, ruling 14): its title, "+₫X" in the
 * tint, and what is left this month, or "Over by" in the error colour. Open lands on Spending with the income's sheet.
 * Nothing on it writes, so it has no controller.
 */
export function IncomeChatCard({ card, onOpen }: { card: IncomeCard; onOpen: (() => void) | null }) {
  const { t, locale } = useT();
  const titleId = useId();
  const left = ringFigureOf(card.left);
  const leftText = formatMoney(left.amount, card.currency, locale);
  return (
    <ActionCard
      icon={ICON}
      accent={EXPENSES_ACCENT}
      appName={t("expenses_title")}
      event={t(card.event === "income_updated" ? "expenses_card_income_updated" : "expenses_card_income_logged")}
      onClick={onOpen}
      actions={onOpen && <CardAction label={t("expenses_card_open_income")} onClick={onOpen} describedBy={titleId} />}
    >
      <span id={titleId} className="text-title-medium text-label">{card.title}</span>
      <span className="text-body-large text-tint">{incomeAmountText(card.amount, card.currency, locale)}</span>
      <span className={`text-body-medium ${left.over ? "text-red" : "text-label2"}`}>
        {t(left.over ? "expenses_card_income_over" : "expenses_card_income_left", leftText)}
      </span>
    </ActionCard>
  );
}
