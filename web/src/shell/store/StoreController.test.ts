import { expect, test } from "vitest";
import { ApiError } from "@/platform/errors";
import { memSnapshots, setOnline } from "@/platform/fakeHttp";
import { OFFLINE_WRITE } from "@/platform/online";
import { createHttp } from "@/platform/http";
import type { ScreenState } from "@/platform/screenState";
import { TokenStore, type Kv, type TokenPair } from "@/platform/session";
import { createStoreApi, type StoreApi, type StoreAppOut } from "./storeApi";
import { StoreController } from "./StoreController";
import { catalogueApps, installedApps, type StoreContent } from "./storeLogic";

const row = (id: string, o: Partial<StoreAppOut> = {}): StoreAppOut =>
  ({ id, name: id, icon: "x", premium: false, installed: false, entitled: false, notifications: false, ...o });
const NOT_INSTALLED = [row("todo")];
const INSTALLED = [row("todo", { installed: true, entitled: true })];
/** Notes installed, Journal not, both premium; Todo free. Notes' `entitled` is a placeholder. */
const premiumCatalogue = (notesEntitled: boolean) => [
  row("notes", { premium: true, installed: true, entitled: notesEntitled }),
  row("journal", { premium: true }),
  row("todo", { installed: true, entitled: true }),
];

/** A StoreApi whose answers are whatever each test hands it; the catalogue defaults to "not installed". */
function fakeApi(h: Partial<StoreApi> = {}) {
  const calls = { list: 0, install: [] as string[], uninstall: [] as string[] };
  const api: StoreApi = {
    listApps: () => (calls.list++, h.listApps?.() ?? Promise.resolve(NOT_INSTALLED)),
    install: (id) => (calls.install.push(id), h.install?.(id) ?? Promise.resolve()),
    uninstall: (id) => (calls.uninstall.push(id), h.uninstall?.(id) ?? Promise.resolve()),
  };
  return { api, calls };
}

/** http.onEntitlementRejected, with the trigger the backend would pull. */
function rejectionSignal() {
  const fns = new Set<() => void>();
  return {
    on: (fn: () => void) => (fns.add(fn), () => void fns.delete(fn)),
    emit: () => fns.forEach((fn) => fn()),
  };
}

const make = (api: StoreApi, rejected = rejectionSignal()) => new StoreController(api, rejected.on);
const flush = () => new Promise((r) => setTimeout(r, 0));
type Data = Extract<ScreenState<StoreContent>, { kind: "data" }>;
const data = (c: StoreController): Data => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};
const entitledById = (c: StoreController) => Object.fromEntries(data(c).value.apps.map((a) => [a.id, a.entitled]));

// The real createStoreApi over createHttp, for the tests whose subject includes the wire: path, method, envelope.
const memKv = (): Kv => {
  const m = new Map<string, unknown>();
  return { get: async (k) => m.get(k), set: async (k, v) => void m.set(k, v), del: async (k) => void m.delete(k) };
};
async function wireApi(handler: (req: Request) => Response | Promise<Response>): Promise<StoreApi> {
  const store = await TokenStore.open(memKv());
  store.save({ access_token: "a", refresh_token: "r", user_id: "u" } as TokenPair);
  return createStoreApi(createHttp({ baseUrl: "https://api.test", store, fetchImpl: async (req) => handler(req) }));
}
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });
const envelope = (code: string) => ({ error: { code, params: {} } });
const noContent = () => new Response(null, { status: 204 });
const pathOf = (req: Request) => new URL(req.url).pathname;

test("refresh loads catalog from real json response", async () => {
  const c = make(await wireApi((req) => {
    expect(pathOf(req)).toBe("/v1/store/apps");
    return json(200, [{ id: "todo", name: "todo", icon: "x", premium: false, installed: false }]);
  }));

  c.refresh();
  await flush();

  expect(data(c).value.apps[0].installed).toBe(false);
});

