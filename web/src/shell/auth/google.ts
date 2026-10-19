const AUTH = "https://accounts.google.com/o/oauth2/v2/auth";
const KEY = "superin.oauth";

export type IdClaims = { name?: string; email?: string; given_name?: string; nonce?: string };

export function googleAuthUrl(o: { clientId: string; redirectUri: string; state: string; nonce: string }): string {
  const q = new URLSearchParams({
    client_id: o.clientId,
    redirect_uri: o.redirectUri,
    response_type: "id_token",
    scope: "openid email profile",
    state: o.state,
    nonce: o.nonce,
    prompt: "select_account",
  });
  return `${AUTH}?${q}`;
}

/**
 * Same-window redirect, not the GIS popup: an iOS home-screen app loses popups' postMessage, and a
 * static site cannot receive GIS's redirect-mode POST. Google returns the id_token in the fragment.
 */
export function startGoogleSignIn(clientId: string, storage: Storage = localStorage): void {
  const state = crypto.randomUUID();
  const nonce = crypto.randomUUID();
  storage.setItem(KEY, JSON.stringify({ state, nonce }));
  location.assign(googleAuthUrl({ clientId, redirectUri: `${location.origin}/`, state, nonce }));
}

export function decodeClaims(idToken: string): IdClaims {
  const part = idToken.split(".")[1] ?? "";
  const bytes = Uint8Array.from(atob(part.replace(/-/g, "+").replace(/_/g, "/")), (c) => c.charCodeAt(0));
  return JSON.parse(new TextDecoder().decode(bytes)) as IdClaims;
}

export function consumeGoogleRedirect(
  hash: string,
  storage: Storage = localStorage,
): { idToken: string; claims: IdClaims } | { error: "cancelled" | "failed" } | null {
  const q = new URLSearchParams(hash.replace(/^#/, ""));
  // A redirect carries state plus a token or an error; an app route like #/x?error=y is not one.
  if (!q.has("state") || (!q.has("id_token") && !q.has("error"))) return null;
  try {
    const saved = storage.getItem(KEY);
    storage.removeItem(KEY);
    const expected = saved ? (JSON.parse(saved) as { state: string; nonce: string }) : null;
    if (q.get("error") === "access_denied") return { error: "cancelled" };
    const idToken = q.get("id_token");
    if (!expected || !idToken || q.get("state") !== expected.state) return { error: "failed" };
    const claims = decodeClaims(idToken);
    return claims.nonce === expected.nonce ? { idToken, claims } : { error: "failed" };
  } catch {
    return { error: "failed" };
  }
}
