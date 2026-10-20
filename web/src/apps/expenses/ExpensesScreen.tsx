"use client";
import { useEffect, useRef, useState } from "react";
import { AnimatePresence, motion } from "motion/react";
import type { PlatformContext } from "@/platform/AppEntry";
import { addMonths, deviceTimeZone, formatDate, monthName, monthOf, ymdIn } from "@/platform/dates";
import { useT, type Translator } from "@/platform/i18n";
import { useControllerState, usePluginController } from "@/platform/PluginController";
import type { ScreenState } from "@/platform/screenState";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { CapsuleChip } from "@/platform/ui/CapsuleChip";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { Icon } from "@/platform/ui/Icon";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup, RaisedCard } from "@/platform/ui/InsetGroup";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { medium, rowMotion } from "@/platform/ui/motion";
import { MonthSwitcher } from "@/platform/ui/MonthSwitcher";
import { AccessoryButton, PluginScaffold } from "@/platform/ui/PluginScaffold";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { SectionHeader } from "@/platform/ui/SectionHeader";
import { useErrorSnackbar, useSnackbar } from "@/platform/ui/Snackbar";
import { createExpensesApi, type CurrencyTotal, type Expense } from "./expensesApi";
import {
  canGoNext, currencies, ExpensesController, previousTotal, selectedTotal, type ExpensesContent,
} from "./ExpensesController";
import { ExpenseEditorSheet } from "./ExpenseEditorSheet";
import {
  categoryIcon, categoryLabelKey, categoryOf, comparisonOf, dayOrNull, defaultCurrency, draftOf, draftToInputOrNull,
  draftToUpdate, draftValid, formatMoney, relativeDay, type ExpenseDraft,
} from "./expensesLogic";

/** The editor's target while adding: a stored id is a Mongo ObjectId, never empty (ExpensesScreen.kt NEW_EXPENSE). */
const NEW_EXPENSE = "";

/** A top-level item of the list: fades in and out, and slides when one above it comes or goes. */
const ITEM = { ...rowMotion, layout: "position" } as const;

/** Where a row's text starts: the row's 16px inset, the 40px category tile, the 12px gap. The separator lines up on it. */
const TEXT_INDENT = 68;

/**
 * The editor (ExpensesScreen.kt's `target`, `seed`, `draft` and `actionAttempted`): which expense (NEW_EXPENSE to
 * add), the fields it opened with (the dirty check), what has been typed since, and whether Save or Delete was
 * tried in it. Closing keeps it with `open` false, so the sheet slides out still showing what it showed.
 */
export type ExpenseEditor = { target: string; seed: ExpenseDraft; draft: ExpenseDraft; attempted: boolean; open: boolean };

const sameDraft = (a: ExpenseDraft, b: ExpenseDraft) =>
  a.amount === b.amount && a.currency === b.currency && a.title === b.title && a.category === b.category && a.day === b.day;

/**
 * Expenses' integration half (ExpensesScreen.kt ExpensesRoute, ExpensesAppEntry.kt Content): the controller's state
 * in, its methods out, so ExpensesScreen stays a pure function of its props. It owns what is not the controller's:
 * the editor and the Undo snackbar a delete offers. `params.spentOn` and `params.expenseId` are Expenses' own keys,
 * set by its chat card (apps/expenses/service/tools.py `_card`): that month is shown once, then that expense's
 * editor opens once it is in the loaded month.
 */
