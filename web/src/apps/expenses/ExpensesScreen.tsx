"use client";
import { useEffect, useEffectEvent, useRef, useState, type ReactNode, type Ref } from "react";
import { AnimatePresence, motion, useIsPresent } from "motion/react";
import type { PlatformContext } from "@/platform/AppEntry";
import { addMonths, dayOrNull, deviceTimeZone, formatDate, monthOf, ymdIn } from "@/platform/dates";
import { useT, type Translator } from "@/platform/i18n";
import { useControllerState, usePluginController } from "@/platform/PluginController";
import type { ScreenState } from "@/platform/screenState";
import { AnimatedRow } from "@/platform/ui/AnimatedRow";
import { FadeSwap } from "@/platform/ui/FadeSwap";
import { GlideHeight } from "@/platform/ui/GlideHeight";
import { IllustratedState } from "@/platform/ui/IllustratedState";
import { InsetGroup, InsetRow, RaisedCard, Separator } from "@/platform/ui/InsetGroup";
import { LargeTitle } from "@/platform/ui/LargeTitle";
import { fast, itemMotion, medium } from "@/platform/ui/motion";
import { MonthSwitcher } from "@/platform/ui/MonthSwitcher";
import { AccessoryButton, PluginScaffold } from "@/platform/ui/PluginScaffold";
import { PullToRefresh } from "@/platform/ui/PullToRefresh";
import { ScreenContent } from "@/platform/ui/ScreenContent";
import { SectionHeader } from "@/platform/ui/SectionHeader";
import { useErrorSnackbar, useSnackbar } from "@/platform/ui/Snackbar";
import type { UserMessage } from "@/platform/userMessage";
import { AccountSheet } from "./AccountSheet";
import { AssetsController } from "./AssetsController";
import { AssetsPane, CurrencyChips, ViewSwitch, type ExpensesView } from "./AssetsView";
import { BudgetEditorSheet } from "./BudgetEditorSheet";
import { BudgetCategoryCard, BudgetHero, CategoryBarRow } from "./BudgetViews";
import { CategoriesSheet, CategoryGlyph } from "./CategoriesSheet";
import {
  createExpensesApi, type AccountOut, type AssetsOut, type BudgetIn, type CategoryDeleted, type CategoryIn, type CategoryOut,
  type CurrencyBudget, type CurrencyTotal, type Expense,
} from "./expensesApi";
import {
  canGoNext, currencies, ExpensesController, isCurrentMonth, previousTotal, selectedBudget, selectedTotal, type ExpensesContent,
} from "./ExpensesController";
import { ExpenseEditorSheet } from "./ExpenseEditorSheet";
import {
  ASSET, accountBalanceChanged, accountDetailsChanged, accountDraftNew, accountDraftOf, accountDraftToBalance, accountDraftToEdit,
  accountDraftToInput, accountDraftValid, accountDraftWithDetailsOf, assetsTargetOf, newAccountCurrency, type AccountDraft,
  budgetDraftOf, budgetDraftToLimits, budgetDraftValid, categoryDeletedText, comparisonOf, draftOf, draftToInputOrNull, draftToUpdate,
  draftValid, formatMoney, lookOf, monthInSentence, newExpenseCurrency, newExpenseDay, OTHER_KEY, relativeDay, type BudgetDraft, type ExpenseDraft,
} from "./expensesLogic";

/** The editor's target while adding: a stored id is a Mongo ObjectId, never empty (ExpensesScreen.kt NEW_EXPENSE). */
const NEW_EXPENSE = "";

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

/** The segment swap (ExpensesScreen.kt, spec §4.6): the new view slides a sixth of the width in from its side, fading. */
const SWAP = {
  enter: (side: number) => ({ x: `${side * 16.67}%`, opacity: 0 }),
  center: { x: 0, opacity: 1, transition: { x: medium, opacity: fast } },
  exit: (side: number) => ({ x: `${-side * 16.67}%`, opacity: 0, transition: { x: medium, opacity: fast } }),
};

/** One view of the swap: the outgoing one only fades on screen and is hidden from assistive tech. `ref` is popLayout's. */
function SwapPane({ side, children, ref }: { side: number; children: ReactNode; ref?: Ref<HTMLDivElement> }) {
  const present = useIsPresent();
  return (
    <motion.div
      ref={ref}
      custom={side}
      variants={SWAP}
      initial="enter"
      animate="center"
      exit="exit"
      aria-hidden={present ? undefined : true}
      className="flex flex-1 flex-col"
    >
      {children}
    </motion.div>
  );
}

