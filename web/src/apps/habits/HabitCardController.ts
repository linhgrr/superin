import { daysBetween, deviceTimeZone, ymdIn } from "@/platform/dates";
import { toUserMessage } from "@/platform/errors";
import { isOnline, OFFLINE_WRITE } from "@/platform/online";
import { Observable } from "@/platform/PluginController";
import type { UserMessage } from "@/platform/userMessage";
import type { HabitsApi } from "./habitsApi";
import { HABITS_MESSAGES, type HabitCard } from "./habitsLogic";

/**
 * What the card draws: the state at its creation (spec §7, as Todo's) until an action, then the HabitSummary
 * that came back (spec §3.4) for every day the two weeks share. `checked` is whether the card's own day is
 * checked in: what Undo or Check in acts on.
 */
export type HabitCardUi = { streak: number; week: boolean[]; checked: boolean; pending: boolean; error: UserMessage | null };

const uiOf = (streak: number, week: boolean[]): HabitCardUi => ({ streak, week, checked: week[6], pending: false, error: null });

/**
 * One card's Undo / Check in (HabitsChatCard.kt HabitCardViewModel). From the keyed card cache, not component
 * state: a write in flight must outlive the card scrolling away or a tab switch. It never aborts.
 */
export class HabitCardController extends Observable<HabitCardUi> {
  constructor(
    private readonly api: HabitsApi,
    private readonly card: HabitCard,
    private readonly today: () => string = () => ymdIn(Date.now(), deviceTimeZone()),
  ) {
    super(uiOf(card.streak, card.week));
  }

  /** Undo when the card's day is checked in, Check in when it is not: both on the card's own day. */
  toggle(): void {
    const before = this.state;
    if (before.pending) return;
    // Offline is read-only (spec decision 4): nothing starts, and the card says why.
    if (!isOnline()) {
      this.set({ ...before, error: OFFLINE_WRITE });
      return;
    }
    const target = !before.checked;
    this.set({ ...before, pending: true, error: null });
    void (async () => {
      try {
        // One read of today for the request and the shift, so a midnight between them cannot skew the dots.
        const today = this.today();
        const { habitId, day } = this.card;
        const row = await (target ? this.api.checkIn(habitId, day, today) : this.api.undoCheckIn(habitId, day, today));
        // row.week ends today, the card's week ends at card.day: shift it over, and keep the days before
        // today - 6 that the server did not send.
        const shift = daysBetween(day, today);
        this.set(uiOf(row.streak, before.week.map((bit, i) => row.week[i - shift] ?? bit)));
      } catch (e) {
        this.set({ ...before, error: toUserMessage(e, HABITS_MESSAGES) });
      }
    })();
  }
}
