import type { components } from "@/generated/api";
import type { IconName } from "@/generated/icons";
import type { Accent, AppNotification, NotificationArg } from "@/platform/AppEntry";
import {
  addDays, addMonths, clampDay, dayOrNull, daysBetween, daysInMonth, deviceTimeZone, monthName, monthOf, monthYearLabel, ymdIn,
} from "@/platform/dates";
import type { Locale, Translator } from "@/platform/i18n";
import type { UserMessage } from "@/platform/userMessage";
import type {
  AccountEdit, AccountIn, AccountOut, BalanceIn, CategoryDeleted, CategoryOut, CurrencyBudget, Expense, ExpenseIn, ExpenseUpdate, LoanIn,
  ExpenseSettingsChange, FundOption, GoalIn, GoalOut, IncomeIn, IncomeOut, LoanOut, MonthNet, RepayIn,
} from "./expensesApi";

export { relativeDay } from "@/platform/dates";

/** Expenses' hue (spec §1), one value for the entry, the screen and the card so they cannot drift apart. */
export const EXPENSES_ACCENT: Accent = "sky";

/** Expenses' own error codes (apps/expenses/service/api.py) and their same-named strings. */
export const EXPENSES_MESSAGES: Record<string, UserMessage> = {
  expenses_not_found: { key: "expenses_not_found" },
  expenses_unknown_category: { key: "expenses_unknown_category" },
  expenses_budget_incomplete: { key: "expenses_budget_incomplete" },
  expenses_bad_day: { key: "expenses_bad_day" },
  expenses_no_budget: { key: "expenses_no_budget" },
  expenses_custom_categories_off: { key: "expenses_custom_categories_off" },
  expenses_category_name_required: { key: "expenses_category_name_required" },
  expenses_category_limit: { key: "expenses_category_limit" },
  expenses_category_locked: { key: "expenses_category_locked" },
  expenses_bad_account_type: { key: "expenses_bad_account_type" },
  expenses_account_limit: { key: "expenses_account_limit" },
  expenses_future_date: { key: "expenses_future_date" },
  expenses_date_too_old: { key: "expenses_date_too_old" },
  expenses_history_full: { key: "expenses_history_full" },
  expenses_repay_over: { key: "expenses_repay_over" },
  expenses_repay_before_loan: { key: "expenses_repay_before_loan" },
  expenses_repayments_full: { key: "expenses_repayments_full" },
  expenses_goal_limit: { key: "expenses_goal_limit" },
  expenses_contributions_full: { key: "expenses_contributions_full" },
  expenses_goal_overdrawn: { key: "expenses_goal_overdrawn" },
  expenses_goal_account: { key: "expenses_goal_account" },
  expenses_goal_linked: { key: "expenses_goal_linked" },
  expenses_goal_currency: { key: "expenses_goal_currency" },
  expenses_bad_fund: { key: "expenses_bad_fund" },
};

/** The category every expense of a deleted one moves to (apps/expenses/service/categories.py `OTHER`). */
export const OTHER_KEY = "other";
/**
 * The seven seeded defaults (categories.py `DEFAULTS`, ExpenseCategory.kt DefaultCategory), in their order: the keys
 * that carry a label and a glyph of their own until the user renames them or gives them an emoji.
 */
export const DEFAULT_KEYS = ["food", "transport", "shopping", "bills", "entertainment", "health", "other"] as const;
const isDefault = (key: string): key is (typeof DEFAULT_KEYS)[number] => (DEFAULT_KEYS as readonly string[]).includes(key);

/** A default's own label key; any other key reads as Other's. */
export const defaultLabelKey = (key: string): string => `expenses_category_${isDefault(key) ? key : OTHER_KEY}`;
export const defaultIcon = (key: string): IconName => `expenses_ic_${isDefault(key) ? key : OTHER_KEY}`;

/** One category as the screen draws it: a label, and an emoji or else a glyph. */
export type CategoryLook = { label: string; emoji: string | null; icon: IconName };

/**
 * ExpenseCategory.kt lookOf: `key` as the user named it, or as the default reads. A key missing from the list (deleted
 * while this month was loaded) reads as Other, where its expenses now are. A custom category with no emoji takes
 * Other's glyph.
 */
export function lookOf(key: string, categories: readonly CategoryOut[], t: (key: string) => string): CategoryLook {
  const row = categories.find((c) => c.key === key) ?? categories.find((c) => c.key === OTHER_KEY);
  const shown = row?.key ?? key;
  return { label: row?.name ?? t(defaultLabelKey(shown)), emoji: row?.emoji ?? null, icon: defaultIcon(shown) };
}

/**
 * The Undo snackbar's text once a category is deleted (ExpensesScreen.kt deleteCategory): "Category deleted" when it
 * held no expenses, else how many moved and where, Other by its current name.
 */
export function categoryDeletedText(
  deleted: CategoryDeleted, categories: readonly CategoryOut[], { t, plural }: Pick<Translator, "t" | "plural">,
): string {
  const moved = deleted.moved_expense_ids.length;
  return moved === 0
    ? t("expenses_category_deleted")
    : plural("expenses_category_moved", moved, moved, lookOf(OTHER_KEY, categories, t).label);
}

const GRAPHEMES = new Intl.Segmenter(undefined, { granularity: "grapheme" });
/** One emoji (CategoriesSheet.kt firstGrapheme): the first grapheme of what was typed, so a skin tone or a flag stays whole. */
export const firstGrapheme = (text: string): string => GRAPHEMES.segment(text)[Symbol.iterator]().next().value?.segment ?? "";

/**
 * What the emoji field keeps when typing turns `old` into `typed` (CategoriesSheet.kt nextEmoji): the emoji just
 * typed, before or after the old one, so picking a second emoji replaces the first instead of being cut.
 */
export const nextEmoji = (old: string, typed: string): string =>
  firstGrapheme((typed.startsWith(old) ? typed.slice(old.length) : "") || typed);

// Intl's ISO 4217 list, read once: Java's Currency.getInstance refuses a code it does not know, and so does this.
const KNOWN_CURRENCIES = new Set(Intl.supportedValuesOf("currency"));
// BigDecimal.setScale(2, HALF_EVEN).toPlainString(): two decimals, no grouping, "." whatever the language.
const PLAIN = new Intl.NumberFormat("en-US", {
  minimumFractionDigits: 2, maximumFractionDigits: 2, useGrouping: false, roundingMode: "halfEven",
});

// One formatter per language and currency: a month list formats up to 500 rows per render.
const FORMATS = new Map<string, Intl.NumberFormat>();

/**
 * `amount` is the server's decimal string, `currency` ISO 4217, `locale` the app language (ExpenseFormat.kt).
 * Never through a float: Intl formats a decimal string exactly. The currency's own fraction digits are Intl's
 * (VND and JPY 0, USD 2), rounded half to even as Java's NumberFormat does.
 */
export function formatMoney(amount: string, currency: string, locale: string): string {
  const value = amount as Intl.StringNumericLiteral;
  if (!KNOWN_CURRENCIES.has(currency)) return `${PLAIN.format(value)} ${currency}`;
  const key = `${locale}|${currency}`;
  let format = FORMATS.get(key);
  if (format === undefined) {
    format = new Intl.NumberFormat(locale, { style: "currency", currency, roundingMode: "halfEven" });
    FORMATS.set(key, format);
  }
  return format.format(value);
}

/**
 * ExpensesAppEntry.kt notification(): Expenses' budget and loan pushes. The keys are `apps/expenses/service/triggers.py`'s data:
 * the server sends numbers and keys, never a sentence, and this words them in the device's language. An empty value is
 * an absent one; a push missing a number it needs is dropped rather than shown with a hole in it. React-free: the
 * service worker bundles it.
 */
export function expensesNotification(data: Readonly<Record<string, string>>, locale: Locale): AppNotification | null {
  const text = (key: string): string | null => (data[key]?.trim() ? data[key] : null);

  const money = (key: string): NotificationArg | null => {
    const amount = text(key);
    const currency = text("currency");
    return amount === null || currency === null || decimalOf(amount) === null ? null : formatMoney(amount, currency, locale);
  };

  // A custom category is named by the user's own words, a default (or a vanished key) by its string.
  const label = (key: string, name: string): NotificationArg | null => {
    const named = text(name);
    if (named !== null) return named;
    const category = text(key);
    return category === null ? null : { key: defaultLabelKey(category) };
  };

  const warning = (titleKey: string, bodyKey: string, ...body: string[]): AppNotification | null => {
    const args = body.map(money);
    const category = label("category", "categoryName");
    if (category === null || args.some((a) => a === null)) return null;
    return { titleKey, bodyKey, bodyArgs: args as NotificationArg[], titleArgs: [category], params: {} };
  };

  const recap = (): AppNotification | null => {
    const week = money("weekSpent");
    const previous = money("previousWeekSpent");
    if (week === null || previous === null) return null;
    const daily = money("dailyLeft");
    const near = text("nearCategory") === null ? null : label("nearCategory", "nearCategoryName");
    const percent = text("nearPercent");
    const hasPercent = percent !== null && /^[+-]?\d+$/.test(percent) && Math.abs(Number(percent)) <= 2 ** 31;
    const [bodyKey, rest]: [string, NotificationArg[]] =
      daily !== null && near !== null && hasPercent
        ? ["expenses_push_recap_body_near", [daily, near, percent]]
        : daily !== null
          ? ["expenses_push_recap_body_daily", [daily]]
          : ["expenses_push_recap_body", []];
    return { titleKey: "expenses_push_recap_title", bodyKey, bodyArgs: [week, previous, ...rest], params: {} };
  };

  switch (data.type) {
    case "expenses_budget_pace":
      return warning("expenses_push_pace_title", "expenses_push_pace_body", "projectedOver", "dailyLeft", "limit");
    case "expenses_budget_80":
      return warning("expenses_push_80_title", "expenses_push_80_body", "spent", "limit", "dailyLeft");
    case "expenses_budget_full":
      return warning("expenses_push_full_title", "expenses_push_full_body", "spent", "limit");
    case "expenses_weekly_recap":
      return recap();
    case "expenses_loan_due":
      return loanDueNotification(data, locale, ymdIn(Date.now(), deviceTimeZone()));
    default:
      return null;
  }
}

/**
 * What the editor's fields hold, as typed (ExpenseEditor.kt ExpenseDraft). `day` is "YYYY-MM-DD"; `fund` is the goal
 * that pays for it (spec §1.2), absent or null for none.
 */
export type ExpenseDraft = {
  amount: string; currency: string; title: string; category: string; day: string; fund?: string | null;
};

// The server's bounds (apps/expenses/service/models.py): > 0, 2 decimals, 12 digits; a 1..120 title.
// Ruling: a regex, not BigDecimal. It refuses ".5", "+5" and exponents, which the decimal keypad cannot type.
// Ruling P3-7: a trailing separator ("14.", "14,") is accepted, as BigDecimal does, and dropped from the body.
const AMOUNT = /^\d{1,10}(\.\d{0,2})?$/;
const CURRENCY = /^[A-Z]{3}$/;
const amountOf = (d: { amount: string }): string => d.amount.trim().replaceAll(",", ".");
const wireAmount = (d: { amount: string }): string => amountOf(d).replace(/\.$/, "");

