import { expect, onTestFinished, test, vi } from "vitest";
import { ApiError } from "@/platform/errors";
import { loadIdentity, saveIdentity } from "./auth/identity";
import { TokenStore, type Kv, type TokenPair } from "@/platform/session";
import type { ActivityApi } from "./activity/activityApi";
import { ActivityController } from "./activity/ActivityController";
import type { BillingApi, EntitlementOut } from "./billing/billingApi";
import { EntitlementController } from "./billing/EntitlementController";
import type { ChatApi } from "./chat/chatApi";
import { ChatController } from "./chat/ChatController";
import { INITIAL_CHAT_STATE } from "./chat/chatLogic";
import { ProfileController } from "./profile/ProfileController";
import { memSnapshots } from "@/platform/fakeHttp";
import { writeSnapshot } from "@/platform/snapshots";
import { onSessionEnd, wireServices } from "./services";
import { NotificationsController } from "./store/NotificationsController";
import type { NotificationApi, StoreApi, StoreAppOut } from "./store/storeApi";
import { StoreController } from "./store/StoreController";

const pair = (n: number) => ({ access_token: `a${n}`, refresh_token: `r${n}`, user_id: "u" }) as TokenPair;
const memKv = (): Kv => {
  const map = new Map<string, unknown>();
  return { get: async (k) => map.get(k), set: async (k, v) => void map.set(k, v), del: async (k) => void map.delete(k) };
};
const idleApi = { send: async function* () {} } as unknown as ChatApi;
const flush = () => new Promise((r) => setTimeout(r, 0));

/** A signed-in store and a chat with something of the account on screen, wired as services.ts wires them. */
async function signedIn() {
  const store = await TokenStore.open(memKv());
  store.save(pair(1));
  const chat = new ChatController(idleApi);
  let ends = 0;
  onSessionEnd(store, () => (ends++, chat.signOut()));
  chat.requestPrompt("old account's draft", false);
  return { store, chat, ends: () => ends };
}

test("a session cleared without logout (deleteAccount, a refresh 401) resets chat", async () => {
  const { store, chat, ends } = await signedIn();

  store.clearSession(store.snapshot()!);

  expect(chat.getState()).toBe(INITIAL_CHAT_STATE);
  expect(ends()).toBe(1);
});

test("a token refresh does not end the session", async () => {
  const { store, chat, ends } = await signedIn();

  store.compareAndSet(store.snapshot()!, pair(2));

  expect(chat.getState().prefill).toBe("old account's draft");
  expect(ends()).toBe(0);
});

test("only the signed-in to signed-out edge fires, once per session", async () => {
  const { store, ends } = await signedIn();

  store.clear();
  store.clear();
  store.save(pair(3));
  store.clear();

  expect(ends()).toBe(2);
});

// Real controllers over fake APIs, joined by wireServices exactly as getServices joins them.

const plan = (premium: boolean): EntitlementOut => ({
  premium_active: premium, premium_until: null,
  messages_used: 0, messages_limit: 100, messages_reset_at: "2026-10-04T00:00:00Z",
});
const app = (id: string, o: Partial<StoreAppOut> = {}): StoreAppOut =>
  ({ id, name: id, icon: "x", premium: false, installed: false, entitled: false, notifications: false, ...o });

async function wired(o: { signedIn?: boolean; chat?: ChatApi; apps?: StoreAppOut[]; premium?: boolean } = {}) {
  const store = await TokenStore.open(memKv());
  if (o.signedIn ?? true) store.save(pair(1));
  let reads = 0;
  const billingApi: BillingApi = { entitlement: async () => (reads++, plan(o.premium ?? false)) };
  const storeApi: StoreApi = { listApps: async () => o.apps ?? [app("todo")], install: async () => {}, uninstall: async () => {} };
  const notificationApi: NotificationApi = {
    prefs: async () => ({ prefs: [{ app_id: "todo", enabled: true }] }) as never,
    setPref: async () => {},
  };
  const activityApi: ActivityApi = { activity: async () => ({ items: [], next_cursor: null }) };
  const parts = {
    store,
    chat: new ChatController(o.chat ?? idleApi),
    storeApps: new StoreController(storeApi, () => () => {}),
    notifications: new NotificationsController(notificationApi),
    activity: new ActivityController(activityApi),
    entitlement: new EntitlementController(billingApi),
    profile: new ProfileController(() => Promise.reject(new TypeError("Failed to fetch"))),
  };
  wireServices(parts);
  return { ...parts, reads: () => reads };
}

