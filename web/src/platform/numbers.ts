/** Kotlin's Int.MAX_VALUE. */
export const INT_MAX = 2_147_483_647;

/**
 * Kotlin's toIntOrNull (`max` = INT_MAX) or toLongOrNull (the default, capped at what a double holds exactly): an
 * optionally signed run of digits within [-max - 1, max], else null.
 */
export function intOrNull(s: string | undefined, max: number = Number.MAX_SAFE_INTEGER): number | null {
  if (s === undefined || !/^[+-]?\d+$/.test(s)) return null;
  const n = Number(s);
  return Number.isSafeInteger(n) && n >= -max - 1 && n <= max ? n : null;
}
