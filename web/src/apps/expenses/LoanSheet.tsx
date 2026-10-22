"use client";
import { useState, type Ref } from "react";
import { AnimatePresence, motion, useIsPresent } from "motion/react";
import { formatDate } from "@/platform/dates";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleChip } from "@/platform/ui/CapsuleChip";
import { CapsuleSegmentedControl } from "@/platform/ui/CapsuleSegmentedControl";
import { DateRow } from "@/platform/ui/DateTimeRows";
import { ConfirmDialog } from "@/platform/ui/Dialog";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { GlideHeight } from "@/platform/ui/GlideHeight";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup, InsetRow, Separator } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { fast, itemMotion } from "@/platform/ui/motion";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { CurrencySelect } from "./ExpenseEditorSheet";
import {
  BORROWED, currencyOptions, groupAmount, LENT, loanDraftValid, personSuggestions, withoutRepayment, withRepayment,
  withRepaymentAdded, type LoanDraft, type RepaymentDraft,
} from "./expensesLogic";

// 16px, so iOS does not zoom on focus (DateTimeRows.tsx NATIVE).
const NATIVE = "absolute inset-0 size-full text-base opacity-0";

/** A stable id per repayment row (LoanSheet.kt rowKeys): `ids` runs parallel to the draft's repayments. */
type RowIds = { ids: readonly number[]; next: number };

/**
 * The loan sheet (LoanSheet.kt, spec §4.4), one for adding and editing, in AccountSheet's shape: the draft lives in
 * ExpensesRoute, which decides what Save and Delete call. Save sends the whole loan.
 *
 * @param currencies offered in the currency select, which an edit may change too (plan 2 deviation 10).
 * @param people the user's people, newest first: the person field suggests from them.
 * @param today the latest day the loan's date and a repayment's may be, and what "＋ Add repayment" dates.
 * @param error the Assets view's failure, drawn here because the scrim hides the snackbar.
 * @param onDelete null for a new loan; asks first, naming `deleteName`.
 */