test("refresh surfaces a server error as ScreenState Error", async () => {
  const c = make(await wireApi(() => new Response("not json", { status: 500, headers: { "content-type": "application/json" } })));

  c.refresh();
  await flush();

  expect(c.getState().kind).toBe("error");
});

test("a pull that raced an install does not land its pre-install catalogue", async () => {
  // A pull issued while an install's POST is in flight asks a question whose answer is already out of
  // date. The install's own success notices: it re-asks, and only the newest load may write.
  const installGate = Promise.withResolvers<void>();
  const pullGate = Promise.withResolvers<void>();
  let installed = false;
  const { api, calls } = fakeApi({
    install: async () => {
      await installGate.promise;
      installed = true;
    },
    listApps: async () => {
      // Answered against the server state this request saw when it was issued.
      const body = installed ? INSTALLED : NOT_INSTALLED;
      if (calls.list === 2) await pullGate.promise;
      return body;
    },
  });
  const c = make(api);

  c.refresh();
  await flush();
  c.install("todo");
  await flush();
  c.refresh();
  await flush();
  installGate.resolve();
  await flush();
  pullGate.resolve();
  await flush();

  expect(data(c).value.apps[0].installed).toBe(true);
  // The first load, the pull that raced the install, and the re-ask that superseded it.
  expect(calls.list).toBe(3);
});

test("a cancelled load neither reports itself as a failure nor lands its answer", async () => {
  // Sign-out is where both are observable: an Error or a catalogue stamped over the reset would open
  // the NEXT account on the previous session's answer.
  const gate = Promise.withResolvers<StoreAppOut[]>();
  const c = make(fakeApi({ listApps: () => gate.promise }).api);

  c.refresh();
  await flush();
  c.signOut();
  gate.resolve(INSTALLED);
  await flush();

  expect(c.getState()).toEqual({ kind: "loading" });
  expect(c.entitledAppIds()).toBeNull();
});

test("a cancelled load neither reports itself as a failure nor lands its answer (failure arm)", async () => {
  const gate = Promise.withResolvers<StoreAppOut[]>();
  const c = make(fakeApi({ listApps: () => gate.promise }).api);

  c.refresh();
  await flush();
  c.signOut();
  gate.reject(new ApiError("internal_error", 500));
  await flush();

  expect(c.getState()).toEqual({ kind: "loading" });
});

test("a failed refresh keeps the catalogue the user is reading", async () => {
  const { api, calls } = fakeApi({
    listApps: async () => {
      if (calls.list === 1) return NOT_INSTALLED;
      throw new ApiError("service_unavailable", 503);
    },
  });
  const c = make(api);

  c.refresh();
  await flush();
  c.refresh();
  await flush();

  const state = data(c);
  expect(state.value.apps).toHaveLength(1);
  expect(state.error).toBeDefined();
  // A failed catalogue reload offers Retry.
  expect(state.reloadFailed).toBe(true);

  c.errorShown();

  const cleared = data(c);
  expect(cleared.error).toBeUndefined();
  expect(cleared.reloadFailed).toBe(false);
  expect(cleared.value.apps).toHaveLength(1);
});

test("install failing with no catalog loaded yet is a ScreenState Error", async () => {
  // No catalogue branch: a failed mutation reloads nothing, so a GET reaching here would mean a reload.
  const c = make(await wireApi((req) =>
    req.method === "POST" && pathOf(req) === "/v1/store/apps/todo/install"
      ? json(404, envelope("unknown_app"))
      : new Response(null, { status: 404 })));

  c.install("todo");
  await flush();

  expect(c.getState()).toEqual({ kind: "error", message: { key: "superin_error_unknown_app" } });
});

