import type { components } from "@/generated/api";
import type { IconName } from "@/generated/icons";
import type { Accent } from "@/platform/AppEntry";
import { dayOrNull } from "@/platform/dates";
import type { Locale, Translator } from "@/platform/i18n";
import type { UserMessage } from "@/platform/userMessage";
import type { CategoryDeleted, CategoryOut, Expense, ExpenseIn, ExpenseUpdate } from "./expensesApi";

export { relativeDay } from "@/platform/dates";

/** Expenses' hue (spec §1), one value for the entry, the screen and the card so they cannot drift apart. */
export const EXPENSES_ACCENT: Accent = "sky";

/** Expenses' own error codes (apps/expenses/service/api.py) and their same-named strings. */
export const EXPENSES_MESSAGES: Record<string, UserMessage> = {
  expenses_not_found: { key: "expenses_not_found" },
  expenses_unknown_category: { key: "expenses_unknown_category" },
  expenses_budget_incomplete: { key: "expenses_budget_incomplete" },
  expenses_bad_day: { key: "expenses_bad_day" },
  expenses_custom_categories_off: { key: "expenses_custom_categories_off" },
  expenses_category_name_required: { key: "expenses_category_name_required" },
  expenses_category_limit: { key: "expenses_category_limit" },
  expenses_category_locked: { key: "expenses_category_locked" },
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

/** What the editor's fields hold, as typed (ExpenseEditor.kt ExpenseDraft). `day` is "YYYY-MM-DD". */
export type ExpenseDraft = { amount: string; currency: string; title: string; category: string; day: string };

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

/**
 * `e` as the editor opens it (ExpenseEditor.kt ExpenseDraft.of). A category missing from `categories` was deleted while
 * the month was loaded: the server has moved the expense to Other, so the draft says so too, a chip is selected, and
 * Save does not send a dead key. An empty list is no evidence: nothing loaded says the key is gone.
 */
export const draftOf = (e: Expense, categories: readonly CategoryOut[]): ExpenseDraft => ({
  amount: plainAmount(e.amount), currency: e.currency, title: e.title,
  category: categories.length === 0 || categories.some((c) => c.key === e.category) ? e.category : OTHER_KEY,
  day: e.spent_on,
});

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
 * `categoryName`/`categoryEmoji` are the category as the user named it when the card was made: null for a default's
 * own name, and on a card stored before categories were the user's.
 */
export type ExpenseCard = {
  expenseId: string; title: string; amount: string; currency: string; categoryKey: string;
  categoryName: string | null; categoryEmoji: string | null; spentOn: string; monthTotal: string; event: "logged" | "updated"; cardId: string | null;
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
    expenseId, title: card.title, amount, currency, categoryKey: category,
    // An empty string is no name: the server writes "" for a default's.
    categoryName: p.categoryName || null, categoryEmoji: p.categoryEmoji || null, spentOn, monthTotal,
    event: p.event === "updated" ? "updated" : "logged", cardId: card.id ?? null,
  };
}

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
    default: return null;
  }
}
