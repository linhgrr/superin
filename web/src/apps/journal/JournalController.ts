import type { components } from "@/generated/api";
import { addMonths, deviceTimeZone, monthOf, ymdIn } from "@/platform/dates";
import { PluginController } from "@/platform/PluginController";
import { refreshing } from "@/platform/screenState";
import type { Entry, JournalApi } from "./journalApi";
import { JOURNAL_MESSAGES, toRestore } from "./journalLogic";

/**
 * One month ("YYYY-MM") of entries in the server's order. Never re-sorted or patched here: a write reloads the month
 * (<= 300 rows, unpaginated), so the screen and the server cannot disagree.
 */
export type JournalContent = { month: string; currentMonth: string; entries: Entry[] };

export const canGoNext = (c: JournalContent): boolean => c.month < c.currentMonth;

/**
 * JournalViewModel.kt, line for line. `today` is the device's calendar day ("YYYY-MM-DD"); `initialMonth`
 * ("YYYY-MM") is the month a chat card opens on.
 */
export class JournalController extends PluginController<JournalContent> {
  private month: string;
  // The write in flight, if any; see mutate().
  private writing = false;

  constructor(
    private readonly api: JournalApi,
    private readonly today: () => string = () => ymdIn(Date.now(), deviceTimeZone()),
    initialMonth?: string,
  ) {
    super(JOURNAL_MESSAGES);
    const current = monthOf(today());
    // A chat card's month, clamped as showMonth clamps; the first load (refreshIfUnloaded) shows it.
    this.month = initialMonth !== undefined && initialMonth < current ? initialMonth : current;
  }

  /** One copy per month for offline (Plan 5): a chat card's month opens on its own copy. */
  protected override snapshotKey(): string | null {
    return `journal:${this.month}`;
  }

  refresh(): void {
    this.updateState(refreshing);
    this.load(true);
  }

  /** A future month is clamped to the current one: a journal entry is about a day that has come. */
  showMonth(target: string): void {
    const current = monthOf(this.today());
    const clamped = target < current ? target : current;
    if (clamped === this.month && this.state.kind === "data") return;
    this.month = clamped;
    this.refresh();
  }

  previousMonth(): void {
    this.showMonth(addMonths(this.month, -1));
  }

  nextMonth(): void {
    this.showMonth(addMonths(this.month, 1));
  }

  create(input: components["schemas"]["EntryIn"], onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.create(input)), onSuccess);
  }

  update(id: string, input: components["schemas"]["EntryUpdate"], onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.update(id, input)), onSuccess);
  }

  /** `onDeleted` gets the row DELETE returned; Undo restores that one, not `e`. */
  delete(e: Entry, onDeleted?: (row: Entry) => void): void {
    this.mutate(async (signal) => {
      const row = await this.api.delete(e.id);
      if (!signal.aborted) onDeleted?.(row);
    });
  }

  restore(row: Entry): void {
    this.mutate(async () => void (await this.api.restore(row.id, toRestore(row))));
  }

  /** The one GET: `launchLoad` supersedes any older one, so a slower, older GET can never land last. */
  private load(reload: boolean): void {
    const target = this.month;
    void this.launchLoad(async (signal) => {
      let page: components["schemas"]["EntryMonth"];
      try {
        page = await this.api.month(target);
      } catch (e) {
        // A failed switch leaves the old month on screen; month must keep matching it. A load a newer one
        // replaced resets nothing: Kotlin cancels it, and the newer load owns `month` now.
        if (!signal.aborted && this.state.kind === "data") this.month = this.state.value.month;
        throw e;
      }
      if (signal.aborted) return;
      const value: JournalContent = { month: target, currentMonth: monthOf(this.today()), entries: page.items };
      // Keep an error a mutation raised while this load was in flight.
      this.updateState((s) => ({ kind: "data", value, error: s.kind === "data" ? s.error : undefined }));
    }, { reload });
  }

  /**
   * A mutation is never aborted by a month switch: the write may already have happened. Its reload goes through
   * load(), which supersedes any older GET in flight so that the newest month wins. One at a time: a write while
   * another is in flight is dropped, so a double tap on Save cannot POST the same entry twice. A failed write
   * reloads nothing and runs no `onSuccess`; a disposed scope reloads nothing: the screen is gone.
   * Offline it is refused before the flag is taken (refusedOffline): a refused block never runs, so it could not release one.
   */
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
