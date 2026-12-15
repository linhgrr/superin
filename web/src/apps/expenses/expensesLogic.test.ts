import { describe, expect, test } from "vitest";
import type { components } from "@/generated/api";
import { deviceTimeZone, ymdIn } from "@/platform/dates";
import { makeTranslator, type Locale } from "@/platform/strings";
import type { AccountOut, CategoryOut, CurrencyBudget, Expense, GoalOut, IncomeOut, LoanOut, MonthFigures } from "./expensesApi";
import { dayRowsOf, monthCardOf, type ExpensesContent } from "./ExpensesController";
import {
  amountValid, accountBalanceChanged, accountDetailsChanged, accountDraftNew, accountDraftOf, accountDraftToBalance, accountDraftToEdit,
  accountDraftToInput, accountDraftValid, accountDraftWithDetailsOf, accountDraftWithKind, accountGlyph, ASSET_TYPES, assetAccounts,
  assetsTargetOf, countedAmount, DEBT_TYPES, debtAccounts, monthInSentence, netWorthCardOf, newAccountCurrency, parseBalance,
  signedMoney, sparkline, type AccountDraft,
  barTone, budgetCardOf, budgetDraftOf, budgetDraftToLimits, budgetDraftTotal, budgetDraftValid, categoryDeletedText, categoryPillText,
  DEFAULT_KEYS, comparisonOf, defaultCurrency, defaultIcon, defaultLabelKey, draftOf, draftToInput, draftToInputOrNull, draftToUpdate,
  draftValid, draftWithCurrency, fundsIn, spentShown, expenseCardOf, expensesNotification, expensesToolLabel, firstGrapheme, formatMoney, fractionOf, groupAmount, isPositive, limitLineOf, lookOf,
  currencyOptions, newExpenseCurrency, newExpenseDay, nextEmoji, overBy, parseLimit, relativeDay, ringFigureOf, suggestsAnything,
  type BudgetDraft, type ExpenseCard, type ExpenseDraft,
  BORROWED, dueState, foldName, initialOf, LENT, loanCardOf, loanDraftNew, loanDraftOf, loanDraftToInput, loanDraftValid,
  loanDueNotification, loanToInput, openLoans, overdueDays, parseLoanAmount, partlyRepaid, personSuggestions, repaidOf, repayAll,
  settledLoans, withoutRepayment, withRepayment, withRepaymentAdded, type LoanDraft,
  contributionSigned, fillOf, fundsTargetOf, goalCardFill, goalCardOf, goalDraftNew, goalDraftOf, goalDraftOverdrawn, goalDraftToInput,
  goalDraftValid, goalDraftWithCurrency, goalDraftWithLinked, goalDraftWithTet, goalLine, linkableAccounts, nextTet, openGoals, paceShowsYear,
  percentOf, reachedGoals, TET_DAYS, TET_GLYPH, withContribution, withContributionAdded, withoutContribution, type GoalDraft,
  INCOME_GLYPH, incomeAmountText, incomeCardOf, incomeDraftNew, incomeDraftOf, incomeDraftToInput, incomeDraftValid, incomeKey,
  incomeTargetOf, incomeToInput, type IncomeDraft,
  GOAL_EVENT_KEYS, LOAN_EVENT_KEYS, NET_WORTH_EVENT_KEYS,
  budgetAppliesFrom, budgetDailyLeft, budgetScopeFrom, cardMonth, changeSinceDay, expenseMonthLine, inPeriod, LAST_DAY, lastDaySelected,
  monthStartCanSave, monthStartNote, monthStartSaveState, monthStartPreview, monthStartValue, nextFallback, periodDay, periodLabel, periodPreview,
  startDaySavedText, switcherLabel, type BudgetCard,
} from "./expensesLogic";

const sp = (s: string) => s.replace(/\s/g, " ");
const day = "2026-10-05";
const ok: ExpenseDraft = { amount: "14.5", currency: "USD", title: "Lunch", category: "food", day };

// ExpenseFormatTest.kt
test("the inline amount error uses the positive decimal rule for both editors", () => {
  for (const value of ["0", "0.00", "-1", "1.234", "12345678901"]) expect(amountValid(value)).toBe(false);
  for (const value of ["45000", "0,01", " 12.5 "]) expect(amountValid(value)).toBe(true);
});

test("USD shows two decimals", () => {
  expect(formatMoney("14", "USD", "en-US")).toBe("$14.00");
  expect(formatMoney("326.5", "USD", "en-US")).toBe("$326.50");
});
test("VND and JPY show no decimals", () => {
  const vnd = sp(formatMoney("50000", "VND", "en-US"));
  expect(vnd.includes("50,000") && !vnd.includes(".")).toBe(true);
  const jpy = sp(formatMoney("1200", "JPY", "en-US"));
  expect(jpy.includes("1,200") && !jpy.includes(".")).toBe(true);
});
test("an exponent-form decimal still formats", () => {
  expect(formatMoney("1E+2", "USD", "en-US")).toBe("$100.00");
});
test("an unknown currency code falls back to the plain number and code", () => {
  expect(formatMoney("14", "XYZ", "en-US")).toBe("14.00 XYZ");
});
test("an amount shows its whole part grouped in the language's separators", () => {
  expect(groupAmount("2800000", "en")).toBe("2,800,000");
  expect(groupAmount("2800000", "vi")).toBe("2.800.000");
  expect(groupAmount("1234.5", "en")).toBe("1,234.5");
  expect(groupAmount("1234.5", "vi")).toBe("1.234,5");
  // The comma the parsers also read as a decimal point shows as the language's.
  expect(groupAmount("1234,5", "en")).toBe("1,234.5");
  expect(groupAmount("", "en")).toBe("");
  expect(groupAmount("", "vi")).toBe("");
  // Not an amount yet: shown as typed.
  expect(groupAmount("12a345", "en")).toBe("12a345");
});
test("a grouped amount is only shown, and never parses back", () => {
  // Vietnamese groups with ".", and the parsers read "," as a decimal point: what the field shows is no amount, so the
  // draft keeps the digits as typed.
  for (const locale of ["en", "vi"] as const) {
    for (const typed of ["2800000", "1234.5", "1234"]) {
      const shown = groupAmount(typed, locale);
      expect(parseLimit(shown), shown).toBeNull();
      expect(draftValid({ ...ok, amount: shown }), shown).toBe(false);
    }
  }
  expect(parseLimit("2800000")).toEqual({ unscaled: BigInt(2800000), scale: 0 });
  expect(parseLimit("1234.5")).toEqual({ unscaled: BigInt(12345), scale: 1 });
});
test("relative day", () => {
  expect(relativeDay("2026-10-05", "2026-10-05")).toBe("today");
  expect(relativeDay("2026-10-04", "2026-10-05")).toBe("yesterday");
  expect(relativeDay("2026-10-03", "2026-10-05")).toBe("other");
  expect(relativeDay("2026-10-06", "2026-10-05")).toBe("other");
});
test("every seeded category maps to its own entry, and a custom key to none", () => {
  for (const key of DEFAULT_KEYS) {
    expect(defaultLabelKey(key)).toBe(`expenses_category_${key}`);
    expect(defaultIcon(key)).toBe(`expenses_ic_${key}`);
  }
  // A custom key is no default: it reads through Other's label and glyph.
  expect(defaultLabelKey("c1a2b3c4")).toBe("expenses_category_other");
  expect(defaultIcon("c1a2b3c4")).toBe("expenses_ic_other");
});
// ExpenseCategoryTest.kt
const cats: CategoryOut[] = [
  { key: "food", name: null, emoji: null, is_default: true },
  { key: "c1a2b3c4", name: "Coffee", emoji: "☕", is_default: false },
  { key: "other", name: "Misc", emoji: null, is_default: true },
];
const t = (key: string) => `t:${key}`;

// The Kotlin file's own list, so each title below asserts the same fixture.
const kcats: CategoryOut[] = [
  { key: "food", name: "Eating out", emoji: "🍜", is_default: true },
  { key: "bills", name: null, emoji: null, is_default: true },
  { key: "c1", name: "Coffee", emoji: "☕", is_default: false },
  { key: "c2", name: "Pets", emoji: null, is_default: false },
  { key: "other", name: null, emoji: null, is_default: true },
];

test("a renamed default shows its own name and emoji", () => {
  expect(lookOf("food", kcats, t)).toEqual({ label: "Eating out", emoji: "🍜", icon: "expenses_ic_food" });
});

test("an untouched default reads as its own label and glyph", () => {
  expect(lookOf("bills", kcats, t)).toEqual({ label: "t:expenses_category_bills", emoji: null, icon: "expenses_ic_bills" });
});

test("a custom category with an emoji shows both", () => {
  expect(lookOf("c1", kcats, t)).toEqual({ label: "Coffee", emoji: "☕", icon: "expenses_ic_other" });
});

test("a custom category without an emoji takes Other's glyph", () => {
  expect(lookOf("c2", kcats, t)).toEqual({ label: "Pets", emoji: null, icon: "expenses_ic_other" });
});

test("a key missing from the list reads as Other", () => {
  expect(lookOf("gone", kcats, t)).toEqual({ label: "t:expenses_category_other", emoji: null, icon: "expenses_ic_other" });
});

test("a key missing from the list reads as Other as the user named it", () => {
  const renamedOther = [...kcats.slice(0, -1), { key: "other", name: "Misc", emoji: "📦", is_default: true }];
  expect(lookOf("gone", renamedOther, t)).toEqual({ label: "Misc", emoji: "📦", icon: "expenses_ic_other" });
});

// Not in the Kotlin file: a list with no Other (nothing loaded yet) still reads, by the default's own label.
test("lookOf with no Other in the list reads a default by its label and anything else as Other's label", () => {
  expect(lookOf("transport", [], t)).toEqual({ label: "t:expenses_category_transport", emoji: null, icon: "expenses_ic_transport" });
  expect(lookOf("c9", [], t)).toEqual({ label: "t:expenses_category_other", emoji: null, icon: "expenses_ic_other" });
  expect(defaultLabelKey("c9")).toBe("expenses_category_other");
  expect(defaultIcon("health")).toBe("expenses_ic_health");
});

// CategoriesSheetTest.kt firstGrapheme
test("firstGrapheme keeps one emoji whole", () => {
  expect(firstGrapheme("☕🍜")).toBe("☕");
  expect(firstGrapheme("👍🏽x")).toBe("👍🏽");
  expect(firstGrapheme("🇻🇳")).toBe("🇻🇳");
  expect(firstGrapheme("")).toBe("");
});

// CategoriesSheetTest.kt nextEmoji
test("typing a second emoji replaces the first", () => {
  expect(nextEmoji("", "☕")).toBe("☕");
  expect(nextEmoji("☕", "☕🍜")).toBe("🍜");
  expect(nextEmoji("☕", "🍜☕")).toBe("🍜");
  expect(nextEmoji("☕", "")).toBe("");
  expect(nextEmoji("☕", "☕")).toBe("☕");
});

test("a card carries the category's own name and emoji, and an older card without them still parses", () => {
  const base = { expenseId: "e1", amount: "14", currency: "USD", category: "c1a2b3c4", spentOn: "2026-10-05", monthTotal: "14", event: "logged" };
  const card = { app_id: "expenses", title: "Latte", params: { ...base, categoryName: "Coffee", categoryEmoji: "☕" } };
  expect(expenseCardOf(card)).toMatchObject({ categoryKey: "c1a2b3c4", categoryName: "Coffee", categoryEmoji: "☕" });
  expect(expenseCardOf({ ...card, params: { ...base, categoryName: "", categoryEmoji: "" } }))
    .toMatchObject({ categoryName: null, categoryEmoji: null });
  expect(expenseCardOf({ ...card, params: base })).toMatchObject({ categoryName: null, categoryEmoji: null });
});

test("the category pill leads with the category's emoji, and a blank emoji is left out", () => {
  const base = { expenseId: "e1", amount: "60000", currency: "VND", category: "c1a2b3c4", spentOn: "2026-10-21", monthTotal: "60000" };
  const card = expenseCardOf({ app_id: "expenses", title: "Cà phê", params: { ...base, categoryName: "Cà phê", categoryEmoji: "☕" } })!;
  expect(categoryPillText(card, "Cà phê")).toBe("☕ Cà phê");
  expect(categoryPillText({ ...card, categoryEmoji: null }, "Food")).toBe("Food");
  expect(categoryPillText({ ...card, categoryEmoji: " " }, "Cà phê")).toBe("Cà phê");
});

test("every tool in tools.py has a label", () => {
  for (const tool of ["expenses.categories", "expenses.category_create", "expenses.category_update", "expenses.category_delete",
    "expenses.lend", "expenses.repay", "expenses.loans",
    "expenses.goal_create", "expenses.goal_add", "expenses.goal_update", "expenses.goals",
    "expenses.incomes", "expenses.income_update", "expenses.income_delete"]) {
    expect(expensesToolLabel(tool)).not.toBeNull();
  }
});

// ExpensesScreen.kt deleteCategory: the Undo snackbar's text.
test("deleting an empty category says so, and one with expenses says how many moved to Other by its current name", () => {
  const en = makeTranslator("en");
  const deleted = (moved: number) => ({
    id: "a".repeat(24), position: 1, category: cats[1], moved_expense_ids: Array.from({ length: moved }, (_, i) => `e${i}`),
    moved_limits: [],
  });
  expect(categoryDeletedText(deleted(0), cats, en)).toBe("Category deleted");
  expect(categoryDeletedText(deleted(1), cats, en)).toBe("Moved 1 expense to Misc");
  expect(categoryDeletedText(deleted(3), cats, en)).toBe("Moved 3 expenses to Misc");
  // Other with no name of its own reads as its default label.
  expect(categoryDeletedText(deleted(2), [{ key: "other", name: null, emoji: null, is_default: true }], en))
    .toBe("Moved 2 expenses to Other");
  expect(categoryDeletedText(deleted(2), cats, makeTranslator("vi"))).toBe("Đã chuyển 2 khoản chi vào Misc");
});