test("a failed install keeps the catalog and reports the error beside it", async () => {
  let failInstall = true;
  // The retry is gated so the in-flight window, where the old error must already be gone, is observable.
  const retryAnswers = Promise.withResolvers<void>();
  const c = make(fakeApi({
    install: async () => {
      if (failInstall) throw new ApiError("unknown_app", 404);
      await retryAnswers.promise;
    },
  }).api);

  c.refresh();
  await flush();
  c.install("todo");
  await flush();

  const failed = data(c);
  expect(failed.value.apps).toHaveLength(1);
  expect(failed.error).toEqual({ key: "superin_error_unknown_app" });
  // Still not installed: the flip belongs to the success path only.
  expect(failed.value.apps[0].installed).toBe(false);
  // A failed action never offers Retry.
  expect(failed.reloadFailed).toBe(false);
  // The id left `pending` on the failure path, or the button would stay dead.
  expect(failed.value.pending).toEqual(new Set());

  failInstall = false;
  c.install("todo");
  await flush();

  // Mid-retry: the error is gone while the request is still in flight.
  const retrying = data(c);
  expect(retrying.error).toBeUndefined();
  expect(retrying.value.pending).toEqual(new Set(["todo"]));

  retryAnswers.resolve();
  await flush();
  expect(data(c).error).toBeUndefined();
});

test("install posts to the server then flips the row without re-reading the catalogue", async () => {
  let installCalled = false;
  let listCalls = 0;
  const c = make(await wireApi((req) => {
    if (req.method === "POST" && pathOf(req) === "/v1/store/apps/todo/install") {
      installCalled = true;
      return noContent();
    }
    if (req.method === "GET" && pathOf(req) === "/v1/store/apps") {
      listCalls++;
      // Not installed, whatever the POST did: `installed` can only come off the local flip.
      return json(200, NOT_INSTALLED);
    }
    return new Response(null, { status: 404 });
  }));

  c.refresh();
  await flush();
  c.install("todo");
  await flush();

  expect(installCalled).toBe(true);
  expect(data(c).value.apps[0].installed).toBe(true);
  // One GET, the refresh's own.
  expect(listCalls).toBe(1);
});

test("Install on an unentitled premium row opens billing instead of setting an error", async () => {
  const c = make(await wireApi((req) =>
    req.method === "POST" && pathOf(req) === "/v1/store/apps/premium-app/install"
      ? json(403, envelope("premium_required"))
      : json(200, [{ id: "premium-app", name: "premium-app", icon: "x", premium: true, installed: false }])));
  const opened: string[] = [];
  c.onOpenBilling((id) => opened.push(id));

  c.refresh();
  await flush();
  c.install("premium-app");
  await flush();

  expect(opened).toEqual(["premium-app"]);
  const state = data(c);
  expect(state.error).toBeUndefined();
  expect(state.value.apps[0].installed).toBe(false);
  expect(state.value.pending).toEqual(new Set());
});

test("install on a free app never opens billing", async () => {
  const c = make(fakeApi().api);
  const opened: string[] = [];
  c.onOpenBilling((id) => opened.push(id));

  c.refresh();
  await flush();
  c.install("todo");
  await flush();

  // The install itself went through, or a silent no-op would pass for the wrong reason.
  expect(data(c).value.apps[0].installed).toBe(true);
  expect(opened).toEqual([]);
});

test("uninstall drops the row's entitlement, and entitledAppIds with it", async () => {
  let deleted: string | null = null;
  const c = make(await wireApi((req) => {
    if (req.method === "DELETE") {
      deleted = pathOf(req);
      return noContent();
    }
    return json(200, INSTALLED);
  }));

  c.refresh();
  await flush();
  expect(c.entitledAppIds()).toEqual(new Set(["todo"]));

  c.uninstall("todo");
  await flush();

  expect(deleted).toBe("/v1/store/apps/todo/install");
  expect(data(c).value.apps[0].installed).toBe(false);
  expect(c.entitledAppIds()).toEqual(new Set());
});

test("a second install of the same app while one is in flight is ignored", async () => {
  const { api, calls } = fakeApi();
  const c = make(api);

  c.refresh();
  await flush();
  c.install("todo");
  c.install("todo");
  await flush();

  // Two taps, one request: otherwise the two responses race.
  expect(calls.install).toEqual(["todo"]);
});

