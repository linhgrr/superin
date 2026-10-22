"use client";
import type { ReactNode } from "react";
import { AnimatePresence, motion, useIsPresent } from "motion/react";
import { fast } from "./motion";

/**
 * A row that is there while `shown` (an inline error, a row a choice brings in), growing in and
 * shrinking out (Motion.kt AnimatedRow). The exiting row keeps showing what it showed instead of
 * vanishing in one frame, and is hidden from screen readers, so a live region is not re-read.
 *
 * `className` sits inside the animated part: give the row its top gap here (`pt-3`), in a column with
 * no `gap`, so the gap opens and closes with the row rather than jumping at either end.
 */
export function AnimatedRow({ shown, children, className }: { shown: boolean; children: ReactNode; className?: string }) {
  return (
    <AnimatePresence initial={false}>
      {shown && (
        <motion.div
          key="row"
          // Clipped only while it moves, so a settled row's focus ring is not cut off.
          initial={{ opacity: 0, height: 0, overflow: "hidden" }}
          animate={{ opacity: 1, height: "auto", overflow: "hidden", transitionEnd: { overflow: "visible" } }}
          exit={{ opacity: 0, height: 0, overflow: "hidden" }}
          transition={fast}
        >
          <Held className={className}>{children}</Held>
        </motion.div>
      )}
    </AnimatePresence>
  );
}

/** AnimatePresence keeps the last children through the exit; this unspeaks them meanwhile. */
function Held({ className, children }: { className?: string; children: ReactNode }) {
  const present = useIsPresent();
  return (
    <div aria-hidden={present ? undefined : true} inert={!present} className={`${present ? "" : "pointer-events-none "}${className ?? ""}`}>
      {children}
    </div>
  );
}