// ExpenseEditorTest.kt ExpenseDraft.of
test("an expense opens on its own category, or on Other when that one is gone", () => {
  const row = { id: "e1", amount: "14", currency: "USD", title: "Lunch", category: "gone", spent_on: day, created_at: "x" };
  expect(draftOf({ ...row, category: "food" }, cats).category).toBe("food");
  expect(draftOf(row, cats).category).toBe("other");
  expect(draftOf({ ...row, category: "c1a2b3c4" }, cats).category).toBe("c1a2b3c4");
  expect(draftOf(row, []).category).toBe("gone");
});

// Not in the Kotlin file: the money rulings on the web side. A decimal string is never routed through a float,
// the app language picks the separators, and every rounding is Java's HALF_EVEN.
test("amounts format exactly, in the app language, rounding half to even", () => {
  expect(formatMoney("12345678901234567.15", "USD", "en-US")).toBe("$12,345,678,901,234,567.15");
  expect(sp(formatMoney("50000", "VND", "vi"))).toBe("50.000 ₫");
  expect(sp(formatMoney("14.5", "USD", "vi"))).toBe("14,50 US$");
  expect(sp(formatMoney("50000.5", "VND", "en-US"))).toBe("₫50,000");
  expect(formatMoney("0.125", "XYZ", "en-US")).toBe("0.12 XYZ");
  expect(formatMoney("12345678901.5", "XYZ", "vi")).toBe("12345678901.50 XYZ");
});

// ExpenseEditorTest.kt
test("a draft keeps the category key, a custom one included", () => {
  const draft: ExpenseDraft = { amount: "3", currency: "USD", title: "Latte", category: "c1a2b3c4", day };
  expect(draftToInput(draft).category).toBe("c1a2b3c4");
  expect(draftToUpdate(draft).category).toBe("c1a2b3c4");
});
test("a blank amount, a zero, three decimals or a missing title cannot be saved", () => {
  expect(draftValid(ok)).toBe(true);
  for (const bad of [{ amount: "" }, { amount: "0" }, { amount: "1.234" }, { amount: "abc" }, { title: "  " }, { title: "x".repeat(121) }]) {
    expect(draftValid({ ...ok, ...bad }), JSON.stringify(bad)).toBe(false);
  }
});
test("a comma decimal separator is accepted", () => {
  const d: ExpenseDraft = { amount: "14,50", currency: "EUR", title: "Café", category: "food", day };
  expect(draftToInput(d).amount).toBe("14.50");
  expect(draftToUpdate(d).amount).toBe("14.50");
});
test("the draft becomes the wire body with a trimmed title and an ISO date", () => {
  const input = draftToInput({ amount: "14", currency: "USD", title: " Lunch ", category: "food", day });
  expect(input).toEqual({ amount: "14", currency: "USD", title: "Lunch", category: "food", spent_on: "2026-10-05", fund: null });
});
test("an edit sends its fund, null included, and opens on the expense's own", () => {
  const lunch = { id: "e1", amount: "14.50", currency: "USD", title: "Lunch", category: "food", spent_on: day, created_at: "x" };
  const fromTet = draftOf({ ...lunch, fund: "g1", fund_name: "Tết" }, cats);
  expect(fromTet.fund).toBe("g1");
  expect(draftToUpdate(fromTet).fund).toBe("g1");
  expect(draftToInput(fromTet).fund).toBe("g1");
  // A null is sent too: it is what clears a fund (spec §1.2).
  const none = draftOf(lunch, cats);
  expect(none.fund).toBeNull();
  expect(draftToUpdate(none)).toHaveProperty("fund", null);
});
test("another currency drops a fund that is not in it, and the funds offered are the expense's currency's", () => {
  const funds = [{ id: "g1", name: "Tết", emoji: "🧧", currency: "VND" }, { id: "g2", name: "Trip", emoji: null, currency: "USD" }];
  expect(fundsIn(funds, "VND").map((f) => f.id)).toEqual(["g1"]);
  const draft: ExpenseDraft = { amount: "1500000", currency: "VND", title: "Đồ Tết", category: "shopping", day, fund: "g1" };
  expect(draftWithCurrency(draft, "USD", funds).fund).toBeNull();
  expect(draftWithCurrency(draft, "USD", funds).currency).toBe("USD");
  expect(draftWithCurrency(draft, "VND", funds).fund).toBe("g1");
  // A fund deleted since stays until the currency changes: the server keeps it, and so does the draft.
  const gone = { ...draft, fund: "g9" };
  expect(draftWithCurrency(gone, "VND", funds).fund).toBe("g9");
  expect(draftWithCurrency(gone, "USD", funds).fund).toBeNull();
});
test("the default currency is the newest expense's, else the locale's, else USD", () => {
  expect(defaultCurrency(["VND", "USD"], "en")).toBe("VND");
  expect(defaultCurrency([], "en")).toBe("USD");
  expect(defaultCurrency([], "vi")).toBe("VND");
});
test("an unparseable amount yields no input", () => {
  expect(draftToInputOrNull({ ...ok, amount: "", title: "x" })).toBeNull();
});
test("a new expense lands in the viewed month, on its last day when that month is past", () => {
  const today = "2026-10-21";
  // An older server sends no last day: the calendar month's.
  expect(newExpenseDay("2026-10", null, today)).toBe(today);
  expect(newExpenseDay("2026-09", null, today)).toBe("2026-09-30");
  expect(newExpenseDay("2024-02", null, today)).toBe("2024-02-29");
  expect(newExpenseDay("2025-12", null, today)).toBe("2025-12-31");
  // A month past today's cannot be viewed; were it, the expense is still not in the future.
  expect(newExpenseDay("2026-11", null, today)).toBe(today);
});
test("a new expense in a past pay month lands on that month's last day", () => {
  const today = "2026-11-20";
  // The month starting on the 15th: October's runs Oct 15 - Nov 14.
  expect(newExpenseDay("2026-10", "2026-11-14", today)).toBe("2026-11-14");
  // The current one (Nov 15 - Dec 14) opens on today, though its key's calendar month is past.
  expect(newExpenseDay("2026-11", "2026-12-14", today)).toBe(today);
});
test("a new expense opens in the selected currency, which the dropdown offers", () => {
  expect(newExpenseCurrency("VND", ["USD"], "en")).toBe("VND");
  // No chip selected: the newest expense's, else the locale's.
  expect(newExpenseCurrency(null, ["EUR"], "en")).toBe("EUR");
  expect(newExpenseCurrency(null, [], "en")).toBe("USD");
  // The chips are the budgets' currencies; the dropdown lists them, the locale's and the draft's own.
  expect(currencyOptions(["VND"], "VND", "en")).toEqual(["VND", "USD"]);
  expect(currencyOptions(["USD", "VND"], "EUR", "en")).toEqual(["USD", "VND", "EUR"]);
});

// Not in the Kotlin file: the plan's regex ruling (no BigDecimal), at its edges.
test("the amount field takes up to ten whole digits and two decimals, and nothing a keypad cannot type", () => {
  for (const amount of ["0.01", "9999999999.99", " 14 ", "0,5", "14.", "14,"]) expect(draftValid({ ...ok, amount }), amount).toBe(true);
  for (const amount of [".5", "+5", "-5", "1E+2", "12345678901", "0.00", "14..", "."]) {
    expect(draftValid({ ...ok, amount }), amount).toBe(false);
  }
  expect(draftValid({ ...ok, currency: "usd" })).toBe(false);
  expect(draftValid({ ...ok, title: "x".repeat(120) })).toBe(true);
  // A trailing separator is what the keypad leaves mid-entry; Kotlin's BigDecimal("14.") is 14, and so is the body.
  expect(draftToInput({ ...ok, amount: "14," }).amount).toBe("14");
});

// Ruling P3-7: the server may answer in exponent form (an LLM's "1e2" through Decimal); the editor opens on a
// plain number it can save, worked out from the string, never through a float.
test("an exponent-form server amount opens in the editor as a plain number", () => {
  const row = { id: "e1", amount: "1E+2", currency: "USD", title: "Lunch", category: "food", spent_on: day, created_at: "x" } as const;
  expect(draftOf(row, []).amount).toBe("100");
  expect(draftValid(draftOf(row, []))).toBe(true);
  expect(draftOf({ ...row, amount: "1.5E-1" }, []).amount).toBe("0.15");
  expect(draftOf({ ...row, amount: "12345678901.5E-1" }, []).amount).toBe("1234567890.15");
  expect(draftOf({ ...row, amount: "14.50" }, []).amount).toBe("14.50");
});

// ExpensesChatCardTest.kt
const LUNCH: ExpenseCard = {
  expenseId: "e1", title: "Lunch", amount: "14", currency: "USD", categoryKey: "food", categoryName: null, categoryEmoji: null,
  spentOn: "2026-10-05", monthTotal: "326.50", monthLimit: null, event: "logged", cardId: null, periodFrom: null, periodTo: null,
};
const without = (p: Record<string, string>, key: string) => Object.fromEntries(Object.entries(p).filter(([k]) => k !== key));

test("params parse into the card, and a card missing a key or with a bad date falls back to null", () => {
  const params = {
    expenseId: "e1", amount: "14", currency: "USD", category: "food", spentOn: "2026-10-05", monthTotal: "326.50",
    event: "updated",
  };
  const card: components["schemas"]["ChatCard"] = { app_id: "expenses", title: "Lunch", params };

  expect(expenseCardOf(card)).toEqual({ ...LUNCH, event: "updated" });
  expect(expenseCardOf({ ...card, params: without(params, "event") })?.event).toBe("logged");
  for (const key of Object.keys(params).filter((k) => k !== "event")) {
    expect(expenseCardOf({ ...card, params: without(params, key) }), key).toBeNull();
  }
  expect(expenseCardOf({ ...card, params: { ...params, spentOn: "yesterday" } })).toBeNull();
  expect(expenseCardOf({ ...card, params: { ...params, amount: "lots" } })).toBeNull();
  expect(expenseCardOf({ ...card, params: undefined })).toBeNull();
});

test("a loan card parses its params, and another Expenses card is not one", () => {
  const params: Record<string, string> = {
    loanId: "l1", person: "Nam", direction: "lent", amount: "500000", remaining: "300000", currency: "VND", due: "2026-10-31",
    event: "repaid",
  };
  const card: components["schemas"]["ChatCard"] = { app_id: "expenses", title: "Nam", params, id: "c1" };
  expect(loanCardOf(card)).toEqual({
    loanId: "l1", person: "Nam", direction: "lent", amount: "500000", remaining: "300000", currency: "VND", due: "2026-10-31",
    event: "repaid", cardId: "c1",
  });
  // No due date: none on the card.
  expect(loanCardOf({ ...card, params: { ...params, due: "" } })!.due).toBeNull();
  for (const key of Object.keys(params)) expect(loanCardOf({ ...card, params: without(params, key) }), key).toBeNull();
  expect(loanCardOf({ ...card, params: { ...params, direction: "gave" } })).toBeNull();
  expect(loanCardOf({ ...card, params: { ...params, remaining: "lots" } })).toBeNull();
  expect(loanCardOf({ ...card, params: { ...params, due: "soon" } })).toBeNull();
  expect(loanCardOf({ ...card, params: { ...params, event: "balance_set" } })).toBeNull();
  expect(loanCardOf({ ...card, params: { ...params, event: "loan_updated" } })?.event).toBe("loan_updated");
  // An event this build does not know: the default card, never a crash.
  expect(loanCardOf({ ...card, params: { ...params, event: "loan_archived" } })).toBeNull();
  expect(loanCardOf({ ...card, params: undefined })).toBeNull();
});

test("a goal card parses its params, and another Expenses card is not one", () => {
  const params: Record<string, string> = {
    goalId: "g1", name: "Tết", emoji: "🧧", progress: "2000000", target: "10000000", currency: "VND", due: "2027-02-06",
    event: "goal_added",
  };
  const card: components["schemas"]["ChatCard"] = { app_id: "expenses", title: "Tết", params, id: "c1" };
  expect(goalCardOf(card)).toEqual({
    goalId: "g1", name: "Tết", emoji: "🧧", progress: "2000000", target: "10000000", currency: "VND", due: "2027-02-06",
    event: "goal_added", cardId: "c1",
  });
  expect(goalCardFill(goalCardOf(card)!)).toBeCloseTo(0.2, 4);
  // No emoji, no due date: none on the card.
  const bare = goalCardOf({ ...card, params: { ...params, emoji: "", due: "" } })!;
  expect([bare.emoji, bare.due]).toEqual([null, null]);
  for (const key of Object.keys(params)) expect(goalCardOf({ ...card, params: without(params, key) }), key).toBeNull();
  expect(goalCardOf({ ...card, params: { ...params, target: "0" } })).toBeNull();
  expect(goalCardOf({ ...card, params: { ...params, progress: "lots" } })).toBeNull();
  expect(goalCardOf({ ...card, params: { ...params, due: "soon" } })).toBeNull();
  expect(goalCardOf({ ...card, params: { ...params, event: "repaid" } })).toBeNull();
  expect(goalCardOf({ ...card, params: { ...params, event: "goal_updated" } })?.event).toBe("goal_updated");
  expect(goalCardOf({ ...card, params: { ...params, event: "goal_archived" } })).toBeNull();
  // Inherited names are no event either.
  expect(goalCardOf({ ...card, params: { ...params, event: "toString" } })).toBeNull();
  expect(goalCardOf({ ...card, params: undefined })).toBeNull();
});

