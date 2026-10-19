"use client";
import type { ChatCardProps } from "@/platform/AppEntry";
import { useT } from "@/platform/i18n";

/**
 * The card for an app with no ChatCard of its own (DefaultChatCard): title and subtitle, and an
 * Open action only when it routes. Not tappable at all when `onOpen` is null (CardRouting.kt).
 */
export function ChatCardView({ card, onOpen }: ChatCardProps) {
  const { t } = useT();
  const body = (
    <>
      <span className="line-clamp-2 text-title-large text-label">{card.title}</span>
      {card.subtitle && <span className="text-body-medium text-label2">{card.subtitle}</span>}
    </>
  );
  if (!onOpen) return <div className="flex flex-col gap-2 rounded-lg bg-card px-4 py-3">{body}</div>;
  return (
    <button type="button" onClick={onOpen} className="flex flex-col gap-2 rounded-lg bg-card px-4 py-3 text-left">
      {body}
      <span className="self-end rounded-full bg-tint-soft px-4 py-2 text-label-large text-tint">
        {t("superin_action_open")}
      </span>
    </button>
  );
}