export function ExpensesRoute({ platform, params }: { platform: PlatformContext; params: Record<string, string> }) {
  const c = usePluginController(() => new ExpensesController(createExpensesApi(platform.http)));
  const state = useControllerState(c);
  const { t, locale } = useT();
  const snackbar = useSnackbar();
  const [today] = useState(() => ymdIn(Date.now(), deviceTimeZone()));
  const [editor, setEditor] = useState<ExpenseEditor | null>(null);
  // A card's Edit lands here with the expense's day: its month is shown once per arrival (a ref, not the effect's re-run).
  const pendingMonth = useRef(dayOrNull(params.spentOn));
  useEffect(() => {
    const day = pendingMonth.current;
    pendingMonth.current = null;
    if (day !== null) c.showMonth(monthOf(day));
    else c.refreshIfUnloaded();
  }, [c]);
  const data = state.kind === "data" ? state : null;
  const items = data?.value.items;

  function openEditor(expense: Expense | null) {
    const seed: ExpenseDraft = expense
      ? draftOf(expense)
      // The server sends the month newest first, so the first currency is the newest expense's.
      : { amount: "", currency: defaultCurrency((items ?? []).map((e) => e.currency), locale), title: "", category: "food", day: today };
    setEditor({ target: expense?.id ?? NEW_EXPENSE, seed, draft: seed, attempted: false, open: true });
  }
  // Closing forgets an attempt's failure, so it does not resurface as a snackbar; a failed refresh's Retry was
  // never shown inline and survives.
  const close = (attempted: boolean) => {
    if (attempted) c.errorShown();
    setEditor((e) => e && { ...e, open: false });
  };

  // The card's expense opens once it is in the loaded month, then never again: a later reload does not reopen it.
  // Kept until then, so the card's month landing opens it. Adjusted while rendering, so the sheet opens with the month.
  const [pendingEdit, setPendingEdit] = useState<string | null>(params.expenseId ?? null);
  const arrived = pendingEdit !== null ? items?.find((e) => e.id === pendingEdit) : undefined;
  if (arrived) {
    setPendingEdit(null);
    openEditor(arrived);
  }

  // The sheet draws its own save or delete failure inline; a snackbar would sit behind its scrim, saying it twice.
  useErrorSnackbar({
    error: editor?.open === true && editor.attempted ? undefined : data?.error,
    reloadFailed: data?.reloadFailed === true,
    onRetry: () => c.refresh(),
    onErrorShown: () => c.errorShown(),
  });

  const save = () => {
    if (!editor) return;
    setEditor({ ...editor, attempted: true });
    // Closed only once the write landed, so a failed save keeps the draft in the fields.
    if (editor.target === NEW_EXPENSE) {
      const input = draftToInputOrNull(editor.draft);
      if (input) c.create(input, () => close(true));
    } else if (draftValid(editor.draft)) {
      c.update(editor.target, draftToUpdate(editor.draft), () => close(true));
    }
  };
  // Gone at once, then Undo, which restores the row DELETE returned; only on success. A new snackbar replaces the one up.
  const remove = (expense: Expense) => {
    setEditor((e) => e && { ...e, attempted: true });
    c.delete(expense, (row) => {
      close(true);
      snackbar.show({ text: t("expenses_deleted"), action: { label: t("expenses_undo"), onClick: () => c.restore(row) }, long: true });
    });
  };
  return (
    <ExpensesScreen
      state={state}
      refreshing={data?.refreshing === true}
      today={today}
      editor={editor}
      onRefresh={() => c.refresh()}
      onPreviousMonth={() => c.previousMonth()}
      onNextMonth={() => c.nextMonth()}
      onSelectCurrency={(code) => c.selectCurrency(code)}
      onOpen={openEditor}
      onDraft={(draft) => setEditor((e) => e && { ...e, draft })}
      onSave={save}
      onDelete={remove}
      onDismissEditor={() => close(editor?.attempted === true)}
    />
  );
}

/**
 * Expenses (ExpensesScreen.kt, layout A): the month, its total against the previous month's, the categories as
 * bars, then the expenses by day. Rows open the editor; the accessory adds one.
 *
 * @param today what "Today" and "Yesterday" mean, and the date picker's last day.
 * @param editor the editor sheet's state; null until the first open.
 * @param onOpen an expense to edit, or null for a new one.
 */
export function ExpensesScreen({
  state, refreshing, today, editor,
  onRefresh, onPreviousMonth, onNextMonth, onSelectCurrency, onOpen, onDraft, onSave, onDelete, onDismissEditor,
}: {
  state: ScreenState<ExpensesContent>;
  refreshing: boolean;
  today: string;
  editor: ExpenseEditor | null;
  onRefresh(): void;
  onPreviousMonth(): void;
  onNextMonth(): void;
  onSelectCurrency(code: string): void;
  onOpen(expense: Expense | null): void;
  onDraft(draft: ExpenseDraft): void;
  onSave(): void;
  onDelete(expense: Expense): void;
  onDismissEditor(): void;
}) {
  const { t } = useT();
  const data = state.kind === "data" ? state : null;
  // Only an expense still in the loaded month can be deleted and put back.
  const editing = editor && editor.target !== NEW_EXPENSE ? data?.value.items.find((e) => e.id === editor.target) : undefined;
  return (
    <PluginScaffold
      accessory={
        // Present from the start, enabled once a month stands: a first load in flight has no month to add to.
        <AccessoryButton icon="superin_ic_add_circle" label={t("expenses_add")} onClick={() => onOpen(null)} disabled={!data} />
      }
    >
      <ScreenContent state={state} onRetry={onRefresh} title={t("expenses_title")} inlineError={false}>
        {(content) => (
          <PullToRefresh refreshing={refreshing} onRefresh={onRefresh} className="flex-1">
            <ExpensesList
              content={content}
              today={today}
              onPreviousMonth={onPreviousMonth}
              onNextMonth={onNextMonth}
              onSelectCurrency={onSelectCurrency}
              onOpen={onOpen}
            />
          </PullToRefresh>
        )}
      </ScreenContent>
      {editor && (
        <ExpenseEditorSheet
          open={editor.open}
          editing={editor.target !== NEW_EXPENSE}
          draft={editor.draft}
          dirty={!sameDraft(editor.draft, editor.seed)}
          currencies={data ? currencies(data.value) : []}
          today={today}
          // Only once Save or Delete was tried in this editor: before that, a standing error is a refresh's.
          error={editor.attempted ? (data?.error ?? null) : null}
          onDraft={onDraft}
          onSave={onSave}
          onDelete={editing ? () => onDelete(editing) : null}
          onDismiss={onDismissEditor}
        />
      )}
    </PluginScaffold>
  );
}

