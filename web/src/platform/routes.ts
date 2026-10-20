/** Route strings, exactly Android's (AppRegistry.kt): one vocabulary for both clients. */
export const PARAMS_ARG = "params";

const toBase64Url = (bytes: Uint8Array) =>
  btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");

const fromBase64Url = (raw: string): Uint8Array => {
  const b64 = raw.replace(/-/g, "+").replace(/_/g, "/");
  return Uint8Array.from(atob(b64), (c) => c.charCodeAt(0));
};

/** Form-urlencoded, then base64url without padding: survives any number of URL decodes. */
export function encodeParams(params: Record<string, string>): string {
  return toBase64Url(new TextEncoder().encode(new URLSearchParams(params).toString()));
}

/** Reverses encodeParams. A null, blank or unreadable token is an empty map. */
export function decodeParams(raw: string | null | undefined): Record<string, string> {
  if (!raw?.trim()) return {};
  try {
    const form = new TextDecoder("utf-8", { fatal: true }).decode(fromBase64Url(raw));
    return Object.fromEntries(new URLSearchParams(form));
  } catch {
    return {};
  }
}

export function routeOf(appId: string, params: Record<string, string> = {}): string {
  const base = `apps/${appId}`;
  return Object.keys(params).length === 0 ? base : `${base}?${PARAMS_ARG}=${encodeParams(params)}`;
}

/** App id carried by one of this registry's routes, ignoring opaque params. */
export function appIdOfRoute(route: string): string | null {
  const path = route.split("?")[0];
  if (!path.startsWith("apps/")) return null;
  const id = path.slice("apps/".length);
  return id.trim() !== "" && !id.includes("/") ? id : null;
}

/**
 * Rejects a plugin set that cannot be registered unambiguously, and returns it sorted by app id so
 * the Apps list has a stable order (AppRegistry.validate).
 */
export function validateEntries<T extends { appId: string }>(entries: readonly T[]): T[] {
  const blank = entries.findIndex((e) => e.appId.trim() === "");
  if (blank !== -1) throw new Error(`AppEntry #${blank} has a blank appId`);
  const ids = entries.map((e) => e.appId);
  const duplicates = [...new Set(ids.filter((id, i) => ids.indexOf(id) !== i))].sort();
  if (duplicates.length > 0) {
    throw new Error(
      `duplicate appId(s) [${duplicates.join(", ")}] — each plugin must have a unique id; two plugins ` +
        "claiming one id would resolve to one route and one would silently win",
    );
  }
  return [...entries].sort((a, b) => (a.appId < b.appId ? -1 : a.appId > b.appId ? 1 : 0));
}
