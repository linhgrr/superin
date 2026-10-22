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
import { itemMotion } from "@/platform/ui/motion";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { EmojiField } from "./CategoriesSheet";
import type { AccountOut } from "./expensesApi";
import { CurrencySelect } from "./ExpenseEditorSheet";
import {
  currencyOptions, formatMoney, GOAL_GLYPH, goalDraftOverdrawn, goalDraftValid, goalDraftWithCurrency, goalDraftWithLinked, goalDraftWithTet, groupAmount,
  linkableAccounts, TET_GLYPH, withContribution, withContributionAdded, withoutContribution, type ContributionDraft, type GoalDraft,
} from "./expensesLogic";
import { ClearDue } from "./LoanSheet";

// 16px, so iOS does not zoom on focus (DateTimeRows.tsx NATIVE).
const NATIVE = "absolute inset-0 size-full text-base opacity-0";

// A contribution's sign, shown before its amount (deviation 13): symbols, the same in every language.
const PLUS = "＋";
const MINUS = "−";

/** A stable id per contribution row (LoanSheet.tsx RowIds): `ids` runs parallel to the draft's contributions. */
type RowIds = { ids: readonly number[]; next: number };

type Source = "manual" | "account";

/**
 * The goal sheet (GoalSheet.kt, spec §4.3), one for adding and editing, in LoanSheet's shape: the draft lives in
 * ExpensesRoute, which decides what Save and Delete call. Save sends the whole goal (deviation 4). A removed
 * contribution leaves the draft at once; its row's exit is inert, so Save never sends it.
 *
 * @param accounts every asset account; the account select offers those in the draft's currency.
 * @param currencies offered in the currency select, which only a new goal has: a goal's currency is fixed (spec §1.1).
 * @param today the latest day a contribution may be, what "＋ Add" and "− Take out" date, and what the Tết chip counts from.
 * @param error the Funds view's failure, drawn here because the scrim hides the snackbar.
 * @param onDelete null for a new goal; asks first, naming `deleteName`.
 * @param spent what the fund has paid for (spentShown), or null to show no line (spec §4.5, ruling 18).
 */
