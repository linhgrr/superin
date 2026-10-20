"use client";
import { useId } from "react";
import type { ChatCardProps } from "@/platform/AppEntry";
import { useT } from "@/platform/i18n";
import { ActionCard, CardAction, DefaultChatCard } from "@/platform/ui/ActionCard";
import { chatNoteOf, NOTES_ACCENT } from "./notesLogic";
import { NoteTagRow } from "./NotesScreen";

const ICON = { kind: "glyph", name: "notes_ic_app" } as const;

/**
 * Notes' chat card (NotesAppEntry.kt ChatCard, NotesChatCard.kt NoteChatCard): the note notes.add saved, its
 * excerpt and its first tags, or the default card when the card names no note. It acts on nothing in place,
 * so it has no card controller; Open and the whole-card tap exist only when there is somewhere to go.
 */
export function NotesChatCard({ card, onOpen }: ChatCardProps) {
  const { t } = useT();
  const note = chatNoteOf(card);
  const titleId = useId();
  if (note === null) return <DefaultChatCard icon={ICON} accent={NOTES_ACCENT} appName={t("notes_title")} card={card} onOpen={onOpen} />;
  return (
    <ActionCard
      icon={ICON}
      accent={NOTES_ACCENT}
      appName={t("notes_title")}
      event={t("notes_card_saved")}
      onClick={onOpen}
      actions={onOpen && <CardAction label={t("superin_action_open")} onClick={onOpen} describedBy={titleId} />}
    >
      <span id={titleId} className="line-clamp-2 text-title-large break-words text-label">{note.title}</span>
      {/* No line at all for a note with no body: tools.py leaves the excerpt out then. */}
      {note.excerpt !== null && (
        <span className="line-clamp-2 text-body-medium break-words whitespace-pre-line text-label2">{note.excerpt}</span>
      )}
      {note.tags.length > 0 && <NoteTagRow tags={note.tags} />}
    </ActionCard>
  );
}