export const amountValid = (value: string): boolean => {
  const amount = amountOf({ amount: value });
  return AMOUNT.test(amount) && /[1-9]/.test(amount);
};

export const draftValid = (d: Pick<ExpenseDraft, "amount" | "title" | "currency">): boolean => {
  const title = d.title.trim().length;
  return amountValid(d.amount) && title >= 1 && title <= 120 && CURRENCY.test(d.currency);
};

/** The wire body; only for a valid draft. `fund` is always sent, null included (ruling 1). */
export const draftToInput = (d: ExpenseDraft): ExpenseIn => ({
  amount: wireAmount(d), currency: d.currency, title: d.title.trim(), category: d.category, spent_on: d.day,
  fund: d.fund ?? null,
});

/** Every field, so an edit is one PATCH; the server only sets what it is given, and a null fund clears it (spec §1.2). */
export const draftToUpdate = (d: ExpenseDraft): ExpenseUpdate => draftToInput(d);

export const draftToInputOrNull = (d: ExpenseDraft): ExpenseIn | null => (draftValid(d) ? draftToInput(d) : null);

// BigDecimal.toPlainString for an exponent form: exact from the string, no grouping, "." whatever the language.
const EXPANDED = new Intl.NumberFormat("en-US", { useGrouping: false, maximumFractionDigits: 20 });

/** The server may answer "1E+2" (Ruling P3-7): the editor opens on "100", which the amount field accepts. */
const plainAmount = (amount: string): string =>
  /[eE]/.test(amount) ? EXPANDED.format(amount as Intl.StringNumericLiteral) : amount;

/**
 * `e` as the editor opens it (ExpenseEditor.kt ExpenseDraft.of). A category missing from `categories` was deleted while
 * the month was loaded: the server has moved the expense to Other, so the draft says so too, a chip is selected, and
 * Save does not send a dead key. An empty list is no evidence: nothing loaded says the key is gone.
 */
export const draftOf = (e: Expense, categories: readonly CategoryOut[]): ExpenseDraft => ({
  amount: plainAmount(e.amount), currency: e.currency, title: e.title,
  category: categories.length === 0 || categories.some((c) => c.key === e.category) ? e.category : OTHER_KEY,
  day: e.spent_on,
  // Kept as it is, a deleted goal's included (ruling 3).
  fund: e.fund ?? null,
});

/** The user's funds an expense in `currency` may be paid from (ExpenseEditor.kt fundsIn, spec §4.5), reached ones too. */
export const fundsIn = (funds: readonly FundOption[], currency: string): FundOption[] =>
  funds.filter((f) => f.currency === currency);

/**
 * Another currency (ExpenseEditor.kt ExpenseDraft.withCurrency, ruling 9): a fund in another currency cannot pay for
 * the expense, so it goes, and so does one deleted since. The same currency again changes nothing.
 */
export function draftWithCurrency(d: ExpenseDraft, code: string, funds: readonly FundOption[]): ExpenseDraft {
  if (code === d.currency) return d;
  const fund = d.fund ?? null;
  return { ...d, currency: code, fund: fund !== null && fundsIn(funds, code).some((f) => f.id === fund) ? fund : null };
}

/** IncomeLogic.kt INCOME_EVENTS: the income card's events (apps/expenses/service/tools.py `_income_card`, audit A3). */
export const INCOME_EVENTS: readonly string[] = ["income_logged", "income_updated"];

/** IncomeLogic.kt INCOME_GLYPH (ruling 13), drawn where an expense row draws its category. */
export const INCOME_GLYPH = "💵";

/** IncomeLogic.kt incomeKey: an income row's list key, never an expense's bare id, a day or a fixed key. */
export const incomeKey = (id: string): string => `income-${id}`;

/** IncomeLogic.kt incomeAmountText: an income's amount as its row and its card show it, "+₫20,000,000". */
export const incomeAmountText = (amount: string, currency: string, locale: string): string =>
  `+${formatMoney(amount, currency, locale)}`;

/** IncomeLogic.kt IncomeDraft: the income sheet's fields as typed (spec §4.4). `day` is "YYYY-MM-DD". */
export type IncomeDraft = { amount: string; currency: string; title: string; day: string };

/** The server's bounds, as an expense draft's: an Amount, a 1..120 title, an ISO code. */
export const incomeDraftValid = (d: IncomeDraft): boolean => draftValid(d);

/** The whole income: a PUT is a whole edit. Only for a valid draft. */
export const incomeDraftToInput = (d: IncomeDraft): IncomeIn =>
  ({ amount: wireAmount(d), currency: d.currency, title: d.title.trim(), received_on: d.day });

export const incomeDraftOf = (i: IncomeOut): IncomeDraft =>
  ({ amount: plainAmount(i.amount), currency: i.currency, title: i.title, day: i.received_on });

/**
 * IncomeLogic.kt newIncome: the ring's currency, else the newest expense's, else the language's; today, or a past
 * `month`'s last day (`toDay` when the server sends it), as a new expense's.
 */
export const incomeDraftNew = (
  selected: string | null, recent: readonly string[], month: string, toDay: string | null, today: string, locale: Locale,
): IncomeDraft =>
  ({ amount: "", currency: newExpenseCurrency(selected, recent, locale), title: "", day: newExpenseDay(month, toDay, today) });

/** The income as a restore body: Undo puts back exactly what DELETE answered. */
export const incomeToInput = (i: IncomeOut): IncomeIn =>
  ({ amount: i.amount, currency: i.currency, title: i.title, received_on: i.received_on });

/**
 * `recent` = currencies of the loaded month, newest expense first. The web app language carries no region, so the
 * locale's currency is VND for Vietnamese and USD otherwise (Global Constraints' deviation).
 */
export const defaultCurrency = (recent: readonly string[], locale: Locale): string =>
  recent[0] ?? (locale === "vi" ? "VND" : "USD");

/**
 * A new expense's currency (ExpenseEditor.kt newExpenseCurrency): the chip on screen, so the expense lands in the list
 * being looked at; else `defaultCurrency`. `selected` is null only with no chips.
 */
export const newExpenseCurrency = (selected: string | null, recent: readonly string[], locale: Locale): string =>
  selected ?? defaultCurrency(recent, locale);

/**
 * The currency select (ExpenseEditor.kt currencyOptions): the month's `currencies` (the chips, the selected one among
 * them), the locale's, and the draft's own, which an edit must still offer (spec §2.4).
 */
export const currencyOptions = (currencies: readonly string[], draftCurrency: string, locale: Locale): string[] =>
  [...new Set([...currencies, defaultCurrency([], locale), draftCurrency])];

/**
 * A new expense's day (ExpenseEditor.kt newExpenseDay): `today` in the current month; in a past `month` ("YYYY-MM"),
 * its last day, so the expense lands in the month on screen instead of vanishing into today's. `toDay` is that last
 * day as the server cuts the user's month (pay-period spec §5.5), the calendar month's end from an older server.
 * Against today, not by key: a month starting on the 15th is current while its key's calendar month is already past.
 */
export const newExpenseDay = (month: string, toDay: string | null, today: string): string =>
  clampDay(toDay ?? `${month}-${String(daysInMonth(month)).padStart(2, "0")}`, today);

/** An amount as typed: whole digits, then a "." or "," the parsers both read as the decimal point. */
const TYPED_AMOUNT = /^(\d+)([.,]\d*)?$/;

/**
 * An amount field's digits grouped in threes with the language's separator, and its decimal point as the language
 * writes it (ExpenseFormat.kt AmountGrouping): "2800000" shows as "2,800,000" (en) or "2.800.000" (vi). Display only,
 * for a field not being typed in: Vietnamese groups with "." and the parsers read "," as a decimal point, so a grouped
 * string never parses back, and the draft keeps the text as typed. Text that is not an amount yet shows as typed.
 */
export function groupAmount(text: string, locale: Locale): string {
  const m = TYPED_AMOUNT.exec(text);
  if (!m) return text;
  const { group, decimal } = separatorsOf(locale);
  const whole = m[1].replace(/\B(?=(\d{3})+$)/g, group);
  return m[2] === undefined ? whole : `${whole}${decimal}${m[2].slice(1)}`;
}

const SEPARATORS = new Map<Locale, { group: string; decimal: string }>();
/** The language's grouping and decimal separators, as Intl writes a number large enough to group. */
function separatorsOf(locale: Locale): { group: string; decimal: string } {
  let found = SEPARATORS.get(locale);
  if (found === undefined) {
    const parts = new Intl.NumberFormat(locale).formatToParts(1234567.5);
    found = {
      group: parts.find((p) => p.type === "group")?.value ?? ",",
      decimal: parts.find((p) => p.type === "decimal")?.value ?? ".",
    };
    SEPARATORS.set(locale, found);
  }
  return found;
}

/** BigDecimal as its unscaled value and scale: the value is `unscaled × 10^-scale`, and the scale is kept, as Java's is. */
export type Decimal = { unscaled: bigint; scale: number };

const ZERO = BigInt(0);
const TEN = BigInt(10);
const DECIMAL_ZERO: Decimal = { unscaled: ZERO, scale: 0 };

/** A server decimal string as BigDecimal's unscaled value and scale ("1.5E-1" is 15 at scale 2); null for one that
 *  BigDecimal would refuse. */
function decimalOf(s: string): Decimal | null {
  const m = /^([+-]?)(\d*)(?:\.(\d*))?(?:[eE]([+-]?\d+))?$/.exec(s.trim());
  const digits = m ? `${m[2]}${m[3] ?? ""}` : "";
  if (!m || digits === "") return null;
  const unscaled = BigInt(digits);
  return { unscaled: m[1] === "-" ? -unscaled : unscaled, scale: (m[3] ?? "").length - Number(m[4] ?? "0") };
}

/** A server amount Kotlin would read with BigDecimal(…), which throws on garbage; here garbage reads as 0. */
const amountOrZero = (s: string): Decimal => decimalOf(s) ?? DECIMAL_ZERO;

/** `d`'s unscaled value at `scale`, which is at least `d.scale`: exact, as BigDecimal aligns two scales. */
const unscaledAt = (d: Decimal, scale: number): bigint => d.unscaled * TEN ** BigInt(scale - d.scale);

/** BigDecimal.compareTo: -1, 0 or 1, scale ignored ("1.0" equals "1"). */
function compareDecimals(a: Decimal, b: Decimal): number {
  const scale = Math.max(a.scale, b.scale);
  const x = unscaledAt(a, scale);
  const y = unscaledAt(b, scale);
  return x < y ? -1 : x > y ? 1 : 0;
}

/** BigDecimal.compareTo(…) == 0 on two server strings: "300000" and "300000.00" are the same amount. A string that is
 *  no decimal is the same as nothing. */
export function sameAmount(a: string, b: string): boolean {
  const x = decimalOf(a);
  const y = decimalOf(b);
  return x !== null && y !== null && compareDecimals(x, y) === 0;
}

/** BigDecimal.add: the larger scale. */
function addDecimals(a: Decimal, b: Decimal): Decimal {
  const scale = Math.max(a.scale, b.scale);
  return { unscaled: unscaledAt(a, scale) + unscaledAt(b, scale), scale };
}

