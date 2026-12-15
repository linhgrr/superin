import { addMonths, deviceTimeZone, monthOf, ymdIn } from "@/platform/dates";
import { ApiError, toUserMessage } from "@/platform/errors";
import { isOnline, OFFLINE_WRITE } from "@/platform/online";
import type { UserMessage } from "@/platform/userMessage";
import { PluginController } from "@/platform/PluginController";
import { refreshing } from "@/platform/screenState";
import { canSnapshot, snapshotEpoch, writeSnapshot } from "@/platform/snapshots";
import type {
  BudgetIn, CategoryDeleted, CategoryIn, CategoryOut, CurrencyBudget, CurrencyTotal, Expense, ExpenseIn, ExpenseMonth,
  ExpenseSettingsChange, ExpensesApi, ExpenseUpdate, FundOption, IncomeIn, IncomeOut, MonthFigures,
} from "./expensesApi";
import { EXPENSES_MESSAGES, expenseToInput, incomeKey, incomeToInput, isPositive, ringFigureOf } from "./expensesLogic";

/**
 * One month ("YYYY-MM") of expenses as the server sums it. Totals are never recomputed here: a mutation reloads the
 * month (<= 500 rows, unpaginated), so the screen and the server cannot disagree about a sum. `categories` are the
 * user's in their order; `customCategories` is the server's rollout switch for adding one.
 */
export type ExpensesContent = {
  month: string; currentMonth: string; items: Expense[]; totals: CurrencyTotal[];
  previousTotals: CurrencyTotal[]; selectedCurrency: string | null;
  categories: CategoryOut[]; customCategories: boolean;
  // Every currency the server budgets for, active or not, with the month's numbers against it.
  budgets: CurrencyBudget[];
  // Every goal of the user's, for the editor's fund chips (spec §4.5); none from a server older than plan 2.
  funds: FundOption[];
  // The month's incomes, newest first (Phase 4 spec §3); none from a server older than Phase 4.
  incomes: IncomeOut[];
  // Each currency's four figures; null only from an older server, which has no /incomes: no month card at all.
  figures: MonthFigures[] | null;
  // The day the user's months start on (pay-period spec §1.2), 1 from an older server; `fromDay` and `toDay`
  // ("YYYY-MM-DD", `toDay` inclusive) are this month's days, null from an older server.
  startDay: number; fromDay: string | null; toDay: string | null;
};

// A chip per currency the server budgets for: spent this month or last, or with an active budget.
export const currencies = (c: ExpensesContent): string[] => c.budgets.map((b) => b.currency);
export const selectedBudget = (c: ExpensesContent): CurrencyBudget | null =>
  c.budgets.find((b) => b.currency === c.selectedCurrency) ?? null;
export const isCurrentMonth = (c: ExpensesContent): boolean => c.month === c.currentMonth;
export const selectedTotal = (c: ExpensesContent): CurrencyTotal | null =>
  c.totals.find((t) => t.currency === c.selectedCurrency) ?? null;
export const previousTotal = (c: ExpensesContent): CurrencyTotal | null =>
  c.previousTotals.find((t) => t.currency === c.selectedCurrency) ?? null;
export const canGoNext = (c: ExpensesContent): boolean => c.month < c.currentMonth;

/** IncomeLogic.kt MonthCardState: what the month card shows for the ring's currency (spec §4.2). */
export type MonthCardState =
  | { kind: "prompt" }
  | { kind: "figures"; income: string; spent: string; fundSpent: string | null; intoFunds: string; left: string; over: boolean };

/**
 * IncomeLogic.kt monthCardOf: null for no card at all (an older server, or a month with no currency, ruling 4); a
 * currency with no figures row reads as no income (ruling 7). `left` is Left's absolute value, `over` its sign.
 */
