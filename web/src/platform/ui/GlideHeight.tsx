"use client";
import { useLayoutEffect, useRef, useState, type ReactNode } from "react";
import { motion } from "motion/react";
import { fast } from "./motion";

/**
 * A one-cell grid whose height glides to its content's (AnimatedContent's size transform): a line going from one
 * row to two, or one page of a sheet cross-fading into a taller one, moves everything below it instead of snapping.
 * The cell itself resizes at once; this clipped wrapper follows it. The cell is `relative`, so an outgoing
 * `popLayout` child is positioned inside it.
 */
export function GlideHeight({ children }: { children: ReactNode }) {
  const cell = useRef<HTMLDivElement>(null);
  const [height, setHeight] = useState<number | "auto">("auto");
  useLayoutEffect(() => {
    const el = cell.current!;
    const observer = new ResizeObserver(() => setHeight(el.offsetHeight));
    observer.observe(el);
    return () => observer.disconnect();
  }, []);
  return (
    <motion.div initial={false} animate={{ height }} transition={fast} className="overflow-hidden">
      <div ref={cell} className="relative grid">
        {children}
      </div>
    </motion.div>
  );
}
