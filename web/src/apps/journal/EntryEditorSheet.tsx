"use client";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleSegmentedControl } from "@/platform/ui/CapsuleSegmentedControl";
import { DateRow } from "@/platform/ui/DateTimeRows";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { draftValid, moodLabelKey, MOODS, type EntryDraft } from "./journalLogic";

/** The text field's height before it grows: room for a few lines of a day (EntryEditor.kt TEXT_MIN_LINES). */
const TEXT_MIN_ROWS = 4;

/**
 * The entry editor (EntryEditor.kt EntryEditorSheet), one sheet for writing and editing: the words, the mood, the
 * day, then Delete and Save. The draft lives in JournalRoute, which decides what Save and Delete call.
 *
 * @param today the latest date the picker offers: a journal entry is about a day that has come.
 * @param error the failure standing over the list, drawn here because the scrim hides the snackbar; passed only
 *   once Save or Delete was tried. No retry on it: Save is the retry.
 * @param onDelete null for a new entry, which has nothing stored to delete, and for one no longer in the month.
 */
export function EntryEditorSheet({ open, editing, draft, dirty, today, error, onDraft, onSave, onDelete, onDismiss }: {
  open: boolean;
  editing: boolean;
  draft: EntryDraft;
  dirty: boolean;
  today: string;
  error: UserMessage | null;
  onDraft(d: EntryDraft): void;
  onSave(): void;
  onDelete: (() => void) | null;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t } = translator;
  const heading = t(editing ? "journal_editor_edit" : "journal_editor_new");
  const moodLabel = t("journal_field_mood");
  return (
    <EditorSheet open={open} title={heading} dirty={dirty} onDismiss={onDismiss}>
      <div className="flex flex-col gap-3 pb-8">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="px-4 text-title-large text-label">{heading}</p>
        <InsetGroup>
          {/* Return is a new line here, as on Android: an entry is prose, and Save is the way out. */}
          <InsetTextField
            label={t("journal_field_text")}
            value={draft.text}
            onChange={(text) => onDraft({ ...draft, text })}
            multiline
            minRows={TEXT_MIN_ROWS}
            autoCapitalize="sentences"
          />
        </InsetGroup>
        {/* The group below is named by the same words, so they are spoken once. */}
        <span aria-hidden className="px-4 text-label-large text-label">{moodLabel}</span>
        {/* Five equal segments on one row in both languages, words only: five glyph chips would wrap "Bad" alone. */}
        <div className="px-4">
          <CapsuleSegmentedControl
            role="radio"
            label={moodLabel}
            options={MOODS.map((mood) => ({ value: mood, label: t(moodLabelKey(mood)) }))}
            selected={draft.mood}
            onSelect={(mood) => onDraft({ ...draft, mood })}
          />
        </div>
        {/* No gap here: the error row brings its own, so it opens and closes with the row. */}
        <div className="flex flex-col">
          <InsetGroup>
            {/* No future dates (spec §5.4), the bound the tools enforce with future_date. */}
            <DateRow label={t("journal_field_date")} value={draft.day} max={today} onChange={(day) => onDraft({ ...draft, day })} />
          </InsetGroup>
          <AnimatedRow shown={error !== null} className="px-4 pt-3">
            {error && <InlineError text={resolve(translator, error)} />}
          </AnimatedRow>
        </div>
        <div className="flex items-center px-4">
          {onDelete && (
            <button type="button" onClick={onDelete} className="-ms-3 min-h-12 rounded-full px-3 text-label-large text-red">
              {t("journal_delete")}
            </button>
          )}
          <span className="flex-1" />
          {/* A 40px pill inside a 48px target, as Material's Button in its touch box. */}
          <button type="button" onClick={onSave} disabled={!draftValid(draft)} className="group flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 group-disabled:opacity-38">
              {t("journal_save")}
            </span>
          </button>
        </div>
      </div>
    </EditorSheet>
  );
}