export function monthCardOf(c: ExpensesContent): MonthCardState | null {
  if (c.figures === null || c.selectedCurrency === null) return null;
  const row = c.figures.find((f) => f.currency === c.selectedCurrency);
  if (!row || !isPositive(row.income)) return { kind: "prompt" };
  const left = ringFigureOf(row.left);
  return {
    kind: "figures", income: row.income, spent: row.spent, fundSpent: isPositive(row.fund_spent) ? row.fund_spent : null,
    intoFunds: row.into_funds, left: left.amount, over: left.over,
  };
}

/** IncomeLogic.kt DayRow: one row of a day group, an income or an expense, with its list key. */
export type DayRow =
  | { kind: "income"; key: string; income: IncomeOut }
  | { kind: "expense"; key: string; expense: Expense };

/**
 * IncomeLogic.kt dayRowsOf: the month's rows by day, newest day first; within a day the incomes first, then the
 * expenses, each in the server's order (spec §4.3). Of the selected currency when there are two chips (ruling 12).
 */
export function dayRowsOf(c: ExpensesContent): [string, DayRow[]][] {
  const two = currencies(c).length >= 2;
  const shown = (currency: string) => !two || currency === c.selectedCurrency;
  const days = new Map<string, { incomes: DayRow[]; expenses: DayRow[] }>();
  const at = (day: string) => {
    const found = days.get(day);
    if (found) return found;
    const made = { incomes: [] as DayRow[], expenses: [] as DayRow[] };
    days.set(day, made);
    return made;
  };
  for (const i of c.incomes) if (shown(i.currency)) at(i.received_on).incomes.push({ kind: "income", key: incomeKey(i.id), income: i });
  for (const e of c.items) if (shown(e.currency)) at(e.spent_on).expenses.push({ kind: "expense", key: e.id, expense: e });
  return [...days.keys()].sort().reverse().map((day) => [day, [...days.get(day)!.incomes, ...days.get(day)!.expenses]]);
}

/** The currency most of `items` are in; the first to reach that count on a tie, as Kotlin's eachCount().maxBy. */
function mostFrequent(items: readonly Expense[]): string | null {
  const counts = new Map<string, number>();
  for (const e of items) counts.set(e.currency, (counts.get(e.currency) ?? 0) + 1);
  let best: string | null = null;
  for (const [code, n] of counts) if (best === null || n > counts.get(best)!) best = code;
  return best;
}

/** The current month's offline copy, whatever its key (plan review ruling); see snapshotKey(). */
const CURRENT_COPY = "expenses:current";

/**
 * ExpensesViewModel.kt, line for line. `today` is the device's calendar day ("YYYY-MM-DD"); `initialMonth`
 * ("YYYY-MM") is the month a chat card opens on, and `anchor` ("YYYY-MM-DD") the card's own day, which settles the
 * month shown (final review I1; see settledOf).
 */
export class ExpensesController extends PluginController<ExpensesContent> {
  // The key asked for; null asks for the current one, which only the server can name (pay-period spec §5.1).
  private month: string | null;
  private chosenCurrency: string | null = null;
  // The write in flight, if any; see mutate().
  private writing = false;
  // That write, which a start-day Save waits for; see setStartDay().
  private write: Promise<unknown> | null = null;
  // The start-day PUT in flight, if any; see setStartDay().
  private settingStartDay = false;
  // A chat card's day, until a load lands: its key is a snapshot of the start day then in force, and the day says
  // which month holds it now (final review I1); see settledOf().
  private anchor: string | null;

  constructor(
    private readonly api: ExpensesApi,
    private readonly today: () => string = () => ymdIn(Date.now(), deviceTimeZone()),
    initialMonth?: string,
    anchor?: string,
  ) {
    super(EXPENSES_MESSAGES);
    // A chat card's month, asked for as given: no current month is known before an answer names one, and the
    // answer clamps it (load). The first load (refreshIfUnloaded) shows it.
    this.month = initialMonth ?? null;
    this.anchor = anchor ?? null;
  }

