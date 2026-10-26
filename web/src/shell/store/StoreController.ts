"use client";
import { useSyncExternalStore } from "react";
import { event } from "@/platform/event";
import { ApiError, toUserMessage } from "@/platform/errors";
import { isOnline, OFFLINE_WRITE } from "@/platform/online";
import { errorShown, failing, loadFailed, refreshing, type ScreenState } from "@/platform/screenState";
import { canSnapshot, readSnapshot, writeSnapshot } from "@/platform/snapshots";
import type { StoreApi, StoreAppOut } from "./storeApi";
import { catalogueApps, entitledApps, type StoreContent } from "./storeLogic";

/**
 * Everything this controller holds, in one value (StoreViewModel.Snapshot).
 *
 * `pending` beside the screen rather than inside it: its lifetime is the request's, not the list's. A
 * load replaces the whole screen and a failed mutation can replace it with an error, and an in-flight
 * id has to survive both, or the per-app guard forgets it and a second tap double-POSTs. One holder,
 * so every outcome writes the catalogue and the in-flight set together and no snapshot can tear them.
 *
 * `premium` is the plan as billing last read it, null while not known: the one source of an installed
 * premium row's `entitled`, since the catalogue's copy is only as fresh as its last load.
 */
type Snapshot = { screen: ScreenState<StoreContent>; pending: ReadonlySet<string>; premium: boolean | null };

const NONE: ReadonlySet<string> = new Set();
const SIGNED_OUT: Snapshot = { screen: { kind: "loading" }, pending: NONE, premium: null };
/** The catalogue's offline copy (Plan 5): its rows only, never the in-flight set. */
const SNAPSHOT = "shell:store";

/**
 * What the screen reads: the payload carrying the in-flight set, so a row and its spinner come out of
 * one value, and every installed premium row unlocked or locked by `premium` when it is known. The only
 * place `StoreContent.pending` is ever filled in.
 */
function published({ screen, pending, premium }: Snapshot): ScreenState<StoreContent> {
  if (screen.kind !== "data") return screen;
  const apps = premium === null
    ? screen.value.apps
    : screen.value.apps.map((a) => (a.premium && a.installed ? { ...a, entitled: premium } : a));
  return { ...screen, value: { apps, pending } };
}

/**
 * The catalogue with one row's entitlement replaced by what a mutation just confirmed. A no-op off
 * data: the flip is lost there but not the fact, because mutate re-asks a load still in flight.
 */
function withInstalled(s: ScreenState<StoreContent>, appId: string, installed: boolean): ScreenState<StoreContent> {
  if (s.kind !== "data") return s;
  const apps = s.value.apps.map((a) => (a.id === appId ? { ...a, installed, entitled: installed } : a));
  return { ...s, value: { ...s.value, apps } };
}

/** Drops a previous attempt's failure message, disturbing nothing else it stands over. */
const clearingError = (s: ScreenState<StoreContent>): ScreenState<StoreContent> =>
  s.kind === "data" ? { ...s, error: undefined } : s;

const without = (set: ReadonlySet<string>, id: string): ReadonlySet<string> => {
  const next = new Set(set);
  next.delete(id);
  return next;
};

const sameIds = (a: ReadonlySet<string> | null, b: ReadonlySet<string> | null) =>
  a === b || (a !== null && b !== null && a.size === b.size && [...a].every((id) => b.has(id)));

/**
 * StoreViewModel.kt, framework-free. `work` becomes `scope`: every async body checks its signal before
 * each write after an await, and signOut aborts it. Kotlin's `refreshJob?.cancel()` becomes `loadId`:
 * the web cannot cancel a load, so each carries an id and only the newest may write.
 */
export class StoreController {
  private snap: Snapshot = SIGNED_OUT;
  private state: ScreenState<StoreContent> = published(SIGNED_OUT);
  private ids: ReadonlySet<string> | null = null;
  private listeners = new Set<() => void>();
  private scope = new AbortController();
  private loadId = 0;
  /** Kotlin's `refreshJob?.isActive`: the newest load has not answered yet. */
  private loading = false;
  private readonly openBilling = event<string>();
  private readonly installed = event<string>();
  private readonly planStale = event<void>();

