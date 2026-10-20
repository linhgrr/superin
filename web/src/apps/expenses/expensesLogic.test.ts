import { expect, test } from "vitest";
import type { components } from "@/generated/api";
import {
  categoryOf, comparisonOf, defaultCurrency, draftOf, draftToInput, draftToInputOrNull, draftToUpdate, draftValid, expenseCardOf, formatMoney,
  relativeDay, type ExpenseCard, type ExpenseDraft,
} from "./expensesLogic";

const sp = (s: string) => s.replace(/\s/g, " ");
const day = "2026-10-05";
const ok: ExpenseDraft = { amount: "14.5", currency: "USD", title: "Lunch", category: "food", day };

// ExpenseFormatTest.kt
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
test("relative day", () => {
  expect(relativeDay("2026-10-05", "2026-10-05")).toBe("today");
  expect(relativeDay("2026-10-04", "2026-10-05")).toBe("yesterday");
  expect(relativeDay("2026-10-03", "2026-10-05")).toBe("other");
  expect(relativeDay("2026-10-06", "2026-10-05")).toBe("other");
});
test("every server category maps to its own entry, and an unknown one to Other", () => {
  for (const c of ["food", "transport", "shopping", "bills", "entertainment", "health", "other"]) expect(categoryOf(c)).toBe(c);
  expect(categoryOf("rent")).toBe("other");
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
  expect(input).toEqual({ amount: "14", currency: "USD", title: "Lunch", category: "food", spent_on: "2026-10-05" });
});
test("the default currency is the newest expense's, else the locale's, else USD", () => {
  expect(defaultCurrency(["VND", "USD"], "en")).toBe("VND");
  expect(defaultCurrency([], "en")).toBe("USD");
  expect(defaultCurrency([], "vi")).toBe("VND");
});
test("an unparseable amount yields no input", () => {
  expect(draftToInputOrNull({ ...ok, amount: "", title: "x" })).toBeNull();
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
  expect(draftOf(row).amount).toBe("100");
  expect(draftValid(draftOf(row))).toBe(true);
  expect(draftOf({ ...row, amount: "1.5E-1" }).amount).toBe("0.15");
  expect(draftOf({ ...row, amount: "12345678901.5E-1" }).amount).toBe("1234567890.15");
  expect(draftOf({ ...row, amount: "14.50" }).amount).toBe("14.50");
});

// ExpensesChatCardTest.kt
const LUNCH: ExpenseCard = {
  expenseId: "e1", title: "Lunch", amount: "14", currency: "USD", category: "food", spentOn: "2026-10-05",
  monthTotal: "326.50", event: "logged", cardId: null,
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

// ExpensesScreen.kt comparisonText: BigDecimal subtraction, never a float.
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