test("installing one app does not block installing another", async () => {
  const { api, calls } = fakeApi({ listApps: async () => [row("todo"), row("notes")] });
  const c = make(api);

  c.refresh();
  await flush();
  c.install("todo");
  c.install("notes");
  await flush();

  expect(calls.install).toEqual(["todo", "notes"]);
});

/** An install that only answers when the test says so; the catalogue always answers "not installed". */
const installOnDemand = (gate: PromiseWithResolvers<void>) => fakeApi({ install: () => gate.promise });

test("an install in flight is pending on the same snapshot that carries the list", async () => {
  const gate = Promise.withResolvers<void>();
  const c = make(installOnDemand(gate).api);

  c.refresh();
  await flush();
  c.install("todo");
  await flush();

  expect(data(c).value.pending).toEqual(new Set(["todo"]));

  gate.resolve();
  await flush();

  const settled = data(c);
  expect(settled.value.pending).toEqual(new Set());
  expect(settled.value.apps[0].installed).toBe(true);
});

test("a refresh landing while an install is in flight leaves it pending", async () => {
  const gate = Promise.withResolvers<void>();
  const c = make(installOnDemand(gate).api);
  c.refresh();
  await flush();
  c.install("todo");
  await flush();

  c.refresh();
  await flush();

  expect(data(c).value.pending).toEqual(new Set(["todo"]));
});

test("no snapshot reports an app installed while its own install is still pending", async () => {
  // The Kotlin dispatcher/stateIn coherence tests collapse to this: no published snapshot ever pairs a
  // catalogue with a stale pending set, asserted on every snapshot subscribe ever saw.
  const gate = Promise.withResolvers<void>();
  const c = make(installOnDemand(gate).api);
  const seen: ScreenState<StoreContent>[] = [];
  c.subscribe(() => seen.push(c.getState()));

  c.refresh();
  await flush();
  c.install("todo");
  await flush();
  c.refresh();
  await flush();
  gate.resolve();
  await flush();

  const snapshots = seen.filter((s): s is Data => s.kind === "data");
  expect(snapshots.some((s) => s.value.apps.some((a) => a.installed && s.value.pending.has(a.id)))).toBe(false);
  // Both guards: the check above is vacuous unless some snapshot carried a pending id and one an install.
  expect(snapshots.some((s) => s.value.apps.some((a) => a.installed))).toBe(true);
  expect(snapshots.some((s) => s.value.pending.size > 0)).toBe(true);
});

test("overlapping refreshes do not stack", async () => {
  const { api, calls } = fakeApi({ listApps: async () => [] });
  const c = make(api);

  c.refresh();
  c.refresh();
  c.refresh();
  await flush();

  // The newest refresh wins; the earlier ones never reach the server.
  expect(calls.list).toBe(1);
  expect(data(c).value.apps).toEqual([]);
});

test("entitledAppIds is null until the catalog answers, then holds the installed ids", async () => {
  const c = make(fakeApi({ listApps: async () => INSTALLED }).api);

  // null, not an empty set: routeForCard falls back when entitlement is unknown.
  expect(c.entitledAppIds()).toBeNull();

  c.refresh();
  await flush();

  expect(c.entitledAppIds()).toEqual(new Set(["todo"]));
});

test("entitledAppIds excludes an app that is in the catalog but not installed", async () => {
  const c = make(fakeApi().api);

  c.refresh();
  await flush();

  // Empty, not null: the catalog answered, and it said nothing is entitled.
  expect(c.entitledAppIds()).toEqual(new Set());
});

test("a locked install stays in the catalogue but out of entitledAppIds", async () => {
  const c = make(fakeApi({
    listApps: async () => [row("notes", { name: "Notes", icon: "y", premium: true, installed: true, entitled: false })],
  }).api);

  c.refresh();
  await flush();

  expect(c.entitledAppIds()).toEqual(new Set());
  expect(installedApps(data(c).value).map((a) => a.id)).toEqual(["notes"]);
});

