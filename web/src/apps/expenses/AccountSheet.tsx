"use client";
import { useEffect, useId, useRef, useState } from "react";
import { AnimatePresence } from "motion/react";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleChip } from "@/platform/ui/CapsuleChip";
import { CapsuleSegmentedControl } from "@/platform/ui/CapsuleSegmentedControl";
import { DateRow } from "@/platform/ui/DateTimeRows";
import { ConfirmDialog } from "@/platform/ui/Dialog";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { EmojiField } from "./CategoriesSheet";
import { CurrencySelect } from "./ExpenseEditorSheet";
import {
  ACCOUNT_NAME_MAX, ASSET, accountDraftValid, accountDraftWithKind, accountGlyph, currencyOptions, DEBT, groupAmount, typeLabelKey,
  typesOf, type AccountDraft,
} from "./expensesLogic";

/**
 * The account sheet (AccountSheet.kt, spec §4.3), one for adding and editing: the kind, the type chips, emoji and name,
 * the currency while creating, the balance and its as-of date, then Delete and Save. The draft lives in ExpensesRoute,
 * which decides what Save and Delete call.
 *
 * @param currencies offered when creating; the select adds the locale's and the draft's own. An account's currency is
 *   fixed, so editing shows no currency field.
 * @param today the latest as-of date the picker offers: a balance is never from the future.
 * @param focusBalance a row's tap opens on the balance, the field most often changed.
 * @param error the Assets view's failure, drawn here because the scrim hides the snackbar.
 * @param onDelete null for a new account; asks first, naming `deleteName`.
 */
export function AccountSheet({
  open, editing, draft, dirty, currencies, today, focusBalance, error, onDraft, onSave, onDelete, deleteName, onDismiss,
}: {
  open: boolean;
  editing: boolean;
  draft: AccountDraft;
  dirty: boolean;
  currencies: readonly string[];
  today: string;
  focusBalance: boolean;
  error: UserMessage | null;
  onDraft(d: AccountDraft): void;
  onSave(): void;
  onDelete: (() => void) | null;
  deleteName: string;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t, locale } = translator;
  const heading = t(editing ? "expenses_account_edit" : "expenses_account_new");
  const typeId = useId();
  const balance = useRef<HTMLInputElement>(null);
  const [confirming, setConfirming] = useState(false);
  // A row opens on its balance, selected so typing replaces it: a frame after the sheet's own first focus, so
  // this one wins.
  useEffect(() => {
    if (!open || !focusBalance) return;
    const frame = requestAnimationFrame(() => {
      balance.current?.focus();
      balance.current?.select();
    });
    return () => cancelAnimationFrame(frame);
  }, [open, focusBalance]);
  return (
    <EditorSheet open={open} title={heading} dirty={dirty} onDismiss={onDismiss}>
      <div className="flex flex-col gap-3 pb-8">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="px-4 text-title-large text-label">{heading}</p>
        <div className="px-4">
          <CapsuleSegmentedControl<string>
            role="radio"
            options={[{ value: ASSET, label: t("expenses_account_kind_asset") }, { value: DEBT, label: t("expenses_account_kind_debt") }]}
            selected={draft.kind}
            onSelect={(kind) => onDraft(accountDraftWithKind(draft, kind))}
          />
        </div>
        <span id={typeId} className="px-4 text-label-large text-label">{t("expenses_account_field_type")}</span>
        {/* The chips swap with the kind: the old set fades out as the new one fades in, and only the new one is read. */}
        <div className="relative grid">
          <AnimatePresence mode="popLayout" initial={false}>
            <FadeSwap key={draft.kind} className="px-4">
              <div role="radiogroup" aria-labelledby={typeId} className="flex flex-wrap gap-1">
                {typesOf(draft.kind).map((type) => (
                  <CapsuleChip
                    key={type}
                    single
                    selected={draft.type === type}
                    onClick={() => onDraft({ ...draft, type })}
                    label={t(typeLabelKey(type))}
                    emoji={accountGlyph(draft.kind, type)}
                  />
                ))}
              </div>
            </FadeSwap>
          </AnimatePresence>
        </div>
        <InsetGroup>
          <div className="flex items-stretch">
            {/* Empty is the type's glyph, which stands in its place (plan 1 deviation 7). */}
            <EmojiField
              emoji={draft.emoji}
              onEmoji={(emoji) => onDraft({ ...draft, emoji })}
              fallback={{ emoji: accountGlyph(draft.kind, draft.type) }}
            />
            <div className="min-w-0 flex-1">
              <InsetTextField
                label={t("expenses_account_field_name")}
                value={draft.name}
                onChange={(name) => onDraft({ ...draft, name })}
                maxLength={ACCOUNT_NAME_MAX}
                autoCapitalize="sentences"
                enterKeyHint="next"
                onEnter={() => balance.current?.focus()}
              />
            </div>
          </div>
          {/* An account's currency is fixed: only a new one has the field. */}
          {!editing && (
            <CurrencySelect
              label={t("expenses_field_currency")}
              value={draft.currency}
              options={currencyOptions(currencies, draft.currency, locale)}
              onChange={(currency) => onDraft({ ...draft, currency })}
            />
          )}
          <InsetTextField
            label={t("expenses_account_field_balance")}
            value={draft.balance}
            onChange={(text) => onDraft({ ...draft, balance: text })}
            shown={(text) => groupAmount(text, locale)}
            inputMode="decimal"
            enterKeyHint="done"
            onEnter={() => balance.current?.blur()}
            inputRef={balance}
            separator
          />
        </InsetGroup>
        {/* No gap here: the error row brings its own, so it opens and closes with the row. */}
        <div className="flex flex-col">
          <InsetGroup>
            <DateRow label={t("expenses_account_field_as_of")} value={draft.asOf} max={today} onChange={(asOf) => onDraft({ ...draft, asOf })} />
          </InsetGroup>
          <AnimatedRow shown={error !== null} className="px-4 pt-3">
            {error && <InlineError text={resolve(translator, error)} />}
          </AnimatedRow>
        </div>
        <div className="flex items-center px-4">
          {onDelete && (
            <button type="button" onClick={() => setConfirming(true)} className="-ms-3 min-h-12 rounded-full px-3 text-label-large text-red">
              {t("expenses_account_delete")}
            </button>
          )}
          <span className="flex-1" />
          {/* A 40px pill inside a 48px target, as Material's Button in its touch box. */}
          <button type="button" onClick={onSave} disabled={!accountDraftValid(draft)} className="group flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 group-disabled:opacity-38">
              {t("expenses_save")}
            </span>
          </button>
        </div>
      </div>
      <ConfirmDialog
        open={confirming}
        title={t("expenses_account_delete_title", deleteName)}
        body={t("expenses_account_delete_body")}
        confirmLabel={t("expenses_delete")}
        cancelLabel={t("expenses_cancel")}
        destructive
        onConfirm={() => {
          setConfirming(false);
          onDelete?.();
        }}
        onCancel={() => setConfirming(false)}
      />
    </EditorSheet>
  );
}
