export type UserIdentity = { displayName?: string; email?: string; givenName?: string };
const KEY = "superin.identity";

export function saveIdentity(i: UserIdentity): void {
  try { localStorage.setItem(KEY, JSON.stringify(i)); } catch {}
}
export function loadIdentity(): UserIdentity | null {
  try { return JSON.parse(localStorage.getItem(KEY) ?? "null") as UserIdentity | null; } catch { return null; }
}
export function clearIdentity(): void {
  try { localStorage.removeItem(KEY); } catch {}
}