test("signing out leaves nothing of the account behind", async () => {
  const c = make(fakeApi({ listApps: async () => INSTALLED }).api);
  c.refresh();
  await flush();
  expect(c.entitledAppIds()).toEqual(new Set(["todo"]));

  c.signOut();
  await flush();

  // Loading, not an empty list: the next account's entitlement is unknown.
  expect(c.getState()).toEqual({ kind: "loading" });
  expect(c.entitledAppIds()).toBeNull();
});

test("an install in flight when the account signs out cannot land in the next one", async () => {
  const gate = Promise.withResolvers<void>();
  const installed: string[] = [];
  const c = make(installOnDemand(gate).api);
  c.onInstalled((id) => installed.push(id));
  c.refresh();
  await flush();
  c.install("todo");
  await flush();
  expect(data(c).value.pending).toEqual(new Set(["todo"]));

  c.signOut();
  gate.resolve();
  await flush();

  expect(c.getState()).toEqual({ kind: "loading" });
  expect(c.entitledAppIds()).toBeNull();
  expect(installed).toEqual([]);
});

test("entitledAppIds stays null when the catalog request fails", async () => {
  const c = make(fakeApi({ listApps: () => Promise.reject(new ApiError("internal_error", 500)) }).api);

  c.refresh();
  await flush();

  expect(c.getState().kind).toBe("error");
  expect(c.entitledAppIds()).toBeNull();
});

test("refreshIfUnloaded loads once, then not again over a loaded catalogue", async () => {
  const { api, calls } = fakeApi();
  const c = make(api);

  c.refreshIfUnloaded();
  await flush();
  c.refreshIfUnloaded();
  await flush();

  expect(calls.list).toBe(1);
});

test("refreshIfUnloaded loads again after a load that failed", async () => {
  // Error is "a first load that produced nothing to keep": equally unloaded.
  const { api, calls } = fakeApi({
    listApps: async () => {
      if (calls.list === 1) throw new ApiError("service_unavailable", 503);
      return NOT_INSTALLED;
    },
  });
  const c = make(api);

  c.refreshIfUnloaded();
  await flush();
  expect(c.getState().kind).toBe("error");

  c.refreshIfUnloaded();
  await flush();

  expect(calls.list).toBe(2);
  expect(c.getState().kind).toBe("data");
});

test("refreshIfUnloaded loads again after a sign-out", async () => {
  const { api, calls } = fakeApi();
  const c = make(api);

  c.refreshIfUnloaded();
  await flush();
  c.signOut();
  c.refreshIfUnloaded();
  await flush();

  expect(calls.list).toBe(2);
});

test("an entitlement rejection reloads the catalogue", async () => {
  const rejected = rejectionSignal();
  const { api, calls } = fakeApi();
  const c = make(api, rejected);
  await flush();
  expect(calls.list).toBe(0);

  rejected.emit();
  await flush();

  expect(calls.list).toBe(1);
  expect(c.getState().kind).toBe("data");
});

test("entitlement rejections still reload after a sign-out", async () => {
  // The subscription is the controller's, not the signed-in session's: a sign-out must not leave every
  // later account deaf to rejections.
  const rejected = rejectionSignal();
  const { api, calls } = fakeApi();
  const c = make(api, rejected);
  await flush();

  c.signOut();
  rejected.emit();
  await flush();

  expect(calls.list).toBe(1);
});

test("the catalogue accessor yields every row, installed or not, and none before it loads", () => {
  // The Chat tab reads this for a card's name and icon: the whole catalogue, and [] before it answers.
  const loaded: ScreenState<StoreContent> = {
    kind: "data",
    value: {
      apps: [
        row("todo", { name: "Todo", installed: true, entitled: true }),
        row("notes", { name: "Notes", icon: "y" }),
      ],
      pending: new Set(),
    },
  };

  expect(catalogueApps(loaded).map((a) => a.id)).toEqual(["todo", "notes"]);
  expect(catalogueApps({ kind: "loading" })).toEqual([]);
});