export function LoanSheet({
  open, editing, draft, dirty, currencies, people, today, error, onDraft, onSave, onDelete, deleteName, onDismiss,
}: {
  open: boolean;
  editing: boolean;
  draft: LoanDraft;
  dirty: boolean;
  currencies: readonly string[];
  people: readonly string[];
  today: string;
  error: UserMessage | null;
  onDraft(d: LoanDraft): void;
  onSave(): void;
  onDelete: (() => void) | null;
  deleteName: string;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t, locale } = translator;
  const heading = t(editing ? "expenses_loan_edit" : "expenses_loan_new");
  const [confirming, setConfirming] = useState(false);
  const suggestions = personSuggestions(people, draft.person);
  // A repayment has no id until it is saved, so each row gets one here: a row keeps its field state and animates in and
  // out as others come and go. Rows the sheet holds when it first shows take 0.. in order; later ones count up.
  const [rows, setRows] = useState<RowIds>(() => ({ ids: draft.repayments.map((_, i) => i), next: draft.repayments.length }));
  // Another loan's draft (a reopened sheet) of another length starts over; the ids then stand by position.
  const rowIds = rows.ids.length === draft.repayments.length ? rows.ids : draft.repayments.map((_, i) => -1 - i);
  return (
    <EditorSheet open={open} title={heading} dirty={dirty} onDismiss={onDismiss}>
      <div className="flex flex-col gap-3 pb-8">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="px-4 text-title-large text-label">{heading}</p>
        <div className="px-4">
          <CapsuleSegmentedControl<string>
            role="radio"
            options={[{ value: LENT, label: t("expenses_loan_direction_lend") }, { value: BORROWED, label: t("expenses_loan_direction_borrow") }]}
            selected={draft.direction}
            onSelect={(direction) => onDraft({ ...draft, direction })}
          />
        </div>
        {/* No gap here: the suggestions bring their own, so it opens and closes with them. */}
        <div className="flex flex-col">
          <InsetGroup>
            <InsetTextField
              label={t("expenses_loan_field_person")}
              value={draft.person}
              onChange={(person) => onDraft({ ...draft, person })}
              // A name capitalises each word ("Nguyễn Văn Nam"), as Android's KeyboardCapitalization.Words does.
              autoCapitalize="words"
              enterKeyHint="next"
            />
          </InsetGroup>
          <AnimatedRow shown={suggestions.length > 0} className="px-4 pt-2">
            <div className="flex flex-wrap gap-1">
              {suggestions.map((name) => (
                <CapsuleChip key={name} selected={false} onClick={() => onDraft({ ...draft, person: name })} label={name} />
              ))}
            </div>
          </AnimatedRow>
        </div>
        <InsetGroup>
          <InsetTextField
            label={t("expenses_field_amount")}
            value={draft.amount}
            onChange={(amount) => onDraft({ ...draft, amount })}
            shown={(text) => groupAmount(text, locale)}
            inputMode="decimal"
            enterKeyHint="next"
          />
          {/* On an edit too: PUT takes the whole loan, and a loan is no account (deviation 10). */}
          <CurrencySelect
            label={t("expenses_field_currency")}
            value={draft.currency}
            options={currencyOptions(currencies, draft.currency, locale)}
            onChange={(currency) => onDraft({ ...draft, currency })}
          />
          <InsetTextField
            label={t("expenses_loan_field_note")}
            value={draft.note}
            onChange={(note) => onDraft({ ...draft, note })}
            autoCapitalize="sentences"
            enterKeyHint="done"
            separator
          />
        </InsetGroup>
        <InsetGroup>
          <DateRow label={t("expenses_field_date")} value={draft.date} max={today} onChange={(date) => onDraft({ ...draft, date })} />
          {/* Optional: "None" until one is picked, and a remove control once it is (deviation 10). Any day may be one. */}
          <div className="relative flex items-center">
            <Separator />
            <div className="min-w-0 flex-1">
              <DateRow
                label={t("expenses_loan_field_due")}
                value={draft.due}
                placeholder={t("expenses_loan_due_none")}
                onChange={(due) => onDraft({ ...draft, due })}
              />
            </div>
            {/* The control fades and grows in and out, and the row's end gives way to it (spec §4.6). */}
            <AnimatePresence initial={false}>
              {draft.due !== null && (
                <ClearDue label={t("expenses_loan_due_remove")} onClear={() => onDraft({ ...draft, due: null })} />
              )}
            </AnimatePresence>
          </div>
        </InsetGroup>
        <span className="px-4 text-label-large text-label">{t("expenses_loan_repayments")}</span>
        {/* No gap here: the error row brings its own, so it opens and closes with the row. */}
        <div className="flex flex-col">
          <InsetGroup>
            {/* The group grows and shrinks as repayments come and go (spec §4.6). */}
            <GlideHeight>
              <AnimatePresence initial={false} mode="popLayout">
                {draft.repayments.map((r, i) => (
                  // Keyed by id, never by position: removing the first row must not hand its field state to the next.
                  <RepaymentSlot
                    key={rowIds[i]}
                    repayment={r}
                    separator={i > 0}
                    earliest={draft.date}
                    today={today}
                    onChange={(next) => onDraft(withRepayment(draft, i, next))}
                    onRemove={() => {
                      setRows({ ids: rowIds.filter((_, n) => n !== i), next: rows.next });
                      onDraft(withoutRepayment(draft, i));
                    }}
                  />
                ))}
              </AnimatePresence>
              <InsetRow
                title={`＋ ${t("expenses_loan_repayment_add")}`}
                onClick={() => {
                  setRows({ ids: [...rowIds, rows.next], next: rows.next + 1 });
                  onDraft(withRepaymentAdded(draft, today));
                }}
                separator={draft.repayments.length > 0}
              />
            </GlideHeight>
          </InsetGroup>
          <AnimatedRow shown={error !== null} className="px-4 pt-3">
            {error && <InlineError text={resolve(translator, error)} />}
          </AnimatedRow>
        </div>
        <div className="flex items-center px-4">
          {onDelete && (
            <button type="button" onClick={() => setConfirming(true)} className="-ms-3 min-h-12 rounded-full px-3 text-label-large text-red">
              {t("expenses_loan_delete")}
            </button>
          )}
          <span className="flex-1" />
          {/* A 40px pill inside a 48px target, as Material's Button in its touch box. */}
          <button type="button" onClick={onSave} disabled={!loanDraftValid(draft)} className="group flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 group-disabled:opacity-38">
              {t("expenses_save")}
            </span>
          </button>
        </div>
      </div>
      <ConfirmDialog
        open={confirming}
        title={t("expenses_loan_delete_title", deleteName)}
        body={t("expenses_loan_delete_body")}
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

/** The due date's remove control (LoanSheet.kt DateRow's clear button): it grows in from nothing and shrinks out again. */
export function ClearDue({ label, onClear }: { label: string; onClear(): void }) {
  const present = useIsPresent();
  return (
    <motion.button
      type="button"
      onClick={onClear}
      aria-label={label}
      aria-hidden={present ? undefined : true}
      tabIndex={present ? undefined : -1}
      style={present ? undefined : { pointerEvents: "none" }}
      initial={{ opacity: 0, width: 0 }}
      animate={{ opacity: 1, width: 48 }}
      exit={{ opacity: 0, width: 0 }}
      transition={fast}
      className="grid h-12 shrink-0 place-items-center overflow-hidden text-label2"
    >
      <Icon name="superin_ic_close" size={20} />
    </motion.button>
  );
}

/**
 * One repayment, easing in when added and out when removed (LoanSheet.kt RepaymentSlot, spec §4.6): its amount, its
 * date, and a control that takes it off. A row on its way out is neither read nor tappable. `ref` is popLayout's.
 */
function RepaymentSlot({ repayment, separator, earliest, today, onChange, onRemove, ref }: {
  repayment: RepaymentDraft;
  separator: boolean;
  earliest: string;
  today: string;
  onChange(r: RepaymentDraft): void;
  onRemove(): void;
  ref?: Ref<HTMLDivElement>;
}) {
  const present = useIsPresent();
  return (
    <motion.div
      ref={ref}
      {...itemMotion}
      aria-hidden={present ? undefined : true}
      // inert also takes the leaving row's inputs out of the focus order.
      inert={!present}
      style={present ? undefined : { pointerEvents: "none" }}
      className="relative"
    >
      <RepaymentRow repayment={repayment} separator={separator} earliest={earliest} today={today} onChange={onChange} onRemove={onRemove} />
    </motion.div>
  );
}

/**
 * One repayment's fields (LoanSheet.kt RepaymentRow). The date is a native picker laid over the drawn date, as
 * DateRow's, from the loan's date to today (spec §1.3).
 */
function RepaymentRow({ repayment, separator, earliest, today, onChange, onRemove }: {
  repayment: RepaymentDraft;
  separator: boolean;
  earliest: string;
  today: string;
  onChange(r: RepaymentDraft): void;
  onRemove(): void;
}) {
  const { t, locale } = useT();
  return (
    <div className="relative flex items-center">
      {separator && <Separator />}
      <div className="min-w-0 flex-1">
        <InsetTextField
          label={t("expenses_field_amount")}
          value={repayment.amount}
          onChange={(amount) => onChange({ ...repayment, amount })}
          shown={(text) => groupAmount(text, locale)}
          inputMode="decimal"
          enterKeyHint="done"
        />
      </div>
      <span className="relative flex min-h-12 shrink-0 items-center px-2 text-body-large text-tint">
        <span aria-hidden>{formatDate(repayment.date, locale)}</span>
        <input
          type="date"
          value={repayment.date}
          min={earliest}
          max={today}
          aria-label={t("expenses_field_date")}
          onChange={(e) => {
            const v = e.target.value;
            if (v) onChange({ ...repayment, date: v < earliest ? earliest : v > today ? today : v });
          }}
          className={NATIVE}
        />
      </span>
      <button
        type="button"
        onClick={onRemove}
        aria-label={t("expenses_loan_repayment_remove")}
        className="grid size-12 shrink-0 place-items-center text-label2"
      >
        <Icon name="superin_ic_close" size={20} />
      </button>
    </div>
  );
}
