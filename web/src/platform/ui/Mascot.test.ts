import { readFileSync } from "node:fs";
import { expect, test } from "vitest";
import { appPose, type MascotPose } from "./Mascot";

const companions = ["todo", "reminders", "shopping", "notes", "journal", "expenses", "habits"];

test("the seven app companions are distinct and an unknown catalogue id keeps its app icon", () => {
  expect(companions.map(appPose)).toEqual(companions);
  expect(appPose("unknown")).toBeUndefined();
});

test("onboarding, chat and plugin art ship as local WebPs", () => {
  const scenes: MascotPose[] = ["wave", "bell", "unpack", "key", "shop", "avatar", "idle", "think", "listen", "happy", "oops"];
  for (const name of [...scenes, ...companions]) {
    const bytes = readFileSync(new URL(`../../../public/owl/${name}.webp`, import.meta.url));
    expect(bytes.toString("ascii", 8, 12)).toBe("WEBP");
  }
});
