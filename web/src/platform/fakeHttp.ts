// Tests only: an Http signed in as "u" over an in-memory session, answering through a handler.
import { onTestFinished, vi } from "vitest";
import { createHttp, type Http } from "./http";
import { setSnapshotTable } from "./snapshots";
import { TokenStore, type Kv } from "./session";

export const memKv = (): Kv => {
  const m = new Map<string, unknown>();
  return { get: async (k) => m.get(k), set: async (k, v) => void m.set(k, v), del: async (k) => void m.delete(k) };
};

export const json = (status: number, body: unknown): Response =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });

export const noContent = (): Response => new Response(null, { status: 204 });

/** The server's error body. */
export const envelope = (code: string, status = 400): Response =>
  json(status, { error: { code, params: {}, request_id: "r" } });

/** Every request is recorded in `seen` (a clone, so its body stays readable) before `handler` answers it. */
export async function fakeHttp(
  handler: (req: Request) => Response | Promise<Response>,
): Promise<{ http: Http; seen: Request[] }> {
  const store = await TokenStore.open(memKv());
  store.save({ access_token: "a", refresh_token: "r", user_id: "u" });
  const seen: Request[] = [];
  const http = createHttp({
    baseUrl: "https://api.test",
    store,
    fetchImpl: async (req) => {
      seen.push(req.clone());
      return handler(req);
    },
  });
  return { http, seen };
}

/** Lets every pending fetch and parse settle. */
export const flush = async (): Promise<void> => {
  for (let i = 0; i < 5; i++) await new Promise((r) => setTimeout(r, 0));
};

/** Stubs navigator.onLine (what isOnline reads) for the rest of the test. */
export function setOnline(online: boolean): void {
  vi.stubGlobal("navigator", { onLine: online });
  onTestFinished(() => void vi.unstubAllGlobals());
}

/** An in-memory snapshot table for the rest of the test (node has no IndexedDB); returns its entries. */
export function memSnapshots(): Map<string, unknown> {
  const map = new Map<string, unknown>();
  setSnapshotTable({
    get: async (k) => map.get(k),
    set: async (k, v) => void map.set(k, v),
    entries: async () => [...map.entries()],
    delMany: async (ks) => ks.forEach((k) => map.delete(String(k))),
    clear: async () => map.clear(),
  });
  onTestFinished(() => setSnapshotTable(null));
  return map;
}
