import { createHttp, type Http } from "@/platform/http";
import { TokenStore, idbKv } from "@/platform/session";
import { AuthService } from "./auth/authService";
import { createChatApi } from "./chat/chatApi";
import { ChatController } from "./chat/ChatController";

export type Services = { store: TokenStore; http: Http; auth: AuthService; chat: ChatController };

let services: Promise<Services> | null = null;

export function getServices(): Promise<Services> {
  services ??= (async () => {
    const store = await TokenStore.open(idbKv);
    const http = createHttp({ baseUrl: process.env.NEXT_PUBLIC_API_BASE_URL!, store });
    const chat = new ChatController(createChatApi(http));
    const auth = new AuthService(http, store, { beforeLogout: async () => chat.signOut() });
    return { store, http, auth, chat };
  })();
  return services;
}
