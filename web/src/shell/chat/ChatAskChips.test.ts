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

test("the chips are a group named by the question, each a button with its selected state, Other last", () => {
  const out = html({ kind: "open" });
  expect(out).toContain('role="group" aria-label="Delete Salary?"');
  expect(out.match(/aria-pressed="false"/g)).toHaveLength(3);
  expect(out.indexOf("Other…")).toBeGreaterThan(out.indexOf("Keep"));
  expect(out).not.toContain("disabled");
});

test("a destructive option is outlined in red, never filled", () => {
  const chip = html({ kind: "open" }).split("<button").find((b) => b.includes("Delete<"))!;
  expect(chip).toContain("border border-red text-red");
  expect(chip).not.toMatch(/\bbg-/);
});

test("an answered ask shows its pick selected and takes no taps", () => {
  const out = html({ kind: "answered", values: ["keep"] });
  expect(out.match(/aria-pressed="true"/g)).toHaveLength(1);
  expect(out.match(/disabled=""/g)).toHaveLength(3);
});
