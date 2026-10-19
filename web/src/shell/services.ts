import { createHttp, type Http } from "@/platform/http";
import { TokenStore, idbKv } from "@/platform/session";
import { AuthService } from "./auth/authService";
import { clearIdentity } from "./auth/identity";
import { createChatApi } from "./chat/chatApi";
import { ChatController } from "./chat/ChatController";

export type Services = { store: TokenStore; http: Http; auth: AuthService; chat: ChatController };

/**
 * Calls `fn` each time the store goes from signed in to signed out, however the session ended:
 * logout, deleteAccount, or a refresh the server refused. A refresh also notifies; it is not an end.
 */
export function onSessionEnd(store: TokenStore, fn: () => void): () => void {
  let signedIn = store.isSignedIn();
  return store.subscribe(() => {
    const was = signedIn;
    signedIn = store.isSignedIn();
    if (was && !signedIn) fn();
  });
}

let services: Promise<Services> | null = null;

export function getServices(): Promise<Services> {
  services ??= (async () => {
    const store = await TokenStore.open(idbKv);
    const http = createHttp({ baseUrl: process.env.NEXT_PUBLIC_API_BASE_URL!, store });
    const chat = new ChatController(createChatApi(http));
    // One place for every session end, as MainActivity's LaunchedEffect(signedIn) is on Android.
    onSessionEnd(store, () => {
      chat.signOut();
      clearIdentity();
    });
    const auth = new AuthService(http, store, { beforeLogout: async () => {} });
    return { store, http, auth, chat };
  })();
  return services;
}