/** BigDecimal.toPlainString: no exponent, no grouping, "." whatever the language. */
function plainOf(d: Decimal): string {
  if (d.scale <= 0) return (d.unscaled * TEN ** BigInt(-d.scale)).toString();
  const digits = (d.unscaled < ZERO ? -d.unscaled : d.unscaled).toString().padStart(d.scale + 1, "0");
  return `${d.unscaled < ZERO ? "-" : ""}${digits.slice(0, -d.scale)}.${digits.slice(-d.scale)}`;
}

/**
 * ExpensesScreen.kt comparisonText's arithmetic: `current - previous` exactly, as BigDecimal subtracts, and
 * `amount` its absolute value as toPlainString writes it (the larger scale, never below 0). null when the two are
 * equal: an unchanged month has no direction to point, and "↑ $0.00" would read as a rise. null too when either is
 * not a decimal: no line beats a wrong one.
 */
export function comparisonOf(current: string, previous: string): { down: boolean; amount: string } | null {
  const a = decimalOf(current);
  const b = decimalOf(previous);
  if (a === null || b === null) return null;
  const scale = Math.max(a.scale, b.scale, 0);
  const difference = unscaledAt(a, scale) - unscaledAt(b, scale);
  if (difference === ZERO) return null;
  return { down: difference < ZERO, amount: plainOf({ unscaled: difference < ZERO ? -difference : difference, scale }) };
}

/** Whether a server amount is above 0 (BigDecimal.signum() > 0). */
export const isPositive = (amount: string): boolean => amountOrZero(amount).unscaled > ZERO;

/** The budget editor's fields: one limit per category key, as typed (BudgetEditor.kt BudgetDraft). */
export type BudgetDraft = { limits: Record<string, string> };

/**
 * One limit as typed (BudgetEditor.kt BudgetDraft.parse): BigDecimal's own grammar after a comma becomes the point, so
 * "3000,5" is 3000.5 and "3,000.5" is no number. The server's Limit (models.py): >= 0, 2 decimals, 12 digits.
 */
export function parseLimit(text: string): Decimal | null {
  const d = decimalOf(text.trim().replaceAll(",", "."));
  if (d === null || d.unscaled < ZERO) return null;
  // BigDecimal.precision(): the unscaled value's digits, 1 for 0.
  const precision = d.unscaled.toString().length;
  return d.scale <= 2 && precision - d.scale <= 10 ? d : null;
}

/**
 * Every field parses, and each of `keys` (the user's current categories) has one (BudgetEditor.kt BudgetDraft.isValid):
 * a category a reload added while the editor was open is an empty row, and a PUT without it is incomplete.
 */
export const budgetDraftValid = (d: BudgetDraft, keys: readonly string[]): boolean => {
  const all = new Set([...Object.keys(d.limits), ...keys]);
  return all.size > 0 && [...all].every((key) => parseLimit(d.limits[key] ?? "") !== null);
};

/** Whether an inactive budget has a suggestion worth the "Suggested from" banner: one above 0 (BudgetEditor.kt). */
export const suggestsAnything = (budget: CurrencyBudget): boolean =>
  !budget.active && Object.values(budget.suggested ?? {}).some(isPositive);

/** The live Total as toPlainString writes it: every limit that parses; a bad one counts as nothing until fixed. */
export const budgetDraftTotal = (d: BudgetDraft): string =>
  plainOf(Object.values(d.limits).reduce((sum, v) => addDecimals(sum, parseLimit(v) ?? DECIMAL_ZERO), DECIMAL_ZERO));

/** The PUT's limits: plain decimal strings, never "3E+6". Only for a valid draft. */
export const budgetDraftToLimits = (d: BudgetDraft): Record<string, string> =>
  Object.fromEntries(Object.entries(d.limits).map(([key, v]) => [key, plainOf(parseLimit(v)!)]));

/** BigDecimal.stripTrailingZeros().toPlainString(): "15.00" reads "15"; an amount that is no decimal reads empty. */
function shownLimit(amount: string): string {
  const d = decimalOf(amount);
  if (d === null) return "";
  let { unscaled, scale } = d;
  while (scale > 0 && unscaled % TEN === ZERO) {
    unscaled /= TEN;
    scale -= 1;
  }
  return plainOf({ unscaled, scale });
}

/**
 * The editor's fields as it opens (BudgetEditor.kt BudgetDraft.of): an active budget on its limits, an inactive one on
 * last month's spending (spec §3.3); a category in neither is an empty field. One field per category, in their order.
 */
export function budgetDraftOf(budget: CurrencyBudget, categories: readonly CategoryOut[]): BudgetDraft {
  // A Map, not an object: a key is the user's, and must never meet Object.prototype's.
  const known = new Map(budget.active ? budget.rows.map((r) => [r.category, r.limit]) : Object.entries(budget.suggested ?? {}));
  return { limits: Object.fromEntries(categories.map((c) => [c.key, shownLimitOrEmpty(known.get(c.key))])) };
}
const shownLimitOrEmpty = (amount: string | undefined): string => (amount === undefined ? "" : shownLimit(amount));

/** BudgetViews.kt BarTone: a bar's colour against its limit. */
export type BarTone = "normal" | "warning" | "over";

/** Spec §3.1: primary under 80%, amber from 80%, red over; spending under a 0 limit is over. */
export function barTone(spent: string, limit: string): BarTone {
  const s = amountOrZero(spent);
  const l = amountOrZero(limit);
  if (compareDecimals(s, l) > 0) return "over";
  const times = (d: Decimal, k: number): Decimal => ({ unscaled: d.unscaled * BigInt(k), scale: d.scale });
  return l.unscaled > ZERO && compareDecimals(times(s, 10), times(l, 8)) >= 0 ? "warning" : "normal";
}

/** spent / limit as a layout fraction in 0..1 (BudgetViews.kt fractionOf); the one place a float is right. */
export function fractionOf(spent: string, limit: string): number {
  if (amountOrZero(limit).unscaled <= ZERO) return isPositive(spent) ? 1 : 0;
  const fraction = Number(spent) / Number(limit);
  return Number.isFinite(fraction) ? Math.min(1, Math.max(0, fraction)) : 0;
}

/**
 * What the ring says inside (BudgetViews.kt BudgetHero): `remaining`'s absolute value, and whether it is over. A
 * budget exactly spent has 0 left.
 */
export function ringFigureOf(remaining: string): { amount: string; over: boolean } {
  const d = amountOrZero(remaining);
  return { amount: plainOf({ unscaled: d.unscaled < ZERO ? -d.unscaled : d.unscaled, scale: d.scale }), over: d.unscaled < ZERO };
}

/** How far `spent` is over `limit`, as toPlainString writes it: an over row's "Over X" (BudgetViews.kt BudgetBar). */
export const overBy = (spent: string, limit: string): string => comparisonOf(spent, limit)?.amount ?? "0";

/** The full row as a create/restore body: Undo puts back exactly what was deleted, its fund included. */
export const expenseToInput = (e: Expense): ExpenseIn =>
  ({ amount: e.amount, currency: e.currency, title: e.title, category: e.category, spent_on: e.spent_on, fund: e.fund ?? null });

/**
 * What expenses.log / expenses.update put in their card (apps/expenses/service/tools.py `_card`). `spentOn` is
 * "YYYY-MM-DD"; `cardId` is the platform's id for this one card, null on cards stored before it existed.
 * `categoryName`/`categoryEmoji` are the category as the user named it when the card was made: null for a default's
 * own name, and on a card stored before categories were the user's. `monthLimit` is the category's limit that month:
 * null with no active budget or on a card from before budgets.
 */
export type ExpenseCard = {
  expenseId: string; title: string; amount: string; currency: string; categoryKey: string;
  categoryName: string | null; categoryEmoji: string | null; spentOn: string; monthTotal: string; monthLimit: string | null;
  event: "logged" | "updated"; cardId: string | null;
  // The user's month holding it (pay-period spec §2.6), inclusive; null on a card from before it, or a malformed one.
  periodFrom: string | null; periodTo: string | null;
};

/** A card's `periodFrom` and `periodTo` (pay-period spec §2.6), both or neither: a half-readable pair is none. */
function periodOf(params: Readonly<Record<string, string>>): { periodFrom: string; periodTo: string } | null {
  const periodFrom = dayOrNull(params.periodFrom);
  const periodTo = dayOrNull(params.periodTo);
  return periodFrom !== null && periodTo !== null ? { periodFrom, periodTo } : null;
}
const periodParams = (params: Readonly<Record<string, string>>) => periodOf(params) ?? { periodFrom: null, periodTo: null };

/**
 * The month a card opens (ExpensesChatCard.kt cardMonth, spec §2.6): the one holding `periodFrom`, so a card under a
 * month starting on the 15th lands on the month its day belongs to; without it, `day`'s calendar month, as before.
 */
export const cardMonth = (params: Readonly<Record<string, string>>, day: string): string =>
  monthOf(periodOf(params)?.periodFrom ?? day);

/**
 * Whether `today` is in the card's month: null without a readable `periodFrom`/`periodTo` (the caller then falls back).
 * From a card's params, or from the two days a parsed card holds.
 */
export function inPeriod(
  ...args: [params: Readonly<Record<string, string>>, today: string] | [from: string | null, to: string | null, today: string]
): boolean | null {
  if (args.length === 2) {
    const period = periodOf(args[0]);
    return period === null ? null : inPeriod(period.periodFrom, period.periodTo, args[1]);
  }
  const [from, to, today] = args;
  return from === null || to === null ? null : from <= today && today <= to;
}

/** Kotlin's toBigDecimalOrNull: a plain or exponent-form decimal. */
const DECIMAL = /^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/;
const decimalOrNull = (s: string | undefined): string | null => (s !== undefined && DECIMAL.test(s) ? s : null);

/** null for anything that is not a well-formed Expenses card; the caller then draws the default card. */
export function expenseCardOf(card: components["schemas"]["ChatCard"]): ExpenseCard | null {
  const p = card.params ?? {};
  const { expenseId, currency, category } = p;
  const amount = decimalOrNull(p.amount);
  const spentOn = dayOrNull(p.spentOn);
  const monthTotal = decimalOrNull(p.monthTotal);
  if (expenseId === undefined || amount === null || currency === undefined || category === undefined || spentOn === null
    || monthTotal === null) {
    return null;
  }
  return {
    expenseId, title: card.title, amount, currency, categoryKey: category,
    // An empty string is no name: the server writes "" for a default's.
    categoryName: p.categoryName || null, categoryEmoji: p.categoryEmoji || null, spentOn, monthTotal,
    // "" when no budget is active, absent on an older card: both mean no limit line.
    monthLimit: decimalOrNull(p.monthLimit),
    event: p.event === "updated" ? "updated" : "logged", cardId: card.id ?? null,
    ...periodParams(p),
  };
}

/**
 * "This month on food: $326.50" while today is in the expense's month, else "September on food: …"
 * (ExpensesChatCard.kt monthLine, pay-period spec §5.4). A month starting after the 1st has no name of its own: it
 * reads as its days, as the switcher does. Without a period, the calendar month as before. The category is lowercased
 * mid-sentence and the month name starts upper case.
 */
export function expenseMonthLine(card: ExpenseCard, today: string, category: string, { t, locale }: Pick<Translator, "t" | "locale">): string {
  const total = formatMoney(card.monthTotal, card.currency, locale);
  const label = category.toLocaleLowerCase(locale);
  const { periodFrom: from, periodTo: to } = card;
  if (inPeriod(from, to, today) ?? monthOf(card.spentOn) === monthOf(today)) return t("expenses_card_this_month", label, total);
  const month = from !== null && to !== null && !from.endsWith("-01")
    ? periodLabel(from, to, today, locale)
    : monthName(monthOf(card.spentOn), locale);
  return t("expenses_card_month", month, label, total);
}

