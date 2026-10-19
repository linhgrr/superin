import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { expect, test } from "vitest";
import { ChatMarkdown } from "./ChatMarkdown";

const html = (content: string) => renderToStaticMarkup(createElement(ChatMarkdown, { content }));

test("only http, https and mailto links open; anything else reads as its text", () => {
  expect(html("[a](https://x.test/p)")).toContain('<a href="https://x.test/p" target="_blank" rel="noopener noreferrer"');
  expect(html("[m](mailto:me@x.test)")).toContain('href="mailto:me@x.test"');
  // react-markdown's default transform empties a javascript: URL; it must not become a link to "".
  expect(html("[bad](javascript:alert(1))")).not.toContain("<a");
  expect(html("[bad](javascript:alert(1))")).toContain("bad");
  expect(html("note[^1]\n\n[^1]: the source")).not.toContain("<a");
});

test("an image is its alt text, since the CSP blocks remote images", () => {
  const out = html("![a cat](https://x.test/cat.png)");
  expect(out).not.toContain("<img");
  expect(out).toContain("a cat");
});

test("the footnote section's label stays screen-reader-only; a real heading is styled", () => {
  expect(html("note[^1]\n\n[^1]: the source")).toMatch(/<h2 class="sr-only"[^>]*>Footnotes<\/h2>/);
  expect(html("## Plan")).toContain('<h2 class="text-title-medium font-bold">Plan</h2>');
});
