/** Shared ease-out for tap feedback and changes of position. */
export const fast = { duration: 0.16, ease: [0.22, 1, 0.36, 1] } as const;
export const medium = { ...fast, duration: 0.32 } as const;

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