  /**
   * One copy per month for offline (Plan 5): a chat card's month opens on its own copy, and the current month on
   * `expenses:current` (plan review ruling), which a cold open asks for by none. Every reload of the current month, by
   * key once an answer named it, saves there too, so a write just made is in it. After a start-day change the other
   * months' copies are stale until they are read again, which is accepted.
   */
  protected override snapshotKey(): string | null {
    return this.month === null || this.month === this.loadedCurrent() ? CURRENT_COPY : `expenses:${this.month}`;
  }

  private loadedCurrent(): string | null {
    return this.state.kind === "data" ? this.state.value.currentMonth : null;
  }

  refresh(): void {
    this.updateState(refreshing);
    this.load(true);
  }

  /**
   * The Spending view came back on screen (ExpensesViewModel.kt open, ruling 10): a return reloads quietly over the
   * month, so a fund made on Funds reaches the editor. Nothing before the first load, nor while a load is in flight.
   */
  open(): void {
    if (this.loadInFlight || this.state.kind !== "data") return;
    this.load(false);
  }

  /**
   * A future month is clamped to the current one: an expense is money already spent. Clamped up front to the later of
   * the loaded current month and today's calendar month, then by the answer (load). The loaded one alone goes stale
   * once the user's month rolls over while this controller lives, and would swallow a card's month that has since
   * begun; no current key is ever past today's calendar month, so that one never does. With nothing loaded yet (a
   * chat card's month on arrival) the key goes out as given, and the answer clamps it.
   */
  showMonth(target: string): void {
    const current = this.loadedCurrent();
    const calendar = monthOf(this.today());
    const ceiling = current === null ? null : current > calendar ? current : calendar;
    const clamped = ceiling !== null && target > ceiling ? ceiling : target;
    if (clamped === this.month && this.state.kind === "data") return;
    this.month = clamped;
    // A step of the user's own: a card's day that has not landed yet no longer applies.
    this.anchor = null;
    this.refresh();
  }

  /** Steps the key; nothing before the first answer has named one. */
  previousMonth(): void {
    if (this.month !== null) this.showMonth(addMonths(this.month, -1));
  }

  /**
   * Nothing from the loaded current month: while the user's month lags the calendar (start day 15 on 10/11 is 2026-10),
   * showMonth's calendar ceiling would let the next key out, only for the answer to clamp it back.
   */
  nextMonth(): void {
    const current = this.loadedCurrent();
    if (this.month === null || (current !== null && this.month >= current)) return;
    this.showMonth(addMonths(this.month, 1));
  }

  selectCurrency(code: string): void {
    this.chosenCurrency = code;
    this.updateState((s) => (s.kind === "data" ? { ...s, value: { ...s.value, selectedCurrency: code } } : s));
  }

