"use client";
import { AnimatePresence, motion } from "motion/react";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { fadeMotion } from "@/platform/ui/motion";
import { InlineError } from "@/platform/ui/ScreenContent";
import { StatusPill } from "@/platform/ui/StatusPill";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { NOTE_BODY_MAX, NOTE_TITLE_MAX, parseTags } from "./notesLogic";

/** The editor's three fields as typed; `tags` is the comma-separated text, parsed only on save and for the preview. */
export type NoteDraft = { title: string; body: string; tags: string };

/**
 * The note editor (NotesEditor.kt NotesEditorSheet): one sheet for creating and for editing. A sheet, not a
 * route: the platform owns every route string, so a plugin cannot push one.
 *
 * @param editing false while composing a new note: the heading, and whether there is anything to delete.
 * @param dirty whether the fields differ from what the editor opened with, so a scrim tap or Escape asks
 *   before discarding them. Cancel does not: that button is the user saying so.
 * @param error a save or delete that failed, drawn here because the scrim hides the snackbar. No retry on
 *   it: Save is the retry.
 * @param onDelete null while composing. Deliberately the plugin's only delete, with no confirm, as on
 *   Android: inside the editor the user is already looking at what they are about to remove.
 */
export function NotesEditorSheet({ open, editing, dirty, draft, error, onDraft, onSave, onDelete, onDismiss }: {
  open: boolean;
  editing: boolean;
  dirty: boolean;
  draft: NoteDraft;
  error: UserMessage | null;
  onDraft(draft: NoteDraft): void;
  onSave(): void;
  onDelete: (() => void) | null;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t } = translator;
  const heading = t(editing ? "notes_editor_edit" : "notes_action_new");
  // The parse, rendered back: where this plugin put the boundaries, and where parseTags' caps become visible.
  const tags = parseTags(draft.tags);
  return (
    <EditorSheet open={open} title={heading} dirty={dirty} onDismiss={onDismiss}>
      <div className="flex flex-col pb-8">
        {/* Actions at the top: the body grows with a long note, and a bottom Save would be pushed out of reach. */}
        <div className="flex items-center px-4">
          <button type="button" onClick={onDismiss} className="-ms-3 min-h-12 rounded-full px-3 text-label-large text-tint">
            {t("notes_action_cancel")}
          </button>
          {/* The sheet's title already names it for assistive tech. */}
          <span aria-hidden className="min-w-0 flex-1 truncate px-2 text-center text-title-medium text-label">
            {heading}
          </span>
          {/* A title is the one required field, and the line the list is scanned by. */}
          <button
            type="button"
            onClick={onSave}
            disabled={draft.title.trim() === ""}
            className="min-h-10 rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 disabled:opacity-38"
          >
            {t("notes_action_save")}
          </button>
        </div>
        <AnimatedRow shown={error !== null} className="px-4 pt-3">
          {error && <InlineError text={resolve(translator, error)} />}
        </AnimatedRow>
        <InsetGroup className="mt-3">
          <InsetTextField
            label={t("notes_field_title")}
            value={draft.title}
            onChange={(title) => onDraft({ ...draft, title })}
            maxLength={NOTE_TITLE_MAX}
          />
          <InsetTextField
            label={t("notes_field_body")}
            value={draft.body}
            onChange={(body) => onDraft({ ...draft, body })}
            multiline
            minRows={6}
            maxLength={NOTE_BODY_MAX}
            separator
          />
          <InsetTextField
            label={t("notes_field_tags")}
            value={draft.tags}
            onChange={(text) => onDraft({ ...draft, tags: text })}
            help={t("notes_field_tags_help")}
            autoCapitalize="none"
            separator
          />
        </InsetGroup>
        <AnimatedRow shown={tags.length > 0} className="px-4 pt-3">
          <div className="flex flex-wrap gap-1">
            <AnimatePresence initial={false} mode="popLayout">
              {tags.map((tag) => (
                <motion.span key={tag} {...fadeMotion} layout="position" className="flex max-w-full">
                  <NoteTagPill tag={tag} />
                </motion.span>
              ))}
            </AnimatePresence>
          </div>
        </AnimatedRow>
        {onDelete && (
          <button
            type="button"
            onClick={onDelete}
            className="mx-4 mt-6 flex min-h-12 w-fit items-center gap-2 rounded-full px-3 text-label-large text-red"
          >
            <Icon name="superin_ic_delete" />
            {t("notes_action_delete")}
          </button>
        )}
      </div>
    </EditorSheet>
  );
}

/** A tag, as the design's pill (NotesEditor.kt NoteTagPill): neutral, not tint-soft, so it still shows on a
 *  highlighted row. Shared by the rows, the chat card and the editor, so a tag looks the same everywhere. */
export function NoteTagPill({ tag }: { tag: string }) {
  return <StatusPill text={tag} tone="neutral" />;
}