/**
 * The card's category month against its limit (ExpensesChatCard.kt LimitLine, spec §4.2): "326 / 400 · 74 left", or
 * "· 26 over" in red; null with no limit.
 */
export function limitLineOf(card: ExpenseCard, { t, locale }: Pick<Translator, "t" | "locale">): { text: string; over: boolean } | null {
  if (card.monthLimit === null) return null;
  const difference = comparisonOf(card.monthTotal, card.monthLimit);
  const over = difference !== null && !difference.down;
  return {
    text: t(
      over ? "expenses_card_budget_over" : "expenses_card_budget_left",
      formatMoney(card.monthTotal, card.currency, locale),
      formatMoney(card.monthLimit, card.currency, locale),
      formatMoney(difference?.amount ?? "0", card.currency, locale),
    ),
    over,
  };
}

/**
 * What expenses.budget_set puts in its card (apps/expenses/service/tools.py `_budget_card`). `fromMonth` is "YYYY-MM";
 * `dailyLeft` is null when the budget was set for a past month, which has no days left.
 */
export type BudgetCard = {
  currency: string; totalLimit: string; totalSpent: string; dailyLeft: string | null; fromMonth: string; categoryCount: number;
  cardId: string | null;
  // The days of the month the budget was set for (pay-period spec §2.6), inclusive; null on an older card.
  periodFrom: string | null; periodTo: string | null;
};

/** YearMonth.parse's "uuuu-MM", for the years a card can carry. */
const YEAR_MONTH = /^\d{4}-(0[1-9]|1[0-2])$/;

/** Kotlin's toIntOrNull: an optional sign and digits, within Int. */
function intOrNull(s: string | undefined): number | null {
  if (s === undefined || !/^[+-]?\d+$/.test(s)) return null;
  const n = Number(s);
  return n >= -2147483648 && n <= 2147483647 ? n : null;
}

/** A budget_set card with every field readable, else null (and the entry falls back to the default card). */
export function budgetCardOf(card: components["schemas"]["ChatCard"]): BudgetCard | null {
  const p = card.params ?? {};
  if (p.event !== "budget_set") return null;
  const currency = p.currency || null;
  const totalLimit = decimalOrNull(p.totalLimit);
  const totalSpent = decimalOrNull(p.totalSpent);
  // "" means none; anything else must be a number.
  const dailyLeft = p.dailyLeft ? decimalOrNull(p.dailyLeft) : null;
  const fromMonth = p.fromMonth !== undefined && YEAR_MONTH.test(p.fromMonth) ? p.fromMonth : null;
  const categoryCount = intOrNull(p.categoryCount);
  if (currency === null || totalLimit === null || totalSpent === null || (p.dailyLeft && dailyLeft === null) || fromMonth === null
    || categoryCount === null) {
    return null;
  }
  return { currency, totalLimit, totalSpent, dailyLeft, fromMonth, categoryCount, cardId: card.id ?? null, ...periodParams(p) };
}

/**
 * The budget card's "a day left" (spec §5.4): while today is in the month it was set for, else none, the figure being
 * that month's. An older card has no period: while today is in `fromMonth`'s calendar month, as before.
 */
export const budgetDailyLeft = (card: BudgetCard, today: string): string | null =>
  card.dailyLeft !== null && (inPeriod(card.periodFrom, card.periodTo, today) ?? monthOf(today) === card.fromMonth)
    ? card.dailyLeft
    : null;

/**
 * The budget card's "From …" (spec §5.4): the month's first day when the user's month starts after the 1st, since such
 * a month has no name of its own ("From Oct 15"); else, and on an older card, `fromMonth`'s name as before. Only a
 * period of `fromMonth` itself is named, so the line never says another month than the budget's.
 */
export const budgetScopeFrom = (card: BudgetCard, today: string, locale: Locale): string =>
  card.periodFrom !== null && !card.periodFrom.endsWith("-01") && monthOf(card.periodFrom) === card.fromMonth
    ? periodDay(card.periodFrom, today, locale)
    : monthYearLabel(card.fromMonth, locale);

/**
 * The card's category pill: the emoji the user gave the category, then its name; a default has no emoji, and a blank
 * one is left out (ExpensesChatCard.kt). `name` is the card's name or the default's label.
 */
export const categoryPillText = (card: ExpenseCard, name: string): string =>
  [card.categoryEmoji?.trim() ? card.categoryEmoji : null, name].filter((part) => part !== null).join(" ");

/** Per card, not per expense: two cards about one expense are two cards (AGENTS.md). */
export const expenseCardKey = (c: ExpenseCard): string => `expenses-card:${c.cardId ?? `${c.expenseId}:${c.event}`}`;

/** One label per tool in service/tools.py; the conformance test checks the pair. */
export function expensesToolLabel(tool: string): string | null {
  switch (tool) {
    case "expenses.log": return "expenses_tool_log";
    case "expenses.list": return "expenses_tool_list";
    case "expenses.summary": return "expenses_tool_summary";
    case "expenses.update": return "expenses_tool_update";
    case "expenses.delete": return "expenses_tool_delete";
    case "expenses.categories": return "expenses_tool_categories";
    case "expenses.category_create": return "expenses_tool_category_create";
    case "expenses.category_update": return "expenses_tool_category_update";
    case "expenses.category_delete": return "expenses_tool_category_delete";
    case "expenses.budget": return "expenses_tool_budget";
    case "expenses.budget_set": return "expenses_tool_budget_set";
    case "expenses.budget_off": return "expenses_tool_budget_off";
    case "expenses.net_worth": return "expenses_tool_net_worth";
    case "expenses.accounts": return "expenses_tool_accounts";
    case "expenses.account_create": return "expenses_tool_account_create";
    case "expenses.account_update": return "expenses_tool_account_update";
    case "expenses.account_delete": return "expenses_tool_account_delete";
    case "expenses.balance_set": return "expenses_tool_balance_set";
    case "expenses.lend": return "expenses_tool_lend";
    case "expenses.repay": return "expenses_tool_repay";
    case "expenses.loans": return "expenses_tool_loans";
    case "expenses.loan_update": return "expenses_tool_loan_update";
    case "expenses.loan_delete": return "expenses_tool_loan_delete";
    case "expenses.fund_create": return "expenses_tool_goal_create";
    case "expenses.fund_add": return "expenses_tool_goal_add";
    case "expenses.fund_update": return "expenses_tool_goal_update";
    case "expenses.fund_delete": return "expenses_tool_goal_delete";
    case "expenses.funds": return "expenses_tool_goals";
    // Before the rename: Activity rows and chat history still carry the goal names.
    case "expenses.goal_create": return "expenses_tool_goal_create";
    case "expenses.goal_add": return "expenses_tool_goal_add";
    case "expenses.goal_update": return "expenses_tool_goal_update";
    case "expenses.goal_delete": return "expenses_tool_goal_delete";
    case "expenses.goals": return "expenses_tool_goals";
    case "expenses.income": return "expenses_tool_income";
    case "expenses.incomes": return "expenses_tool_incomes";
    case "expenses.income_update": return "expenses_tool_income_update";
    case "expenses.income_delete": return "expenses_tool_income_delete";
    case "expenses.month_start_set": return "expenses_tool_month_start_set";
    default: return null;
  }
}

/** AssetsLogic.kt: the two kinds, and each one's types in chip order (apps/expenses/service/accounts.py holds the same). */
export const ASSET = "asset";
export const DEBT = "debt";
export const ASSET_TYPES = ["cash", "bank", "ewallet", "savings", "investment", "property", "other"] as const;
export const DEBT_TYPES = ["credit_card", "loan", "other"] as const;
/** The server's name bound (apps/expenses/service/models.py AccountName): 1..40 characters. */
export const ACCOUNT_NAME_MAX = 40;

export const typesOf = (kind: string): readonly string[] => (kind === DEBT ? DEBT_TYPES : ASSET_TYPES);

const KNOWN_TYPES = new Set<string>([...ASSET_TYPES, ...DEBT_TYPES]);
/** A type's label key (AssetsLogic.kt typeLabel); a type this build does not know reads as Other. */
export const typeLabelKey = (type: string): string => `expenses_account_type_${KNOWN_TYPES.has(type) ? type : "other"}`;

const GLYPHS = new Map<string, string>([
  ["cash", "💵"], ["bank", "🏦"], ["ewallet", "📱"], ["savings", "🐷"], ["investment", "📈"], ["property", "🏠"],
  ["credit_card", "💳"], ["loan", "🧾"],
]);
/**
 * AssetsLogic.kt accountGlyph (plan 1 deviation 7): the emoji, else the type's glyph. A type this build does not know
 * reads as its kind's other, so a newer server's type never breaks a row.
 */
export const accountGlyph = (kind: string, type: string, emoji: string | null = null): string =>
  emoji ?? GLYPHS.get(type) ?? (kind === DEBT ? "📄" : "💼");

/**
 * AssetsLogic.kt parseBalance (plan 1 deviation 2): at least 0, two decimals, 13 digits before the point, written plain
 * as BigDecimal.toPlainString does ("007" is "7", "12." is "12"). "," reads as the point. null when it is not one.
 */
export function parseBalance(text: string): string | null {
  const typed = text.trim().replaceAll(",", ".");
  if (!/^\d+(\.\d{0,2})?$/.test(typed)) return null;
  const [whole, fraction = ""] = typed.split(".");
  const digits = whole.replace(/^0+(?=\d)/, "");
  if (digits.length > 13) return null;
  return fraction === "" ? digits : `${digits}.${fraction}`;
}

/** What the account sheet's fields hold, as typed (AssetsLogic.kt AccountDraft). `asOf` is "YYYY-MM-DD". */
export type AccountDraft = {
  kind: string; type: string; emoji: string; name: string; currency: string; balance: string; asOf: string;
};

export const defaultAccountType = (kind: string): string => (kind === DEBT ? "credit_card" : "bank");

/** A new account (spec §4.3): a bank asset, or a credit-card debt, as of today. */
export const accountDraftNew = (kind: string, currency: string, today: string): AccountDraft => ({
  kind, type: defaultAccountType(kind), emoji: "", name: "", currency, balance: "", asOf: today,
});

/**
 * `a` as the sheet opens it: its own fields, and today as the as-of date, so Save with nothing changed sends nothing
 * and a typed balance lands today. The balance without trailing zeros: "12000000.00" reads "12000000".
 */
export const accountDraftOf = (a: AccountOut, today: string): AccountDraft => ({
  kind: a.kind, type: a.type, emoji: a.emoji ?? "", name: a.name, currency: a.currency, balance: shownLimit(a.balance), asOf: today,
});

/** The other kind: a type it does not have goes back to its default; other is in both, so it stays. */
export const accountDraftWithKind = (d: AccountDraft, kind: string): AccountDraft =>
  ({ ...d, kind, type: typesOf(kind).includes(d.type) ? d.type : defaultAccountType(kind) });