test("a successful install emits its id once, and uninstall emits nothing", async () => {
  const c = make(fakeApi().api);
  const installed: string[] = [];
  c.onInstalled((id) => installed.push(id));

  c.refresh();
  await flush();
  c.install("todo");
  await flush();
  expect(installed).toEqual(["todo"]);

  c.uninstall("todo");
  await flush();
  expect(installed).toEqual(["todo"]);
});

test("a premium_required refusal opens billing and installs nothing", async () => {
  const c = make(fakeApi({ install: () => Promise.reject(new ApiError("premium_required", 403)) }).api);
  const installed: string[] = [];
  const billing: string[] = [];
  c.onInstalled((id) => installed.push(id));
  c.onOpenBilling((id) => billing.push(id));

  c.refresh();
  await flush();
  c.install("todo");
  await flush();

  expect(installed).toEqual([]);
  expect(billing).toEqual(["todo"]);
});

test("installs in a row never wait on the installed collector", async () => {
  const c = make(fakeApi({
    listApps: async () => ["a", "b", "c"].map((id) => row(id, { entitled: true })),
  }).api);
  c.refresh();
  await flush();
  for (const id of ["a", "b", "c"]) c.install(id);
  await flush();

  const state = data(c);
  expect(state.value.pending).toEqual(new Set());
  expect(state.value.apps.map((a) => a.installed)).toEqual([true, true, true]);
});

// -- Premium follows the plan (v0.3.0 bug 2) --
// A 403 reloaded the catalogue mid-renewal, the server was premium again seconds later, and nothing
// reloaded it. The plan is the one source.

const premiumStore = (notesEntitled: boolean) =>
  make(fakeApi({ listApps: async () => premiumCatalogue(notesEntitled) }).api);

test("an active plan unlocks an installed premium app the catalogue still reports locked", async () => {
  const c = premiumStore(false);
  c.refresh();
  await flush();

  c.premiumChanged(true);

  // Journal stays locked: not installed is not entitled, whatever the plan.
  expect(entitledById(c)).toEqual({ notes: true, journal: false, todo: true });
  expect(c.entitledAppIds()).toEqual(new Set(["notes", "todo"]));
});

test("a lapsed plan locks an installed premium app the catalogue reported entitled", async () => {
  const c = premiumStore(true);
  c.refresh();
  await flush();

  c.premiumChanged(false);

  expect(entitledById(c)).toEqual({ notes: false, journal: false, todo: true });
  expect(c.entitledAppIds()).toEqual(new Set(["todo"]));
});

test("a catalogue that loads after the plan is known still follows the plan", async () => {
  // The order in the incident: the plan said premium, then a reload answered locked.
  const c = premiumStore(false);
  c.premiumChanged(true);

  c.refresh();
  await flush();

  expect(entitledById(c).notes).toBe(true);
});

test("an unknown plan leaves the catalogue's own answer", async () => {
  // From a lapsed plan to an unknown one: reading null as "locked" would stay red here.
  const c = premiumStore(true);
  c.refresh();
  c.premiumChanged(false);
  await flush();

  c.premiumChanged(null);

  expect(entitledById(c).notes).toBe(true);
});

test("a catalogue load asks for the plan to be re-read", async () => {
  const c = premiumStore(true);
  let asks = 0;
  c.onPlanStale(() => asks++);

  c.refresh();
  await flush();

  expect(asks).toBe(1);
});

test("an install asks for the plan to be re-read", async () => {
  // The tile tap that used to unlock a stale tile: the server just answered 204.
  const c = premiumStore(false);
  c.refresh();
  await flush();
  let asks = 0;
  c.onPlanStale(() => asks++);

  c.install("journal");
  await flush();

  expect(asks).toBe(1);
});

test("getState is the same object between writes", async () => {
  // useSyncExternalStore re-renders forever on a getState that builds a new value per call.
  const c = make(fakeApi().api);
  c.refresh();
  await flush();
  expect(c.getState()).toBe(c.getState());
  expect(c.entitledAppIds()).toBe(c.entitledAppIds());
});

