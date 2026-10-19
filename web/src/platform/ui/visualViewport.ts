"use client";
import { useEffect } from "react";

/** Less than any on-screen keyboard, more than Safari's toolbars moving or rounding. */
const KEYBOARD_MIN_PX = 150;

/** Whether the visual viewport is short of the layout viewport by a keyboard; a pinch zoom is not one. */
export const keyboardOpen = (vv: { height: number; scale: number }, layoutHeight: number): boolean =>
  layoutHeight - vv.height * vv.scale > KEYBOARD_MIN_PX;

/**
 * iOS overlays the keyboard on the layout viewport: WebKit ignores `interactive-widget`, `dvh` keeps
 * its height, and focus scrolls the whole document. While a keyboard is open this pins
 * `--vv-height` and `--vv-top` on <html> to the visible part, and sets `data-keyboard`, so a screen
 * can size itself to what is visible and drop clearance for chrome the keyboard hides. With no
 * keyboard (or Android Chrome, whose layout viewport resizes) it sets nothing: CSS fallbacks apply.
 */
export function useVisualViewport(): void {
  useEffect(() => {
    const vv = window.visualViewport;
    if (!vv) return;
    const root = document.documentElement;
    const clear = () => {
      root.style.removeProperty("--vv-height");
      root.style.removeProperty("--vv-top");
      delete root.dataset.keyboard;
    };
    const sync = () => {
      // Not innerHeight: WebKit shrinks that under pinch zoom and can under the keyboard, which hides the gap.
      if (!keyboardOpen(vv, root.clientHeight)) return clear();
      root.style.setProperty("--vv-height", `${vv.height}px`);
      root.style.setProperty("--vv-top", `${vv.offsetTop}px`);
      root.dataset.keyboard = "";
    };
    sync();
    vv.addEventListener("resize", sync);
    vv.addEventListener("scroll", sync);
    return () => {
      vv.removeEventListener("resize", sync);
      vv.removeEventListener("scroll", sync);
      clear();
    };
  }, []);
}
