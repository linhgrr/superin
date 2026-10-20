import type { DeviceApi } from "./deviceApi";

/**
 * PushRegistrar.kt: keeps the server's device row in step with this install's token, best effort. A failure is
 * dropped, and the next session start registers again. The web has no onNewToken: Firebase rotates the token
 * inside getToken, which every registration calls.
 */
export class PushRegistrar {
  /**
   * Every register not yet settled or given up: a launch or a grant registers fire-and-forget, and logout waits for
   * them.
   */
  private inflight: Promise<unknown> = Promise.resolve();

  constructor(
    private api: DeviceApi,
    private currentToken: () => Promise<string | null>,
    private giveUpMs = 5_000,
  ) {}

  registerCurrentToken(): void {
    const run = this.bestEffort(async () => {
      const token = await this.currentToken();
      if (token) await this.api.register(token);
    });
    // Capped by its own give-up: a register that never settles (a worker that never activates) must not hold up
    // every later logout for the full give-up again.
    let timer: ReturnType<typeof setTimeout> | undefined;
    const capped = Promise.race([run, new Promise<void>((resolve) => (timer = setTimeout(resolve, this.giveUpMs)))]);
    this.inflight = Promise.all([this.inflight, capped.finally(() => clearTimeout(timer))]);
  }

  /**
   * Awaited by logout, before it clears the bearer this call needs. Never rejects, and gives up after `giveUpMs`:
   * a service worker that never activates must not leave the user unable to sign out.
   */
  unregisterCurrentToken(): Promise<void> {
    // After the give-up, a late token must not unregister under the next session's bearer.
    let gaveUp = false;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const work = this.bestEffort(async () => {
      // A register still out would land after this unregister and leave the device filed under the ended session.
      await this.inflight;
      const token = await this.currentToken();
      if (token && !gaveUp) await this.api.unregister(token);
    });
    const giveUp = new Promise<void>((resolve) => {
      timer = setTimeout(() => {
        gaveUp = true;
        resolve();
      }, this.giveUpMs);
    });
    return Promise.race([work, giveUp]).finally(() => clearTimeout(timer));
  }

  private async bestEffort(block: () => Promise<void>): Promise<void> {
    try {
      await block();
    } catch {}
  }
}
