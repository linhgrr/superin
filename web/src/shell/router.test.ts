import { afterEach, expect, test, vi } from "vitest";
import { back, navigate, parseRoute } from "./router";

test("hash routes", () => {
  expect(parseRoute("")).toBe("chat");
  expect(parseRoute("#/")).toBe("chat");
  expect(parseRoute("#/profile")).toBe("profile");
  expect(parseRoute("#/apps/todo?params=abc")).toBe("apps/todo?params=abc");
});

/** A session history of one entry, as a deep link or a reload of the first entry leaves it. */
function stubHistory() {
  const h = {
    state: null as unknown,
    back: vi.fn(),
    pushState: vi.fn((s: unknown) => void (h.state = s)),
    replaceState: vi.fn((s: unknown) => void (h.state = s)),
  };
  vi.stubGlobal("history", h);
  vi.stubGlobal("location", { hash: "" });
  vi.stubGlobal("dispatchEvent", vi.fn());
  vi.stubGlobal("HashChangeEvent", Event);
  return h;
}

afterEach(() => vi.unstubAllGlobals());

// iOS standalone has no browser Back, and history.back() with nothing behind is a no-op: the user would be stuck.
test("Back from a route the page was entered on lands on Chat", () => {
  const h = stubHistory();
  back();
  expect(h.back).not.toHaveBeenCalled();
  expect(h.replaceState).toHaveBeenLastCalledWith(null, "", "#/chat");
});

test("Back from a pushed route pops it, and a replace keeps that mark", () => {
  const h = stubHistory();
  navigate("apps/todo");
  navigate("apps/todo?params=x", { replace: true });
  back();
  expect(h.back).toHaveBeenCalledOnce();
});

test("pushing the route already shown adds no entry", () => {
  const h = stubHistory();
  vi.stubGlobal("location", { hash: "#/apps/todo" });
  navigate("apps/todo");
  expect(h.pushState).not.toHaveBeenCalled();
});