/** "Today", "Yesterday", else the medium date (ExpensesScreen.kt dayLabel); shared with the chat card. */
export function dayLabel(day: string, today: string, { t, locale }: Translator): string {
  switch (relativeDay(day, today)) {
    case "today": return t("expenses_today");
    case "yesterday": return t("expenses_yesterday");
    default: return formatDate(day, locale);
  }
}

/** The month's days, newest first as the server sends them, each with its rows in the server's order. */
function daysOf(content: ExpensesContent): [string, Expense[]][] {
  // Two currencies are never summed: the list, like the total, is the selected one's.
  const two = currencies(content).length >= 2;
  const days = new Map<string, Expense[]>();
  for (const e of content.items) {
    if (two && e.currency !== content.selectedCurrency) continue;
    days.set(e.spent_on, [...(days.get(e.spent_on) ?? []), e]);
  }
  return [...days];
}

/**
 * The loaded month as one column: the large title, the month capsule, then the empty state, or the summary and
 * the days as inset groups. Every item moves with rowMotion.
 */
function ExpensesList({ content, today, onPreviousMonth, onNextMonth, onSelectCurrency, onOpen }: {
  content: ExpensesContent;
  today: string;
  onPreviousMonth(): void;
  onNextMonth(): void;
  onSelectCurrency(code: string): void;
  onOpen(expense: Expense): void;
}) {
  const translator = useT();
  const { t } = translator;
  return (
    <div className="relative flex flex-1 flex-col">
      <AnimatePresence initial={false} mode="popLayout">
        <motion.div key="title" {...ITEM}>
          <LargeTitle>{t("expenses_title")}</LargeTitle>
        </motion.div>
        {/* There on an empty month too: one the user can step back from. */}
        <motion.div key="month" {...ITEM} className="px-4">
          <MonthSwitcher month={content.month} canGoNext={canGoNext(content)} onPrevious={onPreviousMonth} onNext={onNextMonth} />
        </motion.div>
        {content.items.length === 0 && (
          // Centred in the spare height, and inside the pull, as the shell's empty states are.
          <motion.div key="empty" {...ITEM} className="flex flex-1 flex-col justify-center">
            <IllustratedState pose="rest" title={t("expenses_empty_title")} body={t("expenses_empty_body")} />
          </motion.div>
        )}
        {content.items.length > 0 && (
          <motion.div key="summary" {...ITEM} className="px-4">
            <MonthSummary content={content} onSelectCurrency={onSelectCurrency} />
          </motion.div>
        )}
        {/* A day is never an ObjectId or one of the keys above, so the keys cannot collide. */}
        {content.items.length > 0 && daysOf(content).map(([day, rows]) => (
          <motion.div key={day} {...ITEM}>
            <SectionHeader>{dayLabel(day, today, translator)}</SectionHeader>
            <InsetGroup className="relative">
              <AnimatePresence initial={false} mode="popLayout">
                {rows.map((row, i) => (
                  <motion.div key={row.id} {...ITEM}>
                    <ExpenseRow expense={row} separator={i > 0} onOpen={() => onOpen(row)} />
                  </motion.div>
                ))}
              </AnimatePresence>
            </InsetGroup>
          </motion.div>
        ))}
      </AnimatePresence>
    </div>
  );
}

