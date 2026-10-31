import type { components } from "@/generated/api";
import type { IconName } from "@/generated/icons";
import type { Accent } from "@/platform/AppEntry";
import { INT_MAX, intOrNull } from "@/platform/numbers";
import type { UserMessage } from "@/platform/userMessage";
import type { Aisle, ShoppingItem, ShoppingPatch } from "./shoppingApi";

/** Shopping's hue, one value for the entry, the screen and the card so they cannot drift apart. */
export const SHOPPING_ACCENT: Accent = "pink";

/** Shopping's own error codes (apps/shopping/service/api.py) and their same-named strings. */
export const SHOPPING_MESSAGES: Record<string, UserMessage> = {
  shopping_not_found: { key: "shopping_not_found" },
  shopping_list_full: { key: "shopping_list_full" },
};

/** The server's bounds (apps/shopping/service/models.py): `ItemName`, `Quantity` and `AddItems`. */
export const ITEM_NAME_MAX = 80;
export const ITEM_QUANTITY_MAX = 40;
export const ADD_BATCH = 30;

/** The server's aisles (models.py `Aisle`) in its shelf order (ShoppingAisle.kt). */
export const SHELF_ORDER: readonly Aisle[] = [
  "produce", "dairy_eggs", "meat_fish", "bakery", "pantry", "frozen", "drinks", "household", "personal_care", "other",
];

/** A wire value this table does not know (one added to the server first) renders as Other. */
export function aisleOf(wire: string): Aisle {
  return (SHELF_ORDER as readonly string[]).includes(wire) ? (wire as Aisle) : "other";
}

export const aisleLabelKey = (a: Aisle): string => `shopping_aisle_${a}`;
export const aisleIcon = (a: Aisle): IconName => `shopping_ic_${a}`;

/** `items` under their aisles, in shelf order, each aisle's rows in list order; empty aisles are absent. */
export function byAisle(items: readonly ShoppingItem[]): { aisle: Aisle; rows: ShoppingItem[] }[] {
  return SHELF_ORDER.map((aisle) => ({ aisle, rows: items.filter((i) => aisleOf(i.aisle) === aisle) }))
    .filter((g) => g.rows.length > 0);
}

/** The accessory's text as names: one per comma- or newline-separated piece, trimmed and cut at 80 (spec §4.4). */
export function splitItems(text: string): string[] {
  return text.split(/[,\n]/).map((s) => s.trim().slice(0, ITEM_NAME_MAX).trim()).filter((s) => s.length > 0);
}

/** What the editor's fields hold, as typed (ShoppingEditor.kt ItemDraft). */
export type ItemDraft = { name: string; quantity: string; aisle: Aisle };

export const itemDraftOf = (i: ShoppingItem): ItemDraft => ({ name: i.name, quantity: i.quantity ?? "", aisle: aisleOf(i.aisle) });

/** The server's bounds: a 1..80 name, a quantity of at most 40. */
export const itemDraftValid = (d: ItemDraft): boolean => {
  const name = d.name.trim().length;
  return name >= 1 && name <= ITEM_NAME_MAX && d.quantity.trim().length <= ITEM_QUANTITY_MAX;
};

/** Every field, so an edit is one PATCH. A blank quantity goes as null, which the server reads as "clear it". */
export const itemPatchOf = (d: ItemDraft): ShoppingPatch => ({ name: d.name.trim(), quantity: d.quantity.trim() || null, aisle: d.aisle });

/** The rows a card carries (apps/shopping/service/tools.py `CARD_ROWS`): with event and count, the 10-key cap. */
const CARD_ROWS = 8;
/** "<24-hex id>:<name>": split at the id's fixed width, so a ':' or ',' in the name stays in the name. */
const CARD_ROW = /^([0-9a-f]{24}):([\s\S]+)$/;

/** What shopping.add puts in its card (tools.py `_card`). `count` is added plus restored: 0 when every name was
 *  already listed. `cardId` is the platform's id for this one card; null on cards stored before it existed. */
export type ShoppingCard = { count: number; rows: { id: string; name: string }[]; cardId: string | null };

/** null for anything that is not a well-formed Shopping card; the caller then draws the default card. */
export function shoppingCardOf(card: components["schemas"]["ChatCard"]): ShoppingCard | null {
  const params = card.params ?? {};
  if (params.event !== "added") return null;
  // Kotlin's toIntOrNull, then >= 0.
  const count = intOrNull(params.count, INT_MAX);
  if (count === null || count < 0) return null;
  const rows: ShoppingCard["rows"] = [];
  for (let n = 0; n < CARD_ROWS; n++) {
    const packed = params[`i${n}`];
    if (packed === undefined) continue;
    const m = CARD_ROW.exec(packed);
    if (m === null) return null;
    rows.push({ id: m[1], name: m[2] });
  }
  return rows.length === 0 ? null : { count, rows, cardId: card.id ?? null };
}

/** Items the add put on the list beyond the rows shown: "+N more". */
export const shoppingCardMore = (c: ShoppingCard): number => Math.max(0, c.count - c.rows.length);

/** Per card: two cards that list one item are two cards. Cards with no id fall back to their first item. */
export const shoppingCardKey = (c: ShoppingCard): string => `shopping-card:${c.cardId ?? `${c.rows[0].id}:added`}`;

export function shoppingToolLabel(tool: string): string | null {
  switch (tool) {
    case "shopping.add": return "shopping_tool_add";
    case "shopping.list": return "shopping_tool_list";
    case "shopping.update": return "shopping_tool_update";
    case "shopping.check": return "shopping_tool_check";
    case "shopping.delete": return "shopping_tool_remove";
    // Before the rename: Activity rows and chat history still carry the old name.
    case "shopping.remove": return "shopping_tool_remove";
    case "shopping.clear_checked": return "shopping_tool_clear_checked";
    default: return null;
  }
}
