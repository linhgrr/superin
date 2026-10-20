"use client";
import { Children, isValidElement, useId, type MouseEvent, type ReactNode } from "react";
import { AnimatePresence, motion, useIsPresent } from "motion/react";
import type { components } from "@/generated/api";
import type { Accent } from "../AppEntry";
import type { AppIcon } from "../appIdentity";
import { useT } from "../i18n";
import { AppTile } from "./AppTile";
import { Icon } from "./Icon";
import { fadeMotion, fast } from "./motion";

/**
 * A result card in chat (ActionCard.kt, spec §3): which app, what happened, the thing itself, and at
 * most two actions. Plugins build their ChatCard on this so every app's result reads alike.
 *
 * @param event what the agent did ("Reminder set"), after the app name with a check; null for none.
 * @param onClick the whole card, when the thing it shows can be opened; null leaves it inert. The tap
 *   lands on a real button laid over the card (StoreAppRow's pattern), so the card never wraps buttons
 *   in a button. It is the card's first child: anything interactive in `children` needs only `relative`
 *   to sit above it, and the footer already does.
 * @param openLabel that button's accessible name (the card's content describes it); default "Open".
 * @param actions the footer: at most two `CardAction`s, right-aligned; two go as a keyed array, so each animates.
 */
export function ActionCard({ icon, accent, appName, event, onClick, openLabel, actions, children }: {
  icon: AppIcon;
  accent: Accent;
  appName: string;
  event: string | null;
  onClick?: (() => void) | null;
  openLabel?: string;
  actions?: ReactNode;
  children: ReactNode;
}) {
  const { t } = useT();
  const bodyId = useId();
  return (
    <div className="relative flex flex-col gap-2 rounded-lg bg-card px-4 py-3 text-start">
      {/* First, so every positioned (`relative`) child after it paints above it by tree order, while
          plain content (header, title, pill) stays under it and still opens the card. */}
      {onClick && (
        <button
          type="button"
          aria-label={openLabel ?? t("superin_action_open")}
          aria-describedby={bodyId}
          onClick={onClick}
          className="absolute inset-0 rounded-lg transition-colors duration-200 active:bg-hairline"
        />
      )}
      <div className="flex items-center gap-2">
        <AppTile icon={icon} accent={accent} size={26} />
        {/* Takes the slack, so the name truncates first; the floor keeps a long event from squeezing
            it to nothing, and the event truncates past that. */}
        <span className="min-w-16 flex-1 truncate text-label-medium font-semibold text-label2">{appName}</span>
        {event !== null && (
          <>
            <Icon name="superin_ic_check" size={14} className="shrink-0 text-label2" />
            <span className="truncate text-label-medium text-label2">{event}</span>
          </>
        )}
      </div>
      {/* Contents: the column's gap still spaces each child; only the id is added, for the open button. */}
      <div id={bodyId} className="contents">
        {children}
      </div>
      {/* The footer itself grows in and shrinks out when actions come or go as a whole (a deleted card with
          nothing to undo), and the column's 8px gap closes with it rather than jumping at the end. */}
      <AnimatePresence initial={false}>
        {actions && (
          <motion.div
            key="footer"
            initial={{ opacity: 0, height: 0, marginTop: -8, overflow: "hidden" }}
            animate={{ opacity: 1, height: "auto", marginTop: 0, overflow: "hidden", transitionEnd: { overflow: "visible" } }}
            exit={{ opacity: 0, height: 0, marginTop: -8, overflow: "hidden" }}
            transition={fast}
            className="relative"
          >
            <Footer>{actions}</Footer>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}

/**
 * The footer's actions, right-aligned. Each fades in and out and the others slide to their new places (an Edit that
 * goes as Delete turns into Undo); pass two as a keyed array, not a fragment, which moves as one. While the whole
 * footer leaves, the held actions are neither spoken nor tappable.
 */
function Footer({ children }: { children: ReactNode }) {
  const present = useIsPresent();
  return (
    <div aria-hidden={present ? undefined : true} className={`relative flex items-center justify-end gap-2 ${present ? "" : "pointer-events-none"}`}>
      <AnimatePresence initial={false} mode="popLayout">
        {Children.toArray(children).map((action, i) => (
          <motion.div key={isValidElement(action) ? action.key : i} {...fadeMotion} layout="position">
            {action}
          </motion.div>
        ))}
      </AnimatePresence>
    </div>
  );
}

/**
 * A chat card's footer action: a tinted capsule ("Edit", "Open"), or with `destructive` a red-soft one
 * ("Delete"), 48px tall for touch. A tap never reaches the card around it. Its label may change (Undo, Check
 * in) on the same button, so focus stays on it.
 */
export function CardAction({ label, onClick, disabled, destructive, describedBy }: {
  label: string;
  onClick(): void;
  disabled?: boolean;
  destructive?: boolean;
  /** The id of what the card is about (its title), so a rotor of "Open"s or "Undo"s says which card each is. */
  describedBy?: string;
}) {
  return (
    <button
      type="button"
      // aria-disabled, not disabled: a disabled button drops its focus, and a pending action must keep it.
      aria-disabled={disabled || undefined}
      aria-describedby={describedBy}
      onClick={(e: MouseEvent) => {
        e.stopPropagation();
        if (!disabled) onClick();
      }}
      className={`min-h-12 rounded-full px-4 text-label-large transition-[opacity,background-color,color] duration-200 aria-disabled:opacity-38 ${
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
  const titleId = useId();
  return (
    <ActionCard
      icon={icon}
      accent={accent}
      appName={appName}
      event={null}
      onClick={onOpen}
      actions={onOpen && <CardAction label={t("superin_action_open")} onClick={onOpen} describedBy={titleId} />}
    >
      <span id={titleId} className="line-clamp-2 text-title-large text-label">{card.title}</span>
      {card.subtitle && <span className="text-body-medium text-label2">{card.subtitle}</span>}
    </ActionCard>
  );
}
