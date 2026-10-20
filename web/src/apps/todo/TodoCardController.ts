import { toUserMessage } from "@/platform/errors";
import { isOnline, OFFLINE_WRITE } from "@/platform/online";
import { Observable } from "@/platform/PluginController";
import type { UserMessage } from "@/platform/userMessage";
import type { TodoApi } from "./todoApi";
import { TODO_MESSAGES } from "./todoLogic";

export type TodoCardUi = { done: boolean; pending: boolean; error: UserMessage | null };

/**
 * One card's done state (TodoChatCard.kt TodoCardViewModel). A controller from the keyed card cache, not
 * component state: a PATCH in flight must outlive the card scrolling away or a tab switch. It never aborts;
 * it lives for the page session.
 */
export class TodoCardController extends Observable<TodoCardUi> {
  constructor(
    private readonly api: TodoApi,
    private readonly taskId: string,
    initialDone: boolean,
  ) {
    super({ done: initialDone, pending: false, error: null });
  }

  toggle(): void {
    if (this.state.pending) return;
    // Offline is read-only (spec decision 4): nothing starts, and the card says why.
    if (!isOnline()) {
      this.set({ ...this.state, error: OFFLINE_WRITE });
      return;
    }
    const target = !this.state.done;
    this.set({ done: target, pending: true, error: null });
    void (async () => {
      try {
        await this.api.setDone(this.taskId, target);
        this.set({ ...this.state, pending: false });
      } catch (e) {
        this.set({ done: !target, pending: false, error: toUserMessage(e, TODO_MESSAGES) });
      }
    })();
  }
}
