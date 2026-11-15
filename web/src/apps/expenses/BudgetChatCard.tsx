"use client";
import { useId, useState } from "react";
import { deviceTimeZone, ymdIn } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { ActionCard, CardAction } from "@/platform/ui/ActionCard";
import { ProgressBar } from "./BudgetViews";
import { barTone, budgetDailyLeft, budgetScopeFrom, EXPENSES_ACCENT, formatMoney, fractionOf, type BudgetCard } from "./expensesLogic";

const ICON = { kind: "glyph", name: "expenses_ic_app" } as const;

/**
 * The budget the chat just set (ExpensesChatCard.kt BudgetChatCard, spec §4.2): "Budget VND", its total, from when and
 * over how many categories, a bar of what is spent, and Open, which lands on the budget editor. Nothing on it writes, so
 * it has no controller. "a day left" goes once the card's month is over: the figure was that month's. Under a month
 * starting after the 1st, both read the user's month (pay-period spec §5.4).
 */
export function BudgetChatCard({ card, onOpen }: { card: BudgetCard; onOpen: (() => void) | null }) {
  const { t, plural, locale } = useT();
  const [today] = useState(() => ymdIn(Date.now(), deviceTimeZone()));
  const titleId = useId();
  const spent = formatMoney(card.totalSpent, card.currency, locale);
  const daily = budgetDailyLeft(card, today);
  return (
    <ActionCard
      icon={ICON}
      accent={EXPENSES_ACCENT}
      appName={t("expenses_title")}
      event={t("expenses_card_budget_set")}
      onClick={onOpen}
      actions={onOpen && <CardAction label={t("expenses_card_open_budget")} onClick={onOpen} describedBy={titleId} />}
    >
      <span id={titleId} className="text-headline-small text-label">{t("expenses_budget_title", card.currency)}</span>
      <span className="text-title-medium text-label">{formatMoney(card.totalLimit, card.currency, locale)}</span>
      <span className="text-body-medium text-label2">
        {plural("expenses_card_budget_scope", card.categoryCount, budgetScopeFrom(card, today, locale), card.categoryCount)}
      </span>
      <ProgressBar fraction={fractionOf(card.totalSpent, card.totalLimit)} tone={barTone(card.totalSpent, card.totalLimit)} />
      <span className="text-body-medium text-label2">
        {daily !== null
          ? t("expenses_card_budget_spent", spent, formatMoney(daily, card.currency, locale))
          : t("expenses_card_budget_spent_only", spent)}
      </span>
    </ActionCard>
  );
}