/** The server's bounds (apps/expenses/service/models.py): a 1..40 name, a balance, a type of the kind. */
export function accountDraftValid(d: AccountDraft): boolean {
  const name = d.name.trim().length;
  return name >= 1 && name <= ACCOUNT_NAME_MAX && parseBalance(d.balance) !== null && typesOf(d.kind).includes(d.type)
    && CURRENCY.test(d.currency);
}

const emojiOrNull = (emoji: string): string | null => (emoji.trim() === "" ? null : emoji);

/** The wire bodies; only for a valid draft. */
export const accountDraftToInput = (d: AccountDraft): AccountIn => ({
  name: d.name.trim(), emoji: emojiOrNull(d.emoji), kind: d.kind, type: d.type, currency: d.currency,
  balance: parseBalance(d.balance)!, as_of: d.asOf,
});
export const accountDraftToEdit = (d: AccountDraft): AccountEdit =>
  ({ name: d.name.trim(), emoji: emojiOrNull(d.emoji), kind: d.kind, type: d.type });
export const accountDraftToBalance = (d: AccountDraft): BalanceIn => ({ balance: parseBalance(d.balance)!, as_of: d.asOf });

/** Whether Save sends PUT /accounts/{id}: what the server would store differs from what `seed` opened with. */
export function accountDetailsChanged(d: AccountDraft, seed: AccountDraft): boolean {
  const a = accountDraftToEdit(d);
  const b = accountDraftToEdit(seed);
  return a.name !== b.name || a.emoji !== b.emoji || a.kind !== b.kind || a.type !== b.type;
}

/** Whether Save sends PUT /balance: another day, or another amount ("12" and "12.00" are one). */
export function accountBalanceChanged(d: AccountDraft, seed: AccountDraft): boolean {
  const now = parseBalance(d.balance);
  const before = parseBalance(seed.balance);
  if (now === null || before === null) return true;
  return d.asOf !== seed.asOf || compareDecimals(decimalOf(now)!, decimalOf(before)!) !== 0;
}

/**
 * `seed` once `saved`'s details went through and its balance did not (AssetsLogic.kt withDetailsOf, spec §4.3): the
 * server now holds those details, so a retry re-sends only the balance, which still differs.
 */
export const accountDraftWithDetailsOf = (seed: AccountDraft, saved: AccountDraft): AccountDraft =>
  ({ ...seed, kind: saved.kind, type: saved.type, emoji: saved.emoji, name: saved.name });

/** A sparkline point (AssetsLogic.kt SparkPoint): x across 0..1 by month, y from 0 (the lowest net) to 1 (the highest). */
export type SparkPoint = { x: number; y: number };

/**
 * The hero's 12 month-ends as points (AssetsLogic.kt sparkline, spec §4.2). A layout fraction, so a float is right
 * here. A month with no net yet has none, so the line starts at the first point; a flat line sits at the middle.
 */
export function sparkline(nets: readonly (string | null)[]): (SparkPoint | null)[] {
  const values = nets.map((n) => (n === null ? null : Number(n)));
  const present = values.filter((v): v is number => v !== null);
  if (present.length === 0) return values.map(() => null);
  const low = Math.min(...present);
  const span = Math.max(...present) - low;
  const last = Math.max(nets.length - 1, 1);
  return values.map((v, i) => (v === null ? null : { x: i / last, y: span === 0 ? 0.5 : (v - low) / span }));
}

/** BigDecimal.setScale(scale, HALF_EVEN). */
function roundHalfEven(d: Decimal, scale: number): Decimal {
  if (d.scale <= scale) return { unscaled: unscaledAt(d, scale), scale };
  const divisor = TEN ** BigInt(d.scale - scale);
  const negative = d.unscaled < ZERO;
  const magnitude = negative ? -d.unscaled : d.unscaled;
  let quotient = magnitude / divisor;
  const twice = (magnitude % divisor) * BigInt(2);
  if (twice > divisor || (twice === divisor && quotient % BigInt(2) === BigInt(1))) quotient += BigInt(1);
  return { unscaled: negative ? -quotient : quotient, scale };
}

const FRACTION_DIGITS = new Map<string, number>();
/**
 * Java's Currency.defaultFractionDigits through Intl: VND and JPY 0, USD 2; a code Intl does not know, 2. Read once per
 * currency, as shortDate keeps its format: the count calls this every frame.
 */
function fractionDigitsOf(currency: string): number {
  let digits = FRACTION_DIGITS.get(currency);
  if (digits === undefined) {
    digits = KNOWN_CURRENCIES.has(currency)
      ? new Intl.NumberFormat("en-US", { style: "currency", currency }).resolvedOptions().maximumFractionDigits ?? 2
      : 2;
    FRACTION_DIGITS.set(currency, digits);
  }
  return digits;
}

/**
 * AssetsLogic.kt countedAmount: the net partway through counting from `from` to `to` (spec §4.6), in thousandths of the
 * way, exactly, then rounded half to even to the currency's own digits, so a count never shows a figure finer than the
 * currency. `progress` 1 is exactly `to`.
 */
export function countedAmount(from: string, to: string, progress: number, currency: string): string {
  if (progress >= 1) return to;
  const a = decimalOf(from) ?? DECIMAL_ZERO;
  const b = decimalOf(to) ?? DECIMAL_ZERO;
  const scale = Math.max(a.scale, b.scale, 0);
  const start = unscaledAt(a, scale);
  // start × 1000 + (end − start) × thousandths: the value at scale + 3, with no rounding yet.
  const exact = start * BigInt(1000) + (unscaledAt(b, scale) - start) * BigInt(Math.round(progress * 1000));
  return plainOf(roundHalfEven({ unscaled: exact, scale: scale + 3 }, fractionDigitsOf(currency)));
}

const MONTHS_IN_SENTENCE = new Map<string, Intl.DateTimeFormat>();
/**
 * A month's name as it reads mid-sentence (AssetsLogic.kt monthInSentence): "vs end of September", "so với cuối tháng
 * 9". Read off a day-and-month format, which writes the format form: `month: "long"` alone is the standalone form,
 * which capitalises Vietnamese's "Tháng", as Java's LLLL does. `month` is "YYYY-MM".
 */
export function monthInSentence(month: string, locale: string): string {
  let format = MONTHS_IN_SENTENCE.get(locale);
  if (format === undefined) {
    format = new Intl.DateTimeFormat(locale, { month: "long", day: "numeric", timeZone: "UTC" });
    MONTHS_IN_SENTENCE.set(locale, format);
  }
  const [y, m] = month.split("-").map(Number);
  return format.formatToParts(Date.UTC(y, m - 1, 1)).find((p) => p.type === "month")?.value ?? month;
}

/** The change line's figure: a "+" before a rise; formatMoney writes a fall's minus itself. */
export const signedMoney = (amount: string, currency: string, locale: string): string =>
  `${isPositive(amount) ? "+" : ""}${formatMoney(amount, currency, locale)}`;

/** The server lists assets first, then debts, each oldest first (spec §1.1); the view keeps that order in each group.
 *  Anything not an asset counts as a debt, as the server's net does. */
export const assetAccounts = (accounts: readonly AccountOut[]): AccountOut[] => accounts.filter((a) => a.kind === ASSET);
export const debtAccounts = (accounts: readonly AccountOut[]): AccountOut[] => accounts.filter((a) => a.kind !== ASSET);

/** A new account's currency (spec §4.3): the Assets view's chip, else the Spending view's, else the locale's. */
export const newAccountCurrency = (assets: string | null, spending: string | null, locale: Locale): string =>
  assets ?? spending ?? defaultCurrency([], locale);

const SHORT_DATES = new Map<string, Intl.DateTimeFormat>();
/** "Oct 1" / "1 thg 10" (AssetsView.kt shortDate): the language's own month-and-day form, never a hand-built string. */
export function shortDate(day: string, locale: string): string {
  let format = SHORT_DATES.get(locale);
  if (format === undefined) {
    format = new Intl.DateTimeFormat(locale, { month: "short", day: "numeric", timeZone: "UTC" });
    SHORT_DATES.set(locale, format);
  }
  const [y, m, d] = day.split("-").map(Number);
  return format.format(Date.UTC(y, m - 1, d));
}

/** What the account tools put in their card (apps/expenses/service/tools.py `_net_worth_card`, ExpensesChatCard.kt). */
export type NetWorthCard = {
  currency: string; net: string; assetsTotal: string; debtsTotal: string;
  // null without last month's point; the account fields null on the plain read.
  change: string | null; accountName: string | null; accountBalance: string | null;
  event: NetWorthEvent; cardId: string | null;
};

type NetWorthEvent = "net_worth" | "account_created" | "balance_set" | "account_updated";

/** Each net-worth event's headline (ExpensesChatCard.kt NetWorthChatCard); its keys are the card's own events. */
export const NET_WORTH_EVENT_KEYS: Readonly<Record<NetWorthEvent, string>> = {
  net_worth: "expenses_assets_net_worth",
  account_created: "expenses_card_account_created",
  balance_set: "expenses_card_balance_set",
  account_updated: "expenses_card_account_updated",
};

/** A net-worth card's own events (ExpensesAppEntry.kt NET_WORTH_EVENTS). */
const NET_WORTH_EVENTS: readonly string[] = Object.keys(NET_WORTH_EVENT_KEYS);
const isNetWorthEvent = (e: string | undefined): e is NetWorthEvent => e !== undefined && NET_WORTH_EVENTS.includes(e);

/** A net-worth card with every field readable, else null (and the entry falls back to the default card). */
export function netWorthCardOf(card: components["schemas"]["ChatCard"]): NetWorthCard | null {
  const p = card.params ?? {};
  const event = p.event;
  if (!isNetWorthEvent(event)) return null;
  const currency = p.currency || null;
  const net = decimalOrNull(p.net);
  const assetsTotal = decimalOrNull(p.assetsTotal);
  const debtsTotal = decimalOrNull(p.debtsTotal);
  // "" means none; anything else must be a number.
  const change = p.change ? decimalOrNull(p.change) : null;
  const accountBalance = p.accountBalance ? decimalOrNull(p.accountBalance) : null;
  const accountName = p.accountName || null;
  if (currency === null || net === null || assetsTotal === null || debtsTotal === null || (p.change && change === null)
    || (p.accountBalance && accountBalance === null)) {
    return null;
  }
  // A write's card names its account.
  if (event !== "net_worth" && (accountName === null || accountBalance === null)) return null;
  return { currency, net, assetsTotal, debtsTotal, change, accountName, accountBalance, event, cardId: card.id ?? null };
}

type LoanEvent = "loan_added" | "repaid" | "loan_updated";

/** Each loan event's headline (ExpensesChatCard.kt LoanChatCard); its keys are the card's own events. */
export const LOAN_EVENT_KEYS: Readonly<Record<LoanEvent, string>> = {
  loan_added: "expenses_card_loan_added",
  repaid: "expenses_card_loan_repaid",
  loan_updated: "expenses_card_loan_updated",
};

/** A loan card's own events (ExpensesAppEntry.kt LOAN_EVENTS, apps/expenses/service/tools.py `_loan_card`). */
const LOAN_EVENTS: readonly string[] = Object.keys(LOAN_EVENT_KEYS);
const isLoanEvent = (e: string | undefined): e is LoanEvent => e !== undefined && LOAN_EVENTS.includes(e);

/**
 * ExpensesAppEntry.kt AssetsTarget (plan 1 deviation 1, plan 2 deviation 4): an account or a loan whose sheet opens
 * once it is in the loaded view, and the currency the view's first open asks for.
 */
