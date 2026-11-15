"use client";
import { useRef } from "react";
import { AnimatePresence } from "motion/react";
import { addMonths } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { InsetGroup, InsetRow, Separator } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { CategoryGlyph } from "./CategoriesSheet";
import type { CategoryOut, CurrencyBudget } from "./expensesApi";
import {
  budgetAppliesFrom, budgetDraftTotal, budgetDraftValid, formatMoney, groupAmount, isPositive, lookOf, monthInSentence, suggestsAnything,
  type BudgetDraft, type CategoryLook,
} from "./expensesLogic";
import { MonthStartRow } from "./MonthStartSheet";

/** Where a limit row's field starts: the row's 16px inset, the 24px glyph box, the field's own 16px. The separator lines up on it. */
const LIMIT_TEXT_INDENT = 56;

/**
 * The budget editor (BudgetEditor.kt BudgetEditorSheet, spec §3.3), in ExpenseEditorSheet's shape: the draft lives in
 * ExpensesRoute, which decides what Save, Turn off and Manage categories do.
 *
 * @param month the month ("YYYY-MM") the budget applies from: the one on screen.
 * @param startDay the day the user's months start on; with `fromDay`, the month's first day, and `today` it names
 *   where the budget applies from (pay-period spec §5.2).
 * @param error a failed save or turn-off, drawn here because the scrim hides the screen's snackbar; passed only once
 *   one was tried.
 * @param onTurnOff null when no budget is active, so there is nothing to turn off.
 * @param onMonthStart swaps the editor for the month-start sheet, as Manage categories swaps it for the categories one.
 */
