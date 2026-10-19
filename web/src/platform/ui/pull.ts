/** How far (px, after rubber-banding) the content must travel before a release refreshes. */
export const PULL_THRESHOLD = 72;

/** Rubber-band: the content follows the finger at half speed, up to 120px; a pull up moves nothing. */
export function pullOffset(deltaY: number): number {
  return deltaY <= 0 ? 0 : Math.min(deltaY * 0.5, 120);
}

export function pullTriggers(deltaY: number): boolean {
  return pullOffset(deltaY) >= PULL_THRESHOLD;
}

/**
 * Whether a touch that started at the top is a pull, decided once it has moved `slop` px. Only a
 * mostly downward move pulls; anything else is handed back before the first preventDefault,
 * because WebKit stops native scrolling for the whole touch once one pre-scroll move is cancelled.
 */
export function pullCommits(dx: number, dy: number, slop = 8): "pull" | "release" | "undecided" {
  if (Math.max(Math.abs(dx), Math.abs(dy)) < slop) return "undecided";
  return dy > 0 && dy > Math.abs(dx) ? "pull" : "release";
}