  /**
   * `entitlementRejected` is `http.onEntitlementRejected`: the backend refused a plugin call with
   * `app_not_installed` or `premium_required`, so this client's picture is wrong and the catalogue
   * reloads. Never unsubscribed, deliberately: signOut must not leave the next account deaf to it.
   * `askNotifications` is `Push.ask`, called inside the Install tap of an app that notifies.
   */
  constructor(
    private api: StoreApi,
    entitlementRejected: (fn: () => void) => () => void,
    private askNotifications: () => void = () => {},
  ) {
    entitlementRejected(() => this.refresh());
  }

  getState = (): ScreenState<StoreContent> => this.state;
  subscribe = (fn: () => void): (() => void) => {
    this.listeners.add(fn);
    return () => this.listeners.delete(fn);
  };

  /**
   * Ids of the apps this user is entitled to, or null while that is not yet known. Off the published
   * snapshot, so a chat card and a My apps tile never disagree; the same set object while its ids hold.
   */
  entitledAppIds = (): ReadonlySet<string> | null => this.ids;

  /**
   * Fires once per Install refused with `premium_required`, carrying the appId so the paywall can finish
   * that install once the purchase verifies.
   */
  onOpenBilling = this.openBilling.on;
  /** The app id, once per successful install: never an uninstall or a refused upgrade. */
  onInstalled = this.installed.on;
  /** Fires whenever this asks the server something the plan decides (a load, an install), so billing re-reads the plan. */
  onPlanStale = this.planStale.on;

  private write(fn: (s: Snapshot) => Snapshot): void {
    this.snap = fn(this.snap);
    this.state = published(this.snap);
    const ids = entitledApps(this.state);
    const next = ids === null ? null : new Set(ids.map((a) => a.id));
    if (!sameIds(next, this.ids)) this.ids = next;
    this.listeners.forEach((l) => l());
  }

  /** Supersedes any load in flight: the caller asking again wants current data. */
  refresh(): void {
    const id = ++this.loadId;
    // Only refresh sets the flag, not mutate: an install's row already shows its own spinner.
    this.write((s) => ({ ...s, screen: refreshing(s.screen) }));
    this.loading = true;
    void this.loadCatalog(id, this.scope.signal);
    this.planStale.emit();
  }

  /**
   * Loads unless the holder has data. Error is "a first load that produced nothing to keep", equally
   * unloaded, so an offline launch is not stuck on it. Reads the holder, never a derived value, so a
   * sign-out followed by this in the same turn loads.
   * Accepted ceiling (Kotlin's): no staleness policy, so a loaded catalogue is re-read only on a pull.
   */
  refreshIfUnloaded(): void {
    if (this.snap.screen.kind !== "data") this.refresh();
  }

  /** The plan billing reads; every installed premium row follows it. null falls back to the catalogue. */
  premiumChanged(active: boolean | null): void {
    this.write((s) => ({ ...s, premium: active }));
  }

  install(appId: string): void {
    // MainActivity asks once an app that notifies lands; iOS shows the dialog only inside the tap, so it is asked
    // here, synchronously, before the request goes out. Push.ask asks once however many installs follow.
    if (catalogueApps(this.state).find((a) => a.id === appId)?.notifications) this.askNotifications();
    this.mutate(appId, true, () => this.api.install(appId));
  }

  uninstall(appId: string): void {
    this.mutate(appId, false, () => this.api.uninstall(appId));
  }

  /**
   * The agent installed `appId` server-side (the chat's `app_installed` event): the row becomes installed exactly
   * as a successful install applies its result, with no request, no `onInstalled` banner and no plan re-read.
   * A user's own request for the same app may still be in flight and keeps its spinner and guard (`pending` is
   * not touched). A no-op off the data screen, like `withInstalled`; the next load carries the fact.
   */
  installedByAgent(appId: string): void {
    this.write((s) => ({ ...s, screen: withInstalled(s.screen, appId, true) }));
    if (this.snap.screen.kind === "data") void writeSnapshot(SNAPSHOT, this.snap.screen.value.apps);
    // A pull issued while the server changed asked about pre-change state: ask again (the newest load wins).
    if (this.loading) this.refresh();
  }

