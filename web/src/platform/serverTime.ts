/** The server's ISO-8601 stamp as epoch millis; never the client's clock (ServerTime.kt). */
export function serverTimeMillis(iso: string): number {
  const ms = Date.parse(iso);
  if (Number.isNaN(ms)) throw new RangeError(`unparseable server time: ${iso}`);
  return ms;
}