test("every controller resets when the session ends without logout", async () => {
  const kept = new Map<string, string>();
  vi.stubGlobal("localStorage", {
    getItem: (k: string) => kept.get(k) ?? null,
    setItem: (k: string, v: string) => void kept.set(k, v),
    removeItem: (k: string) => void kept.delete(k),
  });
  onTestFinished(() => void vi.unstubAllGlobals());
  saveIdentity({ givenName: "Old" });
  const s = await wired({ premium: true });
  s.chat.requestPrompt("old account's draft", false);
  s.storeApps.refresh();
  s.notifications.refresh();
  s.activity.refresh();
  s.profile.deleteAccount();
  await flush();
  expect(s.profile.getState().deleteError).not.toBeNull();
  expect(s.entitlement.getState()?.premium_active).toBe(true);
  expect(s.storeApps.getState().kind).toBe("data");
  expect(s.notifications.getState()).toEqual({ todo: true });
  expect(s.activity.getState().kind).toBe("data");

  s.store.clearSession(s.store.snapshot()!);

  expect(s.chat.getState()).toBe(INITIAL_CHAT_STATE);
  expect(s.storeApps.getState().kind).toBe("loading");
  expect(s.notifications.getState()).toEqual({});
  expect(s.activity.getState().kind).toBe("loading");
  expect(s.entitlement.getState()).toBeNull();
  expect(s.profile.getState()).toEqual({ deleting: false, deleteError: null });
  expect(loadIdentity()).toBeNull();
});

test("the Store asking the server re-reads the plan", async () => {
  const s = await wired();
  await flush();
  expect(s.reads()).toBe(1);

  s.storeApps.refresh();
  await flush();

  expect(s.reads()).toBe(2);
});

test("the plan reaching the store moves an installed premium row", async () => {
  // The catalogue's own copy says locked; the plan billing reads says premium.
  const s = await wired({ apps: [app("notes", { premium: true, installed: true, entitled: false })], premium: true });

  s.storeApps.refresh();
  await flush();

  const screen = s.storeApps.getState();
  if (screen.kind !== "data") throw new Error(`expected data, was ${screen.kind}`);
  expect(screen.value.apps[0].entitled).toBe(true);
});

test("a settled chat turn re-reads the plan once", async () => {
  const s = await wired();
  await flush();
  expect(s.reads()).toBe(1);

  s.chat.send("hi");
  await flush();

  expect(s.chat.getState().streaming).toBe(false);
  expect(s.reads()).toBe(2);
});

test("a quota refusal re-reads the plan", async () => {
  const refusing = {
    send: async function* () {
      throw new ApiError("quota_exceeded", 402);
    },
  } as unknown as ChatApi;
  const s = await wired({ chat: refusing });
  await flush();
  // Read the moment the refusal lands, while the turn is still streaming: the refusal itself asked.
  // Relies on wireServices' chat listener being registered before this one, so it has already run.
  let readsAtRefusal: number | null = null;
  s.chat.subscribe(() => {
    const now = s.chat.getState();
    if (now.quotaExhausted && now.streaming && readsAtRefusal === null) readsAtRefusal = s.reads();
  });

  s.chat.send("hi");
  await flush();

  expect(s.chat.getState().quotaExhausted).toBe(true);
  expect(readsAtRefusal).toBe(2);
});

test("a chat turn cut off by the session end does not re-read the plan", async () => {
  const gate = Promise.withResolvers<void>();
  const hanging = {
    send: async function* () {
      await gate.promise;
    },
  } as unknown as ChatApi;
  const s = await wired({ chat: hanging });
  await flush();
  s.chat.send("hi");
  await flush();
  expect(s.chat.getState().streaming).toBe(true);
  const before = s.reads();

  s.store.clearSession(s.store.snapshot()!);
  gate.resolve();
  await flush();

  expect(s.reads()).toBe(before);
});

test("signing in loads the plan; a token refresh does not", async () => {
  const s = await wired({ signedIn: false });
  await flush();
  expect(s.reads()).toBe(0);

  s.store.save(pair(1));
  await flush();
  expect(s.reads()).toBe(1);

  s.store.compareAndSet(s.store.snapshot()!, pair(2));
  await flush();
  expect(s.reads()).toBe(1);
});

test("the session end forgets every offline copy", async () => {
  const saved = memSnapshots();
  const s = await wired();
  s.storeApps.refresh();
  await flush();
  expect(saved.has("shell:store")).toBe(true);
  s.store.clearSession(s.store.snapshot()!);
  await flush();
  expect(saved.size).toBe(0);
});

test("a fresh sign-in forgets copies a cut-off sign-out left; opening already signed in keeps them", async () => {
  const saved = memSnapshots();
  await writeSnapshot("shell:store", [app("old")]);
  await wired();
  await flush();
  expect(saved.has("shell:store")).toBe(true);

  const s = await wired({ signedIn: false });
  await flush();
  expect(saved.has("shell:store")).toBe(true);
  s.store.save(pair(1));
  await flush();
  expect(saved.has("shell:store")).toBe(false);
});

test("a refresh the server refused ends the session and forgets every offline copy", async () => {
  const saved = memSnapshots();
  const s = await wired();
  s.storeApps.refresh();
  await flush();
  expect(saved.has("shell:store")).toBe(true);
  s.store.compareAndSet(s.store.snapshot()!, null);
  await flush();
  expect(saved.size).toBe(0);
});
