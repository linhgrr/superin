"use client";
import { useId, useRef } from "react";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleChip } from "@/platform/ui/CapsuleChip";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { aisleIcon, aisleLabelKey, ITEM_NAME_MAX, ITEM_QUANTITY_MAX, itemDraftValid, SHELF_ORDER, type ItemDraft } from "./shoppingLogic";

/**
 * The item editor (ShoppingEditor.kt ShoppingItemEditor): name, quantity and aisle chips, then Save. The draft
 * lives in ShoppingRoute, which decides what Save calls.
 *
 * @param dirty whether the fields differ from what the editor opened with, so a scrim tap or Escape asks first.
 * @param error the failure standing over the list, drawn here because the scrim hides the snackbar; passed only
 *   once Save was tried. No retry on it: Save is the retry.
 */
export function ShoppingEditorSheet({ open, dirty, draft, error, onDraft, onSave, onDismiss }: {
  open: boolean;
  dirty: boolean;
  draft: ItemDraft;
  error: UserMessage | null;
  onDraft(d: ItemDraft): void;
  onSave(): void;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t } = translator;
  const aisleId = useId();
  const quantity = useRef<HTMLInputElement>(null);
  return (
    <EditorSheet open={open} title={t("shopping_editor_title")} dirty={dirty} onDismiss={onDismiss}>
      <div className="flex flex-col gap-3 pb-8">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="px-4 text-title-large text-label">{t("shopping_editor_title")}</p>
        <InsetGroup>
          <InsetTextField
            label={t("shopping_field_name")}
            value={draft.name}
            onChange={(name) => onDraft({ ...draft, name })}
            maxLength={ITEM_NAME_MAX}
            // ImeAction.Next, then Done (ShoppingEditor.kt): Return moves on, then puts the keyboard away.
            enterKeyHint="next"
            onEnter={() => quantity.current?.focus()}
          />
          <InsetTextField
            label={t("shopping_field_quantity")}
            value={draft.quantity}
            onChange={(quantity) => onDraft({ ...draft, quantity })}
            maxLength={ITEM_QUANTITY_MAX}
            autoCapitalize="none"
            enterKeyHint="done"
            onEnter={() => quantity.current?.blur()}
            inputRef={quantity}
            separator
          />
        </InsetGroup>
        <span id={aisleId} className="px-4 text-label-large text-label">{t("shopping_field_aisle")}</span>
        {/* No gap here: the error row brings its own, so it opens and closes with the row. */}
        <div className="flex flex-col">
          {/* Wrapping, not scrolling: ten aisles never hide off-screen. */}
          <div role="radiogroup" aria-labelledby={aisleId} className="flex flex-wrap gap-1 px-4">
            {SHELF_ORDER.map((aisle) => (
              <CapsuleChip
                key={aisle}
                single
                selected={draft.aisle === aisle}
                onClick={() => onDraft({ ...draft, aisle })}
                label={t(aisleLabelKey(aisle))}
                icon={aisleIcon(aisle)}
              />
            ))}
          </div>
          <AnimatedRow shown={error !== null} className="px-4 pt-3">
            {error && <InlineError text={resolve(translator, error)} />}
          </AnimatedRow>
        </div>
        <div className="flex justify-end px-4">
          <button
            type="button"
            onClick={onSave}
            disabled={!itemDraftValid(draft)}
            className="min-h-10 rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 disabled:opacity-38"
          >
            {t("shopping_save")}
          </button>
        </div>
      </div>
    </EditorSheet>
  );
}