/** The currency chips, the total, the comparison line and the category card (ExpensesScreen.kt MonthSummary). */
function MonthSummary({ content, onSelectCurrency }: { content: ExpensesContent; onSelectCurrency(code: string): void }) {
  const { t, locale } = useT();
  const codes = currencies(content);
  const total = selectedTotal(content);
  const previous = previousTotal(content);
  const current = total && formatMoney(total.total, total.currency, locale);
  const difference = total && previous && comparisonOf(total.total, previous.total);
  const comparison = total && difference
    ? t(
      difference.down ? "expenses_vs_previous_down" : "expenses_vs_previous_up",
      formatMoney(difference.amount, total.currency, locale),
      monthName(addMonths(content.month, -1), locale),
    )
    : null;
  return (
    // No gap: a hidden piece must leave none, so each piece carries its own spacing.
    <div className="flex flex-col">
      <AnimatedRow shown={codes.length >= 2}>
        <div role="radiogroup" aria-label={t("expenses_field_currency")} className="flex gap-2 overflow-x-auto pb-2">
          {codes.map((code) => (
            <CapsuleChip key={code} single selected={code === content.selectedCurrency} onClick={() => onSelectCurrency(code)} label={code} />
          ))}
        </div>
      </AnimatedRow>
      {/* A currency switch cross-fades the total; the outgoing figure only fades, so one total is spoken. */}
      <div className="relative grid">
        <AnimatePresence mode="popLayout" initial={false}>
          {current && (
            <FadeSwap key={current} className="text-display-small text-label">
              {current}
            </FadeSwap>
          )}
        </AnimatePresence>
      </div>
      {/* The line fades between texts, and in and out as the previous month gives it a direction. */}
      <AnimatedRow shown={comparison !== null} className="relative grid pt-2">
        <AnimatePresence mode="popLayout" initial={false}>
          <FadeSwap key={comparison} className="text-body-medium text-label2">
            {comparison}
          </FadeSwap>
        </AnimatePresence>
      </AnimatedRow>
      <AnimatedRow shown={total !== null && total.by_category.length > 0} className="pt-4 pb-2">
        {total && <CategoryCard total={total} />}
      </AnimatedRow>
    </div>
  );
}

/** One row per category with spending, largest first as the server sorts them, each with an amount / max bar. */
function CategoryCard({ total }: { total: CurrencyTotal }) {
  const { t, locale } = useT();
  // A layout fraction, not money: the one place a float is right.
  const max = Math.max(...total.by_category.map((c) => Number(c.total)));
  return (
    <RaisedCard className="flex flex-col gap-3 p-4">
      <h2 className="text-title-small text-label">{t("expenses_by_category")}</h2>
      <AnimatePresence initial={false} mode="popLayout">
        {total.by_category.map((row) => {
          const category = categoryOf(row.category);
          const fraction = max > 0 ? Number(row.total) / max : 0;
          const label = t(categoryLabelKey(category));
          const amount = formatMoney(row.total, total.currency, locale);
          return (
            <motion.div key={category} {...ITEM} className="flex flex-col gap-1">
              {/* One stop for assistive tech, "Food $326.50", as Habits' StatTile: the drawn pair is hidden from it. */}
              <span className="sr-only">{`${label} ${amount}`}</span>
              <div aria-hidden className="flex items-center gap-2">
                <Icon name={categoryIcon(category)} className="shrink-0 text-tint" />
                <span className="min-w-0 flex-1 text-body-medium text-label">{label}</span>
                <span className="shrink-0 text-label-large text-label">{amount}</span>
              </div>
              <div aria-hidden className="h-1 rounded-full bg-gray-fill">
                <motion.div
                  initial={false}
                  animate={{ width: `${fraction * 100}%` }}
                  transition={medium}
                  className="h-full rounded-full bg-tint"
                />
              </div>
            </motion.div>
          );
        })}
      </AnimatePresence>
    </RaisedCard>
  );
}

/** One expense, a row of its day's inset group: the whole row opens the editor, this screen's route to editing and deleting. */
function ExpenseRow({ expense, separator, onOpen }: { expense: Expense; separator: boolean; onOpen(): void }) {
  const { t, locale } = useT();
  const category = categoryOf(expense.category);
  return (
    <div className="relative">
      {separator && <div aria-hidden className="pointer-events-none absolute end-0 top-0 h-px bg-hairline" style={{ insetInlineStart: TEXT_INDENT }} />}
      <button
        type="button"
        onClick={onOpen}
        className="flex min-h-12 w-full items-center gap-3 px-4 py-2 text-start transition-colors duration-200 active:bg-hairline"
      >
        {/* Decorative: the category's name is the row's second line. */}
        <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-md bg-tint-soft text-tint">
          <Icon name={categoryIcon(category)} />
        </span>
        <span className="flex min-w-0 flex-1 flex-col">
          <span className="truncate text-title-small text-label">{expense.title}</span>
          <span className="text-body-medium text-label2">{t(categoryLabelKey(category))}</span>
        </span>
        <span className="shrink-0 text-title-small text-label">{formatMoney(expense.amount, expense.currency, locale)}</span>
      </button>
    </div>
  );
}
