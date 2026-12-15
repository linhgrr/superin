"use client";
import { useEffect, useId, useRef, useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import { useT } from "@/platform/i18n";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleChip } from "@/platform/ui/CapsuleChip";
import { DateRow } from "@/platform/ui/DateTimeRows";
import { EditorSheet } from "@/platform/ui/EditorSheet";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { GlideHeight } from "@/platform/ui/GlideHeight";
import { Icon } from "@/platform/ui/Icon";
import { InsetGroup, Separator } from "@/platform/ui/InsetGroup";
import { InsetTextField } from "@/platform/ui/InsetTextField";
import { fadeMotion, fast } from "@/platform/ui/motion";
import { InlineError } from "@/platform/ui/ScreenContent";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { addCategoryLabel, CATEGORY_NAME_MAX, EmojiField } from "./CategoriesSheet";
import type { CategoryIn, CategoryOut, FundOption } from "./expensesApi";
import {
  amountValid, currencyOptions, defaultIcon, draftValid, draftWithCurrency, fundsIn, GOAL_GLYPH, groupAmount, lookOf, OTHER_KEY,
  type ExpenseDraft,
} from "./expensesLogic";

/** The server's title bound (apps/expenses/service/models.py): 1..120 characters. */
const TITLE_MAX = 120;

/**
 * The expense editor (ExpenseEditor.kt ExpenseEditorSheet), one sheet for adding and editing: amount, currency and
 * what for, the category chips, the date, then Delete and Save. The draft lives in ExpensesRoute, which decides
 * what Save and Delete call.
 *
 * @param currencies the month's currencies; the select adds the locale's and the draft's own.
 * @param categories the user's categories, the chips in their order.
 * @param funds every goal of the user's; the fund row offers those in the draft's currency (spec §4.5).
 * @param canAddCategory whether the chips end with "＋ Add" (the server's rollout switch).
 * @param onAddCategory creates one from the inline row; `onCreated` runs once it is stored. ExpensesRoute selects
 *   it on the draft as the draft is then, not as it was when Add was tapped.
 * @param today the latest date the picker offers: an expense is something already spent.
 * @param error the failure standing over the list, drawn here because the scrim hides the snackbar; passed only
 *   once Save, Delete or the inline Add was tried. No retry on it: Save is the retry.
 * @param onDelete null for a new expense, which has nothing stored to delete, and for one no longer in the month.
 */