// ExpensesScreen.kt comparisonText: BigDecimal subtraction, never a float.
test("an income card parses its seven params, and another Expenses card is not one", () => {
  const params: Record<string, string> = {
    incomeId: "i1", title: "Lương", amount: "20000000", currency: "VND", day: "2026-10-21", left: "-250000", event: "income_logged",
  };
  const card: components["schemas"]["ChatCard"] = { app_id: "expenses", title: "Lương", params, id: "c1" };
  expect(incomeCardOf(card)).toEqual({
    incomeId: "i1", title: "Lương", amount: "20000000", currency: "VND", day: "2026-10-21", left: "-250000",
    event: "income_logged", cardId: "c1",
  });
  expect(incomeCardOf({ ...card, params: { ...params, event: "income_updated" } })?.event).toBe("income_updated");
  for (const key of Object.keys(params)) expect(incomeCardOf({ ...card, params: without(params, key) }), key).toBeNull();
  expect(incomeCardOf({ ...card, params: { ...params, day: "21/10" } })).toBeNull();
  expect(incomeCardOf({ ...card, params: { ...params, left: "lots" } })).toBeNull();
  expect(incomeCardOf({ ...card, params: { ...params, event: "goal_added" } })).toBeNull();
  expect(incomeCardOf({ ...card, params: undefined })).toBeNull();
  // No other Expenses card reads it as its own.
  expect([expenseCardOf(card), budgetCardOf(card), netWorthCardOf(card), loanCardOf(card), goalCardOf(card)])
    .toEqual([null, null, null, null, null]);
});

test("the comparison is the exact difference with the previous month, and an unchanged month has none", () => {
  expect(comparisonOf("616.50", "520.30")).toEqual({ down: false, amount: "96.20" });
  expect(comparisonOf("616.50", "700.00")).toEqual({ down: true, amount: "83.50" });
  expect(comparisonOf("616.50", "616.5")).toBeNull();
  expect(comparisonOf("0.3", "0.1")).toEqual({ down: false, amount: "0.2" });
  expect(comparisonOf("12345678901234567.15", "0.05")).toEqual({ down: false, amount: "12345678901234567.10" });
  expect(comparisonOf("1E+2", "50000")).toEqual({ down: true, amount: "49900" });
  expect(comparisonOf("50000", "1.5E-1")).toEqual({ down: false, amount: "49999.85" });
});
test("the comparison takes negative totals, and refuses a total that is not a decimal", () => {
  expect(comparisonOf("-5", "10")).toEqual({ down: true, amount: "15" });
  expect(comparisonOf("10", "-5.5")).toEqual({ down: false, amount: "15.5" });
  expect(comparisonOf("-5", "-5.00")).toBeNull();
  expect(comparisonOf("-1E+1", "+2")).toEqual({ down: true, amount: "12" });
  for (const bad of ["lots", "", ".", "-", "1.2.3", "NaN", "1e"]) {
    expect(comparisonOf(bad, "1")).toBeNull();
    expect(comparisonOf("1", bad)).toBeNull();
  }
});

test("a card from before budgets has no limit line", () => {
  const params = { expenseId: "e1", amount: "14", currency: "USD", category: "food", spentOn: "2026-10-05", monthTotal: "326.50" };
  const card: components["schemas"]["ChatCard"] = { app_id: "expenses", title: "Lunch", params };
  // No key at all (an old card) and "" (no active budget) both mean no limit.
  expect(expenseCardOf(card)!.monthLimit).toBeNull();
  expect(expenseCardOf({ ...card, params: { ...params, monthLimit: "" } })!.monthLimit).toBeNull();
  expect(expenseCardOf({ ...card, params: { ...params, monthLimit: "400" } })!.monthLimit).toBe("400");

  expect(limitLineOf(LUNCH, makeTranslator("en"))).toBeNull();
});

test("a card with a month limit shows the limit line, left or over", () => {
  const en = makeTranslator("en");
  expect(limitLineOf({ ...LUNCH, monthLimit: "400" }, en)).toEqual({ text: "$326.50 / $400.00 · $73.50 left", over: false });
  expect(limitLineOf({ ...LUNCH, monthLimit: "300" }, en)).toEqual({ text: "$326.50 / $300.00 · $26.50 over", over: true });
  // Not in the Kotlin file: exactly at the limit nothing is left, and nothing is over.
  expect(limitLineOf({ ...LUNCH, monthLimit: "326.5" }, en)).toEqual({ text: "$326.50 / $326.50 · $0.00 left", over: false });
});

test("a budget card parses its params and an expense card is not a budget card", () => {
  const params: Record<string, string> = {
    currency: "VND", totalLimit: "10500000", totalSpent: "5800000", dailyLeft: "390000", fromMonth: "2026-10",
    categoryCount: "8", openBudget: "VND", event: "budget_set",
  };
  const card: components["schemas"]["ChatCard"] = { app_id: "expenses", title: "VND", params, id: "c1" };
  expect(budgetCardOf(card)).toEqual({
    currency: "VND", totalLimit: "10500000", totalSpent: "5800000", dailyLeft: "390000", fromMonth: "2026-10", categoryCount: 8,
    cardId: "c1", periodFrom: null, periodTo: null,
  });
  // A past month's card has no per-day figure.
  expect(budgetCardOf({ ...card, params: { ...params, dailyLeft: "" } })!.dailyLeft).toBeNull();
  for (const key of Object.keys(params).filter((k) => k !== "dailyLeft" && k !== "openBudget")) {
    expect(budgetCardOf({ ...card, params: without(params, key) }), key).toBeNull();
  }
  expect(budgetCardOf({ ...card, params: { ...params, fromMonth: "October" } })).toBeNull();
  expect(budgetCardOf({ ...card, params: { ...params, categoryCount: "many" } })).toBeNull();
  expect(budgetCardOf({ ...card, params: { ...params, totalLimit: "lots" } })).toBeNull();

  const expense: components["schemas"]["ChatCard"] = {
    app_id: "expenses", title: "Lunch",
    params: {
      expenseId: "e1", amount: "14", currency: "USD", category: "food", spentOn: "2026-10-05", monthTotal: "326.50",
      monthLimit: "400", event: "logged",
    },
  };
  expect(budgetCardOf(expense)).toBeNull();
});

test("a net-worth card parses its params, and another Expenses card is not one", () => {
  const params: Record<string, string> = {
    currency: "VND", net: "10000000", assetsTotal: "12000000", debtsTotal: "2000000", change: "1000000", accountName: "VCB",
    accountBalance: "12000000", event: "balance_set",
  };
  const card: components["schemas"]["ChatCard"] = { app_id: "expenses", title: "VND", params, id: "c1" };
  expect(netWorthCardOf(card)).toEqual({
    currency: "VND", net: "10000000", assetsTotal: "12000000", debtsTotal: "2000000", change: "1000000", accountName: "VCB",
    accountBalance: "12000000", event: "balance_set", cardId: "c1",
  });
  // No point a month ago: no change line.
  expect(netWorthCardOf({ ...card, params: { ...params, change: "" } })!.change).toBeNull();
  for (const key of Object.keys(params).filter((k) => k !== "change")) {
    expect(netWorthCardOf({ ...card, params: without(params, key) }), key).toBeNull();
  }
  expect(netWorthCardOf({ ...card, params: { ...params, net: "lots" } })).toBeNull();
  // The plain read names no account.
  const read = netWorthCardOf({ ...card, params: { ...params, event: "net_worth", accountName: "", accountBalance: "" } });
  expect([read?.event, read?.accountName]).toEqual(["net_worth", null]);
  expect(netWorthCardOf({ ...card, params: { ...params, event: "account_updated" } })?.event).toBe("account_updated");
  // An edit's card names its account, as every write's does.
  expect(netWorthCardOf({ ...card, params: { ...params, event: "account_updated", accountName: "" } })).toBeNull();
  expect(netWorthCardOf({ ...card, params: { ...params, event: "account_archived" } })).toBeNull();
  const budget = {
    currency: "VND", totalLimit: "1", totalSpent: "0", dailyLeft: "", fromMonth: "2026-10", categoryCount: "1", openBudget: "VND",
    event: "budget_set",
  };
  expect(netWorthCardOf({ ...card, params: budget })).toBeNull();
  // Kotlin's params = null: the wire type has no null, only an absent map.
  expect(netWorthCardOf({ ...card, params: undefined })).toBeNull();
});

// Not in the Kotlin file: the parse at its edges, as YearMonth.parse and toIntOrNull read them.
test("a budget card refuses a month out of range and a per-day figure that is not a number", () => {
  const params = {
    currency: "USD", totalLimit: "1000", totalSpent: "616.50", fromMonth: "2026-10", categoryCount: "4", event: "budget_set",
  };
  const card: components["schemas"]["ChatCard"] = { app_id: "expenses", title: "USD", params };
  expect(budgetCardOf(card)).toMatchObject({ dailyLeft: null, cardId: null, categoryCount: 4 });
  expect(budgetCardOf({ ...card, params: { ...params, fromMonth: "2026-13" } })).toBeNull();
  expect(budgetCardOf({ ...card, params: { ...params, fromMonth: "2026-1" } })).toBeNull();
  expect(budgetCardOf({ ...card, params: { ...params, dailyLeft: "soon" } })).toBeNull();
  expect(budgetCardOf({ ...card, params: { ...params, currency: "" } })).toBeNull();
  expect(budgetCardOf({ ...card, params: { ...params, categoryCount: "4.5" } })).toBeNull();
});

// BudgetEditorTest.kt
const budgetCats: CategoryOut[] = [
  { key: "food", name: null, emoji: null, is_default: true },
  { key: "bills", name: null, emoji: null, is_default: true },
  { key: "other", name: null, emoji: null, is_default: true },
];
const budgetOf = (active: boolean, rows: CurrencyBudget["rows"] = [], suggested: Record<string, string> | null = null): CurrencyBudget => ({
  currency: "VND", active, total_limit: "0", total_spent: "0", remaining: "0", rows, suggested,
});

test("a limit is a number of at least 0 with up to two decimals", () => {
  expect(parseLimit("0")).toEqual({ unscaled: BigInt(0), scale: 0 });
  expect(parseLimit(" 15.5 ")).toEqual({ unscaled: BigInt(155), scale: 1 });
  // One separator only: a comma is the decimal point, so a thousands comma is no number.
  expect(parseLimit("3,000.5")).toBeNull();
  expect(parseLimit("3000,5")).toEqual({ unscaled: BigInt(30005), scale: 1 });
  expect(parseLimit("-1")).toBeNull();
  expect(parseLimit("1.234")).toBeNull();
  expect(parseLimit("")).toBeNull();
  expect(parseLimit("lots")).toBeNull();
  // The server's 12 digits: 10 before the point.
  expect(parseLimit("12345678901")).toBeNull();
});

test("the total is the sum of every valid limit", () => {
  expect(budgetDraftTotal({ limits: { food: "100", other: "0.5" } })).toBe("100.5");
  // A bad field counts as nothing until fixed.
  expect(budgetDraftTotal({ limits: { food: "100", other: "x" } })).toBe("100");
});

test("an empty or bad limit makes the draft invalid", () => {
  const keys = ["food", "other"];
  const ok: BudgetDraft = { limits: { food: "100", other: "0" } };
  expect(budgetDraftValid(ok, keys)).toBe(true);
  expect(budgetDraftValid({ limits: { ...ok.limits, other: "" } }, keys)).toBe(false);
  expect(budgetDraftValid({ limits: { ...ok.limits, other: "-5" } }, keys)).toBe(false);
  expect(budgetDraftValid({ limits: { ...ok.limits, other: "abc" } }, keys)).toBe(false);
  expect(budgetDraftValid({ limits: {} }, [])).toBe(false);
  // The PUT's limits are plain decimal strings, never "3E+6".
  expect(budgetDraftToLimits({ limits: { food: "3000000", other: "0,5" } })).toEqual({ food: "3000000", other: "0.5" });
});

test("a category the draft does not hold yet keeps Save disabled", () => {
  // A reload added coffee while the editor was open: its row is empty, so the PUT would be incomplete.
  const keys = ["food", "coffee", "other"];
  const draft: BudgetDraft = { limits: { food: "100", other: "0" } };
  expect(budgetDraftValid(draft, keys)).toBe(false);
  expect(budgetDraftValid({ limits: { ...draft.limits, coffee: "50" } }, keys)).toBe(true);
});

test("an active budget opens on its limits, an inactive one on its suggestions", () => {
  const active = budgetOf(true, [
    { category: "food", limit: "3000000", spent: "0" },
    { category: "bills", limit: "15.00", spent: "0" },
  ]);
  const fromActive = budgetDraftOf(active, budgetCats);
  expect(fromActive.limits.food).toBe("3000000");
  // Shown without trailing zeros.
  expect(fromActive.limits.bills).toBe("15");
  // A category in neither is an empty field to fill.
  expect(fromActive.limits.other).toBe("");
  expect(Object.keys(fromActive.limits)).toEqual(["food", "bills", "other"]);

  const fromSuggested = budgetDraftOf(budgetOf(false, [], { food: "2800000", bills: "0" }), budgetCats);
  expect(fromSuggested.limits.food).toBe("2800000");
  expect(fromSuggested.limits.bills).toBe("0");
  expect(fromSuggested.limits.other).toBe("");
});

test("the suggested banner shows only when a suggestion is above 0", () => {
  expect(suggestsAnything(budgetOf(false, [], { food: "2800000", bills: "0" }))).toBe(true);
  // Nothing spent last month: all-zero fields are no suggestion to review.
  expect(suggestsAnything(budgetOf(false, [], { food: "0", bills: "0.00" }))).toBe(false);
  expect(suggestsAnything(budgetOf(false))).toBe(false);
  // An active budget opens on its own limits, never on a suggestion.
  expect(suggestsAnything(budgetOf(true, [], { food: "2800000" }))).toBe(false);
});

test("bar tones are normal below 80 percent, warning from 80, over above the limit or on a 0 limit", () => {
  expect(barTone("79", "100")).toBe("normal");
  expect(barTone("80", "100")).toBe("warning");
  expect(barTone("100", "100")).toBe("warning");
  expect(barTone("101", "100")).toBe("over");
  expect(barTone("1", "0")).toBe("over");
  expect(barTone("0", "0")).toBe("normal");
});

