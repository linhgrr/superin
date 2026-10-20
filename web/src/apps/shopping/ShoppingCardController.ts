import { toUserMessage } from "@/platform/errors";
import { isOnline, OFFLINE_WRITE } from "@/platform/online";
import { Observable } from "@/platform/PluginController";
import type { UserMessage } from "@/platform/userMessage";
import type { ShoppingApi } from "./shoppingApi";
import { SHOPPING_MESSAGES } from "./shoppingLogic";

/** What the card draws beyond its params. A card is the state at its creation: every row starts unticked. */
export type ShoppingCardUi = { checked: ReadonlySet<string>; pending: ReadonlySet<string>; error: UserMessage | null };

const toggled = (s: ReadonlySet<string>, id: string, on: boolean): ReadonlySet<string> => {
  const next = new Set(s);
  if (on) next.add(id);
  else next.delete(id);
  return next;
};

/**
 * One card's ticks (ShoppingChatCard.kt ShoppingCardViewModel). From the keyed card cache, not component state:
 * a PATCH in flight must outlive the card scrolling away or a tab switch. It never aborts.
 */
export class ShoppingCardController extends Observable<ShoppingCardUi> {
  constructor(private readonly api: ShoppingApi) {
    super({ checked: new Set(), pending: new Set(), error: null });
  }

  /** Ticks `id` off, or back on: at once on the card, then PATCH; a failure puts it back and says why. */
  toggle(id: string): void {
    // One write per row: a second tap while its PATCH is in flight is dropped.
    if (this.state.pending.has(id)) return;
    // Offline is read-only (spec decision 4): nothing starts, and the card says why.
    if (!isOnline()) {
      this.set({ ...this.state, error: OFFLINE_WRITE });
      return;
    }
    const target = !this.state.checked.has(id);
    this.set({ checked: toggled(this.state.checked, id, target), pending: toggled(this.state.pending, id, true), error: null });
    void (async () => {
      try {
        // The row the server answered, not the tick we sent: the card draws what came back.
        const row = await this.api.update(id, { checked: target });
        this.set({ ...this.state, checked: toggled(this.state.checked, id, row.checked), pending: toggled(this.state.pending, id, false) });
      } catch (e) {
        this.set({
          checked: toggled(this.state.checked, id, !target),
          pending: toggled(this.state.pending, id, false),
          error: toUserMessage(e, SHOPPING_MESSAGES),
        });
      }
    })();
  }
}
