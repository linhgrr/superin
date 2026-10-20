import { useRef } from "react";

/** Scrolls `el` into view, animated so the move is legible (animateScrollToItem), unless the user asked for less motion. */
export function reveal(el: Element, block: ScrollLogicalPosition): void {
  const reduce = matchMedia("(prefers-reduced-motion: reduce)").matches;
  el.scrollIntoView({ block, behavior: reduce ? "auto" : "smooth" });
}

/**
 * A ref callback that reveals the first element it is handed, then never again while the calling component lives:
 * a row that remounts later (a filter round trip, a reload) does not pull the list back to it.
 */
export function useRevealOnce(block: ScrollLogicalPosition): (el: Element | null) => void {
  const done = useRef(false);
  return (el) => {
    if (!el || done.current) return;
    done.current = true;
    reveal(el, block);
  };
}
