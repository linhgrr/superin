import { expect, test } from "vitest";
import { TokenStore, type Kv, type TokenPair } from "@/platform/session";
import type { ChatApi } from "./chat/chatApi";
import { ChatController } from "./chat/ChatController";
import { INITIAL_CHAT_STATE } from "./chat/chatLogic";
import { onSessionEnd } from "./services";

const pair = (n: number) => ({ access_token: `a${n}`, refresh_token: `r${n}`, user_id: "u" }) as TokenPair;
const memKv = (): Kv => {
  const map = new Map<string, unknown>();
  return { get: async (k) => map.get(k), set: async (k, v) => void map.set(k, v), del: async (k) => void map.delete(k) };
};
const idleApi = { send: async function* () {} } as unknown as ChatApi;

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
