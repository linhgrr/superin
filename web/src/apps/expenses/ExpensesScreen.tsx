"use client";
import { useEffect, useEffectEvent, useRef, useState, type ReactNode } from "react";
import { AnimatePresence, motion, useIsPresent } from "motion/react";
import type { PlatformContext } from "@/platform/AppEntry";
import { addMonths, dayOrNull, deviceTimeZone, formatDate, ymdIn } from "@/platform/dates";
import { useT, type Translator } from "@/platform/i18n";
import { useControllerState, usePluginController } from "@/platform/PluginController";
import type { ScreenState } from "@/platform/screenState";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { GlideHeight } from "@/platform/ui/GlideHeight";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup, InsetRow, RaisedCard, Separator } from "@/platform/ui/InsetGroup";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { itemMotion } from "@/platform/ui/motion";
import { MonthSwitcher } from "@/platform/ui/MonthSwitcher";
import { AccessoryButton, PluginScaffold } from "@/platform/ui/PluginScaffold";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { SectionHeader } from "@/platform/ui/SectionHeader";
import { useErrorSnackbar, useSnackbar } from "@/platform/ui/Snackbar";
import { resolve, type UserMessage } from "@/platform/userMessage";
import { AccountSheet } from "./AccountSheet";
import { AssetsController } from "./AssetsController";
import { assetsItems, CurrencyChips, TEXT_INDENT, ViewItem, ViewSwitch, type ExpensesView } from "./AssetsView";
import { BudgetEditorSheet } from "./BudgetEditorSheet";
import { BudgetCategoryCard, BudgetHero, CategoryBarRow } from "./BudgetViews";
import { CategoriesSheet, CategoryGlyph } from "./CategoriesSheet";
import {
  createExpensesApi, type AccountOut, type AssetsOut, type BudgetIn, type CategoryDeleted, type CategoryIn, type CategoryOut,
  type CurrencyBudget, type CurrencyTotal, type Expense, type GoalOut, type GoalsOut, type IncomeOut, type LoanOut,
} from "./expensesApi";
import {
  canGoNext, currencies, dayRowsOf, ExpensesController, isCurrentMonth, monthCardOf, previousTotal, selectedBudget, selectedTotal,
  type ExpensesContent,
} from "./ExpensesController";
import { ExpenseEditorSheet } from "./ExpenseEditorSheet";
import { FundsController } from "./FundsController";
import { fundsItems } from "./FundsView";
import { GoalSheet } from "./GoalSheet";
import { IncomeSheet } from "./IncomeSheet";
import { MonthCard } from "./IncomeViews";
import { LoanSheet } from "./LoanSheet";
import {
  ASSET, INCOME_GLYPH, accountBalanceChanged, accountDetailsChanged, accountDraftNew, accountDraftOf, accountDraftToBalance, accountDraftToEdit,
  accountDraftToInput, accountDraftValid, accountDraftWithDetailsOf, assetsTargetOf, newAccountCurrency, type AccountDraft,
  budgetDraftOf, budgetDraftToLimits, budgetDraftValid, cardMonth, categoryDeletedText, comparisonOf, draftOf, draftToInputOrNull, draftToUpdate,
  draftValid, formatMoney, fundsTargetOf, goalDraftNew, goalDraftOf, goalDraftToInput, goalDraftValid, goalDraftWithTet,
  incomeAmountText, incomeDraftNew, incomeDraftOf, incomeDraftToInput, incomeDraftValid, incomeTargetOf, lookOf,
  loanDraftNew, loanDraftOf, loanDraftToInput, loanDraftValid, loanToInput, monthInSentence,
  newExpenseCurrency, newExpenseDay, OTHER_KEY, relativeDay, repayAll, spentShown, startDaySavedText, switcherLabel, type BudgetDraft,
  type ExpenseDraft, type GoalDraft, type IncomeDraft, type LoanDraft,
} from "./expensesLogic";
import { MonthStartRow, MonthStartSheet } from "./MonthStartSheet";

/** The editor's target while adding: a stored id is a Mongo ObjectId, never empty (ExpensesScreen.kt NEW_EXPENSE). */
const NEW_EXPENSE = "";

/**
 * The editor (ExpensesScreen.kt's `target`, `seed`, `draft` and `actionAttempted`): which expense (NEW_EXPENSE to
 * add), the fields it opened with (the dirty check), what has been typed since, and whether Save or Delete was
 * tried in it. Closing keeps it with `open` false, so the sheet slides out still showing what it showed.
 */
export type ExpenseEditor = { target: string; seed: ExpenseDraft; draft: ExpenseDraft; attempted: boolean; open: boolean };

const sameDraft = (a: ExpenseDraft, b: ExpenseDraft) =>
  a.amount === b.amount && a.currency === b.currency && a.title === b.title && a.category === b.category &&
  a.day === b.day && (a.fund ?? null) === (b.fund ?? null);

/**
 * The budget editor (ExpensesScreen.kt's `budgetFor`, `budgetSeed`, `budgetDraft` and `budgetAttempted`): whose budget,
 * the fields it opened with (the dirty check), what has been typed since, and whether Save or Turn off was tried in
 * it. `budget` is the one it opened on, drawn only if a reload drops the currency while the sheet slides out. Closing
 * keeps it with `open` false, as the expense editor's.
 */
export type BudgetEditor = {
  currency: string; budget: CurrencyBudget; seed: BudgetDraft; draft: BudgetDraft; attempted: boolean; open: boolean;
};

const sameLimits = (a: BudgetDraft, b: BudgetDraft) => {
  const keys = Object.keys(a.limits);
  return keys.length === Object.keys(b.limits).length && keys.every((k) => a.limits[k] === b.limits[k]);
};

/** The account sheet's target while adding (ExpensesScreen.kt NEW_ACCOUNT), as NEW_EXPENSE. */
const NEW_ACCOUNT = "";

/**
 * The account sheet (ExpensesScreen.kt's `accountFor`, `accountSeed`, `accountDraft`, `accountAttempted` and
 * `focusBalance`): which account (NEW_ACCOUNT to add), the fields it opened with, what has been typed since, whether
 * Save or Delete was tried in it, and whether it opens on the balance. Closing keeps it with `open` false.
 */
export type AccountEditor = {
  target: string; seed: AccountDraft; draft: AccountDraft; attempted: boolean; focusBalance: boolean; open: boolean;
};

const sameAccountDraft = (a: AccountDraft, b: AccountDraft) =>
  a.kind === b.kind && a.type === b.type && a.emoji === b.emoji && a.name === b.name && a.currency === b.currency
  && a.balance === b.balance && a.asOf === b.asOf;

/** The loan sheet's target while adding (ExpensesScreen.kt NEW_LOAN), as NEW_EXPENSE. */
const NEW_LOAN = "";

/**
 * The loan sheet (ExpensesScreen.kt's `loanFor`, `loanSeed`, `loanDraft` and `loanAttempted`): which loan (NEW_LOAN to
 * add), the fields it opened with, what has been typed since, and whether Save or Delete was tried in it. Closing
 * keeps it with `open` false, so the sheet slides out still showing its fields.
 */
export type LoanEditor = { target: string; seed: LoanDraft; draft: LoanDraft; attempted: boolean; open: boolean };

const sameLoanDraft = (a: LoanDraft, b: LoanDraft) =>
  a.direction === b.direction && a.person === b.person && a.amount === b.amount && a.currency === b.currency && a.date === b.date
  && a.due === b.due && a.note === b.note && a.repayments.length === b.repayments.length
  && a.repayments.every((r, i) => r.amount === b.repayments[i].amount && r.date === b.repayments[i].date);

/** The goal sheet's target while adding (ExpensesScreen.kt NEW_GOAL), as NEW_EXPENSE. */
const NEW_GOAL = "";

/**
 * The goal sheet (ExpensesScreen.kt's `goalFor`, `goalSeed`, `goalDraft` and `goalAttempted`): which goal (NEW_GOAL to
 * add), the fields it opened with, what has been typed since, and whether Save or Delete was tried in it. Closing keeps
 * it with `open` false, so the sheet slides out still showing its fields.
 */
export type GoalEditor = { target: string; seed: GoalDraft; draft: GoalDraft; attempted: boolean; open: boolean };

// A draft is plain data: two are the same when every field is.
const sameGoalDraft = (a: GoalDraft, b: GoalDraft) => JSON.stringify(a) === JSON.stringify(b);

/** The income sheet's target while adding, as NEW_EXPENSE. */
const NEW_INCOME = "";

/** The income sheet (ExpensesScreen.kt incomeFor/incomeSeed/incomeDraft/incomeAttempted); `open` false while it slides out. */
export type IncomeEditor = { target: string; seed: IncomeDraft; draft: IncomeDraft; attempted: boolean; open: boolean };

const sameIncomeDraft = (a: IncomeDraft, b: IncomeDraft) =>
  a.amount === b.amount && a.currency === b.currency && a.title === b.title && a.day === b.day;

/**
 * The month-start sheet (ExpensesScreen.kt monthStartOpen, pay-period spec §5.3): the stored day it opened on, the day
 * picked since, whether Save was tried in it, and whether that Save is still out. Closing keeps it with `open` false,
 * as the other sheets.
 */
export type MonthStartEditor = { current: number; selected: number; attempted: boolean; pending: boolean; open: boolean };

/**
 * Expenses' integration half (ExpensesScreen.kt ExpensesRoute, ExpensesAppEntry.kt Content): the controller's state
 * in, its methods out, so ExpensesScreen stays a pure function of its props. It owns what is not the controller's:
 * the editor, the categories sheet, the budget editor and the Undo snackbar a delete offers. `params.spentOn` and
 * `params.expenseId` are Expenses' own keys, set by its chat card (apps/expenses/service/tools.py `_card`): that month
 * is shown once, then that expense's editor opens once it is in the loaded month. `params.openBudget` is set by the
 * budget card (`_budget_card`): that currency's budget editor opens once it is in the loaded month's budgets.
 * `params.loan`, or a loan card's `loanId`, opens that loan's sheet once it is in the loaded Assets view (plan 2
 * deviation 4).
 */
