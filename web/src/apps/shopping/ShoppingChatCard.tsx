"use client";
import { useId } from "react";
import type { ChatCardProps, PlatformContext } from "@/platform/AppEntry";
import { useT } from "@/platform/i18n";
import { useCardController, useControllerState } from "@/platform/PluginController";
import { ActionCard, CardAction, DefaultChatCard } from "@/platform/ui/ActionCard";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve } from "@/platform/userMessage";
import { createShoppingApi } from "./shoppingApi";
import { ShoppingCardController } from "./ShoppingCardController";
import { SHOPPING_ACCENT, shoppingCardKey, shoppingCardMore, shoppingCardOf, type ShoppingCard } from "./shoppingLogic";
import { ItemCheckbox } from "./ShoppingScreen";

const ICON = { kind: "glyph", name: "shopping_ic_app" } as const;

/** Shopping's chat card (ShoppingAppEntry.kt ChatCard): its own for a well-formed add, else the default one. */
export function ShoppingChatCard({ card, platform, onOpen }: ChatCardProps) {
  const { t } = useT();
  const shopping = shoppingCardOf(card);
  if (shopping === null) return <DefaultChatCard icon={ICON} accent={SHOPPING_ACCENT} appName={t("shopping_title")} card={card} onOpen={onOpen} />;
  return <ShoppingChatCardView card={shopping} platform={platform} onOpen={onOpen} />;
}

/**
 * "Shopping ✓ 3 items added" (or "Already on your list"), "Shopping list" and a checkbox per row, "+N more", and
 * Open, which opens the list (ShoppingChatCard.kt). The ticks are per card, from the keyed cache: a PATCH in
 * flight outlives a tab switch, and two cards listing one item are two cards.
 */
function ShoppingChatCardView({ card, platform, onOpen }: { card: ShoppingCard; platform: PlatformContext; onOpen: (() => void) | null }) {
  const translator = useT();
  const { t, plural } = translator;
  const c = useCardController(shoppingCardKey(card), () => new ShoppingCardController(createShoppingApi(platform.http)));
  const ui = useControllerState(c);
  const more = shoppingCardMore(card);
  const titleId = useId();
  return (
    <ActionCard
      icon={ICON}
      accent={SHOPPING_ACCENT}
      appName={t("shopping_title")}
      event={card.count > 0 ? plural("shopping_card_added", card.count, card.count) : t("shopping_card_already")}
      onClick={onOpen}
      actions={onOpen && <CardAction label={t("superin_action_open")} onClick={onOpen} describedBy={titleId} />}
    >
      <h3 id={titleId} className="text-title-large text-label">{t("shopping_list_title")}</h3>
      {card.rows.map((row) => {
        const checked = ui.checked.has(row.id);
        const pending = ui.pending.has(row.id);
        return (
          // The row is the toggle, so the name is the checkbox's. `relative`: above the card's open overlay.
          <button
            key={row.id}
            type="button"
            role="checkbox"
            aria-checked={checked}
            disabled={pending}
            onClick={() => c.toggle(row.id)}
            className="relative flex min-h-12 min-w-0 items-center gap-2 text-start"
          >
            <ItemCheckbox checked={checked} disabled={pending} />
            <span className={`min-w-0 truncate text-body-large text-label ${checked ? "line-through" : ""}`}>{row.name}</span>
          </button>
        );
      })}
      {more > 0 && <span className="text-body-medium text-label2">{plural("shopping_card_more", more, more)}</span>}
      <AnimatedRow shown={ui.error !== null}>
        {ui.error && <InlineError text={resolve(translator, ui.error)} />}
      </AnimatedRow>
    </ActionCard>
  );
}
