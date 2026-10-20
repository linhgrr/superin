"use client";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { HABIT_NAME_MAX } from "./habitsLogic";

/**
 * One sheet for naming a new habit and renaming one (HabitEditor.kt HabitNameEditor): the name lives in
 * HabitsRoute, which decides what Save calls.
 *
 * @param dirty whether the name differs from what the editor opened with, so a scrim tap or Escape asks first.
 * @param error the failure standing over the list, drawn here because the scrim hides the screen's snackbar;
 *   passed only once Save was tried. No retry on it: Save is the retry.
 */
export function HabitEditorSheet({ open, editing, name, dirty, error, onName, onSave, onDismiss }: {
  open: boolean;
  editing: boolean;
  name: string;
  dirty: boolean;
  error: UserMessage | null;
  onName(v: string): void;
  onSave(): void;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t } = translator;
  const heading = t(editing ? "habits_editor_rename" : "habits_editor_new");
  const canSave = name.trim() !== "";
  return (
    <EditorSheet open={open} title={heading} dirty={dirty} onDismiss={onDismiss}>
      <div className="flex flex-col gap-3 pb-6">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="px-4 text-title-large text-label">{heading}</p>
        {/* No gap here: the error row brings its own, so it opens and closes with the row. */}
        <div className="flex flex-col">
          <InsetGroup>
            <InsetTextField
              label={t("habits_field_name")}
              value={name}
              onChange={onName}
              maxLength={HABIT_NAME_MAX}
              autoCapitalize="sentences"
              // ImeAction.Done (HabitEditor.kt): Return saves, when there is a name to save.
              enterKeyHint="done"
              onEnter={() => canSave && onSave()}
            />
          </InsetGroup>
          <AnimatedRow shown={error !== null} className="px-4 pt-3">
            {error && <InlineError text={resolve(translator, error)} />}
          </AnimatedRow>
        </div>
        <div className="flex justify-end px-4">
          <button
            type="button"
            onClick={onSave}
            disabled={!canSave}
            className="min-h-10 rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 disabled:opacity-38"
          >
            {t("habits_save")}
          </button>
        </div>
      </div>
    </EditorSheet>
  );
}