/**
 * Expenses' integration half (ExpensesScreen.kt ExpensesRoute, ExpensesAppEntry.kt Content): the controller's state
 * in, its methods out, so ExpensesScreen stays a pure function of its props. It owns what is not the controller's:
 * the editor, the categories sheet, the budget editor and the Undo snackbar a delete offers. `params.spentOn` and
 * `params.expenseId` are Expenses' own keys, set by its chat card (apps/expenses/service/tools.py `_card`): that month
 * is shown once, then that expense's editor opens once it is in the loaded month. `params.openBudget` is set by the
 * budget card (`_budget_card`): that currency's budget editor opens once it is in the loaded month's budgets.
 */
export function ExpensesRoute({ platform, params }: { platform: PlatformContext; params: Record<string, string> }) {
  // A card's Edit lands here with the expense's day: the controller opens on its month.
  const c = usePluginController(() => {
    const day = dayOrNull(params.spentOn);
    return new ExpensesController(createExpensesApi(platform.http), undefined, day === null ? undefined : monthOf(day));
  });
  const state = useControllerState(c);
  const translator = useT();
  const { t, locale } = translator;
  const snackbar = useSnackbar();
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
  const [view, setView] = useState<ExpensesView>(target ? "assets" : "spending");
  // The view loads when it shows (ExpensesScreen.kt LaunchedEffect(view)). Its first open asks for a card's currency
  // (none for a plain link: the server's first), else the Spending view's; a later one keeps the view's own.
  const onAssetsShown = useEffectEvent(() => a.open(target ? target.currency : (data?.value.selectedCurrency ?? null)));
  useEffect(() => {
    if (view === "assets") onAssetsShown();
  }, [view]);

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

  // Sheets never stack. Only state is set here, so a render may call it; the effects above forget a closed sheet's
  // attempt.
  function openAccountSheet(account: AccountOut | null, kind: string = ASSET) {
    setEditor((e) => e && { ...e, open: false });
    setManaging(false);
    setCategoryAttempted(false);
    setBudgetEditor((b) => b && { ...b, open: false });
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

  function openEditor(expense: Expense | null) {
    const seed: ExpenseDraft = expense
      ? draftOf(expense, categories)
      // The chip on screen; else, the server sending the month newest first, the newest expense's currency. The day
      // is in the month on screen: a past month's expense would otherwise land today, out of sight.
      : {
        amount: "", currency: newExpenseCurrency(data?.value.selectedCurrency ?? null, (items ?? []).map((e) => e.currency), locale),
        title: "", category: categories[0]?.key ?? OTHER_KEY, day: data ? newExpenseDay(data.value.month, today) : today,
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
    const month = data?.value;
    const budget = month?.budgets.find((b) => b.currency === currency);
    if (!month || !budget) return;
    // Sheets never stack: the budget editor replaces whichever one is open.
    if (editor?.open) close(editor.attempted);
    if (managing) closeCategories();
    if (accountOpen) closeAccount(accountAttempted);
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
    // Sheets never stack: a card's Edit replaces the categories sheet or the budget editor (an attempt's failure is
    // forgotten above).
    setManaging(false);
    setCategoryAttempted(false);
    if (budgetOpen) setBudgetEditor({ ...budgetEditor, open: false });
    openEditor(arrived);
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
    if (accountOpen) setAccountEditor({ ...accountEditor, open: false });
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

  // A sheet draws its own write's failure inline; a snackbar would sit behind its scrim, saying it twice.
  const inlineError = (editor?.open === true && editor.attempted) || (managing && categoryAttempted) || budgetAttempted;
  useErrorSnackbar({
    error: inlineError ? undefined : data?.error,
    reloadFailed: data?.reloadFailed === true,
    onRetry: () => c.refresh(),
    onErrorShown: () => c.errorShown(),
  });
  // The Assets view's failures share the one snackbar; one the account sheet tried shows inside the sheet instead.
  useErrorSnackbar({
    error: accountAttempted ? undefined : assetsData?.error,
    reloadFailed: assetsData?.reloadFailed === true,
    onRetry: () => a.refresh(),
    onErrorShown: () => a.errorShown(),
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
  // Deleting closes the sheet first, as deleting a category does; Undo restores exactly what DELETE returned, history
  // included.
  const removeAccount = (id: string) => {
    setAccountEditor((x) => x && { ...x, attempted: true });
    a.deleteAccount(id, (deleted) => {
      closeAccount(true);
      snackbar.show({ text: t("expenses_account_deleted"), action: { label: t("expenses_undo"), onClick: () => a.restoreAccount(deleted) }, long: true });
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
      onAddCategory={addCategory}
      managing={managing}
      categoryAttempted={categoryAttempted}
      onManage={() => {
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
      onView={setView}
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
 */
export function ExpensesScreen({
  state, refreshing, today, editor, managing, categoryAttempted,
  onRefresh, onPreviousMonth, onNextMonth, onSelectCurrency, onOpen, onDraft, onSave, onDelete, onDismissEditor,
  onAddCategory, onManage, onCreateCategory, onUpdateCategory, onDeleteCategory, onDismissCategories, onCategoryPageChange,
  budgetEditor, onOpenBudget, onBudgetDraft, onSaveBudget, onTurnOffBudget, onDismissBudget, onBudgetManageCategories,
  view, onView, assets, assetsRefreshing, onRefreshAssets, onSelectAssetsCurrency, onOpenAccount, accountEditor, onAccountDraft,
  onSaveAccount, onDeleteAccount, onDismissAccount,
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
}) {
  const { t } = useT();
  const data = state.kind === "data" ? state : null;
  const error: UserMessage | null = data?.error ?? null;
  // Only an expense still in the loaded month can be deleted and put back.
  const editing = editor && editor.target !== NEW_EXPENSE ? data?.value.items.find((e) => e.id === editor.target) : undefined;
  // The budget as the month has it now; the one the editor opened on only while it slides out after a reload dropped it.
  const budget = budgetEditor && (data?.value.budgets.find((b) => b.currency === budgetEditor.currency) ?? budgetEditor.budget);
  const assetsData = assets.kind === "data" ? assets : null;
  // Assets lies right of Spending, as the switch reads: it comes in from the right, Spending from the left.
  const side = view === "assets" ? 1 : -1;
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
              ) : (
                <AccessoryButton
                  icon="superin_ic_add_circle"
                  label={t("expenses_account_add")}
                  onClick={() => onOpenAccount(null)}
                  disabled={!assetsData}
                />
              )}
            </FadeSwap>
          </AnimatePresence>
        </div>
      }
    >
      <div className="relative flex flex-1 flex-col">
        <AnimatePresence mode="popLayout" initial={false} custom={side}>
          <SwapPane key={view} side={side}>
            {view === "spending" ? (
              // While the first month loads or fails, the title stands alone: the switch comes with the month.
              <ScreenContent state={state} onRetry={onRefresh} title={t("expenses_title")} inlineError={false}>
                {(content) => (
                  <PullToRefresh refreshing={refreshing} onRefresh={onRefresh} className="flex-1">
                    <ExpensesList
                      content={content}
                      today={today}
                      onView={onView}
                      onPreviousMonth={onPreviousMonth}
                      onNextMonth={onNextMonth}
                      onSelectCurrency={onSelectCurrency}
                      onOpen={onOpen}
                      onManage={onManage}
                      onOpenBudget={onOpenBudget}
                    />
                  </PullToRefresh>
                )}
              </ScreenContent>
            ) : (
              <AssetsPane
                state={assets}
                refreshing={assetsRefreshing}
                onView={onView}
                onRefresh={onRefreshAssets}
                onSelectCurrency={onSelectAssetsCurrency}
                onOpenAccount={onOpenAccount}
                onAdd={(kind) => onOpenAccount(null, kind)}
              />
            )}
          </SwapPane>
        </AnimatePresence>
      </div>
      {editor && (
        <ExpenseEditorSheet
          open={editor.open}
          editing={editor.target !== NEW_EXPENSE}
          draft={editor.draft}
          dirty={!sameDraft(editor.draft, editor.seed)}
          currencies={data ? currencies(data.value) : []}
          categories={data?.value.categories ?? []}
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
          budget={budget}
          categories={data.value.categories}
          previous={data.value.previousTotals.find((p) => p.currency === budgetEditor.currency) ?? null}
          draft={budgetEditor.draft}
          onDraft={onBudgetDraft}
          dirty={!sameLimits(budgetEditor.draft, budgetEditor.seed)}
          // Only once Save or Turn off was tried in this editor: before that, a standing error is a refresh's.
          error={budgetEditor.attempted ? error : null}
          onSave={onSaveBudget}
          onTurnOff={budget.active ? () => onTurnOffBudget(budgetEditor.currency) : null}
          onManageCategories={onBudgetManageCategories}
          onDismiss={onDismissBudget}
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
 * the days as inset groups, and last the way into the categories sheet. Every item moves with rowMotion.
 */
function ExpensesList({ content, today, onView, onPreviousMonth, onNextMonth, onSelectCurrency, onOpen, onManage, onOpenBudget }: {
  content: ExpensesContent;
  today: string;
  onView(v: ExpensesView): void;
  onPreviousMonth(): void;
  onNextMonth(): void;
  onSelectCurrency(code: string): void;
  onOpen(expense: Expense): void;
  onManage(): void;
  onOpenBudget(currency: string): void;
}) {
  const translator = useT();
  const { t } = translator;
  // Empty only with nothing to show at all: a month with a budget, or last month's spending to suggest one from, keeps
  // its summary even before its first expense.
  const empty = content.items.length === 0 && content.budgets.length === 0;
  return (
    <div className="relative flex flex-1 flex-col">
      <AnimatePresence initial={false} mode="popLayout">
        <motion.div key="title" {...itemMotion}>
          <LargeTitle>{t("expenses_title")}</LargeTitle>
        </motion.div>
        {/* An item, so it scrolls away with the title (plan 1 deviation 8). */}
        <motion.div key="switch" {...itemMotion} className="px-4">
          <ViewSwitch view="spending" onView={onView} />
        </motion.div>
        {/* There on an empty month too: one the user can step back from. */}
        <motion.div key="month" {...itemMotion} className="px-4">
          <MonthSwitcher month={content.month} canGoNext={canGoNext(content)} onPrevious={onPreviousMonth} onNext={onNextMonth} />
        </motion.div>
        {empty && (
          // Centred in the spare height, and inside the pull, as the shell's empty states are.
          <motion.div key="empty" {...itemMotion} className="flex flex-1 flex-col justify-center">
            <IllustratedState pose="rest" title={t("expenses_empty_title")} body={t("expenses_empty_body")} />
          </motion.div>
        )}
        {!empty && (
          <motion.div key="summary" {...itemMotion} className="px-4">
            <MonthSummary content={content} onSelectCurrency={onSelectCurrency} onOpenBudget={onOpenBudget} />
          </motion.div>
        )}
        {/* A day is never an ObjectId or one of the keys above, so the keys cannot collide. */}
        {!empty && daysOf(content).map(([day, rows]) => (
          <motion.div key={day} {...itemMotion}>
            <SectionHeader>{dayLabel(day, today, translator)}</SectionHeader>
            <InsetGroup className="relative">
              <AnimatePresence initial={false} mode="popLayout">
                {rows.map((row, i) => (
                  <motion.div key={row.id} {...itemMotion}>
                    <ExpenseRow expense={row} categories={content.categories} separator={i > 0} onOpen={() => onOpen(row)} />
                  </motion.div>
                ))}
              </AnimatePresence>
            </InsetGroup>
          </motion.div>
        ))}
        {/* Last, after the days or the empty state: the way into the categories sheet (spec §1.5). */}
        <motion.div key="manage" {...itemMotion} className="pt-8 pb-4">
          <InsetGroup>
            <InsetRow title={t("expenses_categories_manage")} chevron onClick={onManage} />
          </InsetGroup>
        </motion.div>
      </AnimatePresence>
    </div>
  );
}

/**
 * The currency chips, then the hero (ExpensesScreen.kt MonthSummary): the ring and the budget bars with an active
 * budget (spec §3.1), else the total, the comparison line, "Set a budget" and the category card.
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
                <BudgetCategoryCard budget={active} categories={content.categories} />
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
 * Today's hero (ExpensesScreen.kt TotalHero, spec §3.1, no active budget): the total, the comparison line, "Set a
 * budget" when `offer` (inactive) offers one, and the category card.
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
            <span className="flex h-10 items-center rounded-full bg-tint-soft px-5 text-label-large text-tint">{t("expenses_budget_set")}</span>
          </button>
        )}
      </AnimatedRow>
      <AnimatedRow shown={total.by_category.length > 0} className="pt-4 pb-2">
        <CategoryCard total={total} categories={content.categories} />
      </AnimatedRow>
    </div>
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
  return (
    <div className="relative">
      {separator && <Separator indent={TEXT_INDENT} />}
      <button
        type="button"
        onClick={onOpen}
        className="flex min-h-12 w-full items-center gap-3 px-4 py-2 text-start transition-colors duration-200 active:bg-hairline"
      >
        {/* Decorative: the category's name is the row's second line. */}
        <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-md bg-tint-soft text-tint">
          <CategoryGlyph look={look} />
        </span>
        <span className="flex min-w-0 flex-1 flex-col">
          <span className="truncate text-title-small text-label">{expense.title}</span>
          <span className="truncate text-body-medium text-label2">{look.label}</span>
        </span>
        <span className="shrink-0 text-title-small text-label">{formatMoney(expense.amount, expense.currency, locale)}</span>
      </button>
    </div>
  );
}