// Not in the Kotlin file: the decimal arithmetic at its edges, never through a float.
test("limits add, compare and strip exactly, exponent forms included", () => {
  expect(parseLimit("1e2")).toEqual({ unscaled: BigInt(1), scale: -2 });
  expect(budgetDraftToLimits({ limits: { food: "1e2", other: " 0.10 " } })).toEqual({ food: "100", other: "0.10" });
  expect(budgetDraftTotal({ limits: { food: "0.1", bills: "0.2", other: "1e2" } })).toBe("100.3");
  expect(budgetDraftTotal({ limits: {} })).toBe("0");
  expect(parseLimit("9999999999.99")).toEqual({ unscaled: BigInt(999999999999), scale: 2 });
  const big = budgetOf(true, [{ category: "food", limit: "3E+6", spent: "0" }, { category: "bills", limit: "0.00", spent: "0" }]);
  expect(budgetDraftOf(big, budgetCats).limits).toEqual({ food: "3000000", bills: "0", other: "" });
  expect(barTone("79.99", "100")).toBe("normal");
  expect(barTone("0.8", "1")).toBe("warning");
  expect(barTone("100.01", "100")).toBe("over");
});

test("a bar's fraction is spent over limit within 0 and 1, and full for spending under a 0 limit", () => {
  expect(fractionOf("50", "100")).toBe(0.5);
  expect(fractionOf("150", "100")).toBe(1);
  expect(fractionOf("1", "0")).toBe(1);
  expect(fractionOf("0", "0")).toBe(0);
  expect(fractionOf("-5", "100")).toBe(0);
});

// Web-only helpers behind the budget hero and bars, over the tested comparisonOf/decimalOf.
describe("the ring figure, the over amount and isPositive", () => {
  test("the ring says the absolute remaining and whether it is over", () => {
    expect(ringFigureOf("-700000")).toEqual({ amount: "700000", over: true });
    expect(ringFigureOf("383.50")).toEqual({ amount: "383.50", over: false });
    // Exactly spent: 0 left, not over.
    expect(ringFigureOf("0")).toEqual({ amount: "0", over: false });
  });

  test("an over row says by how much, as toPlainString writes it", () => {
    expect(overBy("26.50", "0")).toBe("26.50");
    expect(overBy("326.50", "300")).toBe("26.50");
    expect(overBy("300", "300")).toBe("0");
  });

  test("isPositive is above 0 only", () => {
    expect(isPositive("0.00")).toBe(false);
    expect(isPositive("0")).toBe(false);
    expect(isPositive("-1")).toBe(false);
    expect(isPositive("0.01")).toBe(true);
  });
});

// ExpensesAppEntryTest.kt
const LOCALE: Locale = "en";
const money = (amount: string, currency = "USD") => formatMoney(amount, currency, LOCALE);
const warning = (type: string, extra: Record<string, string> = {}): Record<string, string> => ({
  type, currency: "USD", category: "food", categoryName: "", categoryEmoji: "",
  spent: "1500", limit: "2000", projectedOver: "", dailyLeft: "25.50", ...extra,
});
const recapBase: Record<string, string> = { type: "expenses_weekly_recap", currency: "USD", weekSpent: "120", previousWeekSpent: "90.50" };

test("a pace push names the category and says how far over and how much a day", () => {
  const n = expensesNotification(warning("expenses_budget_pace", { projectedOver: "300" }), LOCALE)!;

  expect(n.titleKey).toBe("expenses_push_pace_title");
  expect(n.bodyKey).toBe("expenses_push_pace_body");
  expect(n.titleArgs).toEqual([{ key: "expenses_category_food" }]);
  expect(n.bodyArgs).toEqual([money("300"), money("25.50"), money("2000")]);
});

test("a named category is named by its own words", () => {
  const data = warning("expenses_budget_pace", { category: "c1", categoryName: "Ăn uống", projectedOver: "300" });

  expect(expensesNotification(data, LOCALE)!.titleArgs).toEqual(["Ăn uống"]);
});

test("an unknown category key without a name reads as Other", () => {
  const n = expensesNotification(warning("expenses_budget_full", { category: "gone" }), LOCALE)!;

  expect(n.titleArgs).toEqual([{ key: "expenses_category_other" }]);
});

test("the eighty percent and full pushes carry spent and limit", () => {
  const eighty = expensesNotification(warning("expenses_budget_80"), LOCALE)!;
  expect(eighty.titleKey).toBe("expenses_push_80_title");
  expect(eighty.bodyKey).toBe("expenses_push_80_body");
  expect(eighty.bodyArgs).toEqual([money("1500"), money("2000"), money("25.50")]);

  const full = expensesNotification(warning("expenses_budget_full"), LOCALE)!;
  expect(full.titleKey).toBe("expenses_push_full_title");
  expect(full.bodyKey).toBe("expenses_push_full_body");
  expect(full.bodyArgs).toEqual([money("1500"), money("2000")]);
});

test("the recap picks its body by what it knows", () => {
  const base = { ...recapBase, dailyLeft: "", nearCategory: "", nearCategoryName: "", nearPercent: "" };

  const plain = expensesNotification(base, LOCALE)!;
  expect(plain.titleKey).toBe("expenses_push_recap_title");
  expect(plain.bodyKey).toBe("expenses_push_recap_body");
  expect(plain.bodyArgs).toEqual([money("120"), money("90.50")]);
  expect(plain.titleArgs ?? []).toEqual([]);

  const daily = expensesNotification({ ...base, dailyLeft: "25.50" }, LOCALE)!;
  expect(daily.bodyKey).toBe("expenses_push_recap_body_daily");
  expect(daily.bodyArgs).toEqual([money("120"), money("90.50"), money("25.50")]);

  const near = expensesNotification({ ...base, dailyLeft: "25.50", nearCategory: "food", nearPercent: "85" }, LOCALE)!;
  expect(near.bodyKey).toBe("expenses_push_recap_body_near");
  expect(near.bodyArgs).toEqual([money("120"), money("90.50"), money("25.50"), { key: "expenses_category_food" }, "85"]);

  const named = expensesNotification(
    { ...base, dailyLeft: "25.50", nearCategory: "c1", nearCategoryName: "Cà phê", nearPercent: "85" }, LOCALE,
  )!;
  expect(named.bodyArgs[3]).toBe("Cà phê");
});

test("an incomplete near falls back to the richest body it can fill", () => {
  const noDaily = expensesNotification({ ...recapBase, nearCategory: "food", nearPercent: "85" }, LOCALE)!;
  expect(noDaily.bodyKey).toBe("expenses_push_recap_body");
  expect(noDaily.bodyArgs).toEqual([money("120"), money("90.50")]);

  const badPercent = expensesNotification(
    { ...recapBase, dailyLeft: "25.50", nearCategory: "food", nearPercent: "high" }, LOCALE,
  )!;
  expect(badPercent.bodyKey).toBe("expenses_push_recap_body_daily");
  expect(badPercent.bodyArgs).toEqual([money("120"), money("90.50"), money("25.50")]);
});

test("a recap daily amount that is not a decimal is treated as absent", () => {
  const n = expensesNotification({ ...recapBase, dailyLeft: "soon" }, LOCALE)!;

  expect(n.bodyKey).toBe("expenses_push_recap_body");
  expect(n.bodyArgs).toEqual([money("120"), money("90.50")]);
});

test("money is written as the device locale writes it", () => {
  const n = expensesNotification(warning("expenses_budget_pace", { projectedOver: "300" }), LOCALE)!;

  expect(n.bodyArgs).toEqual(["$300.00", "$25.50", "$2,000.00"]);
});

test("a push is worded in its own currency", () => {
  const data = warning("expenses_budget_full", { currency: "VND", spent: "1500000", limit: "2000000" });

  expect(expensesNotification(data, LOCALE)!.bodyArgs).toEqual(["₫1,500,000", "₫2,000,000"]);
});

test("a budget push opens Expenses on the current month", () => {
  expect(expensesNotification(warning("expenses_budget_full"), LOCALE)!.params).toEqual({});
  const recap = { type: "expenses_weekly_recap", currency: "USD", weekSpent: "1", previousWeekSpent: "2" };
  expect(expensesNotification(recap, LOCALE)!.params).toEqual({});
});

test("anything else is not Expenses' push", () => {
  expect(expensesNotification(warning("reminder"), LOCALE)).toBeNull();
  expect(expensesNotification({}, LOCALE)).toBeNull();
  expect(expensesNotification(without(warning("expenses_budget_full"), "spent"), LOCALE)).toBeNull();
  expect(expensesNotification(warning("expenses_budget_full", { limit: "" }), LOCALE)).toBeNull();
  expect(expensesNotification(warning("expenses_budget_80", { spent: "lots" }), LOCALE)).toBeNull();
  expect(expensesNotification(warning("expenses_budget_pace"), LOCALE)).toBeNull();
  expect(expensesNotification(without(warning("expenses_budget_full"), "currency"), LOCALE)).toBeNull();
  expect(expensesNotification({ type: "expenses_weekly_recap", currency: "USD", weekSpent: "1" }, LOCALE)).toBeNull();
});

test("view=assets, an account id or a net-worth card opens the Assets view", () => {
  expect(assetsTargetOf({ view: "assets" })).toEqual({ account: null, currency: null, loan: null });
  expect(assetsTargetOf({ account: "a1" })).toEqual({ account: "a1", currency: null, loan: null });
  const card = {
    currency: "VND", net: "8000000", assetsTotal: "10000000", debtsTotal: "2000000", change: "", accountName: "VCB",
    accountBalance: "10000000", event: "balance_set",
  };
  expect(assetsTargetOf(card)).toEqual({ account: null, currency: "VND", loan: null });
  expect(assetsTargetOf({ ...card, event: "net_worth" })).toEqual({ account: null, currency: "VND", loan: null });
  expect(assetsTargetOf({ ...card, event: "account_updated" })).toEqual({ account: null, currency: "VND", loan: null });
  expect(assetsTargetOf({})).toBeNull();
  expect(assetsTargetOf({ expenseId: "e1", currency: "USD", event: "logged" })).toBeNull();
  expect(assetsTargetOf({ openBudget: "VND", currency: "VND", event: "budget_set" })).toBeNull();
});

const loanDue = (direction = "lent", due = "2026-10-05"): Record<string, string> => ({
  type: "expenses_loan_due", loanId: "l1", person: "Nam", direction, remaining: "500000", currency: "VND", due,
});

test("a loan due today is worded by its direction and opens the loan", () => {
  const lent = loanDueNotification(loanDue(), LOCALE, day)!;
  expect(lent.titleKey).toBe("expenses_push_loan_due_title");
  expect(lent.bodyKey).toBe("expenses_push_loan_due_lent");
  expect(lent.bodyArgs).toEqual(["Nam", money("500000", "VND")]);
  expect(lent.params).toEqual({ view: "assets", loan: "l1", currency: "VND" });
  expect(loanDueNotification(loanDue("borrowed"), LOCALE, day)!.bodyKey).toBe("expenses_push_loan_due_borrowed");
  // The entry words it against the device's own today.
  const now = expensesNotification(loanDue("lent", ymdIn(Date.now(), deviceTimeZone())), LOCALE)!;
  expect(now.titleKey).toBe("expenses_push_loan_due_title");
});

test("an overdue loan counts its days on the device and picks one or many", () => {
  const one = loanDueNotification(loanDue("lent", "2026-10-04"), LOCALE, day)!;
  expect(one.titleKey).toBe("expenses_push_loan_overdue_title");
  expect(one.bodyKey).toBe("expenses_push_loan_overdue_lent_one");
  expect(one.bodyArgs.at(-1)).toBe("1");
  const three = loanDueNotification(loanDue("borrowed", "2026-10-02"), LOCALE, day)!;
  expect(three.bodyKey).toBe("expenses_push_loan_overdue_borrowed_other");
  expect(three.bodyArgs).toEqual(["Nam", money("500000", "VND"), "3"]);
});

test("a loan push missing what it needs is dropped", () => {
  for (const key of Object.keys(loanDue()).filter((k) => k !== "type")) {
    expect(loanDueNotification(without(loanDue(), key), LOCALE, day), key).toBeNull();
  }
  expect(loanDueNotification(loanDue("gave"), LOCALE, day)).toBeNull();
  expect(loanDueNotification(loanDue("lent", "soon"), LOCALE, day)).toBeNull();
  expect(loanDueNotification({ ...loanDue(), remaining: "lots" }, LOCALE, day)).toBeNull();
});

test("a loan link, a loan push or a loan card opens the Assets view on that loan", () => {
  const onLoan = { account: null, currency: "VND", loan: "l1" };
  expect(assetsTargetOf({ view: "assets", loan: "l1", currency: "VND" })).toEqual(onLoan);
  expect(assetsTargetOf(loanDueNotification(loanDue(), LOCALE, day)!.params)).toEqual(onLoan);
  const card = {
    loanId: "l1", person: "Nam", direction: "lent", amount: "500000", remaining: "500000", currency: "VND", due: "",
    event: "loan_added",
  };
  expect(assetsTargetOf(card)).toEqual(onLoan);
  expect(assetsTargetOf({ ...card, event: "repaid" })).toEqual(onLoan);
  expect(assetsTargetOf({ ...card, event: "loan_updated" })).toEqual(onLoan);
  expect(assetsTargetOf(without(card, "event"))).toBeNull();
});

test("view=funds, a goal link or a goal card opens the Funds view on that goal", () => {
  expect(fundsTargetOf({ view: "funds" })).toEqual({ goal: null });
  expect(fundsTargetOf({ view: "funds", goal: "g1" })).toEqual({ goal: "g1" });
  expect(fundsTargetOf({ goal: "g1" })).toEqual({ goal: "g1" });
  const card = {
    goalId: "g1", name: "Tết", emoji: "🧧", progress: "3000000", target: "10000000", currency: "VND", due: "2027-02-06",
    event: "goal_created",
  };
  expect(fundsTargetOf(card)).toEqual({ goal: "g1" });
  expect(fundsTargetOf({ ...card, event: "goal_added" })).toEqual({ goal: "g1" });
  expect(fundsTargetOf({ ...card, event: "goal_updated" })).toEqual({ goal: "g1" });
  expect(fundsTargetOf(without(card, "event"))).toBeNull();
  // A goal card is no Assets card, and an Assets link is no Funds one.
  expect(assetsTargetOf(card)).toBeNull();
  expect(fundsTargetOf({ view: "assets", loan: "l1" })).toBeNull();
  expect(fundsTargetOf({})).toBeNull();
});

