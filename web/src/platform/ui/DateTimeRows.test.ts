import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { expect, test } from "vitest";
import { DateRow } from "./DateTimeRows";

// No jsdom in this repo, so the row is rendered to markup: what is drawn and what is said. The native input's Clear
// ("" → onClear) is pickedDay's, tested in dates.test.ts; a tap on the button is not reachable without a DOM.

const noop = () => {};
const row = (props: Partial<Parameters<typeof DateRow>[0]>) =>
  renderToStaticMarkup(createElement(DateRow, { label: "Ends", value: null, onChange: noop, ...props }));

test("an optional day with a value offers a remove button named by clearLabel", () => {
  const html = row({ value: "2026-10-31", placeholder: "Never", onClear: noop, clearLabel: "Remove end day" });
  expect(html).toContain(`<button type="button" aria-label="Remove end day"`);
});

test("no remove button while the day is empty, or when the row cannot clear", () => {
  expect(row({ value: null, placeholder: "Never", onClear: noop, clearLabel: "Remove end day" })).not.toContain("<button");
  expect(row({ value: "2026-10-31" })).not.toContain("<button");
});

test("an empty day is read as its label and placeholder, a set one as its label", () => {
  expect(row({ value: null, placeholder: "Never" })).toContain(`aria-label="Ends, Never"`);
  expect(row({ value: "2026-10-31", placeholder: "Never" })).toContain(`aria-label="Ends"`);
  expect(row({ value: null })).toContain(`aria-label="Ends"`);
});
