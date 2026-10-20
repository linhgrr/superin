"use client";
import { useState, type ReactNode } from "react";
import { useT } from "../i18n";
import { ConfirmDialog } from "./Dialog";
import { editorEscape } from "./editorEscape";
import { Sheet } from "./Sheet";

/**
 * An editor sheet that asks before an implicit dismissal throws away an edit (EditorSheet.kt
 * SuperinEditorSheet). A scrim tap or Escape on a `dirty` sheet opens "Discard changes?" instead of
 * closing it, and a drag does not move it (vaul refuses it at press); on a clean one they close it as
 * a plain Sheet does. An explicit Cancel inside `children` calls `onDismiss` itself and asks nothing.
 *
 * @param dirty whether the draft differs from what the sheet opened with; the caller decides what counts.
 * @param onDismiss called once the sheet should go: a clean implicit dismissal, or Discard. The caller
 *   sets `open` false in response and keeps this mounted, so it slides out. That outside close does not
 *   reach Sheet's `onClosed`, so nothing here offers it.
 * @param onEscapeKeyDown seen after the sheet's own "Discard changes?" (while that is up, Escape is always its
 *   Keep editing) and before the sheet acts: a dialog of the caller's nested in `children`, or a page of its own,
 *   takes that Escape with preventDefault, and then the sheet neither closes nor asks.
 */
export function EditorSheet({ open, title, dirty, onDismiss, onEscapeKeyDown, children }: {
  open: boolean;
  title: string;
  dirty: boolean;
  onDismiss(): void;
  onEscapeKeyDown?: (e: KeyboardEvent) => void;
  children: ReactNode;
}) {
  const { t } = useT();
  const [confirmDiscard, setConfirmDiscard] = useState(false);
  const ask = (e: Event) => {
    if (!dirty) return;
    e.preventDefault();
    setConfirmDiscard(true);
  };
  return (
    <Sheet
      open={open}
      onOpenChange={(o) => !o && onDismiss()}
      title={title}
      bare
      dismissible={!dirty}
      // Radix sees a document-level Escape before the nested dialog: while the dialog is up, that
      // Escape is the dialog's, and reads as Keep editing. Only then is it the caller's.
      onEscapeKeyDown={(e) => {
        const outcome = editorEscape(confirmDiscard, dirty, () => {
          onEscapeKeyDown?.(e);
          return e.defaultPrevented;
        });
        if (outcome === "keepEditing") {
          e.preventDefault();
          setConfirmDiscard(false);
        } else if (outcome === "askDiscard") {
          ask(e);
        }
      }}
      onPointerDownOutside={ask}
    >
      {children}
      {/* Inside the sheet's DOM, so a tap on the dialog is not a press outside the sheet. */}
      <ConfirmDialog
        open={confirmDiscard}
        title={t("superin_discard_title")}
        confirmLabel={t("superin_action_discard")}
        cancelLabel={t("superin_action_keep_editing")}
        destructive
        onConfirm={() => {
          setConfirmDiscard(false);
          onDismiss();
        }}
        onCancel={() => setConfirmDiscard(false)}
      />
    </Sheet>
  );
}
