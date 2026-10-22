import { deviceTimeZone, ymdIn } from "@/platform/dates";
import { PluginController } from "@/platform/PluginController";
import { refreshing } from "@/platform/screenState";
import type { ExpensesApi, GoalDeleted, GoalIn, GoalsOut } from "./expensesApi";
import { EXPENSES_MESSAGES } from "./expensesLogic";

/**
 * FundsViewModel.kt, line for line: the Funds view (spec §4.2), every goal with its progress, pace and link, as the
 * server derives them, and the asset accounts the goal sheet may link. Nothing is derived here: a write reloads the
 * view.
 */
export class FundsController extends PluginController<GoalsOut> {
  // The write in flight, if any; see mutate().
  private writing = false;

  constructor(
    private readonly api: ExpensesApi,
    private readonly today: () => string = () => ymdIn(Date.now(), deviceTimeZone()),
  ) {
    super(EXPENSES_MESSAGES);
  }

  /** One copy for offline (Plan 5): the funds as last loaded. */
  protected override snapshotKey(): string | null {
    return "expenses:funds";
  }

  /**
   * The view came on screen (deviation 11). A balance set on Assets or in chat moves a linked fund, so a return reloads
   * quietly over the list; the first open loads from nothing. Nothing while a load is in flight.
   */
  open(): void {
    if (this.loadInFlight) return;
    if (this.state.kind === "data") this.load(false);
    else this.refresh();
  }

  refresh(): void {
    this.updateState(refreshing);
    this.load(true);
  }

  createGoal(input: GoalIn, onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.createGoal(input)), onSuccess);
  }

  /** The whole goal, contributions included (deviation 4). */
  saveGoal(id: string, input: GoalIn, onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.saveGoal(id, input)), onSuccess);
  }

  /** `onDeleted` gets what DELETE returned; Undo restores exactly that. */
  deleteGoal(id: string, onDeleted?: (d: GoalDeleted) => void): void {
    this.mutate(async (signal) => {
      const d = await this.api.deleteGoal(id);
      if (!signal.aborted) onDeleted?.(d);
    });
  }

  restoreGoal(d: GoalDeleted): void {
    this.mutate(async () => void (await this.api.restoreGoal(d)));
  }

  /** The one GET: `launchLoad` supersedes any older one, so a slower, older GET can never land last. */
  private load(reload: boolean): void {
    void this.launchLoad(async (signal) => {
      const page = await this.api.goals(this.today());
      if (signal.aborted) return;
      // Keep an error a mutation raised while this load was in flight.
      this.updateState((s) => ({ kind: "data", value: page, error: s.kind === "data" ? s.error : undefined }));
    }, { reload });
  }

  /** As AssetsController's: one at a time, refused offline before the flag is taken, and the reload goes through
   *  load(), so the newest view wins. A failed write reloads nothing. */
  private mutate(call: (signal: AbortSignal) => Promise<void>, onSuccess?: () => void): void {
    if (this.writing || this.refusedOffline()) return;
    this.writing = true;
    void this.guarded(async (signal) => {
      try {
        await call(signal);
      } finally {
        this.writing = false;
      }
      if (signal.aborted) return;
      onSuccess?.();
      this.load(false);
    });
  }
}
