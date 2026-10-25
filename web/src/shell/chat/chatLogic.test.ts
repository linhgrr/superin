import { expect, test } from "vitest";
import { chatErrorMessage, failUnresolvedSteps, joinReplyChunk, resolveStep, toChatMessage } from "./chatLogic";

test("joinReplyChunk puts a paragraph break between rounds", () => {
  expect(joinReplyChunk("", "a")).toBe("a");
  expect(joinReplyChunk("a", "")).toBe("a");
  expect(joinReplyChunk("a.", "b")).toBe("a.\n\nb");
});

test("the same tool called twice resolves in order; unknown tools change nothing", () => {
  const steps = [{ tool: "todo.add", ok: null }, { tool: "todo.add", ok: null }];
  const once = resolveStep(steps, "todo.add", true);
  expect(once).toEqual([{ tool: "todo.add", ok: true }, { tool: "todo.add", ok: null }]);
  expect(resolveStep(once, "nope", true)).toBe(once);
  // A failure is a miss while the turn streams: still drawn running, red only once the turn ends.
  const twice = resolveStep(once, "todo.add", false);
  expect(twice).toEqual([{ tool: "todo.add", ok: true }, { tool: "todo.add", ok: null, missed: true }]);
  expect(failUnresolvedSteps(twice)).toEqual([{ tool: "todo.add", ok: true }, { tool: "todo.add", ok: false }]);
});

test("unresolved steps fail when a turn ends", () => {
  expect(failUnresolvedSteps([{ tool: "a", ok: null }, { tool: "b", ok: true }])).toEqual([
    { tool: "a", ok: false },
    { tool: "b", ok: true },
  ]);
});

test("stream error codes map to their own messages; internal_error and unknown fall back", () => {
  expect(chatErrorMessage("llm_unavailable").key).toBe("chat_error_llm_unavailable");
  expect(chatErrorMessage("conversation_not_found").key).toBe("chat_error_conversation_gone");
  expect(chatErrorMessage("turn_limit_exceeded").key).toBe("chat_error_too_many_steps");
  expect(chatErrorMessage("turn_persist_failed").key).toBe("chat_error_not_saved");
  expect(chatErrorMessage("turn_lost").key).toBe("chat_error_lost");
  expect(chatErrorMessage("internal_error").key).toBe("superin_error_server_down");
  expect(chatErrorMessage("whatever").key).toBe("superin_error_server_down");
});

test("a stored message takes its role, stamp, cards and steps from the server", () => {
  const m = toChatMessage({
    id: "m1", role: "assistant", content: "hi", created_at: "2026-10-19T10:00:00+00:00",
    tool_calls: [{ tool: "todo.add", ok: true }], cards: [], suggested_apps: ["notes"],
  } as never);
  expect(m).toMatchObject({ id: "m1", fromUser: false, at: Date.UTC(2026, 9, 19, 10), steps: [{ tool: "todo.add", ok: true }], suggestedApps: ["notes"] });
});
