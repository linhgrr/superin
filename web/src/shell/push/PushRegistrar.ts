import type { DeviceApi } from "./deviceApi";

/**
 * PushRegistrar.kt: keeps the server's device row in step with this install's token, best effort. A failure is
 * dropped, and the next session start registers again. The web has no onNewToken: Firebase rotates the token
 * inside getToken, which every registration calls.
 */
export class PushRegistrar {
  constructor(
    private api: DeviceApi,
    private currentToken: () => Promise<string | null>,
    private giveUpMs = 5_000,
  ) {}

  registerCurrentToken(): void {
    void this.bestEffort(async () => {
      const token = await this.currentToken();
      if (token) await this.api.register(token);
    });
  }

  /**
   * Awaited by logout, before it clears the bearer this call needs. Never rejects, and gives up after `giveUpMs`:
   * a service worker that never activates must not leave the user unable to sign out.
   */
  unregisterCurrentToken(): Promise<void> {
    const work = this.bestEffort(async () => {
      const token = await this.currentToken();
      if (token) await this.api.unregister(token);
    });
    return Promise.race([work, new Promise<void>((resolve) => setTimeout(resolve, this.giveUpMs))]);
  }

  private async bestEffort(block: () => Promise<void>): Promise<void> {
    try {
      await block();
    } catch {}
  }
}
