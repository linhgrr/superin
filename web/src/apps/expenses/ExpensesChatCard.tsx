"use client";
import { useId, useState } from "react";
import { AnimatePresence } from "motion/react";
import type { ChatCardProps, PlatformContext } from "@/platform/AppEntry";
import { deviceTimeZone, monthName, monthOf, ymdIn } from "@/platform/dates";
import { useT, type Translator } from "@/platform/i18n";
import { useCardController, useControllerState } from "@/platform/PluginController";
import { ActionCard, CardAction, CardPill, DefaultChatCard } from "@/platform/ui/ActionCard";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve } from "@/platform/userMessage";
import { BudgetChatCard } from "./BudgetChatCard";
import { ProgressBar } from "./BudgetViews";
import { ExpenseCardController } from "./ExpenseCardController";
import { createExpensesApi } from "./expensesApi";
import {
  barTone, budgetCardOf, categoryPillText, defaultLabelKey, EXPENSES_ACCENT, expenseCardKey, expenseCardOf, formatMoney, fractionOf, limitLineOf,
  goalCardOf, incomeCardOf, loanCardOf, netWorthCardOf, type ExpenseCard,
} from "./expensesLogic";
import { dayLabel } from "./ExpensesScreen";
import { GoalChatCard } from "./GoalChatCard";
import { IncomeChatCard } from "./IncomeChatCard";
import { LoanChatCard } from "./LoanChatCard";
import { NetWorthChatCard } from "./NetWorthChatCard";

const ICON = { kind: "glyph", name: "expenses_ic_app" } as const;

/**
 * Expenses' chat card (ExpensesAppEntry.kt ChatCard): its own for a well-formed log or update, the budget card for a
 * well-formed budget_set, the net-worth card for a well-formed account read or write, the loan card for a well-formed
 * lend or repay, the fund card for a well-formed fund_create or fund_add (its card events keep their goal_ names),
 * the income card for a well-formed income, else the default one.
 */
export function ExpensesChatCard({ card, platform, onOpen }: ChatCardProps) {
  const { t } = useT();
  const expense = expenseCardOf(card);
  if (expense !== null) return <ExpensesChatCardView card={expense} platform={platform} onOpen={onOpen} />;
  const budget = budgetCardOf(card);
  if (budget !== null) return <BudgetChatCard card={budget} onOpen={onOpen} />;
  const netWorth = netWorthCardOf(card);
  if (netWorth !== null) return <NetWorthChatCard card={netWorth} onOpen={onOpen} />;
  const loan = loanCardOf(card);
  if (loan !== null) return <LoanChatCard card={loan} onOpen={onOpen} />;
  const goal = goalCardOf(card);
  if (goal !== null) return <GoalChatCard card={goal} onOpen={onOpen} />;
  const income = incomeCardOf(card);
  if (income !== null) return <IncomeChatCard card={income} onOpen={onOpen} />;
  return <DefaultChatCard icon={ICON} accent={EXPENSES_ACCENT} appName={t("expenses_title")} card={card} onOpen={onOpen} />;
}

/**
 * "This month on food: $326.50" when the expense is in the current month, else "September on food: …"
 * (ExpensesChatCard.kt monthLine). The category is lowercased mid-sentence and the month name starts upper case.
 */
function monthLine(card: ExpenseCard, today: string, category: string, { t, locale }: Translator): string {
  const total = formatMoney(card.monthTotal, card.currency, locale);
  const label = category.toLocaleLowerCase(locale);
  const month = monthOf(card.spentOn);
  if (month === monthOf(today)) return t("expenses_card_this_month", label, total);
  const name = monthName(month, locale);
  return t("expenses_card_month", name.charAt(0).toLocaleUpperCase(locale) + name.slice(1), label, total);
}

/**
 * "Expenses ✓ Expense logged" (or updated), the amount, what for, the category and day pills and the month's total
 * for that category, with Edit and Delete; once deleted, only Undo, and the card ignores taps (ExpensesChatCard.kt).
 * Per card, not per expense, from the keyed cache: two cards about one expense are two cards, and a write in flight
 * outlives a tab switch.
 */
function ExpensesChatCardView({ card, platform, onOpen }: { card: ExpenseCard; platform: PlatformContext; onOpen: (() => void) | null }) {
  const translator = useT();
  const { t, locale } = translator;
  const c = useCardController(expenseCardKey(card), () => new ExpenseCardController(createExpensesApi(platform.http), card.expenseId));
  const ui = useControllerState(c);
  const [today] = useState(() => ymdIn(Date.now(), deviceTimeZone()));
  const titleId = useId();
  // The name the card was made with: the chat keeps no category list, and a default's own name is its label.
  const category = card.categoryName ?? t(defaultLabelKey(card.categoryKey));
  const line = ui.deleted ? t("expenses_deleted") : monthLine(card, today, category, translator);
  const limitLine = limitLineOf(card, translator);
  return (
    <ActionCard
      icon={ICON}
      accent={EXPENSES_ACCENT}
      appName={t("expenses_title")}
      event={t(card.event === "updated" ? "expenses_card_updated" : "expenses_card_logged")}
      onClick={ui.deleted ? null : onOpen}
      // Delete turns into Undo on the same button, so focus stays on it; Edit goes while the expense is gone.
      // Described by the title, so a chat of expense cards does not read as a row of identical Deletes.
      // No disabled state while pending (Kotlin passes no `enabled`): the controller's pending guard absorbs a repeat tap.
      actions={[
        !ui.deleted && onOpen && <CardAction key="edit" label={t("expenses_card_edit")} onClick={onOpen} describedBy={titleId} />,
        <CardAction
          key="delete"
          label={t(ui.deleted ? "expenses_undo" : "expenses_delete")}
          onClick={() => (ui.deleted ? c.undo() : c.delete())}
          destructive={!ui.deleted}
          describedBy={titleId}
        />,
      ]}
    >
      <span className="text-headline-small text-label">{formatMoney(card.amount, card.currency, locale)}</span>
      <span id={titleId} className="line-clamp-2 text-title-medium text-label">{card.title}</span>
      <div className="flex gap-2">
        <CardPill>{categoryPillText(card, category)}</CardPill>
        <CardPill>{dayLabel(card.spentOn, today, translator)}</CardPill>
      </div>
      {/* Deleting swaps the month line for "Expense deleted": it cross-fades, and only the new line is spoken. */}
      {/* Positioned for popLayout, so it would sit over the card's open button: taps pass through it. */}
      <div className="pointer-events-none relative grid">
        <AnimatePresence mode="popLayout" initial={false}>
          <FadeSwap key={line} className="text-body-medium text-label2">{line}</FadeSwap>
        </AnimatePresence>
      </div>
      {/* The category's month against its limit (spec §4.2): gone with the expense, which no longer counts against it. */}
      <AnimatedRow shown={limitLine !== null && !ui.deleted}>
        {limitLine && card.monthLimit !== null && (
          <div className="flex flex-col gap-1">
            <ProgressBar fraction={fractionOf(card.monthTotal, card.monthLimit)} tone={barTone(card.monthTotal, card.monthLimit)} />
            <span className={`text-body-medium ${limitLine.over ? "text-red" : "text-label2"}`}>{limitLine.text}</span>
          </div>
        )}
      </AnimatedRow>
      <AnimatedRow shown={ui.error !== null}>
        {ui.error && <InlineError text={resolve(translator, ui.error)} />}
      </AnimatedRow>
    </ActionCard>
  );
}
