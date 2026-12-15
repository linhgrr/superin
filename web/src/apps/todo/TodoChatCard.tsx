"use client";
import { useId, useState } from "react";
import type { ChatCardProps, PlatformContext } from "@/platform/AppEntry";
import { deviceTimeZone, formatDateTimeAbbrev } from "@/platform/dates";
import { useOnline } from "@/platform/online";
import { useT } from "@/platform/i18n";
import { useCardController, useControllerState } from "@/platform/PluginController";
import { ActionCard, CardAction, CardPill, DefaultChatCard } from "@/platform/ui/ActionCard";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { resolve } from "@/platform/userMessage";
import { createTodoApi } from "./todoApi";
import { TodoCardController } from "./TodoCardController";
import { TODO_ACCENT, todoCardKey, todoCardOf, type TodoCard } from "./todoLogic";
import { CheckRing } from "./TodoScreen";

const ICON = { kind: "glyph", name: "todo_ic_app" } as const;

/** Todo's chat card (TodoAppEntry.kt ChatCard): its own when the card names a task, else the default one. */
export function TodoChatCard({ card, platform, onOpen }: ChatCardProps) {
  const { t } = useT();
  const todo = todoCardOf(card);
  if (todo === null) return <DefaultChatCard icon={ICON} accent={TODO_ACCENT} appName={t("todo_title")} card={card} onOpen={onOpen} />;
  return <TodoChatCardView card={todo} platform={platform} onOpen={onOpen} />;
}

/**
 * A task the agent added, completed or reopened (TodoChatCard.kt), ticked off in place. The controller
 * is per card, not per task, from the keyed cache: a PATCH in flight outlives a tab switch, and a later
 * card about the same task and event is a new state.
 */
export function TodoChatCardView({ card, platform, onOpen }: { card: TodoCard; platform: PlatformContext; onOpen: (() => void) | null }) {
  const translator = useT();
  const online = useOnline();
  const { t, locale } = translator;
  const c = useCardController(todoCardKey(card), () => new TodoCardController(createTodoApi(platform.http), card.taskId, card.done));
  const ui = useControllerState(c);
  const [now] = useState(Date.now);
  const titleId = useId();
  return (
    <ActionCard
      icon={ICON}
      accent={TODO_ACCENT}
      appName={t("todo_title")}
      event={t(card.event === "completed" ? "todo_card_completed" : card.event === "reopened" ? "todo_card_reopened" : "todo_card_added")}
      onClick={onOpen}
      actions={onOpen && <CardAction label={t("superin_action_open")} onClick={onOpen} describedBy={titleId} />}
    >
      {/* The row is the toggle, so the title is the checkbox's name. `relative`: above the card's open overlay.
          Never disabled while pending (Kotlin's toggleable has no `enabled`): the controller's pending guard absorbs a repeat tap. */}
      <button
        type="button"
        role="checkbox"
        aria-checked={ui.done}
        disabled={!online}
        onClick={(e) => {
          e.stopPropagation();
          c.toggle();
        }}
        className="relative flex min-h-12 items-center gap-2 text-start"
      >
        <CheckRing checked={ui.done} />
        <span id={titleId} className={`line-clamp-2 text-title-medium text-label ${ui.done ? "line-through" : ""}`}>{card.title}</span>
      </button>
      {card.dueAt !== null && <CardPill>{t("todo_due_at", formatDateTimeAbbrev(card.dueAt, now, locale, deviceTimeZone()))}</CardPill>}
      <AnimatedRow shown={ui.error !== null}>
        {ui.error && <p className="text-body-small text-red">{resolve(translator, ui.error)}</p>}
      </AnimatedRow>
    </ActionCard>
  );
}
