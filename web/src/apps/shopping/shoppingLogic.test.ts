import { expect, test } from "vitest";
import type { components } from "@/generated/api";
import type { Aisle } from "./shoppingApi";
import {
  aisleOf,
  ITEM_NAME_MAX,
  itemDraftValid,
  itemPatchOf,
  SHELF_ORDER,
  shoppingCardMore,
  shoppingCardOf,
  shoppingToolLabel,
  splitItems,
} from "./shoppingLogic";

type ChatCard = components["schemas"]["ChatCard"];

// ShoppingViewModelTest.kt
test("splitItems splits on commas and newlines, trims, drops blanks and cuts a name at 80", () => {
  expect(splitItems(" eggs, milk\nbread ,, \n")).toEqual(["eggs", "milk", "bread"]);
  expect(splitItems("x".repeat(81))).toEqual(["x".repeat(ITEM_NAME_MAX)]);
  expect(splitItems(" , \n ")).toEqual([]);
});

// A Record over the generated union: the compiler refuses this literal if the enum gains or loses an aisle.
const GENERATED: Record<Aisle, true> = {
  produce: true, dairy_eggs: true, meat_fish: true, bakery: true, pantry: true,
  frozen: true, drinks: true, household: true, personal_care: true, other: true,
};

test("every generated aisle maps to itself, and an unknown one falls back to Other", () => {
  expect(Object.keys(GENERATED).every((wire) => aisleOf(wire) === wire)).toBe(true);
  expect(aisleOf("nope")).toBe("other");
  expect([...SHELF_ORDER].sort()).toEqual(Object.keys(GENERATED).sort());
});

// ShoppingEditor.kt ItemDraft: the server's bounds, and a blank quantity clears it.
test("a draft saves a trimmed 1..80 name and a quantity of at most 40, and a blank quantity clears it", () => {
  expect(itemDraftValid({ name: "  ", quantity: "", aisle: "other" })).toBe(false);
  expect(itemDraftValid({ name: ` ${"x".repeat(80)} `, quantity: ` ${"q".repeat(40)} `, aisle: "other" })).toBe(true);
  expect(itemDraftValid({ name: "x".repeat(81), quantity: "", aisle: "other" })).toBe(false);
  expect(itemDraftValid({ name: "Milk", quantity: "q".repeat(41), aisle: "other" })).toBe(false);
  expect(itemPatchOf({ name: " Oat milk ", quantity: "  ", aisle: "drinks" })).toEqual({ name: "Oat milk", quantity: null, aisle: "drinks" });
});

// ShoppingChatCardTest.kt
const EGGS = "0123456789abcdef01234567";
const MILK = "0123456789abcdef01234568";
const BREAD = "0123456789abcdef01234569";
const THREE: [string, string][] = [[EGGS, "Eggs"], [MILK, "Milk"], [BREAD, "Bread"]];

/** What shopping.add puts in `params` (apps/shopping/service/tools.py `_card`). */
const cardParams = (count = 3, rows: [string, string][] = THREE): Record<string, string> => ({
  event: "added",
  count: `${count}`,
  ...Object.fromEntries(rows.map(([id, name], n) => [`i${n}`, `${id}:${name}`])),
});
const chatCard = (params: Record<string, string>, id?: string): ChatCard =>
  ({ app_id: "shopping", title: "Eggs, Milk, Bread", params, ...(id ? { id } : {}) });
const without = (p: Record<string, string>, key: string) => Object.fromEntries(Object.entries(p).filter(([k]) => k !== key));

test("params become the card, a colon or comma in a name survives, and anything malformed is not Shopping's", () => {
  expect(shoppingCardOf(chatCard(cardParams()))).toEqual({
    count: 3, rows: THREE.map(([id, name]) => ({ id, name })), cardId: null,
  });
  expect(shoppingCardOf(chatCard(cardParams(), "c1"))?.cardId).toBe("c1");
  expect(shoppingCardOf(chatCard(cardParams(1, [[EGGS, "Milk: 2%, organic"]])))?.rows).toEqual([
    { id: EGGS, name: "Milk: 2%, organic" },
  ]);
  [
    without(cardParams(), "event"),
    { ...cardParams(), event: "checked" },
    { ...cardParams(), count: "many" },
    { ...cardParams(), count: "-1" },
    cardParams(0, []),
    { ...cardParams(), i1: "not-an-id:Milk" },
    { ...cardParams(), i1: EGGS },
    { ...cardParams(), i1: `${EGGS}:` },
  ].forEach((params) => expect(shoppingCardOf(chatCard(params)), JSON.stringify(params)).toBeNull());
});

// The card's "+N more" (ShoppingCard.more); the rows it draws are Task 11's.
test("eleven added show eight rows and +3 more", () => {
  const rows = Array.from({ length: 8 }, (_, n): [string, string] => [`0123456789abcdef0123450${n}`, `thing ${n}`]);
  const card = shoppingCardOf(chatCard(cardParams(11, rows)))!;
  expect(card.rows.map((r) => r.name)).toContain("thing 7");
  expect(shoppingCardMore(card)).toBe(3);
});

// ShoppingAppEntryTest.kt
test("shopping delete is labelled like the shopping remove that old rows carry", () => {
  expect(shoppingToolLabel("shopping.delete")).toBe("shopping_tool_remove");
  expect(shoppingToolLabel("shopping.remove")).toBe(shoppingToolLabel("shopping.delete"));
});
