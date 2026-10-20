"use client";
import { useId, useRef } from "react";
import { AnimatePresence } from "motion/react";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleChip } from "@/platform/ui/CapsuleChip";
import { DateRow } from "@/platform/ui/DateTimeRows";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { CATEGORIES, categoryIcon, categoryLabelKey, defaultCurrency, draftValid, type ExpenseDraft } from "./expensesLogic";

/** The server's title bound (apps/expenses/service/models.py): 1..120 characters. */
const TITLE_MAX = 120;

/**
 * The expense editor (ExpenseEditor.kt ExpenseEditorSheet), one sheet for adding and editing: amount, currency and
 * what for, the category chips, the date, then Delete and Save. The draft lives in ExpensesRoute, which decides
 * what Save and Delete call.
 *
 * @param currencies the month's currencies; the select adds the locale's and the draft's own.
 * @param today the latest date the picker offers: an expense is something already spent.
 * @param error the failure standing over the list, drawn here because the scrim hides the snackbar; passed only
 *   once Save or Delete was tried. No retry on it: Save is the retry.
 * @param onDelete null for a new expense, which has nothing stored to delete, and for one no longer in the month.
 */
export function ExpenseEditorSheet({ open, editing, draft, dirty, currencies, today, error, onDraft, onSave, onDelete, onDismiss }: {
  open: boolean;
  editing: boolean;
  draft: ExpenseDraft;
  dirty: boolean;
  currencies: readonly string[];
  today: string;
  error: UserMessage | null;
  onDraft(d: ExpenseDraft): void;
  onSave(): void;
  onDelete: (() => void) | null;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t, locale } = translator;
  const heading = t(editing ? "expenses_editor_edit" : "expenses_editor_new");
  const categoryId = useId();
  const title = useRef<HTMLInputElement>(null);
  // The month's, the locale's, and the draft's own, which an edit must still offer (spec §2.4).
  const options = [...new Set([...currencies, defaultCurrency([], locale), draft.currency])];
  return (
    <EditorSheet open={open} title={heading} dirty={dirty} onDismiss={onDismiss}>
      <div className="flex flex-col gap-3 pb-8">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="px-4 text-title-large text-label">{heading}</p>
        <InsetGroup>
          <InsetTextField
            label={t("expenses_field_amount")}
            value={draft.amount}
            onChange={(amount) => onDraft({ ...draft, amount })}
            // KeyboardType.Decimal, ImeAction.Next (ExpenseEditor.kt): the decimal keypad, and Return moves on.
            inputMode="decimal"
            enterKeyHint="next"
            onEnter={() => title.current?.focus()}
          />
          <CurrencySelect
            label={t("expenses_field_currency")}
            value={draft.currency}
            options={options}
            onChange={(currency) => onDraft({ ...draft, currency })}
          />
          <InsetTextField
            label={t("expenses_field_title")}
            value={draft.title}
            onChange={(text) => onDraft({ ...draft, title: text })}
            maxLength={TITLE_MAX}
            autoCapitalize="sentences"
            // ImeAction.Done: Return puts the keyboard away.
            enterKeyHint="done"
            onEnter={() => title.current?.blur()}
            inputRef={title}
            separator
          />
        </InsetGroup>
        <span id={categoryId} className="px-4 text-label-large text-label">{t("expenses_field_category")}</span>
        {/* Wrapping, not scrolling: seven never hide off-screen. */}
        <div role="radiogroup" aria-labelledby={categoryId} className="flex flex-wrap gap-1 px-4">
          {CATEGORIES.map((category) => (
            <CapsuleChip
              key={category}
              single
              selected={draft.category === category}
              onClick={() => onDraft({ ...draft, category })}
              label={t(categoryLabelKey(category))}
              icon={categoryIcon(category)}
            />
          ))}
        </div>
        {/* No gap here: the error row brings its own, so it opens and closes with the row. */}
        <div className="flex flex-col">
          <InsetGroup>
            {/* No future dates: an expense is money already spent. */}
            <DateRow label={t("expenses_field_date")} value={draft.day} max={today} onChange={(day) => onDraft({ ...draft, day })} />
          </InsetGroup>
          <AnimatedRow shown={error !== null} className="px-4 pt-3">
            {error && <InlineError text={resolve(translator, error)} />}
          </AnimatedRow>
        </div>
        <div className="flex items-center px-4">
          {onDelete && (
            <button type="button" onClick={onDelete} className="-ms-3 min-h-12 rounded-full px-3 text-label-large text-red">
              {t("expenses_delete")}
            </button>
          )}
          <span className="flex-1" />
          {/* A 40px pill inside a 48px target, as Material's Button in its touch box. */}
          <button type="button" onClick={onSave} disabled={!draftValid(draft)} className="group flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 group-disabled:opacity-38">
              {t("expenses_save")}
            </span>
          </button>
        </div>
      </div>
    </EditorSheet>
  );
}

/**
 * The currency as a row of the inset group (ExpenseEditor.kt CurrencyField): its label above the code, with the
 * native select laid transparent over the whole row, as DateRow's input, so a tap anywhere on it opens the iOS wheel
 * rather than Material's dropdown. The select is what assistive tech reads, so the drawn text is hidden from it.
 */
function CurrencySelect({ label, value, options, onChange }: {
  label: string;
  value: string;
  options: readonly string[];
  onChange(v: string): void;
}) {
  return (
    <div className="relative flex min-h-12 items-center px-4 py-2">
      <div aria-hidden className="absolute start-4 end-0 top-0 h-px bg-hairline" />
      <div aria-hidden className="flex min-w-0 flex-1 flex-col">
        <span className="text-body-small text-label2">{label}</span>
        {/* A pick cross-fades the code, as DateRow's value. */}
        <span className="relative grid">
          <AnimatePresence mode="popLayout" initial={false}>
            <FadeSwap key={value} className="text-body-large text-label">{value}</FadeSwap>
          </AnimatePresence>
        </span>
      </div>
      <Icon name="superin_ic_expand_more" className="shrink-0 text-label2" />
      {/* 16px, so iOS does not zoom on focus. */}
      <select
        value={value}
        aria-label={label}
        onChange={(e) => onChange(e.target.value)}
        className="absolute inset-0 size-full appearance-none text-base opacity-0"
      >
        {options.map((code) => (
          <option key={code} value={code}>{code}</option>
        ))}
      </select>
    </div>
  );
}
