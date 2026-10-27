import { deviceTimeZone, ymdIn } from "@/platform/dates";
import { toUserMessage } from "@/platform/errors";
import { PluginController } from "@/platform/PluginController";
import { refreshing } from "@/platform/screenState";
import type { UserMessage } from "@/platform/userMessage";
import type { Habit, HabitsApi, HabitStats } from "./habitsApi";
import { HABITS_MESSAGES } from "./habitsLogic";

/** The write key of a habit not created yet: a stored id is a Mongo ObjectId, never empty. */
const NEW = "";

/** The open detail sheet: which habit, and its stats once they land or why they did not. */
export type HabitDetail = { habitId: string; stats: HabitStats | null; error: UserMessage | null };

/**
 * The habits as the server summarised them for `today`. Streaks and dots are never computed here (spec §3.2):
 * a write shows the row the server answered with, then reloads.
 */
export type HabitsContent = {
  habits: Habit[];
  today: string;
  detail: HabitDetail | null;
  /** The habits with a write in flight, so the screen can disable Pause and Resume on them. Absent (a copy saved
   *  for offline, which never holds one) is none. */
  writing?: readonly string[];
};

/** The habits not paused: the done-today line counts these only (plan 2c ruling 9). */
export const activeCount = (c: HabitsContent): number => c.habits.filter((h) => !h.paused).length;

export const doneToday = (c: HabitsContent): number => c.habits.filter((h) => !h.paused && h.checked_today).length;

export const isWriting = (c: HabitsContent, id: string): boolean => c.writing?.includes(id) === true;

/** HabitsViewModel.kt, line for line. `today` is the device's calendar day, read afresh for every request. */
export class HabitsController extends PluginController<HabitsContent> {
  // Writes in flight, by habit id (NEW for a create). A second write on a habit while one is in flight is
  // dropped: a double tap on Save cannot create two habits, and two check-ins on one habit never race each
  // other's streak recompute on the server (streaks.py `_recompute`).
  private readonly writing = new Set<string>();
  // Kotlin's statsJob: bumped by every open and close, so stats for a sheet since replaced are dropped.
  private statsRun = 0;

  constructor(
    private readonly api: HabitsApi,
    private readonly today: () => string = () => ymdIn(Date.now(), deviceTimeZone()),
  ) {
    super(HABITS_MESSAGES);
  }

  /** The list, kept for offline (Plan 5); saved with no sheet open, or the next open would reopen it. */
  protected override snapshotKey(): string | null {
    return "habits";
  }

  protected override snapshotOf(content: HabitsContent): HabitsContent {
    return { ...content, detail: null, writing: undefined };
  }

  refresh(): void {
    this.updateState(refreshing);
    this.load(true);
  }

  /** On arrival and on every return: also reloads a list read on an earlier day, whose dots are a day off. */
  override refreshIfUnloaded(): void {
    const shown = this.state;
    if (this.loadInFlight) return;
    if (shown.kind !== "data" || shown.value.today !== this.today()) this.refresh();
  }

  create(name: string, onSuccess?: () => void): void {
    this.mutate(NEW, async (today, signal) => this.put(signal, await this.api.create(name, today)), onSuccess);
  }

  rename(id: string, name: string, onSuccess?: () => void): void {
    this.mutate(id, async (today, signal) => this.put(signal, await this.api.rename(id, name, today)), onSuccess);
  }

  /** Pauses from today; `resumeOn` is the first day back (after today), null until `resume`. */
  pause(id: string, resumeOn: string | null, onSuccess?: () => void): void {
    const body = resumeOn === null ? { paused: true } : { paused: true, resume_on: resumeOn };
    this.mutate(id, async (today, signal) => this.put(signal, await this.api.patch(id, body, today)), onSuccess);
  }

  /** Ends the pause: today counts as active again. */
  resume(id: string): void {
    this.mutate(id, async (today, signal) => this.put(signal, await this.api.patch(id, { paused: false }, today)));
  }

