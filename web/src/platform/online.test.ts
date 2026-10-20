import { afterEach, expect, test, vi } from "vitest";
import en from "@/generated/strings/en.json";
import viStrings from "@/generated/strings/vi.json";
import { isOnline, OFFLINE_WRITE, onReconnect, subscribeOnline } from "./online";

afterEach(() => void vi.unstubAllGlobals());

/** The page's online/offline events, on a target the test fires; each fire also sets what navigator.onLine says. */
function stubEvents() {
  const target = new EventTarget();
  vi.stubGlobal("addEventListener", target.addEventListener.bind(target));
  vi.stubGlobal("removeEventListener", target.removeEventListener.bind(target));
  return (type: "online" | "offline", onLine: boolean) => {
    vi.stubGlobal("navigator", { onLine });
    target.dispatchEvent(new Event(type));
  };
}

test("online follows navigator.onLine, and a navigator that does not say counts as online", () => {
  vi.stubGlobal("navigator", { onLine: false });
  expect(isOnline()).toBe(false);
  vi.stubGlobal("navigator", { onLine: true });
  expect(isOnline()).toBe(true);
  vi.stubGlobal("navigator", {});
  expect(isOnline()).toBe(true);
});

test("every online and offline event is heard until unsubscribed", () => {
  const fire = stubEvents();
  const heard: boolean[] = [];
  const off = subscribeOnline(() => void heard.push(isOnline()));
  fire("offline", false);
  fire("online", true);
  off();
  fire("offline", false);
  expect(heard).toEqual([false, true]);
});

test("a reconnect fires only on coming back online", () => {
  const fire = stubEvents();
  let back = 0;
  const off = onReconnect(() => back++);
  fire("offline", false);
  fire("online", true);
  off();
  fire("online", true);
  expect(back).toBe(1);
});

test("both offline lines exist in both languages", () => {
  for (const key of ["superin_offline_banner", OFFLINE_WRITE.key]) {
    expect(key in en.strings && key in viStrings.strings, key).toBe(true);
  }
});
