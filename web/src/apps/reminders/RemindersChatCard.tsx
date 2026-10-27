"use client";
import { useId, useState } from "react";
import { AnimatePresence } from "motion/react";
import type { ChatCardProps, PlatformContext } from "@/platform/AppEntry";
import { deviceTimeZone, ymdIn } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { useCardController, useControllerState } from "@/platform/PluginController";
import { ActionCard, CardAction, DefaultChatCard } from "@/platform/ui/ActionCard";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve } from "@/platform/userMessage";
import { ReminderCardController } from "./ReminderCardController";
import { createRemindersApi } from "./remindersApi";
import { cardWhen, REMINDER_CARD_EVENT_KEYS, REMINDERS_ACCENT, reminderCardKey, reminderCardOf, repeatSummary, type ReminderCard } from "./remindersLogic";

const ICON = { kind: "glyph", name: "reminders_ic_app" } as const;

/** Reminders' chat card (RemindersAppEntry.kt ChatCard): its own when the card names a reminder, else the default one. */
export function RemindersChatCard({ card, platform, onOpen }: ChatCardProps) {
  const { t } = useT();
  const reminder = reminderCardOf(card);
  if (reminder === null) return <DefaultChatCard icon={ICON} accent={REMINDERS_ACCENT} appName={t("reminders_title")} card={card} onOpen={onOpen} />;
  return <ReminderChatCardView card={reminder} platform={platform} onOpen={onOpen} />;
}

/**
 * "Reminders ✓ Reminder set", the reminder's words, when it fires next and how it repeats, with Edit and Delete;
 * once deleted, "Reminder deleted" and only Undo (none for a reminder already gone), and the card ignores taps
 * (RemindersChatCard.kt). Per card, not per reminder, from the keyed cache: a write in flight outlives a tab switch.
 */
function ReminderChatCardView({ card, platform, onOpen }: { card: ReminderCard; platform: PlatformContext; onOpen: (() => void) | null }) {
  const translator = useT();
  const { t } = translator;
  const c = useCardController(reminderCardKey(card), () => new ReminderCardController(createRemindersApi(platform.http), card.reminderId));
  const ui = useControllerState(c);
  const [now] = useState(Date.now);
  const [timeZone] = useState(deviceTimeZone);
  const textId = useId();
  const line = ui.deleted ? t("reminders_deleted") : cardWhen(card.nextFireAt, now, translator, timeZone);
  const repeat = card.repeat;
  // Delete turns into Undo on the same button, so focus stays on it; Edit goes while the reminder is gone.
  // Described by the words, so a chat of reminder cards does not read as a row of identical Deletes.
  // No disabled state while pending (Kotlin passes no `enabled`): the controller's pending guard absorbs a repeat tap.
  const actions = [
    !ui.deleted && onOpen && <CardAction key="edit" label={t("reminders_card_edit")} onClick={onOpen} describedBy={textId} />,
    (!ui.deleted || ui.canUndo) && (
      <CardAction
        key="delete"
        label={t(ui.deleted ? "reminders_undo" : "reminders_card_delete")}
        onClick={() => (ui.deleted ? c.undo() : c.delete())}
        destructive={!ui.deleted}
        describedBy={textId}
      />
    ),
  ];
  return (
    <ActionCard
      icon={ICON}
      accent={REMINDERS_ACCENT}
      appName={t("reminders_title")}
      event={t(REMINDER_CARD_EVENT_KEYS[card.event])}
      onClick={ui.deleted ? null : onOpen}
      // No footer at all for a reminder already gone: nothing is left to do.
      actions={actions.some(Boolean) ? actions : null}
    >
      <span id={textId} className="line-clamp-2 text-title-large break-words text-label">{card.text}</span>
      {/* Deleting swaps the when line for "Reminder deleted": it cross-fades, and only the new line is spoken. */}
      {/* Positioned for popLayout, so it would sit over the card's open button: taps pass through it. */}
      <div className="pointer-events-none relative grid">
        <AnimatePresence mode="popLayout" initial={false}>
          <FadeSwap key={line} className="text-body-medium text-label2">{line}</FadeSwap>
        </AnimatePresence>
      </div>
      <AnimatedRow shown={!ui.deleted && repeat !== null}>
        {repeat && (
          <span className="text-body-medium text-label2">
            {/* "This year" for the end's date, by the same clock the when line uses. */}
            {repeatSummary(translator, repeat.every, repeat.interval, repeat.weekdays, repeat.monthDay, repeat.time, repeat.until, ymdIn(now, timeZone))}
          </span>
        )}
      </AnimatedRow>
      <AnimatedRow shown={ui.error !== null}>
        {ui.error && <InlineError text={resolve(translator, ui.error)} />}
      </AnimatedRow>
    </ActionCard>
  );
}