export function GoalSheet({
  open, editing, draft, dirty, accounts, currencies, today, error, onDraft, onSave, onDelete, deleteName, spent, onDismiss,
}: {
  open: boolean;
  editing: boolean;
  draft: GoalDraft;
  dirty: boolean;
  accounts: readonly AccountOut[];
  currencies: readonly string[];
  today: string;
  error: UserMessage | null;
  onDraft(d: GoalDraft): void;
  onSave(): void;
  onDelete: (() => void) | null;
  deleteName: string;
  spent: string | null;
  onDismiss(): void;
}) {
  const translator = useT();
  const { t, locale } = translator;
  const heading = t(editing ? "expenses_goal_edit" : "expenses_goal_new");
  const [confirming, setConfirming] = useState(false);
  const [rows, setRows] = useState<RowIds>(() => ({ ids: draft.contributions.map((_, i) => i), next: draft.contributions.length }));
  // Another goal's draft (a reopened sheet) of another length starts over; the ids then stand by position.
  const rowIds = rows.ids.length === draft.contributions.length ? rows.ids : draft.contributions.map((_, i) => -1 - i);
  const tetName = t("expenses_goal_tet");
  // The Tết chip, while a new goal's name is empty and the table has a Tết ahead (spec §4.3).
  const tet = !editing && draft.name.trim() === "" ? goalDraftWithTet(draft, tetName, today) : null;
  const linkable = linkableAccounts(accounts, draft.currency);
  const addRow = (out: boolean) => {
    setRows({ ids: [...rowIds, rows.next], next: rows.next + 1 });
    onDraft(withContributionAdded(draft, out, today));
  };
  return (
    <EditorSheet open={open} title={heading} dirty={dirty} onDismiss={onDismiss}>
      <div className="flex flex-col gap-3 pb-8">
        {/* The sheet's title already names it for assistive tech. */}
        <p aria-hidden className="px-4 text-title-large text-label">{heading}</p>
        {/* No gap here: the chip brings its own, so it opens and closes with it. */}
        <div className="flex flex-col">
          <InsetGroup>
            <div className="flex items-stretch">
              {/* Empty is 🎯, which stands in its place. */}
              <EmojiField emoji={draft.emoji} onEmoji={(emoji) => onDraft({ ...draft, emoji })} fallback={{ emoji: GOAL_GLYPH }} />
              <div className="min-w-0 flex-1">
                <InsetTextField
                  label={t("expenses_goal_field_name")}
                  value={draft.name}
                  onChange={(name) => onDraft({ ...draft, name })}
                  maxLength={40}
                  autoCapitalize="sentences"
                  enterKeyHint="next"
                />
              </div>
            </div>
            {/* A goal's currency is fixed: only a new one has the field. */}
            {!editing && (
              <CurrencySelect
                label={t("expenses_field_currency")}
                value={draft.currency}
                options={currencyOptions(currencies, draft.currency, locale)}
                onChange={(code) => onDraft(goalDraftWithCurrency(draft, code, accounts))}
              />
            )}
            <InsetTextField
              label={t("expenses_goal_field_target")}
              value={draft.target}
              onChange={(target) => onDraft({ ...draft, target })}
              shown={(text) => groupAmount(text, locale)}
              inputMode="decimal"
              enterKeyHint="done"
              separator
            />
          </InsetGroup>
          <AnimatedRow shown={tet !== null} className="px-4 pt-2">
            {tet && <CapsuleChip selected={false} onClick={() => onDraft(tet)} emoji={TET_GLYPH} label={tetName} />}
          </AnimatedRow>
        </div>
        <InsetGroup>
          {/* Optional: "None" until one is picked, and a remove control once it is (spec §4.3). Any day may be one. */}
          <div className="relative flex items-center">
            <div className="min-w-0 flex-1">
              <DateRow
                label={t("expenses_goal_field_due")}
                value={draft.due}
                placeholder={t("expenses_loan_due_none")}
                onChange={(due) => onDraft({ ...draft, due })}
              />
            </div>
            <AnimatePresence initial={false}>
              {draft.due !== null && <ClearDue label={t("expenses_goal_due_remove")} onClear={() => onDraft({ ...draft, due: null })} />}
            </AnimatePresence>
          </div>
        </InsetGroup>
        {/* No gap here: the toggle, the account row and the contributions are one column, each opening block carrying its
            own top gap inside its animation, so the gap opens and closes with the block. */}
        <div className="flex flex-col">
          <div className="px-4">
            <CapsuleSegmentedControl<Source>
              role="radio"
              options={[
                { value: "manual", label: t("expenses_goal_source_manual") },
                { value: "account", label: t("expenses_goal_source_account") },
              ]}
              selected={draft.linked ? "account" : "manual"}
              onSelect={(source) => onDraft(goalDraftWithLinked(draft, source === "account", accounts))}
            />
          </div>
          {/* From an account: the account select opens under the toggle (spec §4.6). */}
          <AnimatedRow shown={draft.linked} className="pt-3">
            <InsetGroup>
              <AccountSelect
                label={t("expenses_goal_field_account")}
                empty={t("expenses_goal_no_accounts")}
                value={draft.accountId}
                options={linkable}
                onChange={(accountId) => onDraft({ ...draft, accountId })}
              />
            </InsetGroup>
          </AnimatedRow>
          {/* Manual: the contributions, which the server keeps but ignores while a link holds (spec §1.1). */}
          <AnimatedRow shown={!draft.linked} className="pt-3">
            <div className="flex flex-col gap-3">
              <span className="px-4 text-label-large text-label">{t("expenses_goal_contributions")}</span>
              <InsetGroup>
                {/* The group grows and shrinks as rows come and go (spec §4.6). */}
                <GlideHeight>
                  <AnimatePresence initial={false} mode="popLayout">
                    {draft.contributions.map((c, i) => (
                      // Keyed by id, never by position: removing the first row must not hand its field state to the next.
                      <ContributionSlot
                        key={rowIds[i]}
                        contribution={c}
                        separator={i > 0}
                        today={today}
                        onChange={(next) => onDraft(withContribution(draft, i, next))}
                        onRemove={() => {
                          setRows({ ids: rowIds.filter((_, n) => n !== i), next: rows.next });
                          onDraft(withoutContribution(draft, i));
                        }}
                      />
                    ))}
                  </AnimatePresence>
                  <InsetRow title={`${PLUS} ${t("expenses_goal_put_in")}`} onClick={() => addRow(false)} separator={draft.contributions.length > 0} />
                  <InsetRow title={`${MINUS} ${t("expenses_goal_take_out")}`} onClick={() => addRow(true)} separator />
                </GlideHeight>
              </InsetGroup>
            </div>
          </AnimatedRow>
          {/* What it paid for (spec §4.5), under either source: a linked fund reports it too (ruling 4). */}
          <AnimatedRow shown={spent !== null} className="px-4 pt-3">
            {spent !== null && (
              <span className="text-body-medium text-label2">
                {t("expenses_goal_spent", formatMoney(spent, draft.currency, locale))}
              </span>
            )}
          </AnimatedRow>
        </div>
        {/* No gap here: each reason brings its own, so it opens and closes with it. */}
        <div className="flex flex-col">
          {/* Why Save is off (spec §4.3), above it. */}
          <AnimatedRow shown={goalDraftOverdrawn(draft)} className="px-4">
            <span className="block text-body-medium text-red">{t("expenses_goal_overdrawn_reason")}</span>
          </AnimatedRow>
          <AnimatedRow shown={error !== null} className="px-4 pt-3">
            {error && <InlineError text={resolve(translator, error)} />}
          </AnimatedRow>
        </div>
        <div className="flex items-center px-4">
          {onDelete && (
            <button type="button" onClick={() => setConfirming(true)} className="-ms-3 min-h-12 rounded-full px-3 text-label-large text-red">
              {t("expenses_goal_delete")}
            </button>
          )}
          <span className="flex-1" />
          {/* A 40px pill inside a 48px target; its enabled state fades (spec §4.6). */}
          <button type="button" onClick={onSave} disabled={!goalDraftValid(draft)} className="group flex min-h-12 items-center">
            <span className="flex h-10 items-center rounded-full bg-tint px-5 text-label-large text-grouped transition-opacity duration-200 group-disabled:opacity-38">
              {t("expenses_save")}
            </span>
          </button>
        </div>
      </div>
      <ConfirmDialog
        open={confirming}
        title={t("expenses_goal_delete_title", deleteName)}
        body={t("expenses_goal_delete_body")}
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

/**
 * The linked account (GoalSheet.kt AccountField): a native select over the asset accounts in the goal's currency,
 * drawn as CurrencySelect is. With none, the row says so and cannot open.
 */
function AccountSelect({ label, empty, value, options, onChange }: {
  label: string;
  empty: string;
  value: string | null;
  options: readonly AccountOut[];
  onChange(id: string): void;
}) {
  const shown = options.find((a) => a.id === value)?.name ?? (options.length === 0 ? empty : "");
  return (
    <div className="relative flex min-h-12 items-center px-4 py-2">
      <div aria-hidden className="flex min-w-0 flex-1 flex-col">
        <span className="text-body-small text-label2">{label}</span>
        <span className={`truncate text-body-large ${options.length === 0 ? "text-label2" : "text-label"}`}>{shown}</span>
      </div>
      <Icon name="superin_ic_expand_more" className="shrink-0 text-label2" />
      <select
        value={value ?? ""}
        aria-label={label}
        disabled={options.length === 0}
        onChange={(e) => onChange(e.target.value)}
        className="absolute inset-0 size-full appearance-none text-base opacity-0"
      >
        {options.map((a) => (
          <option key={a.id} value={a.id}>{a.name}</option>
        ))}
      </select>
    </div>
  );
}

/**
 * One contribution, easing in when added and out when removed (GoalSheet.kt ContributionSlot, spec §4.6), as
 * LoanSheet.tsx's RepaymentSlot. A row on its way out is neither read nor tappable. `ref` is popLayout's.
 */
function ContributionSlot({ contribution, separator, today, onChange, onRemove, ref }: {
  contribution: ContributionDraft;
  separator: boolean;
  today: string;
  onChange(c: ContributionDraft): void;
  onRemove(): void;
  ref?: Ref<HTMLDivElement>;
}) {
  const { t, locale } = useT();
  const present = useIsPresent();
  const sign = contribution.out ? MINUS : PLUS;
  return (
    <motion.div
      ref={ref}
      {...itemMotion}
      aria-hidden={present ? undefined : true}
      inert={!present}
      style={present ? undefined : { pointerEvents: "none" }}
      className="relative"
    >
      <div className="relative flex items-center">
        {separator && <Separator />}
        <div className="min-w-0 flex-1">
          {/* The sign the button gave the row (deviation 13) leads the label, as the Kotlin field's prefix. */}
          <InsetTextField
            label={`${sign} ${t("expenses_field_amount")}`}
            value={contribution.amount}
            onChange={(amount) => onChange({ ...contribution, amount })}
            shown={(text) => groupAmount(text, locale)}
            inputMode="decimal"
            enterKeyHint="done"
          />
        </div>
        <span className="relative flex min-h-12 shrink-0 items-center px-2 text-body-large text-tint">
          <span aria-hidden>{formatDate(contribution.date, locale)}</span>
          {/* Money already moved: never a future day (spec §1.1). */}
          <input
            type="date"
            value={contribution.date}
            max={today}
            aria-label={t("expenses_field_date")}
            onChange={(e) => {
              const v = e.target.value;
              if (v) onChange({ ...contribution, date: v > today ? today : v });
            }}
            className={NATIVE}
          />
        </span>
        <button
          type="button"
          onClick={onRemove}
          aria-label={t("expenses_goal_contribution_remove")}
          className="grid size-12 shrink-0 place-items-center text-label2"
        >
          <Icon name="superin_ic_close" size={20} />
        </button>
      </div>
    </motion.div>
  );
}