test("an income card opens Spending on its month with its sheet", () => {
  const card = {
    incomeId: "i1", title: "Lương", amount: "20000000", currency: "VND", day: "2026-09-30", left: "17000000", event: "income_logged",
  };
  expect(incomeTargetOf(card)).toEqual({ income: "i1", month: "2026-09", day: "2026-09-30" });
  expect(incomeTargetOf({ ...card, event: "income_updated" })).toEqual({ income: "i1", month: "2026-09", day: "2026-09-30" });
  expect(incomeTargetOf(without(card, "event"))).toBeNull();
  // Under a month starting on the 15th, a 10/11 income lives in October (pay-period spec §2.6). The day goes along as
  // the anchor that corrects the month once the start day has changed since (final review I1).
  const shifted = { ...card, day: "2026-11-10", periodFrom: "2026-10-15", periodTo: "2026-11-14" };
  expect(incomeTargetOf(shifted)).toEqual({ income: "i1", month: "2026-10", day: "2026-11-10" });
  expect(incomeTargetOf(without(without(shifted, "periodFrom"), "periodTo")))
    .toEqual({ income: "i1", month: "2026-11", day: "2026-11-10" });
  expect(incomeTargetOf(without(card, "day"))).toBeNull();
  expect(incomeTargetOf({ ...card, event: "logged" })).toBeNull();
  // It opens neither Assets nor Funds.
  expect(assetsTargetOf(card)).toBeNull();
  expect(fundsTargetOf(card)).toBeNull();
});

// AssetsLogicTest.kt
const TODAY = "2026-10-05";
const VCB: AccountOut = {
  id: "a1", name: "VCB", emoji: null, kind: "asset", type: "bank", currency: "VND", balance: "12000000.00", balance_date: "2026-10-01",
};

test("a balance is a number of at least 0 with up to two decimals", () => {
  expect(parseBalance(" 12,5 ")).toBe("12.5");
  expect(parseBalance("0")).toBe("0");
  expect(parseBalance("12.50")).toBe("12.50");
  expect(parseBalance("007")).toBe("7");
  expect(parseBalance("1234567890123.45")).toBe("1234567890123.45");
  for (const bad of ["12345678901234", "-1", "1.234", "", "12tr"]) expect(parseBalance(bad), bad).toBeNull();
});

test("a new account starts as a bank asset as of today", () => {
  expect(accountDraftNew("asset", "VND", TODAY)).toEqual({
    kind: "asset", type: "bank", emoji: "", name: "", currency: "VND", balance: "", asOf: TODAY,
  });
  expect(accountDraftNew("debt", "VND", TODAY).type).toBe("credit_card");
});

test("switching the kind resets a type the new kind does not have, and keeps other", () => {
  const bank = accountDraftNew("asset", "VND", TODAY);
  expect(accountDraftWithKind(bank, "debt").type).toBe("credit_card");
  expect(accountDraftWithKind(accountDraftWithKind(bank, "debt"), "asset").type).toBe("bank");
  const other = accountDraftWithKind({ ...bank, type: "other" }, "debt");
  expect([other.kind, other.type]).toEqual(["debt", "other"]);
});

test("a draft needs a name, a balance and a type of its kind", () => {
  const vcb: AccountDraft = { kind: "asset", type: "bank", emoji: "", name: "VCB", currency: "VND", balance: "12000000", asOf: TODAY };
  expect(accountDraftValid(vcb)).toBe(true);
  expect(accountDraftValid({ ...vcb, name: "  " })).toBe(false);
  expect(accountDraftValid({ ...vcb, name: "x".repeat(41) })).toBe(false);
  expect(accountDraftValid({ ...vcb, balance: "" })).toBe(false);
  expect(accountDraftValid({ ...vcb, balance: "-5" })).toBe(false);
  expect(accountDraftValid({ ...vcb, type: "loan" })).toBe(false);
  expect(accountDraftValid({ ...vcb, kind: "debt", type: "loan" })).toBe(true);
});

test("an account opens on its own fields and today's date, with the balance without trailing zeros", () => {
  expect(accountDraftOf(VCB, TODAY)).toEqual({
    kind: "asset", type: "bank", emoji: "", name: "VCB", currency: "VND", balance: "12000000", asOf: TODAY,
  });
  const cash = accountDraftOf({ ...VCB, emoji: "💰", balance: "0.50" }, TODAY);
  expect([cash.emoji, cash.balance]).toEqual(["💰", "0.5"]);
});

test("only changed details or a changed balance or date count as changes", () => {
  const seed = accountDraftOf(VCB, TODAY);
  expect(accountDetailsChanged(seed, seed)).toBe(false);
  expect(accountBalanceChanged(seed, seed)).toBe(false);
  expect(accountDetailsChanged({ ...seed, name: "VCB " }, seed)).toBe(false);
  expect(accountDetailsChanged({ ...seed, name: "VCB Gold" }, seed)).toBe(true);
  expect(accountDetailsChanged({ ...seed, emoji: "💳" }, seed)).toBe(true);
  expect(accountDetailsChanged(accountDraftWithKind(seed, "debt"), seed)).toBe(true);
  expect(accountBalanceChanged({ ...seed, balance: "12000000.00" }, seed)).toBe(false);
  expect(accountBalanceChanged({ ...seed, balance: "13000000" }, seed)).toBe(true);
  expect(accountBalanceChanged({ ...seed, asOf: "2026-10-04" }, seed)).toBe(true);
  expect(accountDetailsChanged({ ...seed, balance: "13000000" }, seed)).toBe(false);
});

test("the body sends the trimmed name, a missing emoji as null, and a plain balance", () => {
  const draft: AccountDraft = {
    kind: "debt", type: "credit_card", emoji: "", name: " Visa ", currency: "USD", balance: "1,5", asOf: TODAY,
  };
  expect(accountDraftToInput(draft)).toEqual({
    name: "Visa", emoji: null, kind: "debt", type: "credit_card", currency: "USD", balance: "1.5", as_of: TODAY,
  });
  expect(accountDraftToEdit(draft)).toEqual({ name: "Visa", emoji: null, kind: "debt", type: "credit_card" });
  expect(accountDraftToBalance(draft)).toEqual({ balance: "1.5", as_of: TODAY });
  expect(accountDraftToEdit({ ...draft, emoji: "💳" }).emoji).toBe("💳");
});

test("saved details become the seed's, so only the balance still differs", () => {
  const seed = accountDraftOf(VCB, TODAY);
  const typed = accountDraftWithKind({ ...seed, name: "VCB Gold", emoji: "💳", balance: "13000000" }, "debt");
  const after = accountDraftWithDetailsOf(seed, typed);
  expect(accountDetailsChanged(typed, after)).toBe(false);
  expect(accountBalanceChanged(typed, after)).toBe(true);
  expect([after.balance, after.asOf]).toEqual([seed.balance, seed.asOf]);
});

test("each type has its own glyph, and an emoji wins over it", () => {
  expect(ASSET_TYPES.map((type) => accountGlyph("asset", type))).toEqual(["💵", "🏦", "📱", "🐷", "📈", "🏠", "💼"]);
  expect(DEBT_TYPES.map((type) => accountGlyph("debt", type))).toEqual(["💳", "🧾", "📄"]);
  expect(accountGlyph("asset", "other", "🚗")).toBe("🚗");
  expect(accountGlyph("asset", "crypto")).toBe("💼");
});

test("the sparkline spreads the months evenly and scales between the lowest and highest net", () => {
  const points = sparkline(["-100", "0", "100", "300"]).map((p) => p!);
  [0, 1 / 3, 2 / 3, 1].forEach((x, i) => expect(points[i].x).toBeCloseTo(x, 6));
  [0, 0.25, 0.5, 1].forEach((y, i) => expect(points[i].y).toBeCloseTo(y, 6));
});

test("a flat sparkline sits in the middle, and months before the first point have none", () => {
  const points = sparkline([null, null, "5", "5"]);
  expect(points.slice(0, 2)).toEqual([null, null]);
  expect(points[2]!.x).toBeCloseTo(2 / 3, 6);
  expect([points[2]!.y, points[3]!.x, points[3]!.y]).toEqual([0.5, 1, 0.5]);
  expect(sparkline([null, null])).toEqual([null, null]);
});

test("the counted figure moves from the old net to the new one in the currency's own digits", () => {
  expect([0, 0.25, 0.5, 1].map((p) => countedAmount("1000000", "2000000", p, "VND"))).toEqual([
    "1000000", "1250000", "1500000", "2000000",
  ]);
  expect(countedAmount("10.00", "10.05", 0.5, "USD")).toBe("10.02");
  expect(countedAmount("0", "12000000.50", 1, "VND")).toBe("12000000.50");
});

test("a rise is signed with a plus, a fall keeps its minus", () => {
  expect(sp(signedMoney("1200000", "VND", "en"))).toBe("+₫1,200,000");
  expect(sp(signedMoney("-30", "USD", "en"))).toBe("-$30.00");
  expect(sp(signedMoney("0", "USD", "en"))).toBe("$0.00");
});

test("a month mid-sentence keeps the Vietnamese tháng lowercase", () => {
  expect(monthInSentence("2026-09", "en")).toBe("September");
  expect(monthInSentence("2026-09", "vi")).toBe("tháng 9");
});

test("the view lists asset accounts, then debt accounts, in the server's order", () => {
  const visa: AccountOut = { ...VCB, id: "a2", name: "Visa", kind: "debt", type: "credit_card" };
  const cash: AccountOut = { ...VCB, id: "a3", name: "Cash", type: "cash" };
  const all = [VCB, visa, cash];
  expect(assetAccounts(all).map((a) => a.name)).toEqual(["VCB", "Cash"]);
  expect(debtAccounts(all).map((a) => a.name)).toEqual(["Visa"]);
});

test("a new account's currency is the Assets chip, else the Spending one, else the locale's", () => {
  expect(newAccountCurrency("EUR", "USD", "en")).toBe("EUR");
  expect(newAccountCurrency(null, "USD", "vi")).toBe("USD");
  expect(newAccountCurrency(null, null, "vi")).toBe("VND");
  expect(newAccountCurrency(null, null, "en")).toBe("USD");
});
// LoanLogicTest.kt
/** 500 lent to Nam on 28 September, 200 repaid on 1 October. */
const lentToNam = (due: string | null, remaining = "300", settled = false): LoanOut => ({
  id: "l1", person: "Nam", direction: "lent", amount: "500", currency: "VND", date: "2026-09-28", due, note: null,
  repayments: [{ amount: "200", date: "2026-10-01" }], remaining, settled,
});

test("a typed loan amount is above zero, two decimals at most, and written plain", () => {
  expect(parseLoanAmount(" 500000 ")).toBe("500000");
  expect(parseLoanAmount("12,5")).toBe("12.5");
  expect(parseLoanAmount("12.")).toBe("12");
  expect(parseLoanAmount("1234567890.12")).toBe("1234567890.12");
  for (const bad of ["", "0", "0.00", "-5", "1.234", "12345678901", "5k", "1e3"]) expect(parseLoanAmount(bad), bad).toBeNull();
});

test("the due pill counts down from a week, says today, then counts the days overdue", () => {
  expect(dueState(lentToNam("2026-10-13"), TODAY)).toBeNull();
  expect(dueState(lentToNam("2026-10-12"), TODAY)).toEqual({ kind: "daysLeft", days: 7 });
  expect(dueState(lentToNam("2026-10-06"), TODAY)).toEqual({ kind: "daysLeft", days: 1 });
  expect(dueState(lentToNam("2026-10-05"), TODAY)).toEqual({ kind: "today" });
  expect(dueState(lentToNam("2026-10-02"), TODAY)).toEqual({ kind: "overdue", days: 3 });
  expect(dueState(lentToNam(null), TODAY)).toBeNull();
  expect(dueState(lentToNam("2026-10-02", "0", true), TODAY)).toBeNull();
});

test("a draft is valid with a person and an amount, and never repays more than it lends or before it", () => {
  const draft = loanDraftNew("VND", TODAY);
  expect(loanDraftValid(draft)).toBe(false);
  const named: LoanDraft = { ...draft, person: "Nam", amount: "500000" };
  expect(loanDraftValid(named)).toBe(true);
  expect(loanDraftValid({ ...named, person: " " })).toBe(false);
  expect(loanDraftValid({ ...named, person: "x".repeat(61) })).toBe(false);
  expect(loanDraftValid({ ...named, note: "x".repeat(201) })).toBe(false);
  expect(loanDraftValid({ ...named, amount: "0" })).toBe(false);
  const paid: LoanDraft = { ...named, repayments: [{ amount: "500000", date: TODAY }] };
  expect(loanDraftValid(paid)).toBe(true);
  expect(loanDraftValid({ ...paid, repayments: [{ amount: "500001", date: TODAY }] })).toBe(false);
  expect(loanDraftValid({ ...paid, repayments: [{ amount: "", date: TODAY }] })).toBe(false);
  expect(loanDraftValid({ ...paid, repayments: [{ amount: "1", date: "2026-10-04" }] })).toBe(false);
});

test("a draft goes out whole, repayments oldest first and an empty note as none", () => {
  const draft: LoanDraft = {
    direction: BORROWED, person: " Lan ", amount: "2000000.50", currency: "VND", date: "2026-09-01", due: "2026-10-31", note: " ",
    repayments: [{ amount: "500", date: "2026-10-02" }, { amount: "1,5", date: "2026-09-15" }],
  };
  expect(loanDraftToInput(draft)).toEqual({
    person: "Lan", direction: BORROWED, amount: "2000000.50", currency: "VND", date: "2026-09-01", due: "2026-10-31", note: null,
    repayments: [{ amount: "1.5", date: "2026-09-15" }, { amount: "500", date: "2026-10-02" }],
  });
});

