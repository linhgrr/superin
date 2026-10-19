import { createHttp, type Http } from "@/platform/http";
import { TokenStore, idbKv } from "@/platform/session";
import { AuthService } from "./auth/authService";

export type Services = { store: TokenStore; http: Http; auth: AuthService };

let services: Promise<Services> | null = null;

export function getServices(): Promise<Services> {
  services ??= (async () => {
    const store = await TokenStore.open(idbKv);
    const http = createHttp({ baseUrl: process.env.NEXT_PUBLIC_API_BASE_URL!, store });
    const auth = new AuthService(http, store, { beforeLogout: async () => {} });
    return { store, http, auth };
  })();
  return services;
}
