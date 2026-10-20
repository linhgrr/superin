"use client";
import { useId, useState } from "react";
import type { ChatCardProps } from "@/platform/AppEntry";
import { deviceTimeZone, ymdIn } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { ActionCard, CardAction, CardPill, DefaultChatCard } from "@/platform/ui/ActionCard";
import { entryCardOf, JOURNAL_ACCENT, moodHeadingKey, moodLabelKey } from "./journalLogic";
import { dayLabel, MoodTile } from "./JournalScreen";

const ICON = { kind: "glyph", name: "journal_ic_app" } as const;

/**
 * Journal's chat card (JournalAppEntry.kt ChatCard, JournalChatCard.kt): the app and what happened, the mood tile
 * with its heading and subline, the user's own words (up to four lines), the day, and Open; or the default card for
 * params it cannot parse. No card controller: Open writes nothing, and it exists only when there is somewhere to go.
 */
export function JournalChatCard({ card, onOpen }: ChatCardProps) {
  const translator = useT();
  const { t } = translator;
  const [today] = useState(() => ymdIn(Date.now(), deviceTimeZone()));
  const wordsId = useId();
  const entry = entryCardOf(card);
  if (entry === null) return <DefaultChatCard icon={ICON} accent={JOURNAL_ACCENT} appName={t("journal_title")} card={card} onOpen={onOpen} />;
  return (
    <ActionCard
      icon={ICON}
      accent={JOURNAL_ACCENT}
      appName={t("journal_title")}
      event={t(entry.event === "updated" ? "journal_card_updated" : "journal_card_saved")}
      onClick={onOpen}
      // Described by the words, so a chat of journal cards does not read as a row of identical Opens.
      actions={onOpen && <CardAction label={t("superin_action_open")} onClick={onOpen} describedBy={wordsId} />}
    >
      <div className="flex items-center gap-3">
        <MoodTile mood={entry.mood} className="size-12" />
        <div className="flex min-w-0 flex-col">
          <span className="text-title-medium text-label">{t(moodHeadingKey(entry.mood))}</span>
          <span className="text-body-medium text-label2">{t("journal_mood_subline", t(moodLabelKey(entry.mood)))}</span>
        </div>
      </div>
      <span id={wordsId} className="line-clamp-4 text-body-medium break-words whitespace-pre-line text-label">{entry.excerpt}</span>
      <CardPill>{dayLabel(entry.day, today, translator)}</CardPill>
    </ActionCard>
  );
}
