import { addMonths, deviceTimeZone, monthOf, ymdIn } from "@/platform/dates";
import { PluginController } from "@/platform/PluginController";
import { refreshing } from "@/platform/screenState";
import type {
  BudgetIn, CategoryDeleted, CategoryIn, CategoryOut, CurrencyBudget, CurrencyTotal, Expense, ExpenseIn, ExpenseMonth,
  ExpensesApi, ExpenseUpdate, FundOption, IncomeIn, IncomeOut, MonthFigures,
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

/**
 * ExpensesViewModel.kt, line for line. `today` is the device's calendar day ("YYYY-MM-DD"); `initialMonth`
 * ("YYYY-MM") is the month a chat card opens on.
 */
export class ExpensesController extends PluginController<ExpensesContent> {
  private month: string;
  private chosenCurrency: string | null = null;
  // The write in flight, if any; see mutate().
  private writing = false;

  constructor(
    private readonly api: ExpensesApi,
    private readonly today: () => string = () => ymdIn(Date.now(), deviceTimeZone()),
    initialMonth?: string,
  ) {
    super(EXPENSES_MESSAGES);
    const current = monthOf(today());
    // A chat card's month, clamped as showMonth clamps; the first load (refreshIfUnloaded) shows it.
    this.month = initialMonth !== undefined && initialMonth < current ? initialMonth : current;
  }

  /** One copy per month for offline (Plan 5): a chat card's month opens on its own copy. */
  protected override snapshotKey(): string | null {
    return `expenses:${this.month}`;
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

  /** A future month is clamped to the current one: an expense is money already spent. */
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

  restore(row: Expense): void {
    this.mutate(async () => void (await this.api.restore(row.id, expenseToInput(row))));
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
   * Every category's limit from `month` ("YYYY-MM") onward (spec §2.3): the viewed month by default. Undo passes the
   * month the budget was turned off in, which the user may since have stepped away from.
   */
  saveBudget(currency: string, limits: Record<string, string>, month: string = this.month, onSuccess?: () => void): void {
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

  /** The one GET: `launchLoad` supersedes any older one, so a slower, older GET can never land last. */
  private load(reload: boolean): void {
    const target = this.month;
    void this.launchLoad(async (signal) => {
      let page: ExpenseMonth;
      try {
        page = await this.api.month(target, this.today());
      } catch (e) {
        // A failed switch leaves the old month on screen; month must keep matching it. A load a newer one
        // replaced resets nothing: Kotlin cancels it, and the newer load owns `month` now.
        if (!signal.aborted && this.state.kind === "data") this.month = this.state.value.month;
        throw e;
      }
      if (signal.aborted) return;
      this.show(target, page);
    }, { reload });
  }

  /**
   * A mutation is never aborted by a month switch: the write may already have happened. Its reload goes through
   * load(), which supersedes any older GET in flight so that the newest month wins. One at a time: a write while
   * another is in flight is dropped, so a double tap on Save cannot POST the same expense twice. A failed write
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

  private show(target: string, page: ExpenseMonth): void {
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
      month: target, currentMonth: monthOf(this.today()), items: page.items, totals: page.totals,
      previousTotals: page.previous_totals, selectedCurrency,
      // Read defensively: a server from before categories were the user's sends neither, and lookOf must not crash.
      categories: page.categories ?? [], customCategories: page.custom_categories === true, budgets,
      funds: page.funds ?? [],
      incomes: page.incomes ?? [],
      figures: page.figures ?? null,
    };
    // Keep an error a mutation raised while this load was in flight.
    this.updateState((s) => ({ kind: "data", value, error: s.kind === "data" ? s.error : undefined }));
  }
}