  /**
   * Runs one install/uninstall and applies its result to the standing catalogue.
   * ponytail: both endpoints answer 204 with no body, so the flip is what the request asked for, trusting
   * the server (an idempotent toggle today). Upgrade path: have install return the store row.
   */
  private mutate(appId: string, installed: boolean, block: () => Promise<void>): void {
    // Per-app guard, not a global lock: installing Todo must not block installing Notes.
    if (this.snap.pending.has(appId)) return;
    // Offline is read-only (spec decision 4): nothing goes pending, and the catalogue says why, as a failed install would.
    if (!isOnline()) {
      this.write((s) => ({ ...s, screen: failing(s.screen, OFFLINE_WRITE) }));
      return;
    }
    // Claiming the id and clearing the last attempt's error in one write: no stale failure under a fresh spinner.
    this.write((s) => ({ ...s, screen: clearingError(s.screen), pending: new Set([...s.pending, appId]) }));
    const signal = this.scope.signal;
    void (async () => {
      try {
        await block();
      } catch (e) {
        // Aborted only by signOut, which already reset the holder: nothing to undo.
        if (signal.aborted) return;
        if (e instanceof ApiError && e.code === "premium_required") {
          // The billing screen IS the response, not an error; `pending` still clears so the button lives.
          this.write((s) => ({ ...s, pending: without(s.pending, appId) }));
          this.openBilling.emit(appId);
        } else {
          // Keeps the catalogue; only a failure with nothing to keep becomes the error screen.
          const message = toUserMessage(e);
          this.write((s) => ({ ...s, screen: failing(s.screen, message), pending: without(s.pending, appId) }));
        }
        return;
      }
      if (signal.aborted) return;
      // Applied rather than re-read: a GET could only disagree with the response by being older.
      this.write((s) => ({ ...s, screen: withInstalled(s.screen, appId, installed), pending: without(s.pending, appId) }));
      // The offline copy follows, or an offline cold open shows the catalogue from before this install.
      if (this.snap.screen.kind === "data") void writeSnapshot(SNAPSHOT, this.snap.screen.value.apps);
      // A pull issued while the POST was in flight asked about pre-mutation state: ask again.
      if (this.loading) this.refresh();
      if (installed) {
        this.installed.emit(appId);
        this.planStale.emit();
      }
    })();
  }

  /**
   * Drops everything the signed-out account left behind (ChatController.signOut). Back to loading, not
   * an empty list: the next account's entitlement is unknown. Aborting the scope is what stops a load
   * or an install already in flight writing the old account's catalogue over this reset.
   */
  signOut(): void {
    this.scope.abort();
    this.scope = new AbortController();
    this.loading = false;
    this.write(() => SIGNED_OUT);
  }

  private async loadCatalog(id: number, signal: AbortSignal): Promise<void> {
    // One microtask first, as Kotlin's dispatched launch: refreshes in the same turn send one request.
    await Promise.resolve();
    const current = () => !signal.aborted && id === this.loadId;
    if (!current()) return;
    // With nothing to show yet, the catalogue saved last time first, so My apps and the chat cards work offline.
    if (canSnapshot() && this.snap.screen.kind === "loading") {
      const saved = await readSnapshot<StoreAppOut[]>(SNAPSHOT);
      if (!current()) return;
      if (saved !== undefined && this.snap.screen.kind === "loading") {
        this.write((s) => ({ ...s, screen: { kind: "data", value: { apps: saved, pending: NONE } } }));
      }
    }
    let screen: (s: ScreenState<StoreContent>) => ScreenState<StoreContent>;
    let loaded: StoreAppOut[] | null = null;
    try {
      const apps = await this.api.listApps();
      loaded = apps;
      // The catalogue replaced, `pending` kept: a mutation still in flight is not this response's business.
      screen = () => ({ kind: "data", value: { apps, pending: NONE } });
    } catch (e) {
      // A refresh that fails over a standing catalogue keeps it and offers Retry; offline it says nothing.
      const message = toUserMessage(e);
      screen = (s) => loadFailed(s, message, !isOnline());
    }
    if (!current()) return;
    this.loading = false;
    this.write((s) => ({ ...s, screen: screen(s.screen) }));
    if (loaded !== null) void writeSnapshot(SNAPSHOT, loaded);
  }

  /** The snackbar showing the data error has gone; forget it so it is not shown again. */
  errorShown(): void {
    this.write((s) => ({ ...s, screen: errorShown(s.screen) }));
  }
}

export const useStoreState = (c: StoreController): ScreenState<StoreContent> =>
  useSyncExternalStore(c.subscribe, c.getState, c.getState);
