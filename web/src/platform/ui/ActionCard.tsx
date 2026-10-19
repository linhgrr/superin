"use client";
import type { KeyboardEvent, MouseEvent, ReactNode } from "react";
import type { components } from "@/generated/api";
import type { Accent } from "../AppEntry";
import type { AppIcon } from "../appIdentity";
import { useT } from "../i18n";
import { AppTile } from "./AppTile";
import { Icon } from "./Icon";

/**
 * A result card in chat (ActionCard.kt, spec §3): which app, what happened, the thing itself, and at
 * most two actions. Plugins build their ChatCard on this so every app's result reads alike.
 *
 * @param event what the agent did ("Reminder set"), after the app name with a check; null for none.
 * @param onClick the whole card, when the thing it shows can be opened; null leaves it inert.
 * @param actions the footer: at most two `CardAction`s, right-aligned.
 */
export function ActionCard({ icon, accent, appName, event, onClick, actions, children }: {
  icon: AppIcon;
  accent: Accent;
  appName: string;
  event: string | null;
  onClick?: (() => void) | null;
  actions?: ReactNode;
  children: ReactNode;
}) {
  const body = (
    <>
      <div className="flex items-center gap-2">
        <AppTile icon={icon} accent={accent} size={26} />
        {/* Takes the slack, so only the name truncates and the event keeps its natural width. */}
        <span className="min-w-0 flex-1 truncate text-label-medium font-semibold text-label2">{appName}</span>
        {event !== null && (
          <>
            <Icon name="superin_ic_check" size={14} className="shrink-0 text-label2" />
            <span className="truncate text-label-medium text-label2">{event}</span>
          </>
        )}
      </div>
      {children}
      {actions && <div className="flex items-center justify-end gap-2">{actions}</div>}
    </>
  );
  const cls = "flex flex-col gap-2 rounded-lg bg-card px-4 py-3 text-start";
  if (!onClick) return <div className={cls}>{body}</div>;
  // A div, not a button: the footer holds real buttons, and a button may not contain one.
  const onKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    // Only the card's own keys: Enter on a focused footer action bubbles here too.
    if (e.target !== e.currentTarget || (e.key !== "Enter" && e.key !== " ")) return;
    e.preventDefault();
    onClick();
  };
  return (
    <div role="button" tabIndex={0} onClick={onClick} onKeyDown={onKeyDown} className={cls}>
      {body}
    </div>
  );
}

/**
 * A chat card's footer action: a tinted capsule ("Edit", "Open"), or with `destructive` a red-soft one
 * ("Delete"), 48px tall for touch. A tap never reaches the card around it.
 */
export function CardAction({ label, onClick, disabled, destructive }: {
  label: string;
  onClick(): void;
  disabled?: boolean;
  destructive?: boolean;
}) {
  return (
    <button
      type="button"
      disabled={disabled}
      onClick={(e: MouseEvent) => {
        e.stopPropagation();
        onClick();
      }}
      className={`min-h-12 rounded-full px-4 text-label-large transition-opacity duration-200 disabled:opacity-38 ${
        destructive ? "bg-red-soft text-red" : "bg-tint-soft text-tint"
      }`}
    >
      {label}
    </button>
  );
}

/** A small gray capsule inside a card body: a count, a due time, a tag. */
export function CardPill({ children }: { children: ReactNode }) {
  return <span className="w-fit rounded-full bg-gray-fill px-2 py-1 text-label-medium text-label">{children}</span>;
}

/**
 * Today's card on the new scaffold (DefaultChatCard): the title, the subtitle when there is one, and
 * Open. What an app gets until it draws its own ChatCard, and what a card from an app this build does
 * not bundle gets, with no Open since there is nowhere to go.
 */
export function DefaultChatCard({ icon, accent, appName, card, onOpen }: {
  icon: AppIcon;
  accent: Accent;
  appName: string;
  card: components["schemas"]["ChatCard"];
  onOpen: (() => void) | null;
}) {
  const { t } = useT();
  return (
    <ActionCard
      icon={icon}
      accent={accent}
      appName={appName}
      event={null}
      onClick={onOpen}
      actions={onOpen && <CardAction label={t("superin_action_open")} onClick={onOpen} />}
    >
      <span className="line-clamp-2 text-title-large text-label">{card.title}</span>
      {card.subtitle && <span className="text-body-medium text-label2">{card.subtitle}</span>}
    </ActionCard>
  );
}
