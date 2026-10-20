import type { components } from "@/generated/api";
import type { IconName } from "@/generated/icons";
import type { Accent } from "@/platform/AppEntry";
import { dayOrNull } from "@/platform/dates";
import type { Locale } from "@/platform/i18n";
import type { UserMessage } from "@/platform/userMessage";
import type { Expense, ExpenseIn, ExpenseUpdate } from "./expensesApi";

export { relativeDay } from "@/platform/dates";

/** Expenses' hue (spec §1), one value for the entry, the screen and the card so they cannot drift apart. */
export const EXPENSES_ACCENT: Accent = "sky";

/** Expenses' own error codes (apps/expenses/service/api.py) and their same-named strings. */
export const EXPENSES_MESSAGES: Record<string, UserMessage> = {
  expenses_not_found: { key: "expenses_not_found" },
  expenses_unknown_category: { key: "expenses_unknown_category" },
  expenses_custom_categories_off: { key: "expenses_custom_categories_off" },
  expenses_category_name_required: { key: "expenses_category_name_required" },
  expenses_category_limit: { key: "expenses_category_limit" },
  expenses_category_locked: { key: "expenses_category_locked" },
};

/** The server's category codes (apps/expenses/service/models.py `Category`), in its order (ExpenseCategory.kt). */
export const CATEGORIES = ["food", "transport", "shopping", "bills", "entertainment", "health", "other"] as const;
export type Category = (typeof CATEGORIES)[number];

/** A newer server's code an older client does not know still renders, as Other. */
export const categoryOf = (wire: string): Category => CATEGORIES.find((c) => c === wire) ?? "other";
export const categoryLabelKey = (c: Category): string => `expenses_category_${c}`;
export const categoryIcon = (c: Category): IconName => `expenses_ic_${c}`;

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

/** What the editor's fields hold, as typed (ExpenseEditor.kt ExpenseDraft). `day` is "YYYY-MM-DD". */
export type ExpenseDraft = { amount: string; currency: string; title: string; category: Category; day: string };

// The server's bounds (apps/expenses/service/models.py): > 0, 2 decimals, 12 digits; a 1..120 title.
// Ruling: a regex, not BigDecimal. It refuses ".5", "+5" and exponents, which the decimal keypad cannot type.
// Ruling P3-7: a trailing separator ("14.", "14,") is accepted, as BigDecimal does, and dropped from the body.
const AMOUNT = /^\d{1,10}(\.\d{0,2})?$/;
const CURRENCY = /^[A-Z]{3}$/;
const amountOf = (d: ExpenseDraft): string => d.amount.trim().replaceAll(",", ".");
const wireAmount = (d: ExpenseDraft): string => amountOf(d).replace(/\.$/, "");

export const draftValid = (d: ExpenseDraft): boolean => {
  const amount = amountOf(d);
  const title = d.title.trim().length;
  return AMOUNT.test(amount) && /[1-9]/.test(amount) && title >= 1 && title <= 120 && CURRENCY.test(d.currency);
};

/** The wire body; only for a valid draft. */
export const draftToInput = (d: ExpenseDraft): ExpenseIn => ({
  amount: wireAmount(d), currency: d.currency, title: d.title.trim(), category: d.category, spent_on: d.day,
});

/** Every field, so an edit is one PATCH; the server only sets what it is given. */
export const draftToUpdate = (d: ExpenseDraft): ExpenseUpdate => draftToInput(d);

export const draftToInputOrNull = (d: ExpenseDraft): ExpenseIn | null => (draftValid(d) ? draftToInput(d) : null);

// BigDecimal.toPlainString for an exponent form: exact from the string, no grouping, "." whatever the language.
const EXPANDED = new Intl.NumberFormat("en-US", { useGrouping: false, maximumFractionDigits: 20 });

/** The server may answer "1E+2" (Ruling P3-7): the editor opens on "100", which the amount field accepts. */
const plainAmount = (amount: string): string =>
  /[eE]/.test(amount) ? EXPANDED.format(amount as Intl.StringNumericLiteral) : amount;

export const draftOf = (e: Expense): ExpenseDraft =>
  ({ amount: plainAmount(e.amount), currency: e.currency, title: e.title, category: categoryOf(e.category), day: e.spent_on });

/**
 * `recent` = currencies of the loaded month, newest expense first. The web app language carries no region, so the
 * locale's currency is VND for Vietnamese and USD otherwise (Global Constraints' deviation).
 */
export const defaultCurrency = (recent: readonly string[], locale: Locale): string =>
  recent[0] ?? (locale === "vi" ? "VND" : "USD");

type Decimal = { unscaled: bigint; scale: number };

/** A server decimal string as BigDecimal's unscaled value and scale ("1.5E-1" is 15 at scale 2); null for one that
 *  BigDecimal would refuse. */
function decimalOf(s: string): Decimal | null {
  const m = /^([+-]?)(\d*)(?:\.(\d*))?(?:[eE]([+-]?\d+))?$/.exec(s.trim());
  const digits = m ? `${m[2]}${m[3] ?? ""}` : "";
  if (!m || digits === "") return null;
  const unscaled = BigInt(digits);
  return { unscaled: m[1] === "-" ? -unscaled : unscaled, scale: (m[3] ?? "").length - Number(m[4] ?? "0") };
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
  const at = (d: Decimal) => d.unscaled * BigInt(10) ** BigInt(scale - d.scale);
  const difference = at(a) - at(b);
  if (difference === BigInt(0)) return null;
  const digits = (difference < BigInt(0) ? -difference : difference).toString().padStart(scale + 1, "0");
  const amount = scale === 0 ? digits : `${digits.slice(0, -scale)}.${digits.slice(-scale)}`;
  return { down: difference < BigInt(0), amount };
}

/** The full row as a create/restore body: Undo puts back exactly what was deleted. */
export const expenseToInput = (e: Expense): ExpenseIn =>
  ({ amount: e.amount, currency: e.currency, title: e.title, category: e.category, spent_on: e.spent_on });

/**
 * What expenses.log / expenses.update put in their card (apps/expenses/service/tools.py `_card`). `spentOn` is
 * "YYYY-MM-DD"; `cardId` is the platform's id for this one card, null on cards stored before it existed.
 */
export type ExpenseCard = {
  expenseId: string; title: string; amount: string; currency: string; category: Category;
  spentOn: string; monthTotal: string; event: "logged" | "updated"; cardId: string | null;
};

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
    expenseId, title: card.title, amount, currency, category: categoryOf(category), spentOn, monthTotal,
    event: p.event === "updated" ? "updated" : "logged", cardId: card.id ?? null,
  };
}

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
    default: return null;
  }
}
