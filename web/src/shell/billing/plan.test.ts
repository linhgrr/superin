import { expect, onTestFinished, test, vi } from "vitest";
import { makeTranslator } from "@/platform/i18n";
import { activeUntilText, allowanceFraction, countText, legalUrl, resetLine } from "./plan";

const en = makeTranslator("en");
const viT = makeTranslator("vi");

test("a reset stamp that does not parse drops only its own line", () => {
  expect(resetLine("bad", en.t, "en")).toBeNull();
  expect(resetLine("next tuesday", en.t, "en")).toBeNull();
  expect(activeUntilText(null, en.t, "en")).toBeNull();
  expect(activeUntilText("bad", en.t, "en")).toBeNull();
  // ...and a good one still reads.
  expect(resetLine("2026-10-04T00:00:00Z", en.t, "en")).toMatch(/^Resets /);
  expect(activeUntilText("2026-10-25T12:00:00+00:00", en.t, "en")).toMatch(/^Active until /);
});

test("the numbers are grouped the app language's way", () => {
  expect(countText(2000, "en")).toBe("2,000");
  expect(countText(2000, "vi")).toBe("2.000");
});

test("the Vietnamese reset line says lúc once", () => {
  const line = resetLine("2026-10-04T00:00:00Z", viT.t, "vi");
  expect(line).not.toBeNull();
  expect(line!.match(/lúc/g)).toHaveLength(1);
});

test("the time fills the first slot and the date the second", () => {
  const at = new Date("2026-10-04T00:00:00Z");
  const time = new Intl.DateTimeFormat("en", { timeStyle: "short" }).format(at);
  const date = new Intl.DateTimeFormat("en", { day: "numeric", month: "short" }).format(at);
  expect(resetLine(at.toISOString(), en.t, "en")).toBe(`Resets ${date} at ${time}`);
});

test("the bar stops at full, and a zero limit is full", () => {
  expect(allowanceFraction(3000, 2000)).toBe(1);
  expect(allowanceFraction(5, 0)).toBe(1);
  expect(allowanceFraction(0, 0)).toBe(0);
  expect(allowanceFraction(11, 100)).toBeCloseTo(0.11);
});

test("the privacy and terms rows open their pages at the app language's section", () => {
  vi.stubEnv("NEXT_PUBLIC_API_BASE_URL", "https://api.example");
  onTestFinished(() => void vi.unstubAllEnvs());
  expect(legalUrl("privacy", en.t)).toBe("https://api.example/legal/privacy#en");
  expect(legalUrl("terms", viT.t)).toBe("https://api.example/legal/terms#vi");
});
