import { toUserMessage } from "@/platform/errors";
import { isOnline, OFFLINE_WRITE } from "@/platform/online";
import { Observable } from "@/platform/PluginController";
import type { UserMessage } from "@/platform/userMessage";
import type { Expense, ExpensesApi } from "./expensesApi";
import { EXPENSES_MESSAGES, expenseToInput } from "./expensesLogic";

export type ExpenseCardUi = { deleted: boolean; pending: boolean; error: UserMessage | null };

/**
 * One card's expense: delete it and put it back (ExpensesChatCard.kt ExpenseCardViewModel). The card's params are
 * display data and are never sent back: the expense may have been edited since the chat logged it, so Undo
 * restores the row DELETE returned, under the same id. From the keyed card cache, not component state: a request
 * in flight must outlive the card scrolling away or a tab switch. It never aborts.
 */
export class ExpenseCardController extends Observable<ExpenseCardUi> {
  private removed: Expense | null = null;

  constructor(
    private readonly api: ExpensesApi,
    private readonly expenseId: string,
  ) {
    super({ deleted: false, pending: false, error: null });
  }

  delete(): void {
    this.run(async () => {
      this.removed = await this.api.delete(this.expenseId);
      this.set({ deleted: true, pending: false, error: null });
    });
  }

  undo(): void {
    const row = this.removed;
    // Kotlin returns from inside the guarded block, which leaves pending set; nothing to undo starts nothing.
    if (row === null) return;
    this.run(async () => {
      await this.api.restore(row.id, expenseToInput(row));
      this.removed = null;
      this.set({ deleted: false, pending: false, error: null });
    });
  }

  // The pending guard, not a disabled button, absorbs a repeat tap: a write is never doubled.
  private run(block: () => Promise<void>): void {
    if (this.state.pending) return;
    // Offline is read-only (spec decision 4): nothing starts, and the card says why.
    if (!isOnline()) {
      this.set({ ...this.state, error: OFFLINE_WRITE });
      return;
    }
    this.set({ ...this.state, pending: true, error: null });
    void (async () => {
      try {
        await block();
      } catch (e) {
        this.set({ ...this.state, pending: false, error: toUserMessage(e, EXPENSES_MESSAGES) });
      }
    })();
  }
}
