import { PluginController } from "@/platform/PluginController";
import { refreshing } from "@/platform/screenState";
import type { Aisle, ShoppingApi, ShoppingItem, ShoppingPatch } from "./shoppingApi";
import { ADD_BATCH, byAisle, SHOPPING_MESSAGES, splitItems } from "./shoppingLogic";

/** The whole list as the server holds it (<= 300 rows, unpaginated), oldest first. Grouping is display. */
export type ShoppingContent = { items: ShoppingItem[] };

/** Still to buy, under their aisles in shelf order. */
export const toBuy = (c: ShoppingContent): { aisle: Aisle; rows: ShoppingItem[] }[] => byAisle(c.items.filter((i) => !i.checked));

/** Bought, oldest first: the "Bought · N" section. */
export const bought = (c: ShoppingContent): ShoppingItem[] => c.items.filter((i) => i.checked);

// Write keys that are not an item's: a stored id is a Mongo ObjectId, never one of these.
const ADDING = "add";
const CLEARING = "clear-checked";

/**
 * ShoppingViewModel.kt, line for line. Every write reloads the list when it ends, failed or not: the list is
 * small and unpaginated, and the reload is what puts back a row a failed delete took off.
 */
export class ShoppingController extends PluginController<ShoppingContent> {
  // Writes in flight, by item id, ADDING or CLEARING. A second write on a key while one is in flight is
  // dropped: a double tap on Add cannot add a batch twice, a double tap on a checkbox cannot race itself,
  // and a swipe on a row whose tick is still in flight does not delete it. Not state: no row greys out.
  private readonly writing = new Set<string>();

  constructor(private readonly api: ShoppingApi) {
    super(SHOPPING_MESSAGES);
  }

  /** The whole list, kept for offline (Plan 5). */
  protected override snapshotKey(): string | null {
    return "shopping";
  }

  refresh(): void {
    this.updateState(refreshing);
    this.load(true);
  }

  /** `text`'s pieces into aisle other, at most ADD_BATCH per request; `onSuccess` once all have landed. */
  add(text: string, onSuccess?: () => void): void {
    const names = splitItems(text);
    if (names.length === 0) return;
    this.mutate(ADDING, async (signal) => {
      for (let i = 0; i < names.length; i += ADD_BATCH) {
        if (signal.aborted) return;
        await this.api.add(names.slice(i, i + ADD_BATCH).map((name) => ({ name, aisle: "other" })));
      }
    }, onSuccess);
  }

  setChecked(id: string, checked: boolean): void {
    this.mutate(id, async (signal) => this.put(signal, await this.api.update(id, { checked })));
  }

  update(id: string, patch: ShoppingPatch, onSuccess?: () => void): void {
    this.mutate(id, async (signal) => this.put(signal, await this.api.update(id, patch)), onSuccess);
  }

  /**
   * Off the list at once, as the swipe ends. `onDeleted` gets the row DELETE returned, which Undo restores.
   * False when dropped (a write on the item is in flight, or offline): the row stays, so a swiped one goes back in place.
   */
  delete(item: ShoppingItem, onDeleted?: (row: ShoppingItem) => void): boolean {
    if (this.writing.has(item.id) || this.refusedOffline()) return false;
    this.edit((c) => ({ items: c.items.filter((i) => i.id !== item.id) }));
    this.mutate(item.id, async (signal) => {
      const row = await this.api.delete(item.id);
      if (!signal.aborted) onDeleted?.(row);
    });
    return true;
  }

  /** Undo of a delete: `row` must be what DELETE returned, never a row read earlier. */
  restore(row: ShoppingItem): void {
    this.mutate(row.id, async (signal) => this.put(signal, await this.api.restore(row)));
  }

  clearChecked(): void {
    this.mutate(CLEARING, async (signal) => {
      await this.api.clearChecked();
      if (!signal.aborted) this.edit((c) => ({ items: c.items.filter((i) => !i.checked) }));
    });
  }

  /** The one GET: `launchLoad` supersedes any older one, so a slower, older GET can never land last. */
  private load(reload: boolean): void {
    void this.launchLoad(async (signal) => {
      const items = await this.api.list();
      if (signal.aborted) return;
      // An error a write raised while this load was in flight stays.
      this.updateState((s) => ({ kind: "data", value: { items }, error: s.kind === "data" ? s.error : undefined }));
    }, { reload });
  }

  /**
   * A write is never superseded: it may already have happened. Its reload goes through `load`, which
   * supersedes any older GET in flight, so the list ends on what the server holds. The reload follows a
   * failed write too. A disposed scope reloads nothing: the screen is gone.
   * Offline it is refused before the flag is taken (refusedOffline): a refused block never runs, so it could not release one.
   */
  private mutate(key: string, call: (signal: AbortSignal) => Promise<void>, onSuccess?: () => void): void {
    if (this.writing.has(key) || this.refusedOffline()) return;
    this.writing.add(key);
    void this.guarded(async (signal) => {
      try {
        await call(signal);
        if (!signal.aborted) onSuccess?.();
      } finally {
        this.writing.delete(key);
        if (!signal.aborted) this.load(false);
      }
    });
  }

  /** The row a write answered with, in its place, or appended for a restored one. The reload settles order. */
  private put(signal: AbortSignal, row: ShoppingItem): void {
    if (signal.aborted) return;
    this.edit((c) => {
      const at = c.items.findIndex((i) => i.id === row.id);
      return { items: at < 0 ? [...c.items, row] : c.items.map((i, n) => (n === at ? row : i)) };
    });
  }

  private edit(change: (c: ShoppingContent) => ShoppingContent): void {
    this.updateState((s) => (s.kind === "data" ? { ...s, value: change(s.value) } : s));
  }
}