export function ExpensesRoute({ platform, params }: { platform: PlatformContext; params: Record<string, string> }) {
  // A card lands here with its day: an expense card's `spentOn`, an income card's `day` (incomeTargetOf); the month is
  // the user's month holding it, from the card's `periodFrom` (cardMonth, pay-period spec §5.1). That is a snapshot of
  // the start day then in force, so the day goes along as the anchor that settles the month shown (final review I1).
  const c = usePluginController(() => {
    const income = incomeTargetOf(params);
    const spentOn = dayOrNull(params.spentOn);
    const day = income?.day ?? spentOn;
    const month = income?.month ?? (spentOn === null ? undefined : cardMonth(params, spentOn));
    return new ExpensesController(createExpensesApi(platform.http), undefined, month, day ?? undefined);
  });
  const state = useControllerState(c);
  const translator = useT();
  const { t, locale } = translator;
  const snackbar = useSnackbar();
  // The shell outlives this route. Remove only our own pending Undo or retry on departure.
  const undoExpense = useRef<number | null>(null);
  useEffect(() => () => {
    if (undoExpense.current !== null) snackbar.cancel(undoExpense.current);
  }, [snackbar]);
  const [today] = useState(() => ymdIn(Date.now(), deviceTimeZone()));
  const [editor, setEditor] = useState<ExpenseEditor | null>(null);
  // The categories sheet, and whether it tried a write: only then is the standing error its own.
  const [managing, setManaging] = useState(false);
  const [categoryAttempted, setCategoryAttempted] = useState(false);
  // What a write's callback reads: it lands a round trip after the render that sent it, so its closure is stale.
  const categoryAttemptedNow = useRef(false);
  // Before the ref's sync below, so it still reads the attempt the closing render dropped. A card's Edit closes the
  // sheet while rendering, where the controller cannot be told; this forgets that attempt's failure as
  // closeCategories does, so it does not resurface as a snackbar (a second errorShown after closeCategories is a no-op).
  useEffect(() => {
    if (!managing && categoryAttemptedNow.current) c.errorShown();
  }, [managing, c]);
  useEffect(() => {
    categoryAttemptedNow.current = categoryAttempted;
  }, [categoryAttempted]);
  // The budget editor, as the expense editor's; closed with `open` false so it slides out still showing its fields.
  const [budgetEditor, setBudgetEditor] = useState<BudgetEditor | null>(null);
  const budgetOpen = budgetEditor?.open === true;
  const budgetAttempted = budgetOpen && budgetEditor.attempted;
  // The same for the budget editor, which a card's Edit or a reload that drops its currency closes while rendering.
  const budgetAttemptedNow = useRef(false);
  useEffect(() => {
    if (!budgetOpen && budgetAttemptedNow.current) c.errorShown();
  }, [budgetOpen, c]);
  useEffect(() => {
    budgetAttemptedNow.current = budgetAttempted;
  }, [budgetAttempted]);
  // The same for the expense editor, which a budget card's arrival closes while rendering (ExpensesScreen.kt
  // closeEditor). After close(), which already forgot it, the second errorShown is a no-op.
  const editorOpen = editor?.open === true;
  const editorAttempted = editorOpen && editor.attempted;
  const editorAttemptedNow = useRef(false);
  useEffect(() => {
    if (!editorOpen && editorAttemptedNow.current) c.errorShown();
  }, [editorOpen, c]);
  useEffect(() => {
    editorAttemptedNow.current = editorAttempted;
  }, [editorAttempted]);
  // The income sheet, as the expense editor's. A card's Open or another sheet's arrival closes it while rendering, where
  // the controller cannot be told; the effect forgets its attempt's failure then, as the editor's does.
  const [incomeEditor, setIncomeEditor] = useState<IncomeEditor | null>(null);
  const incomeOpen = incomeEditor?.open === true;
  const incomeAttempted = incomeOpen && incomeEditor.attempted;
  const incomeAttemptedNow = useRef(false);
  useEffect(() => {
    if (!incomeOpen && incomeAttemptedNow.current) c.errorShown();
  }, [incomeOpen, c]);
  useEffect(() => {
    incomeAttemptedNow.current = incomeAttempted;
  }, [incomeAttempted]);
  // Safe while rendering: the effect above forgets the attempt's failure, and an already closed sheet stays the same
  // object, so a render-time call never loops.
  const closeIncome = () => setIncomeEditor((x) => (x?.open ? { ...x, open: false } : x));
  // The month-start sheet, as the income sheet: every other sheet's opening closes it while rendering, and the effect
  // forgets its attempt's failure then.
  const [monthStart, setMonthStart] = useState<MonthStartEditor | null>(null);
  const monthStartOpen = monthStart?.open === true;
  const monthStartAttempted = monthStartOpen && monthStart.attempted;
  const monthStartAttemptedNow = useRef(false);
  useEffect(() => {
    if (!monthStartOpen && monthStartAttemptedNow.current) c.errorShown();
  }, [monthStartOpen, c]);
  useEffect(() => {
    monthStartAttemptedNow.current = monthStartAttempted;
  }, [monthStartAttempted]);
  const closeMonthStart = () => setMonthStart((x) => (x?.open ? { ...x, open: false } : x));
  useEffect(() => c.refreshIfUnloaded(), [c]);
  const data = state.kind === "data" ? state : null;
  const items = data?.value.items;
  const categories = data?.value.categories ?? [];

  // The Assets view (ExpensesScreen.kt `view`, AssetsViewModel): its own controller, and which view shows. A card or a
  // link opens on Assets (plan 1 deviation 1); nothing about the choice is remembered. The shell mounts a fresh screen
  // for every visit, so the target is read once, before any sheet can be open.
  const a = usePluginController(() => new AssetsController(createExpensesApi(platform.http)));
  const assets = useControllerState(a);
  const assetsData = assets.kind === "data" ? assets : null;
  const [target] = useState(() => assetsTargetOf(params));
  // A goal card or a funds link opens on Funds (spec §4.4), held as Assets' target is.
  const [fundsTarget] = useState(() => fundsTargetOf(params));
  const [view, setView] = useState<ExpensesView>(target ? "assets" : fundsTarget ? "funds" : "spending");
  // The view loads when it shows (ExpensesScreen.kt LaunchedEffect(view)). Its first open asks for a card's currency
  // (none for a plain link: the server's first), else the Spending view's; a later one keeps the view's own.
  const onAssetsShown = useEffectEvent(() => a.open(target ? target.currency : (data?.value.selectedCurrency ?? null)));
  useEffect(() => {
    if (view === "assets") onAssetsShown();
  }, [view]);
  // The Funds view (FundsViewModel): its own controller. Each time it shows it opens, which reloads quietly over the
  // standing list (deviation 11).
  const f = usePluginController(() => new FundsController(createExpensesApi(platform.http)));
  const funds = useControllerState(f);
  const fundsData = funds.kind === "data" ? funds : null;
  useEffect(() => {
    if (view === "funds") f.open();
  }, [view, f]);
  // Each time Spending shows again it reloads quietly (ExpensesScreen.kt, ruling 10): a fund made, renamed or deleted
  // on Funds reaches the editor's chips and the rows' marks. Before the first load (the mount's refreshIfUnloaded)
  // open() does nothing.
  useEffect(() => {
    if (view === "spending") c.open();
  }, [view, c]);

  // The account sheet, as the other sheets: closed with `open` false so it slides out still showing its fields.
  const [accountEditor, setAccountEditor] = useState<AccountEditor | null>(null);
  const accountOpen = accountEditor?.open === true;
  const accountAttempted = accountOpen && accountEditor.attempted;
  // One a render closes (another sheet opening, its account gone) forgets its attempt's failure here.
  const accountAttemptedNow = useRef(false);
  useEffect(() => {
    if (!accountOpen && accountAttemptedNow.current) a.errorShown();
  }, [accountOpen, a]);
  useEffect(() => {
    accountAttemptedNow.current = accountAttempted;
  }, [accountAttempted]);
  // The loan sheet, as the account sheet: closed with `open` false so it slides out still showing its fields.
  const [loanEditor, setLoanEditor] = useState<LoanEditor | null>(null);
  const loanOpen = loanEditor?.open === true;
  const loanAttempted = loanOpen && loanEditor.attempted;
  // One a render closes (another sheet opening, its loan gone) forgets its attempt's failure here.
  const loanAttemptedNow = useRef(false);
  useEffect(() => {
    if (!loanOpen && loanAttemptedNow.current) a.errorShown();
  }, [loanOpen, a]);
  useEffect(() => {
    loanAttemptedNow.current = loanAttempted;
  }, [loanAttempted]);
  // Whether "Done (N)" shows the settled loans; collapsed until the user opens it (spec §4.2).
  const [doneOpen, setDoneOpen] = useState(false);
  // The goal sheet, as the loan sheet: closed with `open` false so it slides out still showing its fields.
  const [goalEditor, setGoalEditor] = useState<GoalEditor | null>(null);
  const goalOpen = goalEditor?.open === true;
  const goalAttempted = goalOpen && goalEditor.attempted;
  // One a render closes (another sheet opening, its goal gone) forgets its attempt's failure here.
  const goalAttemptedNow = useRef(false);
  useEffect(() => {
    if (!goalOpen && goalAttemptedNow.current) f.errorShown();
  }, [goalOpen, f]);
  useEffect(() => {
    goalAttemptedNow.current = goalAttempted;
  }, [goalAttempted]);
  // Whether "Reached (N)" shows the reached funds; collapsed until the user opens it (spec §4.2).
  const [reachedOpen, setReachedOpen] = useState(false);

  // Sheets never stack. Only state is set here, so a render may call it; the effects above forget a closed sheet's
  // attempt.
  function openAccountSheet(account: AccountOut | null, kind: string = ASSET) {
    closeIncome();
    closeMonthStart();
    setEditor((e) => e && { ...e, open: false });
    setManaging(false);
    setCategoryAttempted(false);
    setBudgetEditor((b) => b && { ...b, open: false });
    setLoanEditor((x) => x && { ...x, open: false });
    setGoalEditor((x) => x && { ...x, open: false });
    const seed = account
      ? accountDraftOf(account, today)
      : accountDraftNew(kind, newAccountCurrency(assetsData?.value.currency ?? null, data?.value.selectedCurrency ?? null, locale), today);
    // A row opens on its balance, the field most often changed (spec §4.3).
    setAccountEditor({ target: account?.id ?? NEW_ACCOUNT, seed, draft: seed, attempted: false, focusBalance: account !== null, open: true });
  }
  const closeAccount = (attempted: boolean) => {
    if (attempted) a.errorShown();
    setAccountEditor((x) => x && { ...x, open: false });
  };
  // Sheets never stack. Only state is set here, so a render may call it, as openAccountSheet.
  function openLoanSheet(loan: LoanOut | null) {
    closeIncome();
    closeMonthStart();
    setEditor((e) => e && { ...e, open: false });
    setManaging(false);
    setCategoryAttempted(false);
    setBudgetEditor((b) => b && { ...b, open: false });
    setAccountEditor((x) => x && { ...x, open: false });
    setGoalEditor((x) => x && { ...x, open: false });
    const seed = loan
      ? loanDraftOf(loan)
      : loanDraftNew(newAccountCurrency(assetsData?.value.currency ?? null, data?.value.selectedCurrency ?? null, locale), today);
    setLoanEditor({ target: loan?.id ?? NEW_LOAN, seed, draft: seed, attempted: false, open: true });
  }
  const closeLoan = (attempted: boolean) => {
    if (attempted) a.errorShown();
    setLoanEditor((x) => x && { ...x, open: false });
  };
  /**
   * `goal`'s sheet, or a new goal's, which `start` may fill (the empty state's Tết). Sheets never stack. Only state is
   * set here, so a render may call it.
   */
  function openGoalSheet(goal: GoalOut | null, start: GoalDraft | null = null) {
    closeIncome();
    closeMonthStart();
    setEditor((e) => e && { ...e, open: false });
    setManaging(false);
    setCategoryAttempted(false);
    setBudgetEditor((b) => b && { ...b, open: false });
    setAccountEditor((x) => x && { ...x, open: false });
    setLoanEditor((x) => x && { ...x, open: false });
    const seed = goal ? goalDraftOf(goal) : newGoal();
    // The empty state's Tết button opens a clean sheet: its fill is the seed, so dismissing asks nothing.
    setGoalEditor({ target: goal?.id ?? NEW_GOAL, seed: start ?? seed, draft: start ?? seed, attempted: false, open: true });
  }
  // A row's tap. A row animating out keeps the handler it rendered with, so the goal is looked up in the controller's
  // state as it is now, never in a list the row captured: one the loaded view no longer holds opens nothing, as
  // AssetsController.repayLoan guards its Repaid.
  function openLoadedGoal(goal: GoalOut) {
    const now = f.getState();
    const live = now.kind === "data" ? now.value.goals.find((g) => g.id === goal.id) : undefined;
    if (live) openGoalSheet(live);
  }
  // A new goal's currency: the funds' own first, else the Spending view's, else the locale's.
  function newGoal(): GoalDraft {
    return goalDraftNew(newAccountCurrency(fundsData?.value.goals[0]?.currency ?? null, data?.value.selectedCurrency ?? null, locale));
  }
  const closeGoal = (attempted: boolean) => {
    if (attempted) f.errorShown();
    setGoalEditor((x) => x && { ...x, open: false });
  };

  // A card's or a link's account opens once the view has loaded, found or not: one gone since is ignored (spec §4.5).
  // Adjusted while rendering, as the card's Edit is.
  const [pendingAccount, setPendingAccount] = useState<string | null>(target?.account ?? null);
  if (pendingAccount !== null && assetsData) {
    setPendingAccount(null);
    const found = assetsData.value.accounts.find((x) => x.id === pendingAccount);
    if (found) openAccountSheet(found);
  }
  // A reload can drop the open account (deleted elsewhere, or the view moved to another currency): the sheet closes, as
  // the budget editor does.
  if (accountOpen && accountEditor.target !== NEW_ACCOUNT && assetsData
    && !assetsData.value.accounts.some((x) => x.id === accountEditor.target)) {
    setAccountEditor({ ...accountEditor, open: false });
  }
  // The same for a loan (spec §4.5): a card's, a link's or a push's opens once the view has loaded; one gone since is
  // ignored, and a reload that drops the open one closes its sheet.
  const [pendingLoan, setPendingLoan] = useState<string | null>(target?.loan ?? null);
  if (pendingLoan !== null && assetsData) {
    setPendingLoan(null);
    const found = assetsData.value.loans.find((x) => x.id === pendingLoan);
    if (found) openLoanSheet(found);
  }
  if (loanOpen && loanEditor.target !== NEW_LOAN && assetsData && !assetsData.value.loans.some((x) => x.id === loanEditor.target)) {
    setLoanEditor({ ...loanEditor, open: false });
  }
  // The same for a goal (spec §4.4): a card's or a link's opens once the view has loaded, and replaces whichever sheet is
  // open; one gone since is ignored, and a reload that drops the open one closes its sheet.
  const [pendingGoal, setPendingGoal] = useState<string | null>(fundsTarget?.goal ?? null);
  if (pendingGoal !== null && fundsData) {
    setPendingGoal(null);
    const found = fundsData.value.goals.find((g) => g.id === pendingGoal);
    if (found) openGoalSheet(found);
  }
  if (goalOpen && goalEditor.target !== NEW_GOAL && fundsData && !fundsData.value.goals.some((g) => g.id === goalEditor.target)) {
    setGoalEditor({ ...goalEditor, open: false });
  }

  function openEditor(expense: Expense | null) {
    closeIncome();
    closeMonthStart();
    const seed: ExpenseDraft = expense
      ? draftOf(expense, categories)
      // The chip on screen; else, the server sending the month newest first, the newest expense's currency. The day
      // is in the month on screen: a past month's expense would otherwise land today, out of sight.
      : {
        amount: "", currency: newExpenseCurrency(data?.value.selectedCurrency ?? null, (items ?? []).map((e) => e.currency), locale),
        title: "", category: categories[0]?.key ?? OTHER_KEY,
        day: data ? newExpenseDay(data.value.month, data.value.toDay, today) : today, fund: null,
      };
    setEditor({ target: expense?.id ?? NEW_EXPENSE, seed, draft: seed, attempted: false, open: true });
  }
  // Closing forgets an attempt's failure, so it does not resurface as a snackbar; a failed refresh's Retry was
  // never shown inline and survives.
  const close = (attempted: boolean) => {
    if (attempted) c.errorShown();
    setEditor((e) => e && { ...e, open: false });
  };
  // The same for the categories sheet.
  const closeCategories = () => {
    if (categoryAttemptedNow.current) c.errorShown();
    setManaging(false);
    setCategoryAttempted(false);
  };
  // And for the budget editor.
  const closeBudget = (attempted: boolean) => {
    if (attempted) c.errorShown();
    setBudgetEditor((b) => b && { ...b, open: false });
  };

  function openBudgetEditor(currency: string) {
    closeIncome();
    closeMonthStart();
    const month = data?.value;
    const budget = month?.budgets.find((b) => b.currency === currency);
    if (!month || !budget) return;
    // Sheets never stack: the budget editor replaces whichever one is open.
    if (editor?.open) close(editor.attempted);
    if (managing) closeCategories();
    if (accountOpen) closeAccount(accountAttempted);
    if (loanOpen) closeLoan(loanAttempted);
    if (goalOpen) closeGoal(goalAttempted);
    const seed = budgetDraftOf(budget, month.categories);
    setBudgetEditor({ currency, budget, seed, draft: seed, attempted: false, open: true });
  }

  // The card's expense opens once it is in the loaded month, then never again: a later reload does not reopen it.
  // Kept until then, so the card's month landing opens it. Adjusted while rendering, so the sheet opens with the month.
  const [pendingEdit, setPendingEdit] = useState<string | null>(params.expenseId ?? null);
  const arrived = pendingEdit !== null ? items?.find((e) => e.id === pendingEdit) : undefined;
  if (arrived) {
    setPendingEdit(null);
    // The expense is on Spending, and its editor replaces the account sheet too.
    setView("spending");
    if (accountOpen) setAccountEditor({ ...accountEditor, open: false });
    if (loanOpen) setLoanEditor({ ...loanEditor, open: false });
    if (goalOpen) setGoalEditor({ ...goalEditor, open: false });
    // Sheets never stack: a card's Edit replaces the categories sheet or the budget editor (an attempt's failure is
    // forgotten above).
    setManaging(false);
    setCategoryAttempted(false);
    if (budgetOpen) setBudgetEditor({ ...budgetEditor, open: false });
    openEditor(arrived);
  }

  /**
   * The month-start sheet (spec §5.3), from the month's foot, the budget editor's row or the range label. Sheets never
   * stack: it replaces whichever one is open, the budget editor's typed limits dropped as Manage categories drops them.
   */
  function openMonthStart() {
    const month = data?.value;
    if (!month) return;
    closeIncome();
    if (editor?.open) close(editor.attempted);
    if (managing) closeCategories();
    if (budgetOpen) closeBudget(budgetAttempted);
    if (accountOpen) closeAccount(accountAttempted);
    if (loanOpen) closeLoan(loanAttempted);
    if (goalOpen) closeGoal(goalAttempted);
    setMonthStart({ current: month.startDay, selected: month.startDay, attempted: false, pending: false, open: true });
  }

  // The budget card's Open: that currency's editor, over that currency's month, once it is in the loaded budgets; then
  // never again. Adjusted while rendering, as the card's Edit is; the controller hears which currency to show from the
  // effect after it.
  const [pendingBudget, setPendingBudget] = useState<string | null>(params.openBudget ?? null);
  const [cardCurrency, setCardCurrency] = useState<string | null>(null);
  const budgetArrived = pendingBudget !== null ? data?.value.budgets.find((b) => b.currency === pendingBudget) : undefined;
  if (budgetArrived && data) {
    setPendingBudget(null);
    // The budget is on Spending, and its editor replaces the account sheet too.
    setView("spending");
    closeIncome();
    closeMonthStart();
    if (accountOpen) setAccountEditor({ ...accountEditor, open: false });
    if (loanOpen) setLoanEditor({ ...loanEditor, open: false });
    if (goalOpen) setGoalEditor({ ...goalEditor, open: false });
    setCardCurrency(budgetArrived.currency);
    // Sheets never stack: the budget editor replaces whichever one is open (the categories sheet's and the expense
    // editor's attempts are forgotten above).
    if (editor?.open) setEditor({ ...editor, open: false });
    setManaging(false);
    setCategoryAttempted(false);
    const seed = budgetDraftOf(budgetArrived, data.value.categories);
    setBudgetEditor({ currency: budgetArrived.currency, budget: budgetArrived, seed, draft: seed, attempted: false, open: true });
  }
  useEffect(() => {
    if (cardCurrency !== null) c.selectCurrency(cardCurrency);
  }, [cardCurrency, c]);

  // A reload can drop the open currency (no spending this month or last, its budget turned off elsewhere). The editor
  // then has nothing to edit, so it closes instead of standing over the month and keeping later errors out of the
  // snackbar. Adjusted while rendering; the effect above forgets its attempt's failure.
  if (budgetOpen && data && !data.value.budgets.some((b) => b.currency === budgetEditor.currency)) {
    setBudgetEditor({ ...budgetEditor, open: false });
  }

  function openIncomeSheet(income: IncomeOut | null) {
    const month = data?.value;
    if (!month) return;
    // Sheets never stack: the income sheet replaces whichever one is open (their attempts are forgotten above).
    closeMonthStart();
    if (editor?.open) setEditor({ ...editor, open: false });
    setManaging(false);
    setCategoryAttempted(false);
    if (budgetOpen) setBudgetEditor({ ...budgetEditor, open: false });
    if (accountOpen) setAccountEditor({ ...accountEditor, open: false });
    if (loanOpen) setLoanEditor({ ...loanEditor, open: false });
    if (goalOpen) setGoalEditor({ ...goalEditor, open: false });
    // A new one in the ring's currency, dated into the month on screen (spec §4.4).
    const seed = income
      ? incomeDraftOf(income)
      : incomeDraftNew(month.selectedCurrency, month.items.map((e) => e.currency), month.month, month.toDay, today, locale);
    setIncomeEditor({ target: income?.id ?? NEW_INCOME, seed, draft: seed, attempted: false, open: true });
  }
  // A row's tap. A row animating out (a delete) keeps the handler it rendered with, so the income is looked up in the
  // controller's state as it is now: one the loaded month no longer holds opens nothing.
  function openLoadedIncome(income: IncomeOut) {
    const now = c.getState();
    const live = now.kind === "data" ? now.value.incomes.find((i) => i.id === income.id) : undefined;
    if (live) openIncomeSheet(live);
  }

  // An income card's Open: that income's sheet once it is in the loaded month, then never again. Adjusted while
  // rendering, as the card's Edit is.
  const [pendingIncome, setPendingIncome] = useState<string | null>(() => incomeTargetOf(params)?.income ?? null);
  const incomeArrived = pendingIncome !== null ? data?.value.incomes.find((i) => i.id === pendingIncome) : undefined;
  if (incomeArrived) {
    setPendingIncome(null);
    setView("spending");
    openIncomeSheet(incomeArrived);
  }

  // A sheet draws its own write's failure inline; a snackbar would sit behind its scrim, saying it twice.
  const inlineError =
    (editor?.open === true && editor.attempted) || (managing && categoryAttempted) || budgetAttempted || incomeAttempted
    || monthStartAttempted;
  useErrorSnackbar({
    error: inlineError ? undefined : data?.error,
    reloadFailed: data?.reloadFailed === true,
    onRetry: () => c.refresh(),
    onErrorShown: () => c.errorShown(),
  });
  // The Assets view's failures share the one snackbar; one a sheet of its tried shows inside that sheet instead.
  useErrorSnackbar({
    error: accountAttempted || loanAttempted ? undefined : assetsData?.error,
    reloadFailed: assetsData?.reloadFailed === true,
    onRetry: () => a.refresh(),
    onErrorShown: () => a.errorShown(),
  });
  // The Funds view's failures share it too; one the goal sheet tried shows inside the sheet instead.
  useErrorSnackbar({
    error: goalAttempted ? undefined : fundsData?.error,
    reloadFailed: fundsData?.reloadFailed === true,
    onRetry: () => f.refresh(),
    onErrorShown: () => f.errorShown(),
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
      const offerRetry = (message: UserMessage, retry: () => void) => {
        undoExpense.current = snackbar.show({
          text: resolve(translator, message),
          action: { label: t("superin_action_retry"), onClick: retry },
        });
      };
      undoExpense.current = snackbar.show({
        text: t("expenses_deleted"),
        action: { label: t("expenses_undo"), onClick: () => c.restore(row, offerRetry) },
      });
    });
  };

  // Deleting a category closes the sheet first: its scrim would hide the Undo. Undo restores exactly what DELETE
  // returned, the moved expense ids with it, so they go back too.
  const deleteCategory = (category: CategoryOut) => {
    setCategoryAttempted(true);
    c.deleteCategory(category.key, (deleted: CategoryDeleted) => {
      setManaging(false);
      setCategoryAttempted(false);
      const text = categoryDeletedText(deleted, categories, translator);
      snackbar.show({ text, action: { label: t("expenses_undo"), onClick: () => c.restoreCategory(deleted) }, long: true });
    });
  };
  // The editor's inline add: a failure shows in the editor, as a failed save does. The new category is selected on
  // the draft as it is when the create lands, not as it was when Add was tapped.
  const addCategory = (input: CategoryIn, onCreated: () => void) => {
    setEditor((e) => e && { ...e, attempted: true });
    c.createCategory(input, (row) => {
      setEditor((e) => e && { ...e, draft: { ...e.draft, category: row.key } });
      onCreated();
    });
  };

  // Every limit from the month on screen onward; closed only once the write landed, so a failed save keeps the sheet.
  const saveBudget = () => {
    if (!budgetEditor || !data) return;
    setBudgetEditor({ ...budgetEditor, attempted: true });
    if (budgetDraftValid(budgetEditor.draft, data.value.categories.map((cat) => cat.key))) {
      c.saveBudget(budgetEditor.currency, budgetDraftToLimits(budgetEditor.draft), data.value.month, () => closeBudget(true));
    }
  };
  // Turning a budget off closes the editor first, as deleting a category does; Undo puts back exactly the limits DELETE
  // returned, in `month`, the one turned off: the user may have stepped to another month before tapping Undo, and that
  // month's own budget must not change.
  const turnOffBudget = (currency: string, month: string) => {
    setBudgetEditor((b) => b && { ...b, attempted: true });
    c.turnOffBudget(currency, month, (removed: BudgetIn) => {
      closeBudget(true);
      snackbar.show({
        text: t("expenses_budget_turned_off", currency),
        action: { label: t("expenses_undo"), onClick: () => c.saveBudget(currency, removed.limits, month) },
        long: true,
      });
    });
  };

  // Closed only once the write landed, so a failed save keeps the draft in the fields. Only what changed (spec §4.3).
  // Details that went through on a try whose balance failed become the seed's, so the retry re-sends only what still
  // differs from what the server holds.
  const saveAccount = () => {
    if (!accountEditor) return;
    const { target: id, draft, seed } = accountEditor;
    setAccountEditor({ ...accountEditor, attempted: true });
    if (!accountDraftValid(draft)) return;
    if (id === NEW_ACCOUNT) {
      a.createAccount(accountDraftToInput(draft), () => closeAccount(true));
      return;
    }
    a.saveAccount(
      id,
      accountDetailsChanged(draft, seed) ? accountDraftToEdit(draft) : null,
      accountBalanceChanged(draft, seed) ? accountDraftToBalance(draft) : null,
      {
        // Only while this account's sheet is still the open one.
        onDetailsSaved: () => setAccountEditor((x) => (x && x.open && x.target === id ? { ...x, seed: accountDraftWithDetailsOf(x.seed, draft) } : x)),
        onSuccess: () => closeAccount(true),
      },
    );
  };
  // The sheet closes once DELETE succeeds; a failed delete keeps it open with its error. Undo restores exactly what
  // DELETE returned, history included.
  const removeAccount = (id: string) => {
    setAccountEditor((x) => x && { ...x, attempted: true });
    a.deleteAccount(id, (deleted) => {
      closeAccount(true);
      snackbar.show({ text: t("expenses_account_deleted"), action: { label: t("expenses_undo"), onClick: () => a.restoreAccount(deleted) }, long: true });
    });
  };
  // The whole loan; closed only once the write landed. An unchanged draft closes without a request.
  const saveLoan = () => {
    if (!loanEditor) return;
    const { target: id, draft, seed } = loanEditor;
    setLoanEditor({ ...loanEditor, attempted: true });
    if (!loanDraftValid(draft)) return;
    if (id === NEW_LOAN) a.createLoan(loanDraftToInput(draft), () => closeLoan(true));
    else if (sameLoanDraft(draft, seed)) closeLoan(true);
    else a.saveLoan(id, loanDraftToInput(draft), () => closeLoan(true));
  };
  // The sheet closes once DELETE succeeds; Undo restores exactly what DELETE returned, repayments included.
  const removeLoan = (id: string) => {
    setLoanEditor((x) => x && { ...x, attempted: true });
    a.deleteLoan(id, (deleted) => {
      closeLoan(true);
      snackbar.show({ text: t("expenses_loan_deleted"), action: { label: t("expenses_undo"), onClick: () => a.restoreLoan(deleted) }, long: true });
    });
  };
  // The one-tap Repaid (spec §4.2): all that remains, as of today. Undo puts the loan back as it was (deviation 5).
  const repay = (loan: LoanOut) => {
    const before = loanToInput(loan);
    a.repayLoan(loan.id, repayAll(loan, today), () => {
      snackbar.show({
        text: t("expenses_loan_marked_repaid"),
        action: { label: t("expenses_undo"), onClick: () => a.saveLoan(loan.id, before) },
        long: true,
      });
    });
  };
  // The whole goal (deviation 4); closed only once the write landed. Nothing that would be sent changed: no request.
  const saveGoal = () => {
    if (!goalEditor) return;
    const { target: id, draft, seed } = goalEditor;
    setGoalEditor({ ...goalEditor, attempted: true });
    if (!goalDraftValid(draft)) return;
    const input = goalDraftToInput(draft);
    if (id === NEW_GOAL) f.createGoal(input, () => closeGoal(true));
    else if (goalDraftValid(seed) && JSON.stringify(input) === JSON.stringify(goalDraftToInput(seed))) closeGoal(true);
    else f.saveGoal(id, input, () => closeGoal(true));
  };
  // The sheet closes once DELETE succeeds; Undo restores exactly what DELETE returned, contributions included.
  const removeGoal = (id: string) => {
    setGoalEditor((x) => x && { ...x, attempted: true });
    f.deleteGoal(id, (deleted) => {
      closeGoal(true);
      snackbar.show({ text: t("expenses_goal_deleted"), action: { label: t("expenses_undo"), onClick: () => f.restoreGoal(deleted) }, long: true });
    });
  };
  // The whole income; closed only once the write landed, so a failed save keeps the draft in the fields.
  const saveIncome = () => {
    if (!incomeEditor) return;
    setIncomeEditor({ ...incomeEditor, attempted: true });
    if (!incomeDraftValid(incomeEditor.draft)) return;
    const input = incomeDraftToInput(incomeEditor.draft);
    if (incomeEditor.target === NEW_INCOME) c.createIncome(input, closeIncome);
    else c.saveIncome(incomeEditor.target, input, closeIncome);
  };
  // As an expense: gone at once, then Undo restores exactly what DELETE returned; only on success.
  const removeIncome = (id: string) => {
    setIncomeEditor((x) => x && { ...x, attempted: true });
    c.deleteIncome(id, (row) => {
      closeIncome();
      snackbar.show({ text: t("expenses_income_deleted"), action: { label: t("expenses_undo"), onClick: () => c.restoreIncome(row) }, long: true });
    });
  };
  // Every key names other days once the start day moves: a loaded Assets view is cut again, so its "vs" line and points
  // follow. One never loaded is left alone: its first open reads the new day. Read from the controller as it is when
  // the PUT lands, never from this render.
  const recutAssets = () => {
    if (a.getState().kind === "data") a.refresh();
  };
  // Closed only once the PUT landed, so a failed Save keeps the sheet with its error; the controller then reloads the
  // current month the server names. Pending until it settles, either way. Undo PUTs the day before back. A new snackbar
  // replaces the one up.
  const saveStartDay = () => {
    if (!monthStart) return;
    setMonthStart({ ...monthStart, attempted: true, pending: true });
    c.setStartDay(
      monthStart.selected,
      (change) => {
        closeMonthStart();
        recutAssets();
        snackbar.show({
          text: startDaySavedText(change, today, translator),
          action: { label: t("expenses_undo"), onClick: () => c.setStartDay(change.previous_start_day, recutAssets) },
          long: true,
        });
      },
      () => setMonthStart((x) => x && { ...x, pending: false }),
    );
  };
  // Hidden after the Tết table's last date (deviation 14).
  const tetStart = goalDraftWithTet(newGoal(), t("expenses_goal_tet"), today);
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
      onAddCategory={addCategory}
      managing={managing}
      categoryAttempted={categoryAttempted}
      onManage={() => {
        closeIncome();
        closeMonthStart();
        setCategoryAttempted(false);
        setManaging(true);
      }}
      onCreateCategory={(input, done) => {
        setCategoryAttempted(true);
        c.createCategory(input, () => done());
      }}
      onUpdateCategory={(key, input, done) => {
        setCategoryAttempted(true);
        c.updateCategory(key, input, done);
      }}
      onDeleteCategory={deleteCategory}
      onDismissCategories={closeCategories}
      // A failed write's error stays on the page that tried it, not on the next one.
      onCategoryPageChange={() => {
        if (!categoryAttemptedNow.current) return;
        c.errorShown();
        setCategoryAttempted(false);
      }}
      budgetEditor={budgetEditor}
      onOpenBudget={openBudgetEditor}
      onBudgetDraft={(draft) => setBudgetEditor((b) => b && { ...b, draft })}
      onSaveBudget={saveBudget}
      onTurnOffBudget={(currency) => data && turnOffBudget(currency, data.value.month)}
      onDismissBudget={() => closeBudget(budgetAttempted)}
      // Sheets never stack: the categories sheet takes the budget editor's place (plan 2 deviation 4).
      onBudgetManageCategories={() => {
        closeBudget(budgetAttempted);
        setCategoryAttempted(false);
        setManaging(true);
      }}
      view={view}
      // Arriving on Assets or Funds closes the income sheet: sheets never stack, and it belongs to Spending.
      onView={(v) => {
        if (v !== "spending") closeIncome();
        setView(v);
      }}
      assets={assets}
      assetsRefreshing={assetsData?.refreshing === true}
      onRefreshAssets={() => a.refresh()}
      onSelectAssetsCurrency={(code) => a.selectCurrency(code)}
      onOpenAccount={openAccountSheet}
      accountEditor={accountEditor}
      onAccountDraft={(draft) => setAccountEditor((x) => x && { ...x, draft })}
      onSaveAccount={saveAccount}
      onDeleteAccount={removeAccount}
      onDismissAccount={() => closeAccount(accountAttempted)}
      doneOpen={doneOpen}
      onToggleDone={() => setDoneOpen((d) => !d)}
      onOpenLoan={openLoanSheet}
      onRepay={repay}
      loanEditor={loanEditor}
      onLoanDraft={(draft) => setLoanEditor((x) => x && { ...x, draft })}
      onSaveLoan={saveLoan}
      onDeleteLoan={removeLoan}
      onDismissLoan={() => closeLoan(loanAttempted)}
      funds={funds}
      fundsRefreshing={fundsData?.refreshing === true}
      onRefreshFunds={() => f.refresh()}
      reachedOpen={reachedOpen}
      onToggleReached={() => setReachedOpen((r) => !r)}
      onOpenGoal={(goal) => (goal ? openLoadedGoal(goal) : openGoalSheet(null))}
      onAddTet={tetStart && (() => openGoalSheet(null, tetStart))}
      goalEditor={goalEditor}
      onGoalDraft={(draft) => setGoalEditor((x) => x && { ...x, draft })}
      onSaveGoal={saveGoal}
      onDeleteGoal={removeGoal}
      onDismissGoal={() => closeGoal(goalAttempted)}
      incomeEditor={incomeEditor}
      onOpenIncome={(income) => (income ? openLoadedIncome(income) : openIncomeSheet(null))}
      onIncomeDraft={(draft) => setIncomeEditor((x) => x && { ...x, draft })}
      onSaveIncome={saveIncome}
      onDeleteIncome={removeIncome}
      onDismissIncome={closeIncome}
      monthStart={monthStart}
      onMonthStart={openMonthStart}
      onMonthStartSelect={(day) => setMonthStart((x) => x && { ...x, selected: day })}
      onSaveMonthStart={saveStartDay}
      onDismissMonthStart={closeMonthStart}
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
 * @param managing whether the categories sheet is up, and `categoryAttempted` whether it tried a write: only then
 *   is the standing error its own.
 * @param onCreateCategory creates a category from the categories sheet; `onAddCategory` from the editor's inline row.
 * @param onDeleteCategory hands what DELETE returned to the route's Undo.
 * @param budgetEditor the budget editor's state; null until the first open.
 * @param onOpenBudget a currency's budget editor: the ring's card, or "Set a budget".
 * @param onTurnOffBudget turns the currency's budget off from the month on screen; the route offers Undo.
 * @param onBudgetManageCategories swaps the budget editor for the categories sheet.
 * @param view which view shows; `onView` is the switch.
 * @param assets the Assets view's state, from its own controller.
 * @param onOpenAccount an account to edit, or null for a new one of `kind`.
 * @param accountEditor the account sheet's state; null until the first open.
 * @param doneOpen whether "Done (N)" shows the settled loans; `onToggleDone` opens and closes it.
 * @param onOpenLoan a loan to edit, or null for a new one.
 * @param onRepay the one-tap Repaid; the route offers Undo.
 * @param loanEditor the loan sheet's state; null until the first open.
 * @param funds the Funds view's state, from its own controller.
 * @param reachedOpen whether "Reached (N)" shows the reached funds; `onToggleReached` opens and closes it.
 * @param onOpenGoal a goal to edit, or null for a new one.
 * @param onAddTet the empty state's "🧧 Tết"; null after the table's last date.
 * @param goalEditor the goal sheet's state; null until the first open.
 * @param incomeEditor the income sheet's state; null until the first open.
 * @param onOpenIncome an income to edit, or null for a new one.
 * @param monthStart the month-start sheet's state; null until the first open. `onMonthStart` opens it, from the month's
 *   foot, the budget editor or the range label.
 */