export function ExpenseEditorSheet({
  open, editing, draft, dirty, currencies, categories, funds, canAddCategory, onAddCategory, today, error, onDraft, onSave, onDelete,
  onDismiss,
}: {
  open: boolean;
  editing: boolean;
  draft: ExpenseDraft;
  dirty: boolean;
  currencies: readonly string[];
  categories: readonly CategoryOut[];
  funds: readonly FundOption[];
  canAddCategory: boolean;
  onAddCategory(input: CategoryIn, onCreated: () => void): void;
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
  const options = currencyOptions(currencies, draft.currency, locale);
  // From a fund (ExpenseEditor.kt, ruling 9): while the user has one in this currency, or the expense names one.
  const offered = fundsIn(funds, draft.currency);
  const fund = draft.fund ?? null;
  // The inline "＋ Add" row: open or not, and what it holds. Sheets never stack (spec §1.5).
  const [adding, setAdding] = useState(false);
  const [newName, setNewName] = useState("");
  const [newEmoji, setNewEmoji] = useState("");
  // The sheet stays mounted while closed; each opening starts with the row shut and empty, as Kotlin's leaves composition.
  const [wasOpen, setWasOpen] = useState(open);
  if (open !== wasOpen) {
    setWasOpen(open);
    if (open) {
      setAdding(false);
      setNewName("");
      setNewEmoji("");
    }
  }
  const canCreate = newName.trim() !== "";
  const addCategory = () => {
    if (!canCreate) return;
    onAddCategory({ name: newName.trim(), emoji: newEmoji || null }, () => {
      setAdding(false);
      setNewName("");
      setNewEmoji("");
    });
  };
  return (
    // A half-typed new category is an edit too: leaving asks before throwing it away. Only while its row shows: a name
    // left in a closed row is not on screen, so it is not the user's to lose (ExpenseEditor.kt typingCategory).
    <EditorSheet open={open} title={heading} dirty={dirty || (adding && canAddCategory && canCreate)} onDismiss={onDismiss}>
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
            // KeyboardType.Decimal, ImeAction.Next (ExpenseEditor.kt): the decimal keypad, and Return moves on.
            inputMode="decimal"
            enterKeyHint="next"
            onEnter={() => title.current?.focus()}
          />
          <CurrencySelect
            label={t("expenses_field_currency")}
            value={draft.currency}
            options={options}
            onChange={(currency) => onDraft(draftWithCurrency(draft, currency, funds))}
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
        {/* No gap here: the add row brings its own, so it opens and closes with the row. */}
        <div className="flex flex-col">
          {/* Wrapping, not scrolling: none hide off-screen. A chip comes and goes with the list, and the rest slide.
              The radiogroup is `contents`, so "＋ Add", a toggle and no radio, sits after it, outside it, in the same
              wrapping row. */}
          {/* Relative: popLayout positions an outgoing chip in it. */}
          <div className="relative flex flex-wrap gap-1 px-4">
            <div role="radiogroup" aria-labelledby={categoryId} className="contents">
              <AnimatePresence initial={false} mode="popLayout">
                {categories.map((category) => {
                  const look = lookOf(category.key, categories, t);
                  return (
                    <motion.span key={category.key} {...fadeMotion} layout="position" className="flex">
                      <CapsuleChip
                        single
                        selected={draft.category === category.key}
                        onClick={() => onDraft({ ...draft, category: category.key })}
                        label={look.label}
                        icon={look.icon}
                        emoji={look.emoji ?? undefined}
                      />
                    </motion.span>
                  );
                })}
              </AnimatePresence>
            </div>
            <AnimatePresence initial={false}>
              {canAddCategory && (
                <motion.span key="add" {...fadeMotion} layout="position" className="flex">
                  <CapsuleChip selected={adding} onClick={() => setAdding(!adding)} label={addCategoryLabel(t)} />
                </motion.span>
              )}
            </AnimatePresence>
          </div>
          {/* Inside the same sheet, under the chips: a new category's emoji and name. */}
          <AnimatedRow shown={adding && canAddCategory} className="pt-3">
            <InsetGroup>
              <div className="flex items-stretch">
                <EmojiField emoji={newEmoji} onEmoji={setNewEmoji} fallback={defaultIcon(OTHER_KEY)} />
                <div className="min-w-0 flex-1">
                  <InsetTextField
                    label={t("expenses_category_field_name")}
                    value={newName}
                    onChange={setNewName}
                    maxLength={CATEGORY_NAME_MAX}
                    autoCapitalize="sentences"
                    enterKeyHint="done"
                    onEnter={addCategory}
                  />
                </div>
                <button
                  type="button"
                  onClick={addCategory}
                  disabled={!canCreate}
                  className="me-1 min-h-12 shrink-0 self-center rounded-full px-3 text-label-large text-tint transition-opacity duration-200 disabled:opacity-38"
                >
                  {t("expenses_category_add")}
                </button>
              </div>
            </InsetGroup>
          </AnimatedRow>
        </div>
        {/* No gap here: the error row brings its own, so it opens and closes with the row. */}
        <div className="flex flex-col">
          {/* Its own bottom gap, so the gap opens and closes with the row. */}
          <AnimatedRow shown={offered.length > 0 || fund !== null} className="pb-3">
            <FundChips funds={offered} selected={fund} onPick={(picked) => onDraft({ ...draft, fund: picked })} />
          </AnimatedRow>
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
export function CurrencySelect({ label, value, options, onChange }: {
  label: string;
  value: string;
  options: readonly string[];
  onChange(v: string): void;
}) {
  return (
    <div className="relative flex min-h-12 items-center px-4 py-2">
      <Separator />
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

/**
 * The editor's "From a fund" row (ExpenseEditor.kt FundChips, spec §4.5, ruling 9): None, then each fund in the
 * expense's currency, as the category chips. The chips swap with the currency, or when a reload adds or drops a fund:
 * the old set fades out as the new one fades in, the height gliding. A fund no longer offered (its goal deleted)
 * stays as a selected "Deleted fund" chip until another chip is picked, then fades out.
 */
function FundChips({ funds, selected, onPick }: {
  funds: readonly FundOption[];
  selected: string | null;
  onPick(fund: string | null): void;
}) {
  const { t } = useT();
  const labelId = useId();
  return (
    <div className="flex flex-col gap-3">
      <span id={labelId} className="px-4 text-label-large text-label">{t("expenses_fund_field")}</span>
      <GlideHeight>
        <AnimatePresence mode="popLayout" initial={false}>
          {/* Keyed by what it offers: a set that changes is one leaving and another arriving. */}
          <FadeSwap key={funds.map((f) => `${f.id}:${f.name}:${f.emoji ?? ""}`).join(",")}>
            <div role="radiogroup" aria-labelledby={labelId} className="flex flex-wrap gap-1 px-4">
              <CapsuleChip single selected={selected === null} onClick={() => onPick(null)} label={t("expenses_fund_none")} />
              {funds.map((f) => (
                <CapsuleChip
                  key={f.id}
                  single
                  selected={selected === f.id}
                  onClick={() => onPick(f.id)}
                  label={f.name}
                  // Decorative, as every chip's glyph: the name is the label.
                  emoji={f.emoji ?? GOAL_GLYPH}
                />
              ))}
              <DeletedFundChip gone={selected !== null && !funds.some((f) => f.id === selected)} />
            </div>
          </FadeSwap>
        </AnimatePresence>
      </GlideHeight>
    </div>
  );
}

/**
 * A fund whose goal is gone, as a selected "Deleted fund" chip while the expense still names it. Already the pick:
 * tapping it changes nothing (the server never re-checks it, ruling 3). Once another chip is picked it fades and
 * narrows out, its colour following the selection, so two chips are never selected; then it leaves the tree. It is
 * there from the first frame, so it never animates in (`initial={false}`).
 */
function DeletedFundChip({ gone }: { gone: boolean }) {
  const { t } = useT();
  const [kept, setKept] = useState(gone);
  if (gone && !kept) setKept(true);
  // Read live by the animation's end, which may land after another pick brought it back.
  const goneNow = useRef(gone);
  useEffect(() => {
    goneNow.current = gone;
  }, [gone]);
  if (!kept) return null;
  return (
    <motion.span
      initial={false}
      animate={gone ? { opacity: 1, width: "auto" } : { opacity: 0, width: 0 }}
      transition={fast}
      onAnimationComplete={() => {
        if (!goneNow.current) setKept(false);
      }}
      // Leaving: hidden from assistive tech and unfocusable meanwhile.
      aria-hidden={gone ? undefined : true}
      inert={!gone}
      className="flex overflow-hidden"
    >
      <CapsuleChip single selected={gone} onClick={() => {}} label={t("expenses_fund_deleted")} />
    </motion.span>
  );
}
