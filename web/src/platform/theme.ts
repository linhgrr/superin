"use client";
import { useEffect, useSyncExternalStore } from "react";

export type Appearance = "system" | "light" | "dark";
const KEY = "superin.appearance";

export const resolveTheme = (a: Appearance, prefersDark: boolean): "light" | "dark" =>
  a === "system" ? (prefersDark ? "dark" : "light") : a;

function readAppearance(): Appearance {
  try {
    const v = localStorage.getItem(KEY);
    return v === "light" || v === "dark" ? v : "system";
  } catch {
    return "system";
  }
}

const listeners = new Set<() => void>();
const subscribe = (cb: () => void) => {
  listeners.add(cb);
  return () => void listeners.delete(cb);
};

/** The Profile override over the system setting; applied as <html data-theme>. */
export function useAppearance(): [Appearance, (a: Appearance) => void] {
  const appearance = useSyncExternalStore(subscribe, readAppearance, () => "system" as const);
  useEffect(() => {
    const mq = matchMedia("(prefers-color-scheme: dark)");
    const apply = () => (document.documentElement.dataset.theme = resolveTheme(appearance, mq.matches));
    apply();
    mq.addEventListener("change", apply);
    return () => mq.removeEventListener("change", apply);
  }, [appearance]);
  return [
    appearance,
    (a) => {
      try {
        localStorage.setItem(KEY, a);
      } catch {}
      listeners.forEach((cb) => cb());
    },
  ];
}
