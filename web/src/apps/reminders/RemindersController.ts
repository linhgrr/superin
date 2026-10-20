import { PluginController } from "@/platform/PluginController";
import { refreshing } from "@/platform/screenState";
import type { Reminder, ReminderIn, RemindersApi } from "./remindersApi";
import { REMINDERS_MESSAGES, soonestFirst } from "./remindersLogic";

/** The list alone, unpaginated (<= 200 rows, the server's own cap), so there is no cursor to carry. */
export type RemindersContent = { items: Reminder[] };

/**
 * RemindersViewModel.kt, line for line. `refresh` loads through `launchLoad`, which supersedes the load before it
 * (Kotlin's `refreshJob?.cancel()`); every mutation applies the result it already has instead of reloading, and
 * bumps `mutationRevision` so a GET that was in flight meanwhile does not overwrite it.
 */
export class RemindersController extends PluginController<RemindersContent> {
  private mutationRevision = 0;

  constructor(private readonly api: RemindersApi) {
    super(REMINDERS_MESSAGES);
  }

  /** The whole list, kept for offline (Plan 5). */
  protected override snapshotKey(): string | null {
    return "reminders";
  }

  /** Replaces the list with the server's own (already sorted) order, unless a mutation landed meanwhile. */
  refresh(): void {
    const expectedRevision = this.mutationRevision;
    // Only refresh, not the mutations: each of those applies a result it already has and shows no indicator.
    this.updateState(refreshing);
    void this.launchLoad(
      async (signal) => {
        const items = await this.api.list();
        if (signal.aborted || this.mutationRevision !== expectedRevision) return;
        this.set({ kind: "data", value: { items } });
      },
      { reload: true },
    );
  }

  create(input: ReminderIn, onSuccess?: () => void): void {
    this.mutate(async (signal) => {
      const created = await this.api.create(input);
      if (!signal.aborted) this.applyItems((items) => soonestFirst([...items, created]));
    }, onSuccess);
  }

  update(id: string, input: ReminderIn, onSuccess?: () => void): void {
    this.mutate(async (signal) => {
      const updated = await this.api.update(id, input);
      if (!signal.aborted) this.applyItems((items) => soonestFirst(items.map((r) => (r.id === id ? updated : r))));
    }, onSuccess);
  }

  restore(id: string, input: ReminderIn): void {
    this.mutate(async (signal) => {
      const restored = await this.api.restore(id, input);
      if (!signal.aborted) this.applyItems((items) => soonestFirst([...items.filter((r) => r.id !== id), restored]));
    });
  }

  /** `onSuccess` is what the screen's Undo snackbar waits on: it runs only for a delete that landed. */
  delete(id: string, onSuccess?: () => void): void {
    this.mutate(async (signal) => {
      await this.api.delete(id);
      if (!signal.aborted) this.applyItems((items) => items.filter((r) => r.id !== id));
    }, onSuccess);
  }

  /** `onSuccess` runs only after the block succeeded, so a caller closing its sheet never does so for a failure. */
  private mutate(block: (signal: AbortSignal) => Promise<void>, onSuccess?: () => void): void {
    void this.guarded(block).then((ok) => {
      if (ok) onSuccess?.();
    });
  }

  /**
   * Applies a mutation's own known result as a fresh data state (Kotlin builds a new `ScreenState.Data`, so the
   * refreshing flag and any error go with it). A no-op over anything but data: every affordance that starts a
   * mutation is gated on a loaded list.
   */
  private applyItems(transform: (items: Reminder[]) => Reminder[]): void {
    this.mutationRevision++;
    this.updateState((s) => (s.kind === "data" ? { kind: "data", value: { items: transform(s.value.items) } } : s));
  }
}