  /** Checks `day` in when `checked`, out otherwise. */
  toggle(id: string, day: string, checked: boolean): void {
    this.mutate(id, async (today, signal) =>
      this.put(signal, await (checked ? this.api.checkIn(id, day, today) : this.api.undoCheckIn(id, day, today))));
  }

  delete(id: string): void {
    this.mutate(id, async (_, signal) => {
      await this.api.delete(id);
      if (signal.aborted) return;
      this.edit((c) => ({
        ...c,
        habits: c.habits.filter((h) => h.id !== id),
        detail: c.detail?.habitId === id ? null : c.detail,
      }));
    });
  }

  /** Opens the sheet at once; its stats land in it, or why they did not, never as the list's error. */
  openHabit(id: string): void {
    const run = ++this.statsRun;
    const signal = this.signal;
    this.edit((c) => ({ ...c, detail: { habitId: id, stats: null, error: null } }));
    void (async () => {
      let detail: HabitDetail;
      try {
        detail = { habitId: id, stats: await this.api.stats(id, this.today()), error: null };
      } catch (e) {
        detail = { habitId: id, stats: null, error: toUserMessage(e, HABITS_MESSAGES) };
      }
      if (signal.aborted || run !== this.statsRun) return;
      this.edit((c) => (c.detail?.habitId === id ? { ...c, detail } : c));
    })();
  }

  closeHabit(): void {
    this.statsRun++;
    this.edit((c) => ({ ...c, detail: null }));
  }

  /** The one GET: `launchLoad` supersedes any older one, so a slower, older GET can never land last. */
  private load(reload: boolean): void {
    void this.launchLoad(async (signal) => {
      const day = this.today();
      const habits = await this.api.list(day);
      if (signal.aborted) return;
      this.updateState((s) => {
        const shown = s.kind === "data" ? s : null;
        // An open sheet stays while its habit is still listed. An error a write raised while this load was
        // in flight stays too.
        const detail = shown?.value.detail ?? null;
        return {
          kind: "data",
          value: {
            habits,
            today: day,
            detail: detail !== null && habits.some((h) => h.id === detail.habitId) ? detail : null,
            writing: [...this.writing],
          },
          error: shown?.error,
        };
      });
    }, { reload });
  }

  /**
   * A write is never superseded: it may already have happened. Its reload goes through `load`, which
   * supersedes any older GET in flight, so the list ends on what the server holds. A failed write reloads
   * nothing and runs no `onSuccess`; a disposed scope reloads nothing: the screen is gone.
   * Offline it is refused before the flag is taken (refusedOffline): a refused block never runs, so it could not release one.
   */
  private mutate(key: string, call: (today: string, signal: AbortSignal) => Promise<void>, onSuccess?: () => void): void {
    if (this.writing.has(key) || this.refusedOffline()) return;
    this.writing.add(key);
    this.showWriting();
    void this.guarded(async (signal) => {
      try {
        await call(this.today(), signal);
      } finally {
        this.writing.delete(key);
        this.showWriting();
      }
      if (signal.aborted) return;
      onSuccess?.();
      this.load(false);
    });
  }

  /** The row a write answered with, in its place, or appended for a new habit. The reload settles the rest. */
  private put(signal: AbortSignal, row: Habit): void {
    if (signal.aborted) return;
    this.edit((c) => {
      const at = c.habits.findIndex((h) => h.id === row.id);
      return { ...c, habits: at < 0 ? [...c.habits, row] : c.habits.map((h, n) => (n === at ? row : h)) };
    });
  }

  /** The flight set as the screen sees it; `writing` above stays the guard. */
  private showWriting(): void {
    this.edit((c) => ({ ...c, writing: [...this.writing] }));
  }

  private edit(change: (c: HabitsContent) => HabitsContent): void {
    this.updateState((s) => (s.kind === "data" ? { ...s, value: change(s.value) } : s));
  }
}