test("a loan opens in the sheet as it stands, and puts back the same", () => {
  const l: LoanOut = { ...lentToNam("2026-10-08"), amount: "500.00", note: "rent" };
  expect(loanDraftOf(l)).toEqual({
    direction: LENT, person: "Nam", amount: "500", currency: "VND", date: "2026-09-28", due: "2026-10-08", note: "rent",
    repayments: [{ amount: "200", date: "2026-10-01" }],
  });
  expect(loanToInput(l)).toEqual({
    person: "Nam", direction: LENT, amount: "500.00", currency: "VND", date: "2026-09-28", due: "2026-10-08", note: "rent",
    repayments: [{ amount: "200", date: "2026-10-01" }],
  });
});

test("Add repayment fills in what remains, dated today, and nothing once it is all repaid", () => {
  const draft: LoanDraft = {
    ...loanDraftNew("VND", TODAY), person: "Nam", amount: "500000", repayments: [{ amount: "200000", date: TODAY }],
  };
  const added = withRepaymentAdded(draft, TODAY);
  expect(added.repayments.at(-1)).toEqual({ amount: "300000", date: TODAY });
  expect(withRepaymentAdded(added, TODAY).repayments.at(-1)).toEqual({ amount: "", date: TODAY });
  expect(withoutRepayment(added, 0).repayments).toEqual([{ amount: "300000", date: TODAY }]);
  expect(withRepayment(added, 1, { amount: "1", date: TODAY }).repayments[1]).toEqual({ amount: "1", date: TODAY });
});

test("Repaid sends all that remains as of today, and a row says what was repaid of what", () => {
  const l = lentToNam("2026-10-08");
  expect(repayAll(l, TODAY)).toEqual({ amount: "300", date: "2026-10-05" });
  expect(repaidOf(l)).toBe("200");
  expect(partlyRepaid(l)).toBe(true);
  expect(partlyRepaid({ ...l, repayments: [], remaining: "500" })).toBe(false);
  expect(partlyRepaid({ ...l, remaining: "0", settled: true })).toBe(false);
});

test("open loans keep the server's order and settled ones come apart", () => {
  const a = { ...lentToNam("2026-10-02"), id: "a" };
  const b = { ...lentToNam(null), id: "b" };
  const done = { ...lentToNam(null, "0", true), id: "c" };
  expect(openLoans([a, b, done]).map((l) => l.id)).toEqual(["a", "b"]);
  expect(settledLoans([a, b, done]).map((l) => l.id)).toEqual(["c"]);
});

test("a typed name suggests at most four people who hold it, ignoring case and accents", () => {
  const people = ["Nam", "Hoàng Nam", "Lan", "Nâm", "Nam Anh", "Bé Nam"];
  expect(personSuggestions(people, "nam")).toEqual(["Nam", "Hoàng Nam", "Nâm", "Nam Anh"]);
  // The name exactly as typed is no suggestion.
  expect(personSuggestions(people, "Nam")).toEqual(["Hoàng Nam", "Nâm", "Nam Anh", "Bé Nam"]);
  expect(personSuggestions(people, " ")).toEqual([]);
  expect(personSuggestions(people, "LAN ")).toEqual(["Lan"]);
  expect(foldName("  Đức   Ân ")).toBe("duc an");
});

test("a row's tile is the person's first letter", () => {
  expect(initialOf("nam", "en")).toBe("N");
  expect(initialOf(" đức", "vi")).toBe("Đ");
});

test("days overdue are counted from the due date to today", () => {
  expect(overdueDays(TODAY, TODAY)).toBe(0);
  expect(overdueDays("2026-10-02", TODAY)).toBe(3);
  expect(overdueDays("2026-10-06", TODAY)).toBe(-1);
});

// GoalLogicTest.kt
const GOAL_TODAY = "2026-10-22";

/** Tết as the server answers it: 3,500,000 put in and 170,000 taken out of 10,000,000, due 6 February. */
const tetGoal = ({
  reached = false, ratio = "0.3330", pace = { per_month: "1334000", months_left: 5 } as GoalOut["pace"], overdue = null as number | null,
  due = "2027-02-06" as string | null, accountId = null as string | null,
} = {}): GoalOut => ({
  id: "g1", name: "Tết", emoji: "🧧", currency: "VND", target: "10000000.00", due, account_id: accountId,
  account_name: accountId === null ? null : "VCB",
  contributions: [{ amount: "3500000", date: "2026-10-01", note: "lương" }, { amount: "-170000", date: "2026-10-15", note: null }],
  progress: "3330000", ratio, reached, pace, overdue_months: overdue, spent: "0",
});

const account = (id: string, name: string, type: string, currency: string): AccountOut => ({
  id, name, emoji: null, kind: "asset", type, currency, balance: "1", balance_date: "2026-10-01",
});
const VCB_VND = account("a1", "VCB", "bank", "VND");
const CHASE = account("a2", "Chase", "bank", "USD");
const MOMO = account("a3", "MoMo", "ewallet", "VND");
const named = (d: GoalDraft, extra: Partial<GoalDraft> = {}): GoalDraft => ({ ...d, name: "Laptop", target: "20000000", ...extra });

test("the next Tết is the first one after today, and there is none after the table's last", () => {
  expect(nextTet(GOAL_TODAY)).toBe("2027-02-06");
  // On Tết itself the chip offers next year's (deviation 16).
  expect(nextTet("2027-02-06")).toBe("2028-01-26");
  // Vietnam's, not China's (deviation 1).
  expect(nextTet("2030-01-01")).toBe("2030-02-02");
  expect(nextTet("2036-01-28")).toBeNull();
  expect(TET_DAYS).toHaveLength(10);
  expect([...TET_DAYS].sort()).toEqual(TET_DAYS);
});

test("the Tết chip fills the name, the red envelope and the next Tết", () => {
  const tet = goalDraftWithTet(goalDraftNew("VND"), "Tết", GOAL_TODAY);
  expect([tet?.name, tet?.emoji, tet?.due]).toEqual(["Tết", TET_GLYPH, "2027-02-06"]);
  expect(goalDraftWithTet(goalDraftNew("VND"), "Tết", "2036-02-01")).toBeNull();
});

test("a draft is valid with a name and a target, and never takes out more than it puts in", () => {
  const draft = goalDraftNew("VND");
  expect(goalDraftValid(draft)).toBe(false);
  const ok = named(draft);
  expect(goalDraftValid(ok)).toBe(true);
  expect(goalDraftValid({ ...ok, name: " " })).toBe(false);
  expect(goalDraftValid({ ...ok, name: "x".repeat(41) })).toBe(false);
  expect(goalDraftValid({ ...ok, target: "0" })).toBe(false);
  expect(goalDraftValid({ ...ok, currency: "vnd" })).toBe(false);
  const saved: GoalDraft = {
    ...ok,
    contributions: [
      { amount: "500000", out: false, date: GOAL_TODAY, note: null },
      { amount: "500000", out: true, date: GOAL_TODAY, note: null },
    ],
  };
  expect(goalDraftValid(saved)).toBe(true);
  expect(goalDraftOverdrawn(saved)).toBe(false);
  const over = withContribution(saved, 1, { amount: "500001", out: true, date: GOAL_TODAY, note: null });
  expect(goalDraftOverdrawn(over)).toBe(true);
  expect(goalDraftValid(over)).toBe(false);
  // A row still being typed is no amount yet: not valid, and not overdrawn either.
  const typing = withContribution(saved, 1, { amount: "", out: true, date: GOAL_TODAY, note: null });
  expect(goalDraftValid(typing)).toBe(false);
  expect(goalDraftOverdrawn(typing)).toBe(false);
  // From an account needs an account.
  expect(goalDraftValid({ ...ok, linked: true })).toBe(false);
  expect(goalDraftValid({ ...ok, linked: true, accountId: "a1" })).toBe(true);
});

test("a draft goes out whole, contributions oldest first and signed, an empty emoji as none", () => {
  const draft: GoalDraft = {
    name: " Tết ", emoji: " ", currency: "VND", target: "10000000.50", due: "2027-02-06", linked: false, accountId: "a1",
    contributions: [
      { amount: "200", out: true, date: "2026-10-15", note: null },
      { amount: "250,5", out: false, date: "2026-10-01", note: "lương" },
    ],
  };
  expect(goalDraftToInput(draft)).toEqual({
    name: "Tết", emoji: null, currency: "VND", target: "10000000.50", due: "2027-02-06", account_id: null,
    contributions: [{ amount: "250.5", date: "2026-10-01", note: "lương" }, { amount: "-200", date: "2026-10-15", note: null }],
  });
  // From an account sends the account and keeps the contributions (spec §1.1).
  const linked = goalDraftToInput({ ...draft, linked: true });
  expect(linked.account_id).toBe("a1");
  expect(linked.contributions).toHaveLength(2);
});

test("a linked draft ignores a half-typed contribution row and drops it from the save", () => {
  const named: GoalDraft = {
    ...goalDraftNew("VND"), name: "Laptop", target: "20000000",
    contributions: [{ amount: "", out: false, date: GOAL_TODAY, note: null }],
  };
  // On Manual the empty row blocks Save; From an account keeps it but ignores it.
  expect(goalDraftValid(named)).toBe(false);
  const linked: GoalDraft = { ...named, linked: true, accountId: "a1" };
  expect(goalDraftValid(linked)).toBe(true);
  expect(goalDraftToInput(linked).contributions).toEqual([]);
  // A row that parses is still sent, kept for an unlink later; the half-typed one is dropped.
  const kept: GoalDraft = { ...linked, contributions: [...linked.contributions, { amount: "200", out: true, date: GOAL_TODAY, note: null }] };
  expect(goalDraftToInput(kept).contributions).toEqual([{ amount: "-200", date: GOAL_TODAY, note: null }]);
  // An overdraw among the parseable rows still blocks, as the server's check does.
  expect(goalDraftOverdrawn(kept)).toBe(true);
  expect(goalDraftValid(kept)).toBe(false);
});

test("a goal opens in the sheet as it stands, and an unresolved link opens as Manual", () => {
  expect(goalDraftOf(tetGoal())).toEqual({
    name: "Tết", emoji: "🧧", currency: "VND", target: "10000000", due: "2027-02-06", linked: false, accountId: null,
    contributions: [
      { amount: "3500000", out: false, date: "2026-10-01", note: "lương" },
      { amount: "170000", out: true, date: "2026-10-15", note: null },
    ],
  });
  const linked = goalDraftOf(tetGoal({ accountId: "a1" }));
  expect([linked.linked, linked.accountId]).toEqual([true, "a1"]);
  // The server answers a link that no longer resolves as none (deviation 15): Manual, and Save clears it.
  expect(goalDraftToInput(goalDraftOf(tetGoal())).account_id).toBeNull();
  // An unchanged goal goes back as it came, its note kept (deviation 10).
  expect(goalDraftToInput(goalDraftOf(tetGoal())).contributions).toEqual(tetGoal().contributions);
});

test("Add and Take out add an empty row of their sign, dated today, and a row can be removed", () => {
  const draft = withContributionAdded(withContributionAdded(goalDraftNew("VND"), false, GOAL_TODAY), true, GOAL_TODAY);
  expect(draft.contributions).toEqual([
    { amount: "", out: false, date: GOAL_TODAY, note: null },
    { amount: "", out: true, date: GOAL_TODAY, note: null },
  ]);
  expect(withoutContribution(draft, 0).contributions).toEqual([{ amount: "", out: true, date: GOAL_TODAY, note: null }]);
  expect(withContribution(draft, 1, { ...draft.contributions[1], amount: "5" }).contributions[1].amount).toBe("5");
  expect(contributionSigned({ amount: "5", out: true, date: GOAL_TODAY, note: null })).toBe("-5");
});

test("From an account picks the first asset account in the goal's currency, and Manual keeps the pick unsent", () => {
  const accounts = [CHASE, VCB_VND, MOMO];
  expect(linkableAccounts(accounts, "VND")).toEqual([VCB_VND, MOMO]);
  const linked = goalDraftWithLinked({ ...goalDraftNew("VND"), name: "Nhà", target: "1" }, true, accounts);
  expect(linked.accountId).toBe("a1");
  const manual = goalDraftWithLinked(linked, false, accounts);
  expect(manual.accountId).toBe("a1");
  expect(goalDraftToInput(manual).account_id).toBeNull();
  // Back on From an account, the pick stands.
  expect(goalDraftWithLinked(goalDraftWithLinked({ ...linked, accountId: "a3" }, false, accounts), true, accounts).accountId).toBe("a3");
  // With no account in the currency there is nothing to pick.
  expect(goalDraftWithLinked(goalDraftNew("EUR"), true, accounts).accountId).toBeNull();
});

test("a currency change drops a link in the old currency", () => {
  const accounts = [VCB_VND, CHASE];
  const linked = goalDraftWithLinked(goalDraftNew("VND"), true, accounts);
  expect(goalDraftWithCurrency(linked, "USD", accounts).accountId).toBe("a2");
  expect(goalDraftWithCurrency(goalDraftNew("VND"), "USD", accounts).accountId).toBeNull();
  expect(goalDraftWithCurrency(linked, "VND", accounts)).toEqual(linked);
});

test("a row says the pace, the months overdue, the percent, or reached", () => {
  expect(goalLine(tetGoal())).toEqual({ kind: "pace", perMonth: "1334000", due: "2027-02-06" });
  expect(goalLine(tetGoal({ pace: null, overdue: 2, due: "2026-08-31" }))).toEqual({ kind: "overdue", months: 2 });
  expect(goalLine(tetGoal({ pace: null, due: null }))).toEqual({ kind: "percent", percent: 33 });
  expect(goalLine(tetGoal({ reached: true, ratio: "1.0000", pace: null }))).toEqual({ kind: "reached" });
});

test("the percent is floored, so a fund never reads 100 before it is reached", () => {
  expect(percentOf("0.9999")).toBe(99);
  expect(percentOf("1.0000")).toBe(100);
  expect(percentOf("0.2")).toBe(20);
  expect(percentOf("0")).toBe(0);
  expect(percentOf("lots")).toBe(0);
});

