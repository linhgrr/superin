import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { expect, test } from "vitest";
import { ChatToolTrace } from "./ChatToolTrace";

const html = (asked: boolean) =>
  renderToStaticMarkup(
    createElement(ChatToolTrace, {
      steps: [{ tool: "expenses.delete", ok: null, waiting: true }],
      apps: [],
      noReplyText: true,
      avatarThinking: false,
      asked,
    }),
  );

test("a waiting step reads as waiting while its question is open", () => {
  expect(html(false)).toContain("Waiting for you");
  expect(html(false)).not.toContain("Asked you");
});

test("once its question is answered a waiting step reads as asked", () => {
  expect(html(true)).toContain("Asked you");
  expect(html(true)).not.toContain("Waiting for you");
});
