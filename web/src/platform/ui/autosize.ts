"use client";
import { useLayoutEffect, type RefObject } from "react";

/**
 * Grows a textarea with its text, before paint: its `rows` stay the floor (the "auto" height), and a
 * CSS max-height, when given, the ceiling past which it scrolls inside. `field-sizing` would do this
 * in CSS, but only from iOS 18.
 */
export function useAutosize(ref: RefObject<HTMLTextAreaElement | null>, value: string): void {
  useLayoutEffect(() => {
    const el = ref.current;
    if (!el) return;
    el.style.height = "auto";
    el.style.height = `${el.scrollHeight}px`;
  }, [ref, value]);
}
