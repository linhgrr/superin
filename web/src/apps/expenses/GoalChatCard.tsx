"use client";
import { useId } from "react";
import { useT } from "@/platform/i18n";
import { ActionCard, CardAction } from "@/platform/ui/ActionCard";
import { GoalBar } from "./FundsView";
import { EXPENSES_ACCENT, formatMoney, GOAL_GLYPH, goalCardFill, type GoalCard } from "./expensesLogic";

const ICON = { kind: "glyph", name: "expenses_ic_app" } as const;

/**
 * A fund after a chat write (ExpensesChatCard.kt GoalChatCard, spec §5.2): its emoji and name, "X / Y" and a bar. Open
 * lands on the Funds view with the fund's sheet open. Nothing on it writes, so it has no controller.
 */
export function GoalChatCard({ card, onOpen }: { card: GoalCard; onOpen: (() => void) | null }) {
  const { t, locale } = useT();
  const titleId = useId();
  return (
    <ActionCard
      icon={ICON}
      accent={EXPENSES_ACCENT}
      appName={t("expenses_title")}
      event={t(card.event === "goal_added" ? "expenses_card_goal_added" : "expenses_card_goal_created")}
      onClick={onOpen}
      actions={onOpen && <CardAction label={t("expenses_card_open_funds")} onClick={onOpen} describedBy={titleId} />}
    >
      <span id={titleId} className="text-title-medium text-label">{`${card.emoji ?? GOAL_GLYPH} ${card.name}`}</span>
      <span className="text-body-large text-label">
        {t("expenses_goal_progress", formatMoney(card.progress, card.currency, locale), formatMoney(card.target, card.currency, locale))}
      </span>
      <GoalBar fraction={goalCardFill(card)} />
    </ActionCard>
  );
}