export type AssetsTarget = { account: string | null; currency: string | null; loan: string | null };

/**
 * `view=assets`, an `account` or a `loan` param, a net-worth card's params, or a loan card's (whose loan is its
 * `loanId`); anything else opens Spending.
 */
export function assetsTargetOf(params: Readonly<Record<string, string>>): AssetsTarget | null {
  const netWorthCard = NET_WORTH_EVENTS.includes(params.event ?? "");
  const loanCard = LOAN_EVENTS.includes(params.event ?? "");
  const loan = params.loan || (loanCard && params.loanId) || null;
  if (params.view !== "assets" && !params.account && !netWorthCard && loan === null) return null;
  return { account: params.account || null, currency: params.currency || null, loan };
}

// LoanLogic.kt: the person owes the user, or the user owes the person (apps/expenses/service/loans.py).
export const LENT = "lent";
export const BORROWED = "borrowed";

/** The due pill shows from this many days before the due date (spec §4.2: "≤ 7 days"). */
export const DUE_SOON_DAYS = 7;

// apps/expenses/service/models.py: a 1..60 person, a note of at most 200, at most 200 repayments.
const PERSON_MAX = 60;
const NOTE_MAX = 200;
export const REPAYMENT_CAP = 200;

/**
 * LoanLogic.kt parseLoanAmount: a typed amount as the server takes it (`Amount`): above 0, two decimals, 12 digits in
 * all, written plain as BigDecimal.toPlainString does ("007" is "7", "12." is "12"). "," reads as the point. null
 * when the text is not one.
 */
export function parseLoanAmount(text: string): string | null {
  const typed = text.trim().replaceAll(",", ".");
  if (!/^\d+(\.\d{0,2})?$/.test(typed)) return null;
  const [whole, fraction = ""] = typed.split(".");
  const digits = whole.replace(/^0+(?=\d)/, "");
  if (digits.length > 10) return null;
  const plain = fraction === "" ? digits : `${digits}.${fraction}`;
  return isPositive(plain) ? plain : null;
}

/** One repayment as the loan sheet holds it (LoanLogic.kt RepaymentDraft). `date` is "YYYY-MM-DD". */
export type RepaymentDraft = { amount: string; date: string };

/** What the loan sheet's fields hold, as typed (LoanLogic.kt LoanDraft). Days are "YYYY-MM-DD"; `due` null for none. */
export type LoanDraft = {
  direction: string; person: string; amount: string; currency: string; date: string; due: string | null; note: string;
  repayments: RepaymentDraft[];
};

/** A new loan (spec §4.4): lent, as of today, with no due date. */
export const loanDraftNew = (currency: string, today: string): LoanDraft => ({
  direction: LENT, person: "", amount: "", currency, date: today, due: null, note: "", repayments: [],
});

/** `loan` as the sheet opens it: its own fields, each amount as a field shows it ("500.00" reads "500"). */
export const loanDraftOf = (loan: LoanOut): LoanDraft => ({
  direction: loan.direction, person: loan.person, amount: shownLimit(loan.amount), currency: loan.currency, date: loan.date,
  due: loan.due, note: loan.note ?? "", repayments: loan.repayments.map((r) => ({ amount: shownLimit(r.amount), date: r.date })),
});

/** LoanDraft.remaining: the amount less the repayments, as typed; null while any of them is not an amount. */
export function loanDraftRemaining(d: LoanDraft): Decimal | null {
  const amount = parseLoanAmount(d.amount);
  if (amount === null) return null;
  let left = decimalOf(amount)!;
  for (const r of d.repayments) {
    const paid = parseLoanAmount(r.amount);
    if (paid === null) return null;
    const p = decimalOf(paid)!;
    left = addDecimals(left, { unscaled: -p.unscaled, scale: p.scale });
  }
  return left;
}

/**
 * The server's checks (loans.py check_loan): a person, an amount, repayments that parse, none before the loan, and
 * never more repaid than lent. The pickers keep the loan's and the repayments' dates out of the future.
 */
export function loanDraftValid(d: LoanDraft): boolean {
  const person = d.person.trim().length;
  const left = loanDraftRemaining(d);
  return person >= 1 && person <= PERSON_MAX && d.note.trim().length <= NOTE_MAX
    && (d.direction === LENT || d.direction === BORROWED) && CURRENCY.test(d.currency)
    && d.repayments.length <= REPAYMENT_CAP && d.repayments.every((r) => r.date >= d.date)
    && left !== null && left.unscaled >= ZERO;
}

/** The whole loan, as POST and PUT take it: repayments oldest first, an empty note as none. Only for a valid draft. */
export const loanDraftToInput = (d: LoanDraft): LoanIn => ({
  person: d.person.trim(), direction: d.direction, amount: parseLoanAmount(d.amount)!, currency: d.currency, date: d.date,
  due: d.due, note: d.note.trim() === "" ? null : d.note.trim(),
  // A stable sort, as Kotlin's sortedBy: two repayments on one day keep their order.
  repayments: [...d.repayments]
    .sort((a, b) => (a.date < b.date ? -1 : a.date > b.date ? 1 : 0))
    .map((r) => ({ amount: parseLoanAmount(r.amount)!, date: r.date })),
});

/** "＋ Add repayment" (plan 2 deviation 10): a row for what still remains, dated today; empty when nothing does. */
export function withRepaymentAdded(d: LoanDraft, today: string): LoanDraft {
  const left = loanDraftRemaining(d);
  const amount = left !== null && left.unscaled > ZERO ? shownLimit(plainOf(left)) : "";
  return { ...d, repayments: [...d.repayments, { amount, date: today }] };
}

export const withRepayment = (d: LoanDraft, index: number, repayment: RepaymentDraft): LoanDraft =>
  ({ ...d, repayments: d.repayments.map((r, i) => (i === index ? repayment : r)) });

export const withoutRepayment = (d: LoanDraft, index: number): LoanDraft =>
  ({ ...d, repayments: d.repayments.filter((_, i) => i !== index) });

/** A loan row's due pill (LoanLogic.kt DueState, spec §4.2, plan 2 deviation 8). */
export type DueState = { kind: "daysLeft"; days: number } | { kind: "today" } | { kind: "overdue"; days: number };

/** None for a settled loan, an undated one, or one due more than DUE_SOON_DAYS out. */
export function dueState(loan: LoanOut, today: string): DueState | null {
  if (loan.settled || loan.due === null) return null;
  const days = daysBetween(today, loan.due);
  if (days < 0) return { kind: "overdue", days: -days };
  if (days === 0) return { kind: "today" };
  return days <= DUE_SOON_DAYS ? { kind: "daysLeft", days } : null;
}

// The server lists open loans first, soonest due first, then settled ones newest first (plan 2 deviation 2).
export const openLoans = (loans: readonly LoanOut[]): LoanOut[] => loans.filter((l) => !l.settled);
export const settledLoans = (loans: readonly LoanOut[]): LoanOut[] => loans.filter((l) => l.settled);

/** `amount − remaining`, exactly, as BigDecimal subtracts: what a loan or a loan card has had repaid. */
export function amountLess(amount: string, remaining: string): string {
  const left = amountOrZero(remaining);
  return plainOf(addDecimals(amountOrZero(amount), { unscaled: -left.unscaled, scale: left.scale }));
}

/** What has been repaid so far: the amount less what remains. */
export const repaidOf = (loan: LoanOut): string => amountLess(loan.amount, loan.remaining);

/** An open loan with a repayment: its row adds "repaid X of Y" (spec §4.2). */
export const partlyRepaid = (loan: LoanOut): boolean => !loan.settled && loan.repayments.length > 0;

/** The one-tap Repaid (spec §4.2): all that remains, as of today. */
export const repayAll = (loan: LoanOut, today: string): RepayIn => ({ amount: loan.remaining, date: today });

/** The loan as it stands, as PUT takes it: Undo of a Repaid puts this back (plan 2 deviation 5). */
export const loanToInput = (l: LoanOut): LoanIn => ({
  person: l.person, direction: l.direction, amount: l.amount, currency: l.currency, date: l.date, due: l.due, note: l.note,
  repayments: l.repayments,
});

/** A name as matching reads it: no accents, đ as d, one case, single spaces (categories.py `plain`). */
export const foldName = (name: string): string =>
  name.replaceAll("đ", "d").replaceAll("Đ", "D").normalize("NFD").replace(/\p{Mn}+/gu, "").toLowerCase().trim().replace(/\s+/g, " ");

/**
 * Up to `limit` of `people` whose name holds what is typed, ignoring case and accents (plan 2 deviation 10): none for
 * an empty field, and never the name exactly as typed.
 */
export function personSuggestions(people: readonly string[], typed: string, limit = 4): string[] {
  const wanted = foldName(typed);
  if (wanted === "") return [];
  return people.filter((p) => p !== typed.trim() && foldName(p).includes(wanted)).slice(0, limit);
}

/** The row's tile (plan 2 deviation 8): the person's first character, as the language capitalises it. */
export function initialOf(person: string, locale: Locale): string {
  const name = person.trim();
  return name === "" ? name : firstGrapheme(name).toLocaleUpperCase(locale);
}

/**
 * Days from `due` to `today`: 0 on the day, more each day after it. Counted on the device, so a push the daily quota
 * held back still reads right (plan 2 deviation 6).
 */
export const overdueDays = (due: string, today: string): number => daysBetween(due, today);

/** What expenses.lend, expenses.repay and expenses.loan_update put in their card (apps/expenses/service/tools.py `_loan_card`). */
export type LoanCard = {
  loanId: string; person: string; direction: string; amount: string; remaining: string; currency: string;
  // null without a due date.
  due: string | null; event: LoanEvent; cardId: string | null;
};

/** A loan card with every field readable, else null (and the entry falls back to the default card). */
export function loanCardOf(card: components["schemas"]["ChatCard"]): LoanCard | null {
  const p = card.params ?? {};
  const event = p.event;
  if (!isLoanEvent(event)) return null;
  // "" is no due date; anything else must be one, and the key is always there (spec §5.2: exactly 8 params).
  if (p.due === undefined) return null;
  const due = p.due === "" ? null : dayOrNull(p.due);
  if (p.due !== "" && due === null) return null;
  const loanId = p.loanId || null;
  const person = p.person || null;
  const currency = p.currency || null;
  const direction = p.direction === LENT || p.direction === BORROWED ? p.direction : null;
  const amount = decimalOrNull(p.amount);
  const remaining = decimalOrNull(p.remaining);
  if (loanId === null || person === null || currency === null || direction === null || amount === null || remaining === null) {
    return null;
  }
  return { loanId, person, direction, amount, remaining, currency, due, event, cardId: card.id ?? null };
}

/**
 * ExpensesAppEntry.kt loanDueNotification (spec §6, plan 2 deviation 6): the due push, worded by direction and by due
 * versus overdue against the device's `today`; the server sends data only. A push missing what it needs is dropped.
 * Its tap opens the loan's sheet. React-free, as expensesNotification.
 */
