"use client";
import type { AriaRole, ReactNode, Ref } from "react";
import { motion, useIsPresent } from "motion/react";
import { fadeMotion } from "./motion";

/**
 * One keyed child of `<AnimatePresence mode="popLayout">` that only fades: a value cross-fading into the next
 * (a month label, a count, a spinner into its content). The outgoing one stays on screen while it fades but is
 * hidden from screen readers, so the old and the new are never spoken together; `presentProps` (a heading role,
 * a live region) apply only while it is the current one. `ref` is popLayout's, which measures the outgoing
 * child to pop it out of the flow.
 */
export function FadeSwap({ presentProps, className, children, ref }: {
  presentProps?: { role?: AriaRole; "aria-level"?: number; "aria-live"?: "polite" };
  className?: string;
  children: ReactNode;
  ref?: Ref<HTMLDivElement>;
}) {
  const present = useIsPresent();
  return (
    <motion.div ref={ref} {...fadeMotion} {...(present ? presentProps : { "aria-hidden": true, inert: true })}
      className={present ? className : `pointer-events-none ${className ?? ""}`}
    >
      {children}
    </motion.div>
  );
}
