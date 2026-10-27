"use client";
import { useId, useState } from "react";
import type { ChatCardProps, PlatformContext } from "@/platform/AppEntry";
import { deviceTimeZone, ymdIn } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { useCardController, useControllerState } from "@/platform/PluginController";
import { ActionCard, CardAction, DefaultChatCard } from "@/platform/ui/ActionCard";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve } from "@/platform/userMessage";
import { createHabitsApi } from "./habitsApi";
import { HabitCardController } from "./HabitCardController";
import { HABIT_CARD_EVENT_KEYS, HABITS_ACCENT, habitCardActionable, habitCardKey, habitCardOf, type HabitCard } from "./habitsLogic";
import { HabitBody } from "./HabitWeek";

const ICON = { kind: "glyph", name: "habits_ic_app" } as const;

/** Habits' chat card (HabitsAppEntry.kt ChatCard): its own for a well-formed Habits card, else the default one. */
export function HabitsChatCard({ card, platform, onOpen }: ChatCardProps) {
  const { t } = useT();
  const habit = habitCardOf(card);
  if (habit === null) return <DefaultChatCard icon={ICON} accent={HABITS_ACCENT} appName={t("habits_title")} card={card} onOpen={onOpen} />;
  return <HabitsChatCardView card={habit} platform={platform} onOpen={onOpen} />;
}

/**
 * "Habits ✓ Check-in logged" (or "Habit created"), the habit with its streak and seven dots ending on the card's
 * day, and Undo, or Check in once undone (HabitsChatCard.kt). The whole card opens the habit. Per card, not per
 * habit, from the keyed cache: two cards about one habit are two cards, and a write in flight outlives a tab switch.
 */
function HabitsChatCardView({ card, platform, onOpen }: { card: HabitCard; platform: PlatformContext; onOpen: (() => void) | null }) {
  const translator = useT();
  const { t } = translator;
  const c = useCardController(habitCardKey(card), () => new HabitCardController(createHabitsApi(platform.http), card));
  const ui = useControllerState(c);
  const [today] = useState(() => ymdIn(Date.now(), deviceTimeZone()));
  const nameId = useId();
  return (
    <ActionCard
      icon={ICON}
      accent={HABITS_ACCENT}
      appName={t("habits_title")}
      event={t(HABIT_CARD_EVENT_KEYS[card.event])}
      onClick={onOpen}
      // A card whose day is before today - 6 offers no action: the server would refuse it with habits_bad_day.
      // One button whose label flips between Undo and Check in, as Kotlin's: focus stays on it across a toggle.
      // Described by the habit, so a chat of habit cards does not read as a row of identical Undos.
      // Disabled while pending, as HabitsChatCard.kt:163 (`enabled = !ui.pending`); aria-disabled keeps the focus.
      actions={
        habitCardActionable(card, today) && (
          <CardAction
            label={t(ui.checked ? "habits_undo" : "habits_check_in")}
            onClick={() => c.toggle()}
            disabled={ui.pending}
            describedBy={nameId}
          />
        )
      }
    >
      {/* A card's paused days are fixed at its creation: a check-in does not change them. */}
      <HabitBody name={card.name} nameId={nameId} streak={ui.streak} week={ui.week} anchor={card.day} weekPaused={card.weekPaused} />
      <AnimatedRow shown={ui.error !== null}>
        {ui.error && <InlineError text={resolve(translator, ui.error)} />}
      </AnimatedRow>
    </ActionCard>
  );
}
