/** Motion.kt: fast for fades, medium for size and position. */
export const fast = { duration: 0.2, ease: [0.4, 0, 0.2, 1] } as const;
export const medium = { type: "spring", stiffness: 400, damping: 40 } as const;

/** Spread onto a motion.* list item (animateItem on Android). */
export const rowMotion = {
  initial: { opacity: 0 },
  animate: { opacity: 1 },
  exit: { opacity: 0 },
  layout: true,
  transition: fast,
} as const;

/** Spread onto a top-level item of a screen's list: fades in and out, and slides when one above it comes or goes. */
export const itemMotion = { ...rowMotion, layout: "position" } as const;

/** Spread onto a motion.* element that only fades in and out (AnimatedVisibility's fadeIn/fadeOut). */
export const fadeMotion = { initial: { opacity: 0 }, animate: { opacity: 1 }, exit: { opacity: 0 }, transition: fast } as const;
