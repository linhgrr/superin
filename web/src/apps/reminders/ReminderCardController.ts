import { toUserMessage } from "@/platform/errors";
import { isOnline, OFFLINE_WRITE } from "@/platform/online";
import { Observable } from "@/platform/PluginController";
import type { UserMessage } from "@/platform/userMessage";
import type { Reminder, RemindersApi } from "./remindersApi";
import { REMINDERS_MESSAGES } from "./remindersLogic";

export type ReminderCardUi = { id: string; deleted: boolean; canUndo: boolean; pending: boolean; error: UserMessage | null };

const live = (id: string): ReminderCardUi => ({ id, deleted: false, canUndo: false, pending: false, error: null });

/**
 * One card's reminder: delete it, and put it back (RemindersChatCard.kt ReminderCardViewModel). Delete reads the
 * reminder first because Undo must re-create it exactly (`at`, or the whole Repeat with its start and zone) and the
 * card's params do not carry those. It comes back under its own id, so Edit and a card reloaded from history still
 * name it. From the keyed card cache, not component state: a request in flight must outlive the card scrolling away
 * or a tab switch. It never aborts.
 */
export class ReminderCardController extends Observable<ReminderCardUi> {
  private removed: Reminder | null = null;

  constructor(
    private readonly api: RemindersApi,
    reminderId: string,
  ) {
    super(live(reminderId));
  }

  /** A reminder already gone is still "deleted", with nothing to undo. */
  delete(): void {
    this.run(async () => {
      const id = this.state.id;
      // The whole list: there is no GET by id, and the list is unpaginated by design, bounded server-side.
      const item = (await this.api.list()).find((r) => r.id === id) ?? null;
      if (item !== null) await this.api.delete(id);
      this.removed = item;
      this.set({ id, deleted: true, canUndo: item !== null, pending: false, error: null });
    });
  }

  undo(): void {
    const item = this.removed;
    if (item === null) return;
    this.run(async () => {
      const restored = await this.api.restore(item.id, { text: item.text, at: item.at, repeat: item.repeat });
      this.removed = null;
      this.set(live(restored.id));
    });
  }

  // The pending guard, not a disabled button, absorbs a repeat tap: the card never flashes disabled.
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
        this.set({ ...this.state, pending: false, error: toUserMessage(e, REMINDERS_MESSAGES) });
      }
    })();
  }
}