// MainActivity asks once an app that notifies is installed; iOS shows the dialog only inside the tap.
test("installing an app that notifies asks for the notification permission inside the tap", async () => {
  const { api } = fakeApi({ listApps: () => Promise.resolve([row("reminders", { notifications: true }), row("notes")]) });
  let asks = 0;
  const c = new StoreController(api, rejectionSignal().on, () => asks++);
  c.refresh();
  await flush();

  c.install("notes");
  expect(asks).toBe(0);
  c.install("reminders");
  expect(asks).toBe(1); // before any await
});

test("offline, an install sends nothing, nothing goes pending, and the catalogue says it needs a connection", async () => {
  const { api, calls } = fakeApi();
  const c = make(api);
  c.refresh();
  await flush();
  setOnline(false);
  c.install("todo");
  expect(calls.install).toEqual([]);
  expect(data(c).value.pending.size).toBe(0);
  expect(data(c).error).toEqual(OFFLINE_WRITE);
});

test("a cold open paints the catalogue saved last time, and offline it stays, quietly", async () => {
  const saved = memSnapshots();
  const first = make(fakeApi({ listApps: () => Promise.resolve(INSTALLED) }).api);
  first.refresh();
  await flush();
  expect(saved.get("shell:store")).toMatchObject({ value: INSTALLED });
  setOnline(false);
  const cold = make(fakeApi({ listApps: () => Promise.reject(new TypeError("Failed to fetch")) }).api);
  cold.refresh();
  await flush();
  expect(cold.getState()).toMatchObject({ kind: "data", value: { apps: INSTALLED } });
  expect(data(cold).error).toBeUndefined();
  expect(cold.entitledAppIds()).toEqual(new Set(["todo"]));
});

test("an install keeps the saved catalogue current, so an offline cold open shows the app installed", async () => {
  const saved = memSnapshots();
  const first = make(fakeApi().api);
  first.refresh();
  await flush();
  first.install("todo");
  await flush();
  expect(saved.get("shell:store")).toMatchObject({ value: INSTALLED });
  setOnline(false);
  const cold = make(fakeApi({ listApps: () => Promise.reject(new TypeError("Failed to fetch")) }).api);
  cold.refresh();
  await flush();
  expect(cold.entitledAppIds()).toEqual(new Set(["todo"]));
});

test("an app the agent added shows as installed without a request", async () => {
  const { api, calls } = fakeApi();
  const c = make(api);
  c.refresh();
  await flush();
  const listed = calls.list;

  c.installedByAgent("todo");
  await flush();

  const row = data(c).value.apps.find((a) => a.id === "todo");
  expect(row?.installed).toBe(true);
  expect(row?.entitled).toBe(true);
  expect(calls.install).toEqual([]);
  expect(calls.list).toBe(listed);
});

test("a pull in flight when the agent installs does not land its pre-install catalogue", async () => {
  const pullGate = Promise.withResolvers<void>();
  const { api, calls } = fakeApi({
    listApps: async () => {
      // The pull (second call) was issued before the install and answers with the old state, late.
      const n = calls.list;
      if (n === 2) await pullGate.promise;
      return n <= 2 ? NOT_INSTALLED : INSTALLED;
    },
  });
  const c = make(api);
  c.refresh();
  await flush();
  c.refresh();
  await flush();

  c.installedByAgent("todo");
  await flush();
  pullGate.resolve();
  await flush();

  expect(data(c).value.apps[0].installed).toBe(true);
  // First load, the stale pull, and the re-ask that superseded it.
  expect(calls.list).toBe(3);
});

test("an agent install leaves a user install of the same app in flight", async () => {
  const gate = Promise.withResolvers<void>();
  const c = make(installOnDemand(gate).api);
  c.refresh();
  await flush();
  c.install("todo");
  await flush();

  c.installedByAgent("todo");
  await flush();

  expect(data(c).value.pending.has("todo")).toBe(true);
  gate.resolve();
  await flush();
  expect(data(c).value.pending.size).toBe(0);
});
