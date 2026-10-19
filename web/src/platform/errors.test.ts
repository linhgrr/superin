import { readFileSync } from "node:fs";
import { expect, test } from "vitest";
import { ApiError, toUserMessage } from "./errors";
import { failing } from "./screenState";
import { serverTimeMillis } from "./serverTime";

test("platform codes map like ErrorMessages.kt", () => {
  expect(toUserMessage(new ApiError("invalid_token", 401)).key).toBe("superin_error_session_expired");
  expect(toUserMessage(new ApiError("premium_required", 403)).key).toBe("superin_error_premium_required");
  expect(toUserMessage(new ApiError("http_error", 418))).toEqual({ key: "superin_error_server", args: [418] });
  expect(toUserMessage(new TypeError("Failed to fetch")).key).toBe("superin_error_network");
  expect(toUserMessage(new SyntaxError("bad json")).key).toBe("superin_error_parse");
});

test("a plugin code uses the plugin's own message, else the generic server one", () => {
  const plugin = { todo_title_required: { key: "todo_title_required" } };
  expect(toUserMessage(new ApiError("todo_title_required", 422), plugin).key).toBe("todo_title_required");
  expect(toUserMessage(new ApiError("todo_title_required", 422)).key).toBe("superin_error_server");
});

test("every PLATFORM_ERROR_CODES entry has a mapping (pinned against server/errors.py)", () => {
  const src = readFileSync(new URL("../../../server/errors.py", import.meta.url), "utf8");
  const block = /PLATFORM_ERROR_CODES[^=]*=\s*(?:frozenset\(\s*)?\{([^}]*)\}/.exec(src)?.[1] ?? "";
  const codes = [...block.matchAll(/"([a-z_]+)"/g)].map((m) => m[1]);
  expect(codes.length).toBeGreaterThan(10);
  // These two say "server error (status)" on Android too: the generic message is their mapping.
  const generic = new Set(["method_not_allowed", "http_error"]);
  for (const code of codes.filter((c) => !generic.has(c))) {
    expect(toUserMessage(new ApiError(code, 400)).key, code).not.toBe("superin_error_server");
  }
});

test("failing keeps standing data and errors an empty screen", () => {
  const msg = { key: "x" };
  expect(failing({ kind: "data", value: [1] }, msg)).toEqual({ kind: "data", value: [1], error: msg, refreshing: false, reloadFailed: false });
  expect(failing({ kind: "loading" }, msg)).toEqual({ kind: "error", message: msg });
});

test("server time parses ISO with offset and refuses garbage", () => {
  expect(serverTimeMillis("2026-10-19T10:00:00+00:00")).toBe(Date.UTC(2026, 9, 19, 10));
  expect(() => serverTimeMillis("yesterday")).toThrow(RangeError);
});
