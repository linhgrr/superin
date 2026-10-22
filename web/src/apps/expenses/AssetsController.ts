import { deviceTimeZone, ymdIn } from "@/platform/dates";
import { PluginController } from "@/platform/PluginController";
import { refreshing } from "@/platform/screenState";
import type {
  AccountDeleted, AccountEdit, AccountIn, AssetsOut, BalanceIn, ExpensesApi, LoanDeleted, LoanIn, RepayIn,
} from "./expensesApi";
import { EXPENSES_MESSAGES, sameAmount } from "./expensesLogic";

/**
 * AssetsViewModel.kt, line for line: the Assets view (spec §4.1), one currency's net worth, accounts and loans, as the
 * server computes them. Nothing is summed here: a write reloads the view, so the screen and the server cannot
 * disagree about a net.
 */
export class AssetsController extends PluginController<AssetsOut> {
  // The currency asked for: the first open's, then the one the view shows or the user picked.
  private currency: string | null = null;
  private opened = false;
  // The write in flight, if any; see mutate().
  private writing = false;

  constructor(
    private readonly api: ExpensesApi,
    private readonly today: () => string = () => ymdIn(Date.now(), deviceTimeZone()),
  ) {
    super(EXPENSES_MESSAGES);
  }

  /** One copy for offline (Plan 5): the view as last loaded, whichever currency it showed. */
  protected override snapshotKey(): string | null {
    return "expenses:assets";
  }

  /**
   * The view came on screen. The first open asks for `preferred` (the Spending view's currency, or a card's); a later
   * one keeps the view's own. Loads unless content stands or a load is in flight.
   */
  open(preferred: string | null): void {
    if (!this.opened) {
      this.opened = true;
      this.currency = preferred;
    }
    this.refreshIfUnloaded();
  }

  refresh(): void {
    this.updateState(refreshing);
    this.load(true);
  }

  selectCurrency(code: string): void {
    this.currency = code;
    this.refresh();
  }

  /** The view then shows the new account's currency. */
  createAccount(input: AccountIn, onSuccess?: () => void): void {
    this.mutate(async () => {
      await this.api.createAccount(input);
      this.currency = input.currency;
    }, onSuccess);
  }

  /**
   * Only what changed (spec §4.3): `edit` for the details, `balance` for a new balance or as-of date, each null when
   * unchanged. Neither changed is a save that succeeds without a request.
   *
   * @param onDetailsSaved runs once the details PUT went through, before the balance PUT: if that one fails, the
   *   sheet knows the details are stored, so its retry sends only the balance.
   */
  saveAccount(
    id: string,
    edit: AccountEdit | null,
    balance: BalanceIn | null,
    { onDetailsSaved, onSuccess }: { onDetailsSaved?: () => void; onSuccess?: () => void } = {},
  ): void {
    if (edit === null && balance === null) {
      onSuccess?.();
      return;
    }
    this.mutate(async (signal) => {
      if (edit !== null) {
        await this.api.editAccount(id, edit);
        if (!signal.aborted) onDetailsSaved?.();
      }
      if (balance === null) return;
      try {
        await this.api.setBalance(id, balance);
      } catch (e) {
        // The details are stored: reload, so the row shows them while the sheet offers the retry. The failure still
        // lands (guarded), and the reload keeps it.
        if (edit !== null && !signal.aborted) this.load(false);
        throw e;
      }
    }, onSuccess);
  }

  /** `onDeleted` gets what DELETE returned; Undo restores exactly that. */
  deleteAccount(id: string, onDeleted?: (d: AccountDeleted) => void): void {
    this.mutate(async (signal) => {
      const d = await this.api.deleteAccount(id);
      if (!signal.aborted) onDeleted?.(d);
    });
  }

  restoreAccount(d: AccountDeleted): void {
    this.mutate(async () => void (await this.api.restoreAccount(d)));
  }

  /** The view then shows the new loan's currency. */
  createLoan(input: LoanIn, onSuccess?: () => void): void {
    this.mutate(async () => {
      await this.api.createLoan(input);
      this.currency = input.currency;
    }, onSuccess);
  }

  /** The whole loan (spec §4.4). Its currency may have changed (plan 2 deviation 10): the view follows it. */
  saveLoan(id: string, input: LoanIn, onSuccess?: () => void): void {
    this.mutate(async () => {
      await this.api.saveLoan(id, input);
      this.currency = input.currency;
    }, onSuccess);
  }

  /**
   * One repayment more: the one-tap Repaid sends what remains, as of the device's today. A tap while a write or the
   * reload after it is pending is ignored: the row still offers Repaid until the reload lands, and a second repayment
   * of the same remainder would come back as "over what remains" and replace the Undo.
   *
   * A call is also ignored unless the loaded view still holds that loan, open, with exactly `input`'s amount left: a
   * row that is animating out keeps the Repaid of its old remainder, and a tap on it must not reach the server.
   */
  repayLoan(id: string, input: RepayIn, onSuccess?: () => void): void {
    if (this.loadInFlight || !this.stillOwes(id, input.amount)) return;
    this.mutate(async () => void (await this.api.repayLoan(id, input)), onSuccess);
  }

  // Compared as numbers: "300000" and "300000.00" are the same remainder.
  private stillOwes(id: string, amount: string): boolean {
    const s = this.state;
    return s.kind === "data" && s.value.loans.some((l) => l.id === id && !l.settled && sameAmount(l.remaining, amount));
  }

  /** `onDeleted` gets what DELETE returned; Undo restores exactly that. */
  deleteLoan(id: string, onDeleted?: (d: LoanDeleted) => void): void {
    this.mutate(async (signal) => {
      const d = await this.api.deleteLoan(id);
      if (!signal.aborted) onDeleted?.(d);
    });
  }

  restoreLoan(d: LoanDeleted): void {
    this.mutate(async () => void (await this.api.restoreLoan(d)));
  }

  /** The one GET: `launchLoad` supersedes any older one, so a slower, older GET can never land last. */
  private load(reload: boolean): void {
    const asked = this.currency;
    void this.launchLoad(async (signal) => {
      const page = await this.api.assets(asked, this.today());
      if (signal.aborted) return;
      // The server may answer another currency (none left in the asked one): the view follows it.
      this.currency = page.currency;
      // Keep an error a mutation raised while this load was in flight.
      this.updateState((s) => ({ kind: "data", value: page, error: s.kind === "data" ? s.error : undefined }));
    }, { reload });
  }

  /**
   * As ExpensesController's: one at a time (a double tap on Save sends one), refused offline before the flag is taken,
   * and the reload goes through load(), so the newest view wins. A failed write reloads nothing, except a save whose
   * details went through before its balance failed (see saveAccount).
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