export function BudgetEditorSheet({
  open, currency, month, startDay, fromDay, today, budget, categories, draft, onDraft, dirty, error, onSave, onTurnOff,
  onManageCategories, onMonthStart, onDismiss,
}: {
  open: boolean;
  currency: string;
  month: string;
  startDay: number;
  fromDay: string | null;
  today: string;
  budget: CurrencyBudget;
  categories: readonly CategoryOut[];
  draft: BudgetDraft;
  onDraft(d: BudgetDraft): void;
  dirty: boolean;
  error: UserMessage | null;
  onSave(): void;
  onTurnOff: (() => void) | null;
  onManageCategories(): void;
  onMonthStart(): void;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t, locale } = translator;
  const heading = t("expenses_budget_title", currency);
  // Mid-sentence in both of its lines: "Suggested from September", "Gợi ý từ tháng 9".
  const previousMonth = monthInSentence(addMonths(month, -1), locale);
  const total = formatMoney(budgetDraftTotal(draft), currency, locale);
  const valid = budgetDraftValid(draft, categories.map((c) => c.key));
  const grouped = (v: string) => groupAmount(v, locale);
  // The limit fields, for Return's move to the next one.
  const fields = useRef<HTMLDivElement>(null);
  const focusField = (i: number) => fields.current?.querySelectorAll("input")[i]?.focus();
  return (
    <EditorSheet open={open} title={heading} dirty={dirty} onDismiss={onDismiss}>
      {/* No gap: a row that comes and goes brings its own, so the gap eases with it. */}
      <div className="flex flex-col pb-8">
        <div className="flex items-center gap-2 px-4">
          {/* The sheet's title already names it for assistive tech. */}
          <p aria-hidden className="min-w-0 flex-1 text-title-large text-label">{heading}</p>
          {/* A 40px pill inside a 48px target, as Material's Button in its touch box. */}
          <button type="button" onClick={onSave} disabled={!valid} className="group flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 group-disabled:opacity-38">
              {t("expenses_save")}
            </span>
          </button>
        </div>
        <p className="px-4 pt-1 text-body-medium text-label2">
          {t("expenses_budget_applies", budgetAppliesFrom(month, startDay, fromDay, today, locale))}
        </p>
        {/* First budget for this currency: the fields hold last month's spending, to review. Nothing spent last month
            leaves nothing to review, so no banner over all-zero fields. */}
        <AnimatedRow shown={suggestsAnything(budget)} className="px-4 pt-3">
          <p className="rounded-md bg-tint-soft p-3 text-body-medium text-tint">{t("expenses_budget_suggested", previousMonth)}</p>
        </AnimatedRow>
        {/* "Total" and the sum of the fields, cross-faded as they change; only the current sum is spoken. */}
        <div className="flex items-center gap-2 px-4 pt-5">
          <span className="flex-1 text-title-medium text-label">{t("expenses_budget_total")}</span>
          <span className="relative grid">
            <AnimatePresence mode="popLayout" initial={false}>
              <FadeSwap key={total} className="text-title-medium text-label">{total}</FadeSwap>
            </AnimatePresence>
          </span>
        </div>
        <div ref={fields} className="pt-2">
          <InsetGroup>
            {categories.map((category, i) => {
              // Last month's budget figure, as the suggestion beside it (BudgetEditor.kt, plan 2).
              const spent = budget.previous_spent?.[category.key];
              const last = i === categories.length - 1;
              return (
                <LimitRow
                  key={category.key}
                  look={lookOf(category.key, categories, t)}
                  hint={spent !== undefined && isPositive(spent)
                    ? t("expenses_budget_spent_hint", formatMoney(spent, currency, locale), previousMonth)
                    : null}
                  value={draft.limits[category.key] ?? ""}
                  onValue={(v) => onDraft({ limits: { ...draft.limits, [category.key]: v } })}
                  grouped={grouped}
                  separator={i > 0}
                  last={last}
                  onNext={() => (last ? fields.current?.querySelectorAll("input")[i]?.blur() : focusField(i + 1))}
                />
              );
            })}
          </InsetGroup>
        </div>
        <div className="pt-5">
          <InsetGroup>
            <InsetRow title={t("expenses_categories_manage")} chevron onClick={onManageCategories} />
            <MonthStartRow startDay={startDay} separator onClick={onMonthStart} />
          </InsetGroup>
        </div>
        <AnimatedRow shown={onTurnOff !== null} className="px-4 pt-3">
          {onTurnOff && (
            <button type="button" onClick={onTurnOff} className="-ms-3 min-h-12 rounded-full px-3 text-label-large text-red">
              {t("expenses_budget_turn_off", currency)}
            </button>
          )}
        </AnimatedRow>
        <AnimatedRow shown={error !== null} className="px-4 pt-3">
          {error && <InlineError text={resolve(translator, error)} />}
        </AnimatedRow>
      </div>
    </EditorSheet>
  );
}

/**
 * One category's limit (BudgetEditor.kt LimitRow): its glyph, then the amount field named by the category, with last
 * month's spending as the field's description. The decimal keypad; Return moves to the next field, and on the last one
 * puts the keyboard away. `grouped` is what the field shows while not being typed in.
 */
function LimitRow({ look, hint, value, onValue, grouped, separator, last, onNext }: {
  look: CategoryLook;
  hint: string | null;
  value: string;
  onValue(v: string): void;
  grouped(v: string): string;
  separator: boolean;
  last: boolean;
  onNext(): void;
}) {
  return (
    <div className="relative flex items-center ps-4">
      {separator && <Separator indent={LIMIT_TEXT_INDENT} />}
      {/* Decorative: the field's label names the category. */}
      <span aria-hidden className="grid size-6 shrink-0 place-items-center text-tint">
        <CategoryGlyph look={look} />
      </span>
      <div className="min-w-0 flex-1">
        <InsetTextField
          label={look.label}
          value={value}
          onChange={onValue}
          shown={grouped}
          help={hint ?? undefined}
          inputMode="decimal"
          enterKeyHint={last ? "done" : "next"}
          onEnter={onNext}
        />
      </div>
    </div>
  );
}
