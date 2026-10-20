import { createElement } from "react";
import { renderToString } from "react-dom/server";
import { afterEach, expect, test, vi } from "vitest";
import { reveal, useRevealOnce } from "./scroll";

const element = () => ({ scrollIntoView: vi.fn() });
const prefersReduced = (matches: boolean) =>
  vi.stubGlobal("matchMedia", (q: string) => ({ matches: matches && q === "(prefers-reduced-motion: reduce)" }));

afterEach(() => vi.unstubAllGlobals());

test("reveal scrolls smoothly, or instantly when the user asked for less motion", () => {
  const el = element();
  prefersReduced(false);
  reveal(el as unknown as Element, "center");
  prefersReduced(true);
  reveal(el as unknown as Element, "start");
  expect(el.scrollIntoView.mock.calls).toEqual([[{ block: "center", behavior: "smooth" }], [{ block: "start", behavior: "auto" }]]);
});

test("useRevealOnce reveals the first element only, and ignores the null a ref callback also gets", () => {
  prefersReduced(false);
  let scrollOnce: (el: Element | null) => void = () => {};
  function Probe() {
    scrollOnce = useRevealOnce("start");
    return null;
  }
  renderToString(createElement(Probe));
  const first = element();
  const second = element();
  scrollOnce(null);
  scrollOnce(first as unknown as Element);
  scrollOnce(second as unknown as Element);
  expect(first.scrollIntoView.mock.calls).toEqual([[{ block: "start", behavior: "smooth" }]]);
  expect(second.scrollIntoView).not.toHaveBeenCalled();
});
