import type { components } from "@/generated/api";
import { must, type Http } from "@/platform/http";

export type ShoppingItem = components["schemas"]["ShoppingItemOut"];
export type ShoppingPatch = components["schemas"]["ShoppingItemPatch"];
export type Aisle = ShoppingItem["aisle"];

export interface ShoppingApi {
  /** The whole list (<= 300 server-side), oldest first. */
  list(): Promise<ShoppingItem[]>;
  /** One add of 1..30 items; a name already listed is reported, not added twice. */
  add(items: components["schemas"]["ShoppingItemIn"][]): Promise<components["schemas"]["ShoppingAddResult"]>;
  update(id: string, patch: ShoppingPatch): Promise<ShoppingItem>;
  /** The row as it was when deleted: the only body `restore` may be given. */
  delete(id: string): Promise<ShoppingItem>;
  /** Undo of a delete: `row`, exactly as DELETE returned it, back under its own id. */
  restore(row: ShoppingItem): Promise<ShoppingItem>;
  /** Removes every bought item; how many went. There is no undo. */
  clearChecked(): Promise<number>;
}

/** ShoppingApi.kt over the one `platform.http`. No status handling: `Http` throws an `ApiError` on any non-2xx,
 *  which the controller maps through `toUserMessage`. */
export function createShoppingApi(http: Http): ShoppingApi {
  const one = (item_id: string) => ({ params: { path: { item_id } } });
  return {
    list: async () => (await must(http.api.GET("/v1/apps/shopping/items"))).items,
    add: (items) => must(http.api.POST("/v1/apps/shopping/items", { body: { items } })),
    update: (id, patch) => must(http.api.PATCH("/v1/apps/shopping/items/{item_id}", { ...one(id), body: patch })),
    delete: (id) => must(http.api.DELETE("/v1/apps/shopping/items/{item_id}", one(id))),
    restore: (row) => must(http.api.POST("/v1/apps/shopping/items/{item_id}/restore", { ...one(row.id), body: row })),
    clearChecked: async () => (await must(http.api.POST("/v1/apps/shopping/items/clear-checked"))).removed,
  };
}