export function ExpensesScreen({
  state, refreshing, today, editor, managing, categoryAttempted,
  onRefresh, onPreviousMonth, onNextMonth, onSelectCurrency, onOpen, onDraft, onSave, onDelete, onDismissEditor,
  onAddCategory, onManage, onCreateCategory, onUpdateCategory, onDeleteCategory, onDismissCategories, onCategoryPageChange,
  budgetEditor, onOpenBudget, onBudgetDraft, onSaveBudget, onTurnOffBudget, onDismissBudget, onBudgetManageCategories,
  view, onView, assets, assetsRefreshing, onRefreshAssets, onSelectAssetsCurrency, onOpenAccount, accountEditor, onAccountDraft,
  onSaveAccount, onDeleteAccount, onDismissAccount, doneOpen, onToggleDone, onOpenLoan, onRepay, loanEditor, onLoanDraft, onSaveLoan,
  onDeleteLoan, onDismissLoan, funds, fundsRefreshing, onRefreshFunds, reachedOpen, onToggleReached, onOpenGoal, onAddTet, goalEditor,
  onGoalDraft, onSaveGoal, onDeleteGoal, onDismissGoal, incomeEditor, onOpenIncome, onIncomeDraft, onSaveIncome, onDeleteIncome,
  onDismissIncome, monthStart, onMonthStart, onMonthStartSelect, onSaveMonthStart, onDismissMonthStart,
}: {
  state: ScreenState<ExpensesContent>;
  refreshing: boolean;
  today: string;
  editor: ExpenseEditor | null;
  managing: boolean;
  categoryAttempted: boolean;
  onRefresh(): void;
  onPreviousMonth(): void;
  onNextMonth(): void;
  onSelectCurrency(code: string): void;
  onOpen(expense: Expense | null): void;
  onDraft(draft: ExpenseDraft): void;
  onSave(): void;
  onDelete(expense: Expense): void;
  onDismissEditor(): void;
  onAddCategory(input: CategoryIn, onCreated: () => void): void;
  onManage(): void;
  onCreateCategory(input: CategoryIn, done: () => void): void;
  onUpdateCategory(key: string, input: CategoryIn, done: () => void): void;
  onDeleteCategory(category: CategoryOut): void;
  onDismissCategories(): void;
  onCategoryPageChange(): void;
  budgetEditor: BudgetEditor | null;
  onOpenBudget(currency: string): void;
  onBudgetDraft(draft: BudgetDraft): void;
  onSaveBudget(): void;
  onTurnOffBudget(currency: string): void;
  onDismissBudget(): void;
  onBudgetManageCategories(): void;
  view: ExpensesView;
  onView(v: ExpensesView): void;
  assets: ScreenState<AssetsOut>;
  assetsRefreshing: boolean;
  onRefreshAssets(): void;
  onSelectAssetsCurrency(code: string): void;
  onOpenAccount(account: AccountOut | null, kind?: string): void;
  accountEditor: AccountEditor | null;
  onAccountDraft(draft: AccountDraft): void;
  onSaveAccount(): void;
  onDeleteAccount(id: string): void;
  onDismissAccount(): void;
  doneOpen: boolean;
  onToggleDone(): void;
  onOpenLoan(loan: LoanOut | null): void;
  onRepay(loan: LoanOut): void;
  loanEditor: LoanEditor | null;
  onLoanDraft(draft: LoanDraft): void;
  onSaveLoan(): void;
  onDeleteLoan(id: string): void;
  onDismissLoan(): void;
  funds: ScreenState<GoalsOut>;
  fundsRefreshing: boolean;
  onRefreshFunds(): void;
  reachedOpen: boolean;
  onToggleReached(): void;
  onOpenGoal(goal: GoalOut | null): void;
  onAddTet: (() => void) | null;
  goalEditor: GoalEditor | null;
  onGoalDraft(draft: GoalDraft): void;
  onSaveGoal(): void;
  onDeleteGoal(id: string): void;
  onDismissGoal(): void;
  incomeEditor: IncomeEditor | null;
  onOpenIncome(income: IncomeOut | null): void;
  onIncomeDraft(draft: IncomeDraft): void;
  onSaveIncome(): void;
  onDeleteIncome(id: string): void;
  onDismissIncome(): void;
  monthStart: MonthStartEditor | null;
  onMonthStart(): void;
  onMonthStartSelect(day: number): void;
  onSaveMonthStart(): void;
  onDismissMonthStart(): void;
}) {
  const translator = useT();
  const { t } = translator;
  const data = state.kind === "data" ? state : null;
  const error: UserMessage | null = data?.error ?? null;
  // Only an expense still in the loaded month can be deleted and put back.
  const editing = editor && editor.target !== NEW_EXPENSE ? data?.value.items.find((e) => e.id === editor.target) : undefined;
  // Only an income still in the loaded month can be deleted and put back.
  const incomeEditing = incomeEditor && incomeEditor.target !== NEW_INCOME
    ? data?.value.incomes.find((i) => i.id === incomeEditor.target)
    : undefined;
  // The budget as the month has it now; the one the editor opened on only while it slides out after a reload dropped it.
  const budget = budgetEditor && (data?.value.budgets.find((b) => b.currency === budgetEditor.currency) ?? budgetEditor.budget);
  const assetsData = assets.kind === "data" ? assets : null;
  const fundsData = funds.kind === "data" ? funds : null;
  return (
    <PluginScaffold
      accessory={
        // The accessory follows the view (plan 1 deviation 8): its label cross-fades, and only the new one is read.
        // Present from the start, enabled once its view has loaded.
        <div className="relative grid">
          <AnimatePresence mode="popLayout" initial={false}>
            <FadeSwap key={view}>
              {view === "spending" ? (
                <AccessoryButton icon="superin_ic_add_circle" label={t("expenses_add")} onClick={() => onOpen(null)} disabled={!data} />
              ) : view === "assets" ? (
                <AccessoryButton
                  icon="superin_ic_add_circle"
                  label={t("expenses_account_add")}
                  onClick={() => onOpenAccount(null)}
                  disabled={!assetsData}
                />
              ) : (
                <AccessoryButton icon="superin_ic_add_circle" label={t("expenses_goal_new")} onClick={() => onOpenGoal(null)} disabled={!fundsData} />
              )}
            </FadeSwap>
          </AnimatePresence>
        </div>
      }
    >
      {/* One list for the three views, as the Store's All | Installed (ExpensesScreen.kt, spec §4.6): the large title and the
          switch are fixed items that never move, and the switch changes only the items under them, which leave and
          arrive with itemMotion while the capsule glides. The pull refreshes the view on screen. */}
      <PullToRefresh
        refreshing={view === "spending" ? refreshing : view === "assets" ? assetsRefreshing : fundsRefreshing}
        onRefresh={view === "spending" ? onRefresh : view === "assets" ? onRefreshAssets : onRefreshFunds}
        className="flex-1"
      >
        <div className="relative flex flex-1 flex-col">
          <AnimatePresence initial={false} mode="popLayout">
            <ViewItem key="title">
              <LargeTitle companion="expenses">{t("expenses_title")}</LargeTitle>
            </ViewItem>
            {/* An item, so it scrolls away with the title (plan 1 deviation 8). */}
            <ViewItem key="switch" className="px-4 pb-2">
              <ViewSwitch view={view} onView={onView} />
            </ViewItem>
            {view === "spending"
              ? spendingItems({
                state, today, translator, onRetry: onRefresh, onPreviousMonth, onNextMonth, onSelectCurrency, onOpen, onManage,
                onOpenBudget, onOpenIncome, onMonthStart,
              })
              : view === "assets"
                ? assetsItems({
                  state: assets, t, today, doneOpen, onRetry: onRefreshAssets, onSelectCurrency: onSelectAssetsCurrency, onOpenAccount,
                  onAdd: (kind) => onOpenAccount(null, kind), onToggleDone, onOpenLoan, onRepay, onAddLoan: () => onOpenLoan(null),
                })
                : fundsItems({
                  state: funds, t, today, reachedOpen, onRetry: onRefreshFunds, onOpen: onOpenGoal, onAdd: () => onOpenGoal(null),
                  onAddTet, onToggleReached,
                })}
          </AnimatePresence>
        </div>
      </PullToRefresh>
      {editor && (
        // Keyed by expense, as the goal sheet: another expense never inherits this one's state (ExpensesScreen.kt key(id)).
        <ExpenseEditorSheet
          key={editor.target}
          open={editor.open}
          editing={editor.target !== NEW_EXPENSE}
          draft={editor.draft}
          dirty={!sameDraft(editor.draft, editor.seed)}
          currencies={data ? currencies(data.value) : []}
          categories={data?.value.categories ?? []}
          funds={data?.value.funds ?? []}
          canAddCategory={data?.value.customCategories === true}
          onAddCategory={onAddCategory}
          today={today}
          // Only once Save, Delete or Add was tried in this editor: before that, a standing error is a refresh's.
          error={editor.attempted ? error : null}
          onDraft={onDraft}
          onSave={onSave}
          onDelete={editing ? () => onDelete(editing) : null}
          onDismiss={onDismissEditor}
        />
      )}
      {incomeEditor && (
        // Keyed by income: another income never inherits this one's state.
        <IncomeSheet
          key={incomeEditor.target}
          open={incomeEditor.open}
          editing={incomeEditor.target !== NEW_INCOME}
          draft={incomeEditor.draft}
          dirty={!sameIncomeDraft(incomeEditor.draft, incomeEditor.seed)}
          currencies={data ? currencies(data.value) : []}
          today={today}
          // Only once Save or Delete was tried in this sheet: before that, a standing error is a refresh's.
          error={incomeEditor.attempted ? error : null}
          onDraft={onIncomeDraft}
          onSave={onSaveIncome}
          onDelete={incomeEditing ? () => onDeleteIncome(incomeEditing.id) : null}
          onDismiss={onDismissIncome}
        />
      )}
      {/* Mounted once a month stands, and kept while closed, so it slides out still showing its page. */}
      {data && (
        <CategoriesSheet
          open={managing}
          categories={data.value.categories}
          canAdd={data.value.customCategories}
          error={categoryAttempted ? error : null}
          onCreate={onCreateCategory}
          onUpdate={onUpdateCategory}
          onDelete={onDeleteCategory}
          onDismiss={onDismissCategories}
          onPageChange={onCategoryPageChange}
          budgetActive={data.value.budgets.some((b) => b.active)}
        />
      )}
      {data && budgetEditor && budget && (
        <BudgetEditorSheet
          open={budgetEditor.open}
          currency={budgetEditor.currency}
          month={data.value.month}
          startDay={data.value.startDay}
          fromDay={data.value.fromDay}
          today={today}
          budget={budget}
          categories={data.value.categories}
          draft={budgetEditor.draft}
          onDraft={onBudgetDraft}
          dirty={!sameLimits(budgetEditor.draft, budgetEditor.seed)}
          // Only once Save or Turn off was tried in this editor: before that, a standing error is a refresh's.
          error={budgetEditor.attempted ? error : null}
          onSave={onSaveBudget}
          onTurnOff={budget.active ? () => onTurnOffBudget(budgetEditor.currency) : null}
          onManageCategories={onBudgetManageCategories}
          onMonthStart={onMonthStart}
          onDismiss={onDismissBudget}
        />
      )}
      {data && monthStart && (
        <MonthStartSheet
          open={monthStart.open}
          current={monthStart.current}
          selected={monthStart.selected}
          pending={monthStart.pending}
          today={today}
          // Only once Save was tried in this sheet: before that, a standing error is a refresh's.
          error={monthStart.attempted ? error : null}
          onSelect={onMonthStartSelect}
          onSave={onSaveMonthStart}
          onDismiss={onDismissMonthStart}
        />
      )}
      {accountEditor && (
        <AccountSheet
          open={accountEditor.open}
          editing={accountEditor.target !== NEW_ACCOUNT}
          draft={accountEditor.draft}
          dirty={!sameAccountDraft(accountEditor.draft, accountEditor.seed)}
          // The Assets view's currencies, then the Spending view's: a new account is most likely in one of them.
          currencies={[...(assetsData?.value.currencies ?? []), ...(data ? currencies(data.value) : [])]}
          today={today}
          focusBalance={accountEditor.focusBalance}
          // Only once Save or Delete was tried in this sheet: before that, a standing error is a refresh's.
          error={accountEditor.attempted ? assetsData?.error ?? null : null}
          onDraft={onAccountDraft}
          onSave={onSaveAccount}
          onDelete={accountEditor.target !== NEW_ACCOUNT ? () => onDeleteAccount(accountEditor.target) : null}
          deleteName={accountEditor.seed.name}
          onDismiss={onDismissAccount}
        />
      )}
      {loanEditor && (
        <LoanSheet
          open={loanEditor.open}
          editing={loanEditor.target !== NEW_LOAN}
          draft={loanEditor.draft}
          dirty={!sameLoanDraft(loanEditor.draft, loanEditor.seed)}
          // The Assets view's currencies, then the Spending view's, as the account sheet offers them.
          currencies={[...(assetsData?.value.currencies ?? []), ...(data ? currencies(data.value) : [])]}
          people={assetsData?.value.people ?? []}
          today={today}
          // Only once Save or Delete was tried in this sheet: before that, a standing error is a refresh's.
          error={loanEditor.attempted ? assetsData?.error ?? null : null}
          onDraft={onLoanDraft}
          onSave={onSaveLoan}
          onDelete={loanEditor.target !== NEW_LOAN ? () => onDeleteLoan(loanEditor.target) : null}
          deleteName={loanEditor.seed.person}
          onDismiss={onDismissLoan}
        />
      )}
      {goalEditor && (
        // Keyed by goal: another goal's sheet never inherits this one's rows, delete prompt or picked account.
        <GoalSheet
          key={goalEditor.target}
          open={goalEditor.open}
          editing={goalEditor.target !== NEW_GOAL}
          draft={goalEditor.draft}
          dirty={!sameGoalDraft(goalEditor.draft, goalEditor.seed)}
          accounts={fundsData?.value.accounts ?? []}
          // The funds' currencies, then the Spending view's, as the loan sheet offers them.
          currencies={[...(fundsData?.value.goals.map((g) => g.currency) ?? []), ...(data ? currencies(data.value) : [])]}
          today={today}
          // Only once Save or Delete was tried in this sheet: before that, a standing error is a refresh's.
          error={goalEditor.attempted ? fundsData?.error ?? null : null}
          onDraft={onGoalDraft}
          onSave={onSaveGoal}
          onDelete={goalEditor.target !== NEW_GOAL ? () => onDeleteGoal(goalEditor.target) : null}
          deleteName={goalEditor.seed.name}
          spent={spentShown(fundsData?.value.goals.find((g) => g.id === goalEditor.target))}
          onDismiss={onDismissGoal}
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

/**
 * The Spending view (ExpensesScreen.kt spendingItems) under the large title and the switch: the first load's skeleton or
 * its retry, else the month capsule, then the empty state, or the summary and the days as inset groups, and last the way
 * into the categories sheet. Each item is a keyed ViewItem for the list's AnimatePresence; no key is an Assets one, so
 * a switch is one set of items leaving and another arriving.
 */
function spendingItems({
  state, today, translator, onRetry, onPreviousMonth, onNextMonth, onSelectCurrency, onOpen, onManage, onOpenBudget, onOpenIncome,
  onMonthStart,
}: {
  state: ScreenState<ExpensesContent>;
  today: string;
  translator: Translator;
  onRetry(): void;
  onPreviousMonth(): void;
  onNextMonth(): void;
  onSelectCurrency(code: string): void;
  onOpen(expense: Expense): void;
  onManage(): void;
  onOpenBudget(currency: string): void;
  onOpenIncome(income: IncomeOut | null): void;
  onMonthStart(): void;
}): ReactNode[] {
  const { t } = translator;
  if (state.kind !== "data") {
    // The skeleton, or the retry centred in the spare height; ScreenContent cross-fades the two.
    return [
      <ViewItem key="spending-state" className="flex flex-1 flex-col">
        <ScreenContent state={state} onRetry={onRetry} inlineError={false}>{() => null}</ScreenContent>
      </ViewItem>,
    ];
  }
  const content = state.value;
  // Empty only with nothing to show at all: a month with a budget or an income, or last month's spending to suggest a budget from, keeps
  // its summary even before its first expense.
  const empty = content.items.length === 0 && content.budgets.length === 0 && (content.incomes ?? []).length === 0;
  const card = monthCardOf(content);
  // The user's month as its days when it starts after the 1st (pay-period spec §5.2), a button into the month-start
  // sheet; else the month's name, as before.
  const label = switcherLabel(content, today, translator.locale);
  return [
    // There on an empty month too: one the user can step back from.
    <ViewItem key="month" className="px-4">
      <MonthSwitcher
        month={content.month}
        canGoNext={canGoNext(content)}
        onPrevious={onPreviousMonth}
        onNext={onNextMonth}
        label={label}
        onLabelClick={label === null ? null : onMonthStart}
        labelDescription={label === null ? undefined : t("expenses_month_start_label_cd", label)}
      />
    </ViewItem>,
    ...(empty
      ? [
        // Centred in the spare height, and inside the pull, as the shell's empty states are.
        <ViewItem key="empty" className="flex flex-1 flex-col justify-center">
          <IllustratedState pose="expenses" title={t("expenses_empty_title")} body={t("expenses_empty_body")} />
        </ViewItem>,
      ]
      : [
        <ViewItem key="summary" className="px-4 pt-3">
          <MonthSummary content={content} onSelectCurrency={onSelectCurrency} onOpenBudget={onOpenBudget} />
        </ViewItem>,
        // Ruling 1: between the hero and By category, its own item so it comes and goes with item motion (spec §4.1);
        // none from an older server or for a month with no currency (ruling 4).
        ...(card !== null && content.selectedCurrency !== null
          ? [
            <ViewItem key="month-card" className="px-4">
              <MonthCard state={card} currency={content.selectedCurrency} onAddIncome={() => onOpenIncome(null)} />
            </ViewItem>,
          ]
          : []),
        <ViewItem key="by-category" className="px-4">
          <CategoryBreakdown content={content} />
        </ViewItem>,
      ]),
    // A day is never an ObjectId, an `income-` key or one of the keys above, so the keys cannot collide.
    ...(empty ? [] : dayRowsOf(content)).map(([day, rows]) => (
      <ViewItem key={day}>
        <SectionHeader>{dayLabel(day, today, translator)}</SectionHeader>
        <InsetGroup className="relative">
          <AnimatePresence initial={false} mode="popLayout">
            {rows.map((row, i) => (
              <motion.div key={row.key} {...itemMotion}>
                {row.kind === "income" ? (
                  <IncomeRow income={row.income} separator={i > 0} onOpen={() => onOpenIncome(row.income)} />
                ) : (
                  <ExpenseRow expense={row.expense} categories={content.categories} separator={i > 0} onOpen={() => onOpen(row.expense)} />
                )}
              </motion.div>
            ))}
          </AnimatePresence>
        </InsetGroup>
      </ViewItem>
    )),
    // Last, after the days or the empty state: the way into the categories sheet (spec §1.5), then the month-start
    // sheet's (pay-period spec §5.3), found without budgeting.
    <ViewItem key="manage" className={empty ? "py-2" : "pt-8 pb-4"}>
      <InsetGroup>
        <InsetRow title={t("expenses_categories_manage")} chevron onClick={onManage} />
        <MonthStartRow startDay={content.startDay} separator onClick={onMonthStart} />
      </InsetGroup>
    </ViewItem>,
  ];
}

/**
 * The currency chips, then the hero (ExpensesScreen.kt MonthSummary): the ring and the budget bars with an active
 * budget (spec §3.1), else the total, the comparison line and "Set a budget". "By category" is its own item under the
 * month card (ruling 1).
 */
function MonthSummary({ content, onSelectCurrency, onOpenBudget }: {
  content: ExpensesContent;
  onSelectCurrency(code: string): void;
  onOpenBudget(currency: string): void;
}) {
  const codes = currencies(content);
  const budget = selectedBudget(content);
  // A month with a budget but no spending yet still has a hero: its total is 0.
  const total = selectedTotal(content) ?? (budget ? { currency: budget.currency, total: "0", by_category: [] } : null);
  const active = budget?.active ? budget : null;
  return (
    // No gap: a hidden piece must leave none, so each piece carries its own spacing.
    <div className="flex flex-col">
      <CurrencyChips codes={codes} selected={content.selectedCurrency} onSelect={onSelectCurrency} />
      {/* Swaps the two heroes with a cross-fade, the height gliding between them; within one, the ring and the bars ease
          to new numbers. The outgoing hero only fades, so one is read aloud. */}
      {total && (
        <GlideHeight>
          <AnimatePresence mode="popLayout" initial={false}>
            {active ? (
              <FadeSwap key="budget">
                <BudgetHero
                  budget={active}
                  isCurrentMonth={isCurrentMonth(content)}
                  categories={content.categories}
                  onOpen={() => onOpenBudget(active.currency)}
                />
              </FadeSwap>
            ) : (
              <FadeSwap key="total">
                <TotalHero content={content} total={total} offer={budget} onOpenBudget={onOpenBudget} />
              </FadeSwap>
            )}
          </AnimatePresence>
        </GlideHeight>
      )}
    </div>
  );
}

/**
 * Today's hero (ExpensesScreen.kt TotalHero, spec §3.1, no active budget): the total, the comparison line, and "Set a
 * budget" when `offer` (inactive) offers one.
 */
function TotalHero({ content, total, offer, onOpenBudget }: {
  content: ExpensesContent;
  total: CurrencyTotal;
  offer: CurrencyBudget | null;
  onOpenBudget(currency: string): void;
}) {
  const { t, locale } = useT();
  // False once the hero swap starts to fade this one out.
  const present = useIsPresent();
  const previous = previousTotal(content);
  const current = formatMoney(total.total, total.currency, locale);
  const difference = previous && comparisonOf(total.total, previous.total);
  const comparison = difference
    ? t(
      difference.down ? "expenses_vs_previous_down" : "expenses_vs_previous_up",
      formatMoney(difference.amount, total.currency, locale),
      monthInSentence(addMonths(content.month, -1), locale),
    )
    : null;
  return (
    // No gap: a hidden piece must leave none, so each piece carries its own spacing.
    <div className="flex flex-col">
      {/* A currency switch cross-fades the total; the outgoing figure only fades, so one total is spoken. */}
      <div className="relative grid">
        <AnimatePresence mode="popLayout" initial={false}>
          <FadeSwap key={current} className="text-display-small text-label">
            {current}
          </FadeSwap>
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
      {/* Opens the editor on last month's spending; only for a currency the server can budget. An outgoing total hero
          offers nothing while the ring fades in (ExpensesScreen.kt MonthSummary). */}
      <AnimatedRow shown={present && offer !== null && !offer.active} className="pt-3">
        {offer && (
          // A 40px tonal pill inside a 48px target, as Material's FilledTonalButton in its touch box.
          <button type="button" onClick={() => onOpenBudget(offer.currency)} className="flex min-h-12 w-fit items-center">
            <span className="flex h-10 items-center rounded-md bg-tint-soft px-5 text-label-large text-tint">{t("expenses_budget_set")}</span>
          </button>
        )}
      </AnimatedRow>
    </div>
  );
}

/**
 * "By category" for the ring's currency (ExpensesScreen.kt CategoryBreakdown, ruling 1): the budget's bars with an
 * active budget, else one bar per category with spending. Its own item, under the month card; the two cross-fade as
 * the heroes do, the height gliding.
 */
function CategoryBreakdown({ content }: { content: ExpensesContent }) {
  const budget = selectedBudget(content);
  const active = budget?.active ? budget : null;
  const total = selectedTotal(content);
  return (
    <GlideHeight>
      <AnimatePresence mode="popLayout" initial={false}>
        {active ? (
          <FadeSwap key="budget">
            <BudgetCategoryCard budget={active} categories={content.categories} />
          </FadeSwap>
        ) : (
          <FadeSwap key="total">
            <AnimatedRow shown={total !== null && total.by_category.length > 0} className="pt-4 pb-2">
              {total && <CategoryCard total={total} categories={content.categories} />}
            </AnimatedRow>
          </FadeSwap>
        )}
      </AnimatePresence>
    </GlideHeight>
  );
}

/** One row per category with spending, largest first as the server sorts them, each with an amount / max bar. */
function CategoryCard({ total, categories }: { total: CurrencyTotal; categories: readonly CategoryOut[] }) {
  const { t, locale } = useT();
  // A layout fraction, not money: the one place a float is right. No limit to measure against without a budget.
  const max = Math.max(...total.by_category.map((c) => Number(c.total)));
  return (
    <RaisedCard className="flex flex-col gap-3 p-4">
      <h2 className="text-title-small text-label">{t("expenses_by_category")}</h2>
      <AnimatePresence initial={false} mode="popLayout">
        {total.by_category.map((row) => (
          // By the key, never the look: two keys can read alike (a deleted one reads as Other).
          <motion.div key={row.category} {...itemMotion}>
            <CategoryBarRow
              look={lookOf(row.category, categories, t)}
              trailing={formatMoney(row.total, total.currency, locale)}
              fraction={max > 0 ? Number(row.total) / max : 0}
              tone="normal"
            />
          </motion.div>
        ))}
      </AnimatePresence>
    </RaisedCard>
  );
}

/** One expense, a row of its day's inset group: the whole row opens the editor, this screen's route to editing and deleting. */
function ExpenseRow({ expense, categories, separator, onOpen }: {
  expense: Expense;
  categories: readonly CategoryOut[];
  separator: boolean;
  onOpen(): void;
}) {
  const { t, locale } = useT();
  const look = lookOf(expense.category, categories, t);
  // The fund's name, or "from a fund" once its goal is gone (ExpensesScreen.kt fundMark).
  const mark = expense.fund == null ? null
    : expense.fund_name != null ? t("expenses_from_fund", expense.fund_name) : t("expenses_from_a_fund");
  return (
    <div className="relative">
      {separator && <Separator indent={TEXT_INDENT} />}
      <button
        type="button"
        onClick={onOpen}
        className="flex min-h-12 w-full flex-wrap items-center gap-x-3 gap-y-1 px-4 py-2 text-start transition-colors duration-200 active:bg-hairline"
      >
        {/* Decorative: the category's name is the row's second line. */}
        <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-md bg-tint-soft text-tint">
          <CategoryGlyph look={look} />
        </span>
        <span className="flex min-w-0 flex-[1_1_6em] flex-col">
          <span className="line-clamp-2 text-title-small text-label">{expense.title}</span>
          <span className="truncate text-body-medium text-label2">{look.label}</span>
          {/* Paid from a fund (spec §4.5, ruling 14): its own line, opening and closing as a reload changes it. */}
          <AnimatedRow shown={mark !== null}>
            {mark !== null && <span className="block truncate text-body-small text-tint">{mark}</span>}
          </AnimatedRow>
        </span>
        <span className="ms-auto max-w-full text-end text-title-small text-label">{formatMoney(expense.amount, expense.currency, locale)}</span>
      </button>
    </div>
  );
}

/**
 * One income (ExpensesScreen.kt IncomeRow, spec §4.3): the income glyph in the category tile's place, the title, and
 * "+₫X" in the tint (ruling 2). No category pill. The whole row opens the income sheet.
 */
function IncomeRow({ income, separator, onOpen }: { income: IncomeOut; separator: boolean; onOpen(): void }) {
  const { locale } = useT();
  return (
    <div className="relative">
      {separator && <Separator indent={TEXT_INDENT} />}
      <button
        type="button"
        onClick={onOpen}
        className="flex min-h-12 w-full flex-wrap items-center gap-x-3 gap-y-1 px-4 py-2 text-start transition-colors duration-200 active:bg-hairline"
      >
        {/* Decorative: the "+" amount says it is money in. */}
        <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-md bg-tint-soft text-title-medium">
          {INCOME_GLYPH}
        </span>
        <span className="min-w-0 flex-[1_1_6em] line-clamp-2 text-title-small text-label">{income.title}</span>
        <span className="ms-auto max-w-full text-end text-title-small text-tint">{incomeAmountText(income.amount, income.currency, locale)}</span>
      </button>
    </div>
  );
}