  create(input: ExpenseIn, onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.create(input)), onSuccess);
  }

  update(id: string, input: ExpenseUpdate, onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.update(id, input)), onSuccess);
  }

  /** `onDeleted` gets the row DELETE returned; Undo restores that one, not `e`. */
  delete(e: Expense, onDeleted?: (row: Expense) => void): void {
    this.mutate(async (signal) => {
      const row = await this.api.delete(e.id);
      if (!signal.aborted) onDeleted?.(row);
    });
  }

  /**
   * Only a user action may repeat Undo. A failed response can follow a committed restore, so first
   * check the expense's pay period, independent of the month now on screen. The server atomically
   * claims the deleted ID once. Never fall back to creating a new expense.
   */
  restore(row: Expense, offerRetry?: (message: UserMessage, retry: () => void) => void): void {
    const scope = this.signal;
    const input = expenseToInput(row);
    const attempt = (retry: boolean) => {
      if (scope.aborted) return;
      this.mutate(async (signal) => {
        if (retry && (await this.alreadyRestored(row, signal) || signal.aborted)) return;
        try {
          await this.api.restore(row.id, input);
        } catch (e) {
          // Another request may have won between our check and POST. A missing marker alone
          // does not prove success: expired markers also return expenses_not_found.
          if (retry && !signal.aborted && e instanceof ApiError && e.code === "expenses_not_found"
            && await this.alreadyRestored(row, signal)) return;
          throw e;
        }
      }, undefined, offerRetry && ((message) => offerRetry(message, () => attempt(true))));
    };
    attempt(false);
  }

  private async alreadyRestored(row: Expense, signal: AbortSignal): Promise<boolean> {
    const month = monthOf(row.spent_on);
    const today = this.today();
    let page = await this.api.month(month, today);
    const period = this.stepOf(page, month, row.spent_on);
    if (!signal.aborted && period !== month) page = await this.api.month(period, today);
    return page.items.some((item) => item.id === row.id);
  }

  /** `onCreated` gets the stored row, so the editor's inline add can select it. */
  createCategory(input: CategoryIn, onCreated?: (row: CategoryOut) => void): void {
    this.mutate(async (signal) => {
      const row = await this.api.createCategory(input);
      if (!signal.aborted) onCreated?.(row);
    });
  }

  /** Both fields, always: null puts a default's name or emoji back. */
  updateCategory(key: string, input: CategoryIn, onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.updateCategory(key, input)), onSuccess);
  }

  /** `onDeleted` gets what DELETE returned; Undo restores that. */
  deleteCategory(key: string, onDeleted?: (d: CategoryDeleted) => void): void {
    this.mutate(async (signal) => {
      const d = await this.api.deleteCategory(key);
      if (!signal.aborted) onDeleted?.(d);
    });
  }

  restoreCategory(d: CategoryDeleted): void {
    this.mutate(async () => void (await this.api.restoreCategory(d)));
  }

  /**
   * Every category's limit from `month` ("YYYY-MM") onward (spec §2.3). The screen passes the month on screen; Undo
   * passes the month the budget was turned off in, which the user may since have stepped away from.
   */
  saveBudget(currency: string, limits: Record<string, string>, month: string, onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.putBudget(currency, month, { limits })), onSuccess);
  }

  /**
   * Off from `month` onward. `onOff` gets the limits DELETE returned; Undo saves exactly those back with `saveBudget`
   * to the same `month`, which the screen captures once for both.
   */
  turnOffBudget(currency: string, month: string, onOff?: (b: BudgetIn) => void): void {
    this.mutate(async (signal) => {
      const b = await this.api.deleteBudget(currency, month);
      if (!signal.aborted) onOff?.(b);
    });
  }

  createIncome(input: IncomeIn, onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.createIncome(input)), onSuccess);
  }

  /** The whole income (spec §3). */
  saveIncome(id: string, input: IncomeIn, onSuccess?: () => void): void {
    this.mutate(async () => void (await this.api.saveIncome(id, input)), onSuccess);
  }

  /** `onDeleted` gets what DELETE returned; Undo restores that. */
  deleteIncome(id: string, onDeleted?: (row: IncomeOut) => void): void {
    this.mutate(async (signal) => {
      const row = await this.api.deleteIncome(id);
      if (!signal.aborted) onDeleted?.(row);
    });
  }

  restoreIncome(row: IncomeOut): void {
    this.mutate(async () => void (await this.api.restoreIncome(row.id, incomeToInput(row))));
  }

  /**
   * A new day the user's months start on (pay-period spec §5.3), then the current month again: every key now names
   * other days, so the server names the current one afresh. `onDone` gets the change, only once it landed; Undo sends
   * its `previous_start_day` back through here.
   *
   * Not dropped behind another write the way mutate() drops one: the sheet stays open until `onDone`, so a dropped
   * Save would leave it standing with nothing said. It waits for that write instead, and holds the write slot, so
   * other writes still go one at a time. A second call while one of its own is in flight is the same Save tapped
   * twice, and is ignored: the first answer closes the sheet.
   */
  setStartDay(day: number, onDone?: (change: ExpenseSettingsChange) => void, onSettled?: () => void): void {
    // A second tap: the first Save's own settling is the one the sheet waits for.
    if (this.settingStartDay) return;
    // Refused offline, it is over before it began: the sheet's Save comes back with "Needs a connection".
    if (this.refusedOffline()) {
      onSettled?.();
      return;
    }
    this.settingStartDay = true;
    const before = this.write;
    this.write = this.guarded(async (signal) => {
      try {
        // A guarded write never rejects: its failure is already the state's error.
        await before;
        const change = await this.api.putSettings(day, this.today());
        if (signal.aborted) return;
        this.month = null;
        onDone?.(change);
        this.load(false);
      } finally {
        this.settingStartDay = false;
        // Landed or failed: the sheet's Save is no longer pending (monthStartSaveState).
        onSettled?.();
      }
    });
  }

  /** The one GET: `launchLoad` supersedes any older one, so a slower, older GET can never land last. */
  private load(reload: boolean): void {
    const target = this.month;
    const anchor = this.anchor;
    // What launchLoad saves under, read as it does, before the request.
    const savedAs = canSnapshot() ? this.snapshotKey() : null;
    const epoch = snapshotEpoch();
    // Where the copy goes when a card's day moved the month: the key that landed, not the card's (final review I1).
    let movedTo: string | null = null;
    const landedKey = (started: string) => movedTo ?? started;
    void this.launchLoad(async (signal) => {
      let asked = target;
      let page: ExpenseMonth;
      try {
        page = await this.api.month(asked, this.today());
        // One more GET at most: the month the answer says to read instead.
        const first = this.keyOf(page, asked);
        const settled = this.settledOf(page, asked, anchor);
        if (!signal.aborted && settled !== first) {
          // The anchor's step, not only the current month's clamp: the copy goes under the key that lands.
          const moved = this.stepOf(page, asked, anchor) !== first;
          asked = settled;
          page = await this.api.month(asked, this.today());
          if (moved) movedTo = this.copyOf(this.keyOf(page, asked), this.currentOf(page));
        }
      } catch (e) {
        // A failed switch leaves the old month on screen; month must keep matching it. A load a newer one
        // replaced resets nothing: Kotlin cancels it, and the newer load owns `month` now.
        if (!signal.aborted && this.state.kind === "data") this.month = this.state.value.month;
        throw e;
      }
      if (signal.aborted) return;
      const shown = this.keyOf(page, asked);
      const current = this.currentOf(page);
      this.month = shown;
      this.anchor = null;
      this.show(shown, current, page);
      // A key asked before the current month was known (a card's on arrival, or one the answer clamped) that turns out
      // to be the current one: its own copy is saved by launchLoad, and the current copy a cold open reads here.
      const savedTo = savedAs === null ? null : landedKey(savedAs);
      if (savedTo !== null && savedTo !== CURRENT_COPY && shown === current && this.state.kind === "data") {
        void writeSnapshot(CURRENT_COPY, this.state.value, epoch);
      }
    }, { reload, landedKey });
  }

  /** The offline copy's key for the month `shown`, by snapshotKey's rule. */
  private copyOf(shown: string, current: string): string {
    return shown === current ? CURRENT_COPY : `expenses:${shown}`;
  }

  /**
   * A card's `anchor` against the answer's days: the month before for a day before its first, the month after for one
   * after its last, else the answer's own key. A server older than the start day sends no days: unchecked.
   */
  private stepOf(page: ExpenseMonth, asked: string | null, anchor: string | null): string {
    const key = this.keyOf(page, asked);
    const from = page.from_day ?? null;
    const to = page.to_day ?? null;
    if (anchor === null || from === null || to === null) return key;
    if (anchor < from) return addMonths(key, -1);
    if (anchor > to) return addMonths(key, 1);
    return key;
  }

  /**
   * The key to read instead of this answer's, or the answer's own (ExpensesViewModel.kt settled): the anchor's step,
   * never past the current one. So a card's month asked before anything loaded that lies past the user's current one
   * reads that instead.
   */
  private settledOf(page: ExpenseMonth, asked: string | null, anchor: string | null): string {
    const step = this.stepOf(page, asked, anchor);
    const current = this.currentOf(page);
    return step > current ? current : step;
  }

  // The month an answer is for. It names it, the first load's too; a server older than the start day names none and
  // read the calendar month asked for, or today's.
  private keyOf(page: ExpenseMonth, asked: string | null): string {
    return page.month ?? asked ?? monthOf(this.today());
  }

  private currentOf(page: ExpenseMonth): string {
    return page.current_month ?? monthOf(this.today());
  }

  /**
   * A mutation is never aborted by a month switch: the write may already have happened. Its reload goes through
   * load(), which supersedes any older GET in flight so that the newest month wins. One at a time: a write while
   * another is in flight is dropped, so a double tap on Save cannot POST the same expense twice. A failed write
   * reloads nothing and runs no `onSuccess`; a disposed scope reloads nothing: the screen is gone.
   * Offline it is refused before the flag is taken (refusedOffline): a refused block never runs, so it could not release one.
   */
  private mutate(
    call: (signal: AbortSignal) => Promise<void>,
    onSuccess?: () => void,
    onTransientFailure?: (message: UserMessage) => void,
  ): void {
    // A start-day PUT holds the slot too, waiting or in flight (setStartDay).
    if (this.writing || this.settingStartDay) return;
    if (onTransientFailure && !isOnline()) return onTransientFailure(OFFLINE_WRITE);
    if (this.refusedOffline()) return;
    this.writing = true;
    this.write = this.guarded(async (signal) => {
      try {
        await call(signal);
      } catch (e) {
        if (signal.aborted) return;
        if (!onTransientFailure || !(e instanceof TypeError || (e instanceof ApiError && e.status >= 500))) throw e;
        onTransientFailure(toUserMessage(e, EXPENSES_MESSAGES));
        return;
      } finally {
        this.writing = false;
      }
      if (signal.aborted) return;
      onSuccess?.();
      this.load(false);
    });
  }

  private show(target: string, current: string, page: ExpenseMonth): void {
    // Read defensively: a server from before budgets sends none, and the screen must not crash.
    const budgets = page.budgets ?? [];
    const codes = budgets.map((b) => b.currency);
    const chosen = this.chosenCurrency;
    // Nothing chosen: the busiest expense currency, else the newest income's (newest first) when it has a chip, else
    // the active budget's, else the first chip.
    const incomeCurrency = page.incomes?.[0]?.currency;
    const selectedCurrency = chosen !== null && codes.includes(chosen)
      ? chosen
      : mostFrequent(page.items)
        ?? (incomeCurrency !== undefined && codes.includes(incomeCurrency) ? incomeCurrency : undefined)
        ?? budgets.find((b) => b.active)?.currency ?? codes[0] ?? null;
    const value: ExpensesContent = {
      month: target, currentMonth: current, items: page.items, totals: page.totals,
      previousTotals: page.previous_totals, selectedCurrency,
      // Read defensively: a server from before categories were the user's sends neither, and lookOf must not crash.
      categories: page.categories ?? [], customCategories: page.custom_categories === true, budgets,
      funds: page.funds ?? [],
      incomes: page.incomes ?? [],
      figures: page.figures ?? null,
      startDay: page.start_day ?? 1,
      fromDay: page.from_day ?? null,
      toDay: page.to_day ?? null,
    };
    // Keep an error a mutation raised while this load was in flight.
    this.updateState((s) => ({ kind: "data", value, error: s.kind === "data" ? s.error : undefined }));
  }
}
