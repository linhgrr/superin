/** How far (px, after rubber-banding) the content must travel before a release refreshes. */
export const PULL_THRESHOLD = 72;

/** Rubber-band: the content follows the finger at half speed, up to 120px; a pull up moves nothing. */
export function pullOffset(deltaY: number): number {
  return deltaY <= 0 ? 0 : Math.min(deltaY * 0.5, 120);
}

export function pullTriggers(deltaY: number): boolean {
  return pullOffset(deltaY) >= PULL_THRESHOLD;
}
