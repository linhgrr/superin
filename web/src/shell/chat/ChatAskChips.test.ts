import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { expect, test } from "vitest";
import { ChatAskChips } from "./ChatAskChips";
import type { ChatAsk } from "./chatLogic";
import type { AskState } from "./presentation";

const ask: ChatAsk = {
  question: "Delete Salary?",
  options: [{ label: "Delete", value: "tok", destructive: true }, { label: "Keep", value: "keep", destructive: false }],
  multi: false,
};
const html = (state: AskState, enabled = true) =>
  renderToStaticMarkup(createElement(ChatAskChips, { ask, state, enabled, onAnswer: () => {}, onOther: () => {} }));
const buttons = (out: string) => out.split("<button").slice(1);

test("the chips are a group named by the question, each option a button with its selected state, Other last", () => {
  const out = html({ kind: "open" });
  expect(out).toContain('role="group" aria-label="Delete Salary?"');
  const [del, keep, other] = buttons(out);
  expect(del).toContain('aria-pressed="false"');
  expect(keep).toContain('aria-pressed="false"');
  // "Other…" only moves focus: it has no selected state to announce.
  expect(other).toContain("Other…");
  expect(other).not.toContain("aria-pressed");
  expect(out).not.toContain("disabled");
});

test("a destructive option is outlined in red, never filled", () => {
  const chip = buttons(html({ kind: "open" })).find((b) => b.includes("Delete<"))!;
  expect(chip).toContain("border border-red text-red");
  expect(chip).not.toMatch(/\bbg-/);
});

test("an answered ask shows its pick selected and takes no taps", () => {
  const out = html({ kind: "answered", values: ["keep"] });
  expect(out.match(/aria-pressed="true"/g)).toHaveLength(1);
  expect(out.match(/disabled=""/g)).toHaveLength(3);
});

test("only an open ask plays the entrance; one in history draws at rest", () => {
  expect(html({ kind: "open" })).toContain("opacity:0");
  expect(html({ kind: "answered", values: ["keep"] })).not.toContain("opacity:0");
  expect(html({ kind: "closed" })).not.toContain("opacity:0");
});
