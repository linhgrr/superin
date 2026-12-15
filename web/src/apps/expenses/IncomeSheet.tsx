"use client";
import { useRef } from "react";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { DateRow } from "@/platform/ui/DateTimeRows";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { InsetGroup } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { CurrencySelect } from "./ExpenseEditorSheet";
import { amountValid, currencyOptions, groupAmount, incomeDraftValid, type IncomeDraft } from "./expensesLogic";

/** The server's title bound (apps/expenses/service/models.py IncomeTitle): 1..120 characters. */
const TITLE_MAX = 120;

/**
 * The income sheet (IncomeSheet.kt, spec §4.4), one sheet for adding and editing: amount, currency and source, the date,
 * then Delete and Save. The draft lives in ExpensesRoute, which decides what Save and Delete call.
 *
 * @param currencies the month's currencies; the select adds the locale's and the draft's own.
 * @param today the latest date the picker offers: an income is money already received.
 * @param error the failure standing over the list, drawn here because the scrim hides the snackbar; passed only once
 *   Save or Delete was tried.
 * @param onDelete null for a new income, and for one no longer in the month.
 */
export function IncomeSheet({ open, editing, draft, dirty, currencies, today, error, onDraft, onSave, onDelete, onDismiss }: {
  open: boolean;
  editing: boolean;
  draft: IncomeDraft;
  dirty: boolean;
  currencies: readonly string[];
  today: string;
  error: UserMessage | null;
  onDraft(d: IncomeDraft): void;
  onSave(): void;
  onDelete: (() => void) | null;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t, locale } = translator;
  const heading = t(editing ? "expenses_income_edit" : "expenses_income_new");
  const title = useRef<HTMLInputElement>(null);
  return (
    <EditorSheet open={open} title={heading} dirty={dirty} onDismiss={onDismiss}>
      <div className="flex flex-col gap-3 pb-8">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="px-4 text-title-large text-label">{heading}</p>
        <InsetGroup>
          <InsetTextField
            label={t("expenses_field_amount")}
            value={draft.amount}
            error={draft.amount && !amountValid(draft.amount) ? t("superin_error_invalid_input") : undefined}
            onChange={(amount) => onDraft({ ...draft, amount })}
            shown={(amount) => groupAmount(amount, locale)}
            inputMode="decimal"
            enterKeyHint="next"
            onEnter={() => title.current?.focus()}
          />
          <CurrencySelect
            label={t("expenses_field_currency")}
            value={draft.currency}
            options={currencyOptions(currencies, draft.currency, locale)}
            onChange={(currency) => onDraft({ ...draft, currency })}
          />
          <InsetTextField
            label={t("expenses_income_field_title")}
            value={draft.title}
            onChange={(text) => onDraft({ ...draft, title: text })}
            maxLength={TITLE_MAX}
            autoCapitalize="sentences"
            enterKeyHint="done"
            onEnter={() => title.current?.blur()}
            inputRef={title}
            separator
          />
        </InsetGroup>
        {/* No gap here: the error row brings its own, so it opens and closes with the row. */}
        <div className="flex flex-col">
          <InsetGroup>
            {/* No future dates: an income is money already received. */}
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
          <button type="button" onClick={onSave} disabled={!incomeDraftValid(draft)} className="group flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 group-disabled:opacity-38">
              {t("expenses_save")}
            </span>
          </button>
        </div>
      </div>
    </EditorSheet>
  );
}