export function loanDueNotification(data: Readonly<Record<string, string>>, locale: Locale, today: string): AppNotification | null {
  const text = (key: string): string | null => (data[key]?.trim() ? data[key] : null);
  const loan = text("loanId");
  const person = text("person");
  const currency = text("currency");
  const remaining = text("remaining");
  const due = dayOrNull(text("due") ?? undefined);
  const direction = text("direction");
  if (loan === null || person === null || currency === null || remaining === null || decimalOf(remaining) === null || due === null) {
    return null;
  }
  if (direction !== LENT && direction !== BORROWED) return null;
  const lent = direction === LENT;
  const args: NotificationArg[] = [person, formatMoney(remaining, currency, locale)];
  const params = { view: "assets", loan, currency };
  const days = overdueDays(due, today);
  if (days <= 0) {
    const bodyKey = lent ? "expenses_push_loan_due_lent" : "expenses_push_loan_due_borrowed";
    return { titleKey: "expenses_push_loan_due_title", bodyKey, bodyArgs: args, params };
  }
  // An Android push body cannot be a plural resource, so each has a _one and an _other string (deviation 6).
  const bodyKey = `expenses_push_loan_overdue_${lent ? "lent" : "borrowed"}_${days === 1 ? "one" : "other"}`;
  return { titleKey: "expenses_push_loan_overdue_title", bodyKey, bodyArgs: [...args, String(days)], params };
}

// GoalLogic.kt: apps/expenses/service/models.py's 1..40 name and 500 contributions.
const GOAL_NAME_MAX = 40;
export const CONTRIBUTION_CAP = 500;

/** What a goal with no emoji draws (spec §1.1). */
export const GOAL_GLYPH = "🎯";

/** The Tết chip's emoji (spec §4.3). */
export const TET_GLYPH = "🧧";

/**
 * GoalLogic.kt TET_DAYS: Lunar New Year's Day in Vietnam, 2027 to 2036 (spec §4.3, deviation 1), Hồ Ngọc Đức's
 * calendar at UTC+7. ponytail: after the last one the chip hides; extend the table before 2036 ends.
 */
export const TET_DAYS: readonly string[] = [
  "2027-02-06", "2028-01-26", "2029-02-13", "2030-02-02", "2031-01-23", "2032-02-11", "2033-01-31", "2034-02-19", "2035-02-08",
  "2036-01-28",
];

/** The first Tết strictly after `today` (deviation 16); null after the table's last, and the chip hides. */
export const nextTet = (today: string): string | null => TET_DAYS.find((d) => d > today) ?? null;

/**
 * One contribution as the goal sheet holds it (GoalLogic.kt ContributionDraft, deviation 13): typed as a positive
 * amount, its sign set by the button that added it. The note comes from chat; the sheet never shows it, and keeps it.
 */
export type ContributionDraft = { amount: string; out: boolean; date: string; note: string | null };

/** The signed amount as the wire takes it ("-200"), or null while the field is not an amount. */
export function contributionSigned(c: ContributionDraft): string | null {
  const plain = parseLoanAmount(c.amount);
  if (plain === null) return null;
  return c.out ? `-${plain}` : plain;
}

/**
 * What the goal sheet's fields hold, as typed (GoalLogic.kt GoalDraft). Days are "YYYY-MM-DD"; `due` null for none.
 * `linked` is the source toggle; `accountId` its pick, kept while the toggle is on Manual and never sent then.
 */
export type GoalDraft = {
  name: string; emoji: string; currency: string; target: string; due: string | null; linked: boolean; accountId: string | null;
  contributions: ContributionDraft[];
};

/** A new goal: no name, emoji, target or due date; Manual, in `currency`. */
export const goalDraftNew = (currency: string): GoalDraft => ({
  name: "", emoji: "", currency, target: "", due: null, linked: false, accountId: null, contributions: [],
});

/** `goal` as the sheet opens it, each amount as a field shows it; a link the server answered as none opens on Manual. */
export const goalDraftOf = (goal: GoalOut): GoalDraft => ({
  name: goal.name, emoji: goal.emoji ?? "", currency: goal.currency, target: shownLimit(goal.target), due: goal.due,
  linked: goal.account_id !== null, accountId: goal.account_id,
  contributions: goal.contributions.map((c) => {
    const out = c.amount.trim().startsWith("-");
    return { amount: shownLimit(out ? c.amount.trim().slice(1) : c.amount), out, date: c.date, note: c.note };
  }),
});

/** Σ contributions as typed; null while any of them is not an amount. While `linked`, contributions are kept but
 *  ignored (spec Q15), so a half-typed row neither counts nor blocks. */
export function goalDraftContributed(d: GoalDraft): Decimal | null {
  let sum = DECIMAL_ZERO;
  for (const c of d.contributions) {
    const signed = contributionSigned(c);
    if (signed === null) {
      if (d.linked) continue;
      return null;
    }
    sum = addDecimals(sum, decimalOf(signed)!);
  }
  return sum;
}

/** More taken out than put in (spec §1.1): Save is disabled, and the sheet says why. */
export const goalDraftOverdrawn = (d: GoalDraft): boolean => (goalDraftContributed(d)?.unscaled ?? ZERO) < ZERO;

/** The server's checks (goals.py check_goal), as GoalDraft.isValid. */
export function goalDraftValid(d: GoalDraft): boolean {
  const name = d.name.trim().length;
  const sum = goalDraftContributed(d);
  return name >= 1 && name <= GOAL_NAME_MAX && parseLoanAmount(d.target) !== null && CURRENCY.test(d.currency)
    && (!d.linked || d.accountId !== null) && d.contributions.length <= CONTRIBUTION_CAP && sum !== null && sum.unscaled >= ZERO;
}

/** The whole goal, as POST and PUT take it: contributions oldest first and signed, an empty emoji as none, Manual sends
 *  no account. Only for a valid draft. */
export const goalDraftToInput = (d: GoalDraft): GoalIn => ({
  name: d.name.trim(), emoji: d.emoji.trim() === "" ? null : d.emoji.trim(), currency: d.currency, target: parseLoanAmount(d.target)!,
  due: d.due, account_id: d.linked ? d.accountId : null,
  // A stable sort, as Kotlin's sortedBy.
  // While linked, a row that is not an amount is dropped; a parseable one is still sent, kept for an unlink later.
  contributions: d.contributions
    .filter((c) => !d.linked || contributionSigned(c) !== null)
    .sort((a, b) => (a.date < b.date ? -1 : a.date > b.date ? 1 : 0))
    .map((c) => ({ amount: contributionSigned(c)!, date: c.date, note: c.note })),
});

/** The Tết chip (spec §4.3): `name`, 🧧 and the next Tết. Null after the table's last, when the chip hides. */
export function goalDraftWithTet(d: GoalDraft, name: string, today: string): GoalDraft | null {
  const due = nextTet(today);
  return due === null ? null : { ...d, name, emoji: TET_GLYPH, due };
}

/** The asset accounts a goal in `currency` may follow (spec §1.1). */
export const linkableAccounts = (accounts: readonly AccountOut[], currency: string): AccountOut[] =>
  accounts.filter((a) => a.kind === ASSET && a.currency === currency);

/** The source toggle: "From an account" picks the first account in the goal's currency unless one is picked. */
export const goalDraftWithLinked = (d: GoalDraft, linked: boolean, accounts: readonly AccountOut[]): GoalDraft => ({
  ...d, linked, accountId: linked ? (d.accountId ?? linkableAccounts(accounts, d.currency)[0]?.id ?? null) : d.accountId,
});

/** A new goal's currency: a pick in the old currency cannot stay. */
export function goalDraftWithCurrency(d: GoalDraft, code: string, accounts: readonly AccountOut[]): GoalDraft {
  if (code === d.currency) return d;
  const first = linkableAccounts(accounts, code)[0]?.id ?? null;
  return { ...d, currency: code, accountId: d.linked ? first : null };
}

/** "＋ Add" or "− Take out" (spec §4.3): an empty row of that sign, dated today. */
export const withContributionAdded = (d: GoalDraft, out: boolean, today: string): GoalDraft =>
  ({ ...d, contributions: [...d.contributions, { amount: "", out, date: today, note: null }] });

export const withContribution = (d: GoalDraft, index: number, c: ContributionDraft): GoalDraft =>
  ({ ...d, contributions: d.contributions.map((x, i) => (i === index ? c : x)) });

export const withoutContribution = (d: GoalDraft, index: number): GoalDraft =>
  ({ ...d, contributions: d.contributions.filter((_, i) => i !== index) });

/** A goal row's one line (GoalLogic.kt GoalLine, spec §4.2, deviation 12). */
export type GoalLine =
  | { kind: "pace"; perMonth: string; due: string }
  | { kind: "overdue"; months: number }
  | { kind: "percent"; percent: number }
  | { kind: "reached" };

export function goalLine(goal: GoalOut): GoalLine {
  if (goal.reached) return { kind: "reached" };
  if (goal.overdue_months !== null) return { kind: "overdue", months: goal.overdue_months };
  if (goal.pace !== null && goal.due !== null) return { kind: "pace", perMonth: goal.pace.per_month, due: goal.due };
  return { kind: "percent", percent: percentOf(goal.ratio) };
}

const HUNDRED = BigInt(100);

/** The ratio as a whole percent, floored as the server floors the ratio; garbage reads 0. Exact, never a float. */
export function percentOf(ratio: string): number {
  const d = decimalOf(ratio);
  if (d === null || d.unscaled <= ZERO) return 0;
  const percent = d.scale >= 0 ? (d.unscaled * HUNDRED) / TEN ** BigInt(d.scale) : d.unscaled * HUNDRED * TEN ** BigInt(-d.scale);
  return percent > HUNDRED ? 100 : Number(percent);
}

/** The bar's fill (layout only, so a number): the server's ratio, and full once reached. */
export function fillOf(goal: GoalOut): number {
  if (goal.reached) return 1;
  const n = Number(goal.ratio);
  return Number.isFinite(n) ? Math.min(Math.max(n, 0), 1) : 0;
}

/** What the goal sheet's spent line shows (GoalLogic.kt spentShown, ruling 18): what the fund paid for, or null at 0. */
export const spentShown = (goal: GoalOut | undefined): string | null => (goal?.spent && isPositive(goal.spent) ? goal.spent : null);

// The server lists open goals first, soonest due first, then reached ones newest first (spec §2).
export const openGoals = (goals: readonly GoalOut[]): GoalOut[] => goals.filter((g) => !g.reached);
export const reachedGoals = (goals: readonly GoalOut[]): GoalOut[] => goals.filter((g) => g.reached);

/** The pace's date carries its year beyond the next 12 months (deviation 12). Day strings compare as dates. */
export function paceShowsYear(due: string, today: string): boolean {
  const yearOn = `${String(Number(today.slice(0, 4)) + 1).padStart(4, "0")}${today.slice(4)}`;
  return due > yearOn;
}

type GoalEvent = "goal_created" | "goal_added" | "goal_updated";

/** Each goal event's headline (ExpensesChatCard.kt GoalChatCard); its keys are the card's own events. */
export const GOAL_EVENT_KEYS: Readonly<Record<GoalEvent, string>> = {
  goal_created: "expenses_card_goal_created",
  goal_added: "expenses_card_goal_added",
  goal_updated: "expenses_card_goal_updated",
};

/** A goal card's own events (ExpensesAppEntry.kt GOAL_EVENTS, apps/expenses/service/tools.py `_goal_card`). */
export const GOAL_EVENTS: readonly string[] = Object.keys(GOAL_EVENT_KEYS);
const isGoalEvent = (e: string | undefined): e is GoalEvent => e !== undefined && GOAL_EVENTS.includes(e);