test("the bar fills to the ratio, and a reached goal's bar is full", () => {
  expect(fillOf(tetGoal())).toBeCloseTo(0.333, 4);
  expect(fillOf(tetGoal({ reached: true, ratio: "1.0000", pace: null }))).toBe(1);
  expect(fillOf(tetGoal({ ratio: "lots" }))).toBe(0);
});

test("open goals keep the server's order and reached ones come apart", () => {
  const a = { ...tetGoal(), id: "a" };
  const b = { ...tetGoal({ due: null, pace: null }), id: "b" };
  const done = { ...tetGoal({ reached: true, ratio: "1.0000", pace: null }), id: "c" };
  expect(openGoals([a, b, done]).map((g) => g.id)).toEqual(["a", "b"]);
  expect(reachedGoals([a, b, done]).map((g) => g.id)).toEqual(["c"]);
});

test("the pace date shows its year only beyond twelve months", () => {
  expect(paceShowsYear("2027-02-06", GOAL_TODAY)).toBe(false);
  expect(paceShowsYear("2027-10-22", GOAL_TODAY)).toBe(false);
  expect(paceShowsYear("2027-10-23", GOAL_TODAY)).toBe(true);
});
test("the spent line shows only what a fund has paid for", () => {
  expect(spentShown({ ...tetGoal(), spent: "1500000" })).toBe("1500000");
  expect(spentShown(tetGoal())).toBeNull();
  expect(spentShown({ ...tetGoal(), spent: "0.00" })).toBeNull();
  expect(spentShown(undefined)).toBeNull();
  // A server from before plan 2 sends no `spent` at all.
  expect(spentShown({ ...tetGoal(), spent: undefined } as unknown as GoalOut)).toBeNull();
});

// IncomeLogicTest.kt
const INCOME_TODAY = "2026-10-21";
const incomeRow = (id: string, day = "2026-10-05", currency = "VND"): IncomeOut =>
  ({ id, amount: "20000000", currency, title: "Salary", received_on: day });
const spentRow = (id: string, day = "2026-10-05", currency = "VND"): Expense =>
  ({ id, amount: "50000", currency, title: "Pho", category: "food", spent_on: day, created_at: `${day}T09:00:00Z` });
const inactiveBudget = (currency: string): CurrencyBudget =>
  ({ currency, active: false, total_limit: "0", total_spent: "0", remaining: "0", rows: [] });
const figuresRow = ({
  currency = "VND", income = "20000000", spent = "3000000", into = "2000000", left = "15000000", fundSpent = "0",
} = {}): MonthFigures => ({ currency, income, spent, into_funds: into, left, fund_spent: fundSpent });
const incomeContent = ({
  items = [] as Expense[], incomes = [] as IncomeOut[], figures = [figuresRow()] as MonthFigures[] | null,
  budgets = [inactiveBudget("VND")], selected = "VND" as string | null,
} = {}): ExpensesContent => ({
  month: "2026-10", currentMonth: "2026-10", items, totals: [], previousTotals: [], selectedCurrency: selected,
  categories: [], customCategories: false, budgets, funds: [], incomes, figures, startDay: 1, fromDay: null, toDay: null,
});

test("a new income starts in the selected currency, and on a past month on its last day", () => {
  expect(incomeDraftNew("VND", [], "2026-10", null, INCOME_TODAY, "en"))
    .toEqual({ amount: "", currency: "VND", title: "", day: INCOME_TODAY });
  expect(incomeDraftNew("VND", [], "2026-09", null, INCOME_TODAY, "en").day).toBe("2026-09-30");
  // A pay month's last day when the server sends it.
  expect(incomeDraftNew("VND", [], "2026-09", "2026-10-14", INCOME_TODAY, "en").day).toBe("2026-10-14");
  // No chip: the newest expense's currency.
  expect(incomeDraftNew(null, ["JPY"], "2026-10", null, INCOME_TODAY, "en").currency).toBe("JPY");
});

test("an income draft is valid only with a positive amount, a title and a currency", () => {
  const good: IncomeDraft = { amount: "20000000", currency: "VND", title: "Salary", day: INCOME_TODAY };
  expect(incomeDraftValid(good)).toBe(true);
  expect(incomeDraftValid({ ...good, amount: "14,5" })).toBe(true);
  for (const bad of ["", "0", "1.234", "12345678901", "abc"]) expect(incomeDraftValid({ ...good, amount: bad }), bad).toBe(false);
  expect(incomeDraftValid({ ...good, title: "   " })).toBe(false);
  expect(incomeDraftValid({ ...good, title: "x".repeat(121) })).toBe(false);
  expect(incomeDraftValid({ ...good, currency: "vnd" })).toBe(false);
});

test("an income opens as its draft, and the draft sends the trimmed title and the plain amount", () => {
  expect(incomeDraftOf(incomeRow("i1"))).toEqual({ amount: "20000000", currency: "VND", title: "Salary", day: "2026-10-05" });
  expect(incomeDraftToInput({ amount: "14,50", currency: "USD", title: "  Bonus ", day: INCOME_TODAY }))
    .toEqual({ amount: "14.50", currency: "USD", title: "Bonus", received_on: INCOME_TODAY });
  // Undo sends back exactly what DELETE answered.
  expect(incomeToInput(incomeRow("i1"))).toEqual({ amount: "20000000", currency: "VND", title: "Salary", received_on: "2026-10-05" });
});

test("an older server's month shows no income card", () => {
  const older = incomeContent({ items: [spentRow("e1")], figures: null });
  expect(monthCardOf(older)).toBeNull();
  expect(dayRowsOf(older).map(([, rows]) => rows.map((r) => r.key))).toEqual([["e1"]]);
});

test("a month without income shows the add line", () => {
  const spentOnly = figuresRow({ income: "0", into: "0", left: "-3000000" });
  expect(monthCardOf(incomeContent({ figures: [spentOnly] }))).toEqual({ kind: "prompt" });
  // A currency with no figures this month (only last month's spending) reads as no income.
  expect(monthCardOf(incomeContent({ figures: [] }))).toEqual({ kind: "prompt" });
  // No currency at all: nothing to show the card for.
  expect(monthCardOf(incomeContent({ figures: [], budgets: [], selected: null }))).toBeNull();
});

test("a month with income shows the four figures for the selected currency", () => {
  const usd = figuresRow({ currency: "USD", income: "100", spent: "40", into: "0", left: "60" });
  const both = incomeContent({ figures: [usd, figuresRow()], budgets: [inactiveBudget("USD"), inactiveBudget("VND")] });
  expect(monthCardOf(both)).toEqual({
    kind: "figures", income: "20000000", spent: "3000000", fundSpent: null, intoFunds: "2000000", left: "15000000", over: false,
  });
  expect(monthCardOf({ ...both, selectedCurrency: "USD" })).toEqual({
    kind: "figures", income: "100", spent: "40", fundSpent: null, intoFunds: "0", left: "60", over: false,
  });
});

test("the fund line shows only when something was paid from funds", () => {
  const paid = monthCardOf(incomeContent({ figures: [figuresRow({ fundSpent: "1500000" })] }));
  expect(paid?.kind === "figures" && paid.fundSpent).toBe("1500000");
  const none = monthCardOf(incomeContent({ figures: [figuresRow({ fundSpent: "0" })] }));
  expect(none?.kind === "figures" && none.fundSpent).toBeNull();
});

test("a negative Left reads as over", () => {
  const over = monthCardOf(incomeContent({ figures: [figuresRow({ left: "-250000.50" })] }));
  expect(over?.kind === "figures" && [over.left, over.over]).toEqual(["250000.50", true]);
  const even = monthCardOf(incomeContent({ figures: [figuresRow({ left: "0" })] }));
  expect(even?.kind === "figures" && [even.left, even.over]).toEqual(["0", false]);
});

test("within a day, incomes come before expenses", () => {
  const days = dayRowsOf(incomeContent({
    items: [spentRow("e2", "2026-10-09"), spentRow("e1")],
    incomes: [incomeRow("i2", "2026-10-07"), incomeRow("i1")],
  }));
  expect(days.map(([day]) => day)).toEqual(["2026-10-09", "2026-10-07", "2026-10-05"]);
  expect(days[2][1].map((r) => r.key)).toEqual(["income-i1", "e1"]);
});

test("two currencies show the selected one's incomes only", () => {
  const days = dayRowsOf(incomeContent({
    items: [spentRow("e1", "2026-10-05", "USD")],
    incomes: [incomeRow("i1", "2026-10-05", "USD"), incomeRow("i2")],
    budgets: [inactiveBudget("USD"), inactiveBudget("VND")],
  }));
  expect(days.flatMap(([, rows]) => rows.map((r) => r.key))).toEqual(["income-i2"]);
});

test("an income row's key is income- and its amount carries a plus", () => {
  expect(incomeKey("i1")).toBe("income-i1");
  expect(INCOME_GLYPH).toBe("💵");
  expect(incomeAmountText("20000000", "VND", "en")).toBe(`+${formatMoney("20000000", "VND", "en")}`);
});

// ExpensesChatCardTest.kt: an edit's card is its sibling's card under a headline that says it was changed.
test("an edit's card says what was changed, on the same card as its sibling event", () => {
  const [en, vi] = [makeTranslator("en"), makeTranslator("vi")];
  const both = (key: string) => [en.t(key), vi.t(key)];
  expect(both(LOAN_EVENT_KEYS.loan_updated)).toEqual(["Loan updated", "Đã sửa khoản vay"]);
  expect(both(NET_WORTH_EVENT_KEYS.account_updated)).toEqual(["Account updated", "Đã sửa tài khoản"]);
  expect(both(GOAL_EVENT_KEYS.goal_updated)).toEqual(["Fund edited", "Đã sửa quỹ"]);
  // Every event a card parses has a headline in both tables.
  const keys = [...Object.values(LOAN_EVENT_KEYS), ...Object.values(NET_WORTH_EVENT_KEYS), ...Object.values(GOAL_EVENT_KEYS)];
  for (const key of keys) {
    expect(en.t(key), key).not.toBe(key);
    expect(vi.t(key), key).not.toBe(key);
  }
});

test("the wave 2a tools have their own labels", () => {
  const en = makeTranslator("en");
  const label = (tool: string) => en.t(expensesToolLabel(tool)!);
  expect(label("expenses.loan_update")).toBe("Updated a loan");
  expect(label("expenses.loan_delete")).toBe("Deleted a loan");
  expect(label("expenses.account_update")).toBe("Updated an account");
  expect(label("expenses.account_delete")).toBe("Deleted an account");
  expect(label("expenses.goal_delete")).toBe("Deleted a fund");
});

test("the fund tools are labelled by their new names and by their old goal names", () => {
  expect(expensesToolLabel("expenses.fund_add")).toBe("expenses_tool_goal_add");
  expect(expensesToolLabel("expenses.goal_add")).toBe("expenses_tool_goal_add");
  expect(expensesToolLabel("expenses.funds")).toBe(expensesToolLabel("expenses.goals"));
});

// PeriodFormatTest.kt (pay-period spec §5.2).
describe("the user's month as its days", () => {
  const today = "2026-11-05";
  test("a range in this year reads day and short month at both ends", () => {
    expect(sp(periodLabel("2026-10-15", "2026-11-14", today, "vi"))).toBe("15 thg 10 – 14 thg 11");
    expect(sp(periodLabel("2026-10-15", "2026-11-14", today, "en"))).toBe("Oct 15 – Nov 14");
  });
  test("a range crossing into a new year shows the year at both ends", () => {
    expect(sp(periodLabel("2026-12-15", "2027-01-14", today, "en"))).toBe("Dec 15, 2026 – Jan 14, 2027");
    expect(sp(periodLabel("2026-12-15", "2027-01-14", today, "vi"))).toBe("15 thg 12, 2026 – 14 thg 1, 2027");
  });
  test("a range from an earlier year shows its year", () => {
    expect(sp(periodLabel("2025-10-15", "2025-11-14", today, "en"))).toBe("Oct 15, 2025 – Nov 14, 2025");
  });
  test("a single day reads like a range end, its year only when not this one", () => {
    expect(sp(periodDay("2026-11-15", today, "vi"))).toBe("15 thg 11");
    expect(sp(periodDay("2025-11-15", today, "en"))).toBe("Nov 15, 2025");
  });
  test("the switcher shows the range only when the month starts after the 1st and the server sent its days", () => {
    expect(switcherLabel({ startDay: 1, fromDay: "2026-10-01", toDay: "2026-10-31" }, today, "en")).toBeNull();
    expect(sp(switcherLabel({ startDay: 15, fromDay: "2026-10-15", toDay: "2026-11-14" }, today, "en")!)).toBe("Oct 15 – Nov 14");
    expect(switcherLabel({ startDay: 15, fromDay: null, toDay: "2026-11-14" }, today, "en")).toBeNull();
    expect(switcherLabel({ startDay: 15, fromDay: "2026-10-15", toDay: null }, today, "en")).toBeNull();
  });
});

