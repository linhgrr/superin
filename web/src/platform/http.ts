import createClient, { type Client } from "openapi-fetch";
import type { paths } from "@/generated/api";
import { ApiError, UNKNOWN_ERROR_CODE } from "./errors";
import type { TokenPair, TokenSnapshot, TokenStore } from "./session";

const ENTITLEMENT_CODES = new Set(["app_not_installed", "premium_required"]);
const PLUGIN_ROUTE_PREFIX = "/v1/apps/";
const REFRESH_PATH = "/v1/auth/refresh";
const NO_SESSION = -1;

export type Http = {
  api: Client<paths>;
  fetch(path: string, init?: RequestInit): Promise<Response>;
  onEntitlementRejected(fn: () => void): () => void;
};

export async function must<T>(p: Promise<{ data?: T }>): Promise<T> {
  return (await p).data as T;
}

async function toApiError(res: Response): Promise<ApiError> {
  try {
    const { error } = (await res.json()) as { error: { code: string; params?: Record<string, unknown>; request_id?: string } };
    if (typeof error?.code !== "string") throw new Error("not an envelope");
    return new ApiError(error.code, res.status, error.params ?? {}, error.request_id);
  } catch {
    return new ApiError(UNKNOWN_ERROR_CODE, res.status);
  }
}

export function createHttp(opts: {
  baseUrl: string;
  store: TokenStore;
  fetchImpl?: (req: Request) => Promise<Response>;
}): Http {
  const { baseUrl, store } = opts;
  const send = opts.fetchImpl ?? ((req: Request) => globalThis.fetch(req));
  const listeners = new Set<() => void>();
  // One refresh at a time, keyed by the pair it refreshes: a second 401 reuses its result.
  // Compared by session and pair identity, not by snapshot object: snapshot() builds a new one per call.
  let inflight: { from: TokenSnapshot; result: Promise<TokenPair | null> } | null = null;

  const currentSession = () => store.snapshot()?.sessionId ?? NO_SESSION;
  const samePair = (a: TokenSnapshot, b: TokenSnapshot) => a.sessionId === b.sessionId && a.tokens === b.tokens;

  function refresh(snapshot: TokenSnapshot): Promise<TokenPair | null> {
    if (inflight && samePair(inflight.from, snapshot)) return inflight.result;
    const result = (async () => {
      const res = await send(
        new Request(baseUrl + REFRESH_PATH, {
          method: "POST",
          headers: { "content-type": "application/json" },
          body: JSON.stringify({ refresh_token: snapshot.tokens.refresh_token }),
        }),
      );
      if (res.ok) {
        const next = (await res.json()) as TokenPair;
        return store.compareAndSet(snapshot, next) ? next : null;
      }
      // Only an authoritative 401 may end the session; a backend hiccup must not sign the user out.
      if (res.status === 401) store.compareAndSet(snapshot, null);
      return null;
    })().finally(() => {
      if (inflight?.from === snapshot) inflight = null;
    });
    inflight = { from: snapshot, result };
    return result;
  }

  async function authed(request: Request): Promise<Response> {
    const boundSession = currentSession();
    const retryCopy = request.clone();
    const withBearer = (req: Request, token: string | undefined) => {
      if (token) req.headers.set("authorization", `Bearer ${token}`);
      return req;
    };

    const sentToken = store.load()?.access_token;
    let res = await send(withBearer(request, sentToken));
    if (res.status === 401 && !new URL(request.url).pathname.endsWith(REFRESH_PATH)) {
      const snapshot = store.snapshot();
      // The failing request belongs to an account no longer signed in: never spend the new one's refresh token.
      if (snapshot && snapshot.sessionId === boundSession) {
        // Another request already refreshed this session while this one was in flight: just use its token.
        const next = snapshot.tokens.access_token !== sentToken ? snapshot.tokens : await refresh(snapshot);
        if (next) {
          if (currentSession() !== boundSession) throw new ApiError("invalid_token", 401);
          res = await send(withBearer(retryCopy, next.access_token));
        }
      } else if (currentSession() !== boundSession) {
        throw new ApiError("invalid_token", 401);
      }
    }
    if (!res.ok) {
      const error = await toApiError(res);
      if (new URL(request.url).pathname.startsWith(PLUGIN_ROUTE_PREFIX) && ENTITLEMENT_CODES.has(error.code)) {
        listeners.forEach((fn) => fn());
      }
      throw error;
    }
    return res;
  }

  return {
    api: createClient<paths>({ baseUrl, fetch: authed }),
    fetch: (path, init) =>
      authed(new Request(baseUrl + path, { ...init, headers: { "content-type": "application/json", ...init?.headers } })),
    onEntitlementRejected(fn) {
      listeners.add(fn);
      return () => listeners.delete(fn);
    },
  };
}