/** What expenses.fund_create, expenses.fund_add and expenses.fund_update put in their card. */
export type GoalCard = {
  goalId: string; name: string;
  // null: the card draws 🎯.
  emoji: string | null; progress: string; target: string; currency: string;
  // null without a due date.
  due: string | null; event: GoalEvent; cardId: string | null;
};

/** A goal card with every field readable, else null (and the entry falls back to the default card). */
export function goalCardOf(card: components["schemas"]["ChatCard"]): GoalCard | null {
  const p = card.params ?? {};
  const event = p.event;
  if (!isGoalEvent(event)) return null;
  // "" is no emoji or no due date; both keys are always there (spec §5.2: exactly 8 params).
  if (p.emoji === undefined || p.due === undefined) return null;
  const due = p.due === "" ? null : dayOrNull(p.due);
  if (p.due !== "" && due === null) return null;
  const goalId = p.goalId || null;
  const name = p.name || null;
  const currency = p.currency || null;
  const progress = decimalOrNull(p.progress);
  const target = decimalOrNull(p.target);
  if (goalId === null || name === null || currency === null || progress === null || target === null || !isPositive(target)) return null;
  return { goalId, name, emoji: p.emoji || null, progress, target, currency, due, event, cardId: card.id ?? null };
}

/** The card's bar: progress over target, clamped to 0..1. Layout only, so a number. */
export const goalCardFill = (card: GoalCard): number =>
  Math.min(Math.max(Number(card.progress) / Number(card.target), 0), 1);

/** ExpensesChatCard.kt IncomeCard: what expenses.income and expenses.income_update put in their card. */
export type IncomeCard = {
  incomeId: string; title: string; amount: string; currency: string; day: string; left: string;
  event: "income_logged" | "income_updated"; cardId: string | null;
};

/** An income card with every one of its seven params readable, else null (the entry then draws the default). */
export function incomeCardOf(card: components["schemas"]["ChatCard"]): IncomeCard | null {
  const p = card.params ?? {};
  if (!INCOME_EVENTS.includes(p.event ?? "")) return null;
  const incomeId = p.incomeId || null;
  const title = p.title || null;
  const currency = p.currency || null;
  const amount = decimalOrNull(p.amount);
  const left = decimalOrNull(p.left);
  const day = dayOrNull(p.day);
  if (incomeId === null || title === null || currency === null || amount === null || left === null || day === null) return null;
  const event = p.event === "income_updated" ? "income_updated" : "income_logged";
  return { incomeId, title, amount, currency, day, left, event, cardId: card.id ?? null };
}

/**
 * ExpensesAppEntry.kt IncomeTarget: Spending on `month` ("YYYY-MM"), with `income`'s sheet once it is loaded. `day` is
 * the income's own, which corrects `month` once the start day has changed since the card (final review I1).
 */
export type IncomeTarget = { income: string; month: string; day: string };

/**
 * An income card's params (`incomeId` and `day`, parallel to an expense card's `expenseId` and `spentOn`), else null.
 * Its month is the user's month holding the day (cardMonth).
 */
export function incomeTargetOf(params: Readonly<Record<string, string>>): IncomeTarget | null {
  if (!INCOME_EVENTS.includes(params.event ?? "")) return null;
  const income = params.incomeId || null;
  const day = dayOrNull(params.day);
  return income !== null && day !== null ? { income, month: cardMonth(params, day), day } : null;
}

/** ExpensesAppEntry.kt FundsTarget (spec §4.4): a goal whose sheet opens once it is in the loaded view. */
export type FundsTarget = { goal: string | null };

/** `view=funds`, a `goal` param, or a goal card's params (whose goal is its `goalId`); anything else opens nothing. */
export function fundsTargetOf(params: Readonly<Record<string, string>>): FundsTarget | null {
  const goalCard = GOAL_EVENTS.includes(params.event ?? "");
  const goal = params.goal || (goalCard && params.goalId) || null;
  if (params.view !== "funds" && goal === null) return null;
  return { goal };
}

// The user's month (pay-period spec): PeriodFormat.kt and MonthStartSheet.kt.

const DAY_FORMATS = new Map<string, Intl.DateTimeFormat>();
/** The locale's own day-and-short-month form ("Oct 15", "15 thg 10"), never a hand-built order; in UTC, so no zone shifts it. */
function dayText(day: string, withYear: boolean, locale: string): string {
  const key = `${locale}:${withYear}`;
  let format = DAY_FORMATS.get(key);
  if (format === undefined) {
    format = new Intl.DateTimeFormat(locale, { day: "numeric", month: "short", year: withYear ? "numeric" : undefined, timeZone: "UTC" });
    DAY_FORMATS.set(key, format);
  }
  const [y, m, d] = day.split("-").map(Number);
  return format.format(Date.UTC(y, m - 1, d));
}

/**
 * A month that does not start on the 1st, as its days (spec §5.2): "15 thg 10 – 14 thg 11", "Oct 15 – Nov 14". `to` is
 * the last day, inclusive. Both ends carry the year when the range crosses one or is not in `today`'s, so a past
 * year's month never reads as this one.
 */
export function periodLabel(from: string, to: string, today: string, locale: string): string {
  const withYear = from.slice(0, 4) !== to.slice(0, 4) || to.slice(0, 4) !== today.slice(0, 4);
  return `${dayText(from, withYear, locale)} – ${dayText(to, withYear, locale)}`;
}

/** One end of a periodLabel alone, e.g. the day a budget applies from: its year only when not `today`'s. */
export const periodDay = (day: string, today: string, locale: string): string =>
  dayText(day, day.slice(0, 4) !== today.slice(0, 4), locale);

/**
 * What the month switcher shows in place of the month's name: the range when the user's month starts after the 1st,
 * null (the name, "Tháng 11 năm 2026") when it starts on the 1st or the server sent no days.
 */
export function switcherLabel(
  c: { startDay: number; fromDay: string | null; toDay: string | null }, today: string, locale: string,
): string | null {
  return c.startDay === 1 || c.fromDay === null || c.toDay === null ? null : periodLabel(c.fromDay, c.toDay, today, locale);
}

/**
 * The budget editor's "Applies from {…}" (spec §5.2): the month's first day when the user's month starts after the 1st,
 * else, and from an older server, the month's name as before. `month` is the one on screen.
 */
export const budgetAppliesFrom = (month: string, startDay: number, fromDay: string | null, today: string, locale: Locale): string =>
  startDay !== 1 && fromDay !== null ? periodDay(fromDay, today, locale) : monthYearLabel(month, locale);

/**
 * The day the net worth's change line names when the user's month starts after the 1st (spec §2.5): the previous
 * point's own day, "Nov 14", since "end of October" would be wrong for a 14/11 value. Null for a month starting on the
 * 1st, an older server's missing start day or a point without a day: the line then names the month, as before.
 */
export function changeSinceDay(
  startDay: number | null | undefined, previous: MonthNet | null | undefined, today: string, locale: string,
): string | null {
  if (startDay == null || startDay === 1) return null;
  const day = dayOrNull(previous?.day ?? undefined);
  return day === null ? null : periodDay(day, today, locale);
}

/** The day that stands for "each month's last day": 31 falls back to it in every shorter month (spec §1, decision 3). */
export const LAST_DAY = 31;

/**
 * The first month ("YYYY-MM") from `today`'s onward that is shorter than `startDay`, so the sheet can name where 29, 30
 * or 31 falls back (spec review 9): 31 on 20/11/2026 names November itself (30 days). Null for 1 to 28, which every
 * month has.
 */
export function nextFallback(startDay: number, today: string): string | null {
  if (startDay <= 28) return null;
  // Every fourth year at most a February is 28 days long, so this ends within four years.
  let month = monthOf(today);
  while (daysInMonth(month) >= startDay) month = addMonths(month, 1);
  return month;
}

/**
 * The month holding `today` with the month starting on `startDay`, first and last day, the last inclusive: a port of
 * the server's `period_of` and `period_range` (period.py, spec §1.1), for the sheet's preview only. What the screen
 * shows after Save is the server's answer.
 */
export function periodPreview(startDay: number, today: string): [string, string] {
  const start = (month: string) => `${month}-${String(Math.min(startDay, daysInMonth(month))).padStart(2, "0")}`;
  const calendar = monthOf(today);
  const key = today >= start(calendar) ? calendar : addMonths(calendar, -1);
  return [start(key), addDays(start(addMonths(key, 1)), -1)];
}

/** The sheet's Save: disabled while the stored day is still selected. */
export const monthStartCanSave = (selected: number, current: number): boolean => selected !== current;

/**
 * The sheet's Save while `pending` (its PUT is out): disabled and busy, and the sheet does not ask "Discard changes?"
 * for a choice already on its way; the answer closes the sheet, or a failure gives the choice back. `picking`: the days
 * and "Last day" take no pick while it is out, which the answer would silently drop (final review M3).
 */
export function monthStartSaveState(
  selected: number, current: number, pending: boolean,
): { enabled: boolean; busy: boolean; dirty: boolean; picking: boolean } {
  const changed = monthStartCanSave(selected, current);
  return { enabled: changed && !pending, busy: pending, dirty: changed && !pending, picking: !pending };
}

/** The "Last day" chip shows selected whenever 31 is: they are one choice. */
export const lastDaySelected = (selected: number): boolean => selected === LAST_DAY;

/**
 * The sheet's note: "Pick your payday.", or for 29 to 31 the concrete fallback in the locale's standalone month name,
 * "February will start on day 28." (plan review ruling).
 */
export function monthStartNote(selected: number, today: string, { t, locale }: Pick<Translator, "t" | "locale">): string {
  const fallback = nextFallback(selected, today);
  return fallback === null
    ? t("expenses_month_start_note")
    : t("expenses_month_start_fallback", monthName(fallback, locale), daysInMonth(fallback));
}

/** The sheet's preview: "This month: Nov 15 – Dec 14", in the switcher's range form. */
export function monthStartPreview(selected: number, today: string, { t, locale }: Pick<Translator, "t" | "locale">): string {
  const [from, to] = periodPreview(selected, today);
  return t("expenses_month_start_preview", periodLabel(from, to, today, locale));
}

/** "Month starts on"'s value: the day, and 31 as the sheet's "Last day" chip says it. */
export const monthStartValue = (startDay: number, { t }: Pick<Translator, "t">): string =>
  startDay === LAST_DAY ? t("expenses_month_start_last_day") : String(startDay);

/**
 * The snackbar after a new start day lands (spec §5.3): the day, 31 as the last day as the row and the chip say it, and
 * the first budget that now starts later when there is one. One resource per sentence, never joined here.
 */
export function startDaySavedText(change: ExpenseSettingsChange, today: string, { t, locale }: Pick<Translator, "t" | "locale">): string {
  const lastDay = change.start_day === LAST_DAY;
  const later = change.budgets_from[0];
  if (later === undefined) {
    return lastDay ? t("expenses_month_start_saved_last_day") : t("expenses_month_start_saved", change.start_day);
  }
  const from = periodDay(later.from_day, today, locale);
  return lastDay
    ? t("expenses_month_start_saved_last_day_budget_from", later.currency, from)
    : t("expenses_month_start_saved_budget_from", change.start_day, later.currency, from);
}
