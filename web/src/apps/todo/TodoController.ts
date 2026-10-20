import { PluginController } from "@/platform/PluginController";
import { refreshing } from "@/platform/screenState";
import type { TodoApi, TodoTask } from "./todoApi";
import { TODO_MESSAGES } from "./todoLogic";

/** `hasMore` is the one bit of paging state the payload carries; the cursor itself stays private to the controller. */
export type TodoContent = { tasks: TodoTask[]; hasMore: boolean };

/**
 * TodoViewModel.kt, line for line. `refresh` loads through `launchLoad`, which supersedes the load before it
 * (Kotlin's `refreshJob?.cancel()`); every mutation applies the result it already has instead of reloading
 * page one, which would drop every page loaded after it.
 */
export class TodoController extends PluginController<TodoContent> {
  // The server-issued cursor for the next page. Not part of TodoContent: only the Boolean it implies goes out.
  private cursor: string | null = null;
  private listGeneration = 0;
  private mutationRevision = 0;

  constructor(private readonly api: TodoApi) {
    super(TODO_MESSAGES);
  }

  /** The first page, kept for offline (Plan 5); saved without Load more, since its cursor is not kept. */
  protected override snapshotKey(): string | null {
    return "todo";
  }

  protected override snapshotOf(content: TodoContent): TodoContent {
    return { ...content, hasMore: false };
  }

  refresh(): void {
    const expectedRevision = this.mutationRevision;
    const generation = ++this.listGeneration;
    // Only refresh, not the mutations: each of those applies a result it already has and shows no indicator.
    this.updateState(refreshing);
    void this.launchLoad(
      async (signal) => {
        const page = await this.api.list(null);
        if (signal.aborted) return;
        // A mutation (or a newer refresh) landed meanwhile: this page would overwrite it.
        if (this.mutationRevision !== expectedRevision || this.listGeneration !== generation) return;
        this.cursor = page.next_cursor ?? null;
        this.set({ kind: "data", value: { tasks: page.items, hasMore: this.cursor !== null } });
      },
      { reload: true },
    );
  }

  loadMore(): void {
    const requestCursor = this.cursor;
    if (requestCursor === null) return;
    const requestGeneration = this.listGeneration;
    void this.guarded(async (signal) => {
      const page = await this.api.list(requestCursor);
      if (signal.aborted) return;
      // A refresh reset the cursor chain while this page was in flight: appending it would leave a hole.
      if (this.cursor !== requestCursor || this.listGeneration !== requestGeneration) return;
      // Read fresh, after the await, so a mutation racing this load is not clobbered by a stale snapshot.
      const current = this.state.kind === "data" ? this.state.value.tasks : [];
      // Append rather than replace, and guard against a double tap appending the same page twice.
      const known = new Set(current.map((t) => t.id));
      this.cursor = page.next_cursor ?? null;
      this.set({
        kind: "data",
        value: { tasks: [...current, ...page.items.filter((t) => !known.has(t.id))], hasMore: this.cursor !== null },
      });
    });
  }

  /** Prepended: the server sorts newest first, so the new task is the first row. */
  add(title: string, onSuccess?: () => void): void {
    this.mutate(async (signal) => {
      const created = await this.api.create(title);
      if (!signal.aborted) this.apply((c) => ({ ...c, tasks: [created, ...c.tasks] }));
    }, onSuccess);
  }

  /** In place, by id: a reload of page one would leave a task on a later page showing its old checkbox. */
  toggle(task: TodoTask): void {
    this.mutate(async (signal) => {
      const updated = await this.api.setDone(task.id, !task.done);
      if (!signal.aborted) this.apply((c) => ({ ...c, tasks: c.tasks.map((t) => (t.id === task.id ? updated : t)) }));
    });
  }

  setDueAt(task: TodoTask, dueAt: string | null): void {
    this.mutate(async (signal) => {
      const updated = await this.api.setDueAt(task.id, dueAt);
      if (!signal.aborted) this.apply((c) => ({ ...c, tasks: c.tasks.map((t) => (t.id === task.id ? updated : t)) }));
    });
  }

  remove(task: TodoTask): void {
    this.mutate(async (signal) => {
      await this.api.delete(task.id);
      if (!signal.aborted) this.apply((c) => ({ ...c, tasks: c.tasks.filter((t) => t.id !== task.id) }));
    });
  }

  /** `onSuccess` runs only after the block succeeded, so a caller clearing its draft never does so for a failure. */
  private mutate(block: (signal: AbortSignal) => Promise<void>, onSuccess?: () => void): void {
    void this.guarded(block).then((ok) => {
      if (ok) onSuccess?.();
    });
  }

  /**
   * Kotlin's `update`: maps a mutation's known result into the standing payload and marks any refresh in
   * flight as stale. Any state but data is left alone: a mutation only runs on a task from a rendered row,
   * and the screen gates its add on data, so there is nothing to update otherwise.
   */
  private apply(transform: (c: TodoContent) => TodoContent): void {
    this.mutationRevision++;
    this.updateState((s) => (s.kind === "data" ? { ...s, value: transform(s.value), refreshing: false } : s));
  }
}