// MonthStartSheetTest.kt: the sheet's rules, and its state as pure functions (plan review ruling: no component test).
describe("the month-start sheet", () => {
  const NOV_20 = "2026-11-20";
  const en = makeTranslator("en");
  const vi = makeTranslator("vi");
  test("the fallback month is the first from today's on that is shorter than the start day", () => {
    // November has 30 days.
    expect(nextFallback(31, NOV_20)).toBe("2026-11");
    // December and January have 31: February 2027 is the first under 30.
    expect(nextFallback(30, NOV_20)).toBe("2027-02");
    // February 2028 has 29, which is not shorter than 29.
    expect(nextFallback(29, "2027-03-01")).toBe("2029-02");
    expect(nextFallback(15, NOV_20)).toBeNull();
    expect(nextFallback(28, NOV_20)).toBeNull();
  });
  test("the preview is the month holding today, its last day inclusive", () => {
    expect(periodPreview(15, NOV_20)).toEqual(["2026-11-15", "2026-12-14"]);
    expect(periodPreview(31, "2026-11-30")).toEqual(["2026-11-30", "2026-12-30"]);
    // Day 1 is the calendar month.
    expect(periodPreview(1, NOV_20)).toEqual(["2026-11-01", "2026-11-30"]);
  });
  test("the preview matches the server's table", () => {
    // Spec §1.1: 14/11 belongs to 2026-10 and 15/11 to 2026-11 with the month starting on the 15th.
    expect(periodPreview(15, "2026-11-14")).toEqual(["2026-10-15", "2026-11-14"]);
    expect(periodPreview(15, "2026-11-15")).toEqual(["2026-11-15", "2026-12-14"]);
    // Start 31: 2026-12, 2027-01 and 2027-02.
    expect(periodPreview(31, "2026-12-31")).toEqual(["2026-12-31", "2027-01-30"]);
    expect(periodPreview(31, "2027-02-01")).toEqual(["2027-01-31", "2027-02-27"]);
    expect(periodPreview(31, "2027-03-01")).toEqual(["2027-02-28", "2027-03-30"]);
    // Start 30 in a leap February, start 29 in a common one.
    expect(periodPreview(30, "2028-03-01")).toEqual(["2028-02-29", "2028-03-29"]);
    expect(periodPreview(29, "2027-03-01")).toEqual(["2027-02-28", "2027-03-28"]);
    // Starts 30 and 31 both start November on 30/11; December's start tells them apart.
    expect(periodPreview(30, "2026-11-30")).toEqual(["2026-11-30", "2026-12-29"]);
  });
  test("tapping the stored day again disables Save", () => {
    expect(monthStartCanSave(1, 1)).toBe(false);
    expect(monthStartCanSave(15, 1)).toBe(true);
    expect(monthStartCanSave(20, 15)).toBe(true);
    expect(monthStartCanSave(15, 15)).toBe(false);
  });
  test("the save state is enabled only for a changed day with nothing in flight", () => {
    expect(monthStartSaveState(15, 15, false)).toEqual({ enabled: false, busy: false, dirty: false, picking: true });
    expect(monthStartSaveState(20, 15, false)).toEqual({ enabled: true, busy: false, dirty: true, picking: true });
    // Pending: disabled and busy, no longer a draft to discard, and no new pick a Save on its way would drop.
    expect(monthStartSaveState(20, 15, true)).toEqual({ enabled: false, busy: true, dirty: false, picking: false });
  });
  test("no busy mark when not saving", () => {
    expect(monthStartSaveState(1, 1, false).busy).toBe(false);
    expect(monthStartSaveState(15, 1, false).busy).toBe(false);
  });
  test("the days and Last day take picks when not saving", () => {
    expect(monthStartSaveState(1, 1, false).picking).toBe(true);
    expect(monthStartSaveState(31, 1, false).picking).toBe(true);
  });
  test("Save is disabled and busy while saving, though the day changed", () => {
    expect(monthStartSaveState(15, 1, false)).toEqual({ enabled: true, busy: false, dirty: true, picking: true });
    expect(monthStartSaveState(15, 1, true)).toEqual({ enabled: false, busy: true, dirty: false, picking: false });
    expect(monthStartSaveState(1, 1, false)).toEqual({ enabled: false, busy: false, dirty: false, picking: true });
    // A failed Save ends the wait: the choice is the user's to retry or discard again.
    expect(monthStartSaveState(15, 1, false).dirty).toBe(true);
  });
  // Final review M3.
  test("the days and Last day take no pick while saving, so none is silently dropped", () => {
    expect(monthStartSaveState(15, 1, true).picking).toBe(false);
    expect(monthStartSaveState(1, 1, true).picking).toBe(false);
    expect(monthStartSaveState(15, 1, false).picking).toBe(true);
  });
  test("Last day selects 31, and shows selected whenever 31 is", () => {
    expect(LAST_DAY).toBe(31);
    expect(lastDaySelected(LAST_DAY)).toBe(true);
    expect(lastDaySelected(10)).toBe(false);
    expect(lastDaySelected(30)).toBe(false);
  });
  test("with 30 selected the note names the month that falls back, and the preview follows the selection", () => {
    expect(monthStartNote(1, NOV_20, en)).toBe(en.t("expenses_month_start_note"));
    expect(sp(monthStartPreview(1, NOV_20, en))).toBe("This month: Nov 1 – Nov 30");
    expect(monthStartNote(30, NOV_20, en)).toBe("February will start on day 28.");
    // 20 November with the month starting on the 30th: 30 October to 29 November.
    expect(sp(monthStartPreview(30, NOV_20, en))).toBe("This month: Oct 30 – Nov 29");
    expect(monthStartNote(15, NOV_20, en)).toBe(en.t("expenses_month_start_note"));
    expect(sp(monthStartPreview(15, NOV_20, en))).toBe("This month: Nov 15 – Dec 14");
  });
  test("the fallback reads the Vietnamese month name", () => {
    expect(monthStartNote(31, NOV_20, vi)).toBe("Tháng 11 sẽ bắt đầu ngày 30.");
  });
  test("the row's value is the day, 31 as the chip's Last day", () => {
    expect(monthStartValue(15, en)).toBe("15");
    expect(monthStartValue(1, en)).toBe("1");
    expect(monthStartValue(31, en)).toBe("Last day");
    expect(monthStartValue(31, vi)).toBe("Cuối tháng");
  });
  const change = (startDay: number, ...later: { currency: string; from_day: string }[]) =>
    ({ start_day: startDay, previous_start_day: 1, current_month: "2026-11", from_day: null, to_day: null, budgets_from: later });
  test("the snackbar names the day, 31 as the last day, and the first budget that starts later", () => {
    expect(startDaySavedText(change(15), NOV_20, en)).toBe("Your month now starts on day 15");
    expect(startDaySavedText(change(31), NOV_20, en)).toBe("Your month now starts on the last day");
    const vnd = { currency: "VND", from_day: "2026-11-15" };
    expect(sp(startDaySavedText(change(15, vnd), NOV_20, en))).toBe("Your month now starts on day 15. VND budget applies from Nov 15");
    expect(sp(startDaySavedText(change(31, vnd, { currency: "USD", from_day: "2026-12-15" }), NOV_20, en)))
      .toBe("Your month now starts on the last day. VND budget applies from Nov 15");
  });
  test("the snackbar reads the Vietnamese way", () => {
    const vnd = { currency: "VND", from_day: "2026-11-15" };
    expect(startDaySavedText(change(31), NOV_20, vi)).toBe("Tháng giờ bắt đầu ngày cuối tháng");
    expect(sp(startDaySavedText(change(15, vnd), NOV_20, vi))).toBe("Tháng giờ bắt đầu ngày 15. Ngân sách VND áp dụng từ 15 thg 11");
  });
});

// BudgetViewsTest.kt: the editor's "Applies from".
test("the editor names the month's first day when the month starts after the 1st", () => {
  const vi = makeTranslator("vi");
  expect(sp(vi.t("expenses_budget_applies", budgetAppliesFrom("2026-11", 15, "2026-11-15", "2026-11-20", "vi"))))
    .toBe("Áp dụng từ 15 thg 11 trở đi · các tháng trước giữ nguyên");
});

test("the editor names the month when the month starts on the 1st", () => {
  expect(budgetAppliesFrom("2026-11", 1, "2026-11-01", "2026-11-20", "vi")).toBe("Tháng 11 năm 2026");
  // An older server sends no day: the month, as before.
  expect(budgetAppliesFrom("2026-11", 15, null, "2026-11-20", "en")).toBe("November 2026");
});

// ExpensesChatCardTest.kt and ExpensesAppEntryTest.kt (pay-period spec §2.6, §5.4).
describe("cards speak the user's month", () => {
  const en = makeTranslator("en");
  const period = { periodFrom: "2026-10-15", periodTo: "2026-11-14" };
  const novemberLunch: ExpenseCard = { ...LUNCH, spentOn: "2026-11-14", ...period };
  test("a card's month and whether today is in it come from its period, else from the calendar", () => {
    expect(cardMonth(period, "2026-11-14")).toBe("2026-10");
    expect(cardMonth({}, "2026-11-14")).toBe("2026-11");
    expect(cardMonth({ ...period, periodFrom: "x" }, "2026-11-14")).toBe("2026-11");
    expect(inPeriod(period, "2026-11-14")).toBe(true);
    expect(inPeriod(period, "2026-11-15")).toBe(false);
    expect(inPeriod(period, "2026-10-14")).toBe(false);
    expect(inPeriod({}, "2026-11-14")).toBeNull();
    expect(inPeriod(without(period, "periodTo"), "2026-11-14")).toBeNull();
  });
  test("an expense card reads its period params, and none on an older card", () => {
    const params = { expenseId: "e1", amount: "14", currency: "USD", category: "food", spentOn: "2026-11-14", monthTotal: "326.50" };
    const card: components["schemas"]["ChatCard"] = { app_id: "expenses", title: "Lunch", params: { ...params, ...period } };
    expect(expenseCardOf(card)).toMatchObject(period);
    expect(expenseCardOf({ ...card, params })).toMatchObject({ periodFrom: null, periodTo: null });
  });
  test("an expense in the user's month reads this month while today is in it", () => {
    expect(expenseMonthLine(novemberLunch, "2026-11-10", "Food", en)).toBe("This month on food: $326.50");
  });
  test("an expense in a past user's month reads as its days", () => {
    expect(sp(expenseMonthLine(novemberLunch, "2026-11-20", "Food", en))).toBe("Oct 15 – Nov 14 on food: $326.50");
  });
  test("an expense card without a period keeps the calendar month wording", () => {
    expect(expenseMonthLine({ ...LUNCH, spentOn: "2026-09-20" }, day, "Food", en)).toBe("September on food: $326.50");
    expect(expenseMonthLine(LUNCH, day, "Food", en)).toBe("This month on food: $326.50");
  });
  test("an expense card whose period starts on the 1st keeps the calendar month wording", () => {
    const september = { ...LUNCH, spentOn: "2026-09-20", periodFrom: "2026-09-01", periodTo: "2026-09-30" };
    expect(expenseMonthLine(september, day, "Food", en)).toBe("September on food: $326.50");
  });
  const budget: BudgetCard = {
    currency: "USD", totalLimit: "1000", totalSpent: "616.50", dailyLeft: "14.20", fromMonth: "2026-10", categoryCount: 4,
    cardId: "c1", ...period,
  };
  test("a budget card reads its period params", () => {
    const params: Record<string, string> = {
      currency: "USD", totalLimit: "1000", totalSpent: "616.50", dailyLeft: "14.20", fromMonth: "2026-10", categoryCount: "4",
      openBudget: "USD", event: "budget_set", ...period,
    };
    expect(budgetCardOf({ app_id: "expenses", title: "USD", params, id: "c1" })).toEqual(budget);
  });
  test("the budget card shows the per-day line only while today is in its period", () => {
    // fromMonth is October, yet 10/11 is in the 15/10 to 14/11 month: the line stays.
    expect(budgetDailyLeft(budget, "2026-11-10")).toBe("14.20");
    expect(budgetDailyLeft(budget, "2026-11-15")).toBeNull();
    // An older card: while today is in fromMonth's calendar month.
    const older = { ...budget, periodFrom: null, periodTo: null };
    expect(budgetDailyLeft(older, "2026-10-20")).toBe("14.20");
    expect(budgetDailyLeft(older, "2026-11-10")).toBeNull();
    expect(budgetDailyLeft({ ...budget, dailyLeft: null }, "2026-11-10")).toBeNull();
  });
  test("the budget card's from line names the period's first day when the month starts after the 1st", () => {
    expect(sp(budgetScopeFrom(budget, "2026-11-10", "en"))).toBe("Oct 15");
    expect(sp(en.plural("expenses_card_budget_scope", 4, budgetScopeFrom(budget, "2026-11-10", "en"), 4))).toBe("From Oct 15 · 4 categories");
  });
  test("the budget card's from line is the month's name when the period starts on the 1st", () => {
    expect(budgetScopeFrom({ ...budget, periodFrom: "2026-10-01", periodTo: "2026-10-31" }, "2026-11-10", "en")).toBe("October 2026");
    expect(budgetScopeFrom({ ...budget, periodFrom: null, periodTo: null }, "2026-11-10", "en")).toBe("October 2026");
  });
  test("the budget card's from line keeps the calendar name when the period is of another month", () => {
    expect(budgetScopeFrom({ ...budget, periodFrom: "2026-11-15", periodTo: "2026-12-14" }, "2026-11-10", "en")).toBe("October 2026");
  });
});

// AssetsLogicTest.kt (pay-period spec §2.5).
describe("the net worth's change line", () => {
  test("the change line names the previous point's day when the month starts after the 1st", () => {
    const previous = { month: "2026-10", net: "100", day: "2026-11-14" };
    expect(sp(changeSinceDay(15, previous, "2026-11-20", "en")!)).toBe("Nov 14");
    expect(sp(changeSinceDay(15, previous, "2026-11-20", "vi")!)).toBe("14 thg 11");
    // Another year's day carries its year.
    expect(sp(changeSinceDay(15, previous, "2027-01-03", "en")!)).toBe("Nov 14, 2026");
  });
  test("the change line keeps the month wording on day 1, an older server or a point without a day", () => {
    const previous = { month: "2026-10", net: "100", day: "2026-10-31" };
    expect(changeSinceDay(1, previous, day, "en")).toBeNull();
    expect(changeSinceDay(null, previous, day, "en")).toBeNull();
    expect(changeSinceDay(undefined, previous, day, "en")).toBeNull();
    expect(changeSinceDay(15, { ...previous, day: null }, day, "en")).toBeNull();
    expect(changeSinceDay(15, { month: "2026-10", net: "100" }, day, "en")).toBeNull();
    expect(changeSinceDay(15, { ...previous, day: "soon" }, day, "en")).toBeNull();
    expect(changeSinceDay(15, undefined, day, "en")).toBeNull();
  });
});
