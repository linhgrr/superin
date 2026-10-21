"use client";
import { useId } from "react";
import { useT } from "@/platform/i18n";
import { ActionCard, CardAction } from "@/platform/ui/ActionCard";
import { EXPENSES_ACCENT, formatMoney, signedMoney, type NetWorthCard } from "./expensesLogic";

const ICON = { kind: "glyph", name: "expenses_ic_app" } as const;
const EVENT_KEYS = {
  net_worth: "expenses_assets_net_worth",
  account_created: "expenses_card_account_created",
  balance_set: "expenses_card_balance_set",
} as const;

/**
 * The net worth after a chat read or write (ExpensesChatCard.kt NetWorthChatCard, spec §5.2): for a write, "VCB:
 * ₫12,000,000" over "Net worth ₫152,000,000"; for a read, the net. Then the split and "+X since last month" (plan 1
 * deviation 10: the card carries no month). Open lands on the Assets view. Nothing on it writes, so it has no controller.
 */
export function NetWorthChatCard({ card, onOpen }: { card: NetWorthCard; onOpen: (() => void) | null }) {
  const { t, locale } = useT();
  const titleId = useId();
  const money = (amount: string) => formatMoney(amount, card.currency, locale);
  return (
    <ActionCard
      icon={ICON}
      accent={EXPENSES_ACCENT}
      appName={t("expenses_title")}
      event={t(EVENT_KEYS[card.event])}
      onClick={onOpen}
      actions={onOpen && <CardAction label={t("expenses_card_open_assets")} onClick={onOpen} describedBy={titleId} />}
    >
      {card.accountName !== null && card.accountBalance !== null ? (
        <>
          <span id={titleId} className="text-headline-small text-label">
            {t("expenses_card_account_line", card.accountName, money(card.accountBalance))}
          </span>
          <span className="text-title-medium text-label">{t("expenses_card_net_line", money(card.net))}</span>
        </>
      ) : (
        <span id={titleId} className="text-headline-small text-label">{money(card.net)}</span>
      )}
      <span className="text-body-medium text-label2">{t("expenses_assets_split", money(card.assetsTotal), money(card.debtsTotal))}</span>
      {card.change !== null && (
        <span className="text-body-medium text-label2">{t("expenses_card_change", signedMoney(card.change, card.currency, locale))}</span>
      )}
    </ActionCard>
  );
}
