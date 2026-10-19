import type { Http } from "@/platform/http";
import type { TokenPair, TokenStore } from "@/platform/session";

/** AuthService.kt: sign-in stores the pair; logout always ends the local session, server or not. */
export class AuthService {
  constructor(
    private http: Http,
    private store: TokenStore,
    private hooks: { beforeLogout(): Promise<void> },
  ) {}

  async signInWithGoogle(idToken: string): Promise<void> {
    const res = await this.http.fetch("/v1/auth/google", { method: "POST", body: JSON.stringify({ id_token: idToken }) });
    this.store.save((await res.json()) as TokenPair);
  }

  async logout(): Promise<void> {
    const session = this.store.snapshot();
    try {
      await this.hooks.beforeLogout();
    } catch {}
    try {
      if (session) {
        await this.http.fetch("/v1/auth/logout", {
          method: "POST",
          body: JSON.stringify({ refresh_token: session.tokens.refresh_token }),
        });
      }
    } catch {
    } finally {
      if (session) this.store.clearSession(session);
    }
  }

  async deleteAccount(): Promise<void> {
    const session = this.store.snapshot();
    await this.http.fetch("/v1/account", { method: "DELETE" });
    if (session) this.store.clearSession(session);
  }
}
