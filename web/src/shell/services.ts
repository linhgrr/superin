import { createHttp, type Http } from "@/platform/http";
import { TokenStore, idbKv } from "@/platform/session";
import { clearSnapshots } from "@/platform/snapshots";
import { createActivityApi } from "./activity/activityApi";
import { ActivityController } from "./activity/ActivityController";
import { AuthService } from "./auth/authService";
import { clearIdentity } from "./auth/identity";
import { createBillingApi } from "./billing/billingApi";
import { EntitlementController } from "./billing/EntitlementController";
import { createChatApi } from "./chat/chatApi";
import { ChatController } from "./chat/ChatController";
import { loadLanguage, localesFor } from "./profile/language";
import { ProfileController } from "./profile/ProfileController";
import { createDeviceApi } from "./push/deviceApi";
import { fcmToken } from "./push/fcm";
import { Push } from "./push/push";
import { PushRegistrar } from "./push/PushRegistrar";
import { NotificationsController } from "./store/NotificationsController";
import { createNotificationApi, createStoreApi } from "./store/storeApi";
import { StoreController } from "./store/StoreController";

export type Services = {
  store: TokenStore;
  http: Http;
  auth: AuthService;
  chat: ChatController;
  storeApps: StoreController;
  notifications: NotificationsController;
  activity: ActivityController;
  entitlement: EntitlementController;
  profile: ProfileController;
  push: Push;
};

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

/**
 * onSessionEnd's twin, signed out to signed in, and once straight away when the store is already signed in
 * (MainActivity's `LaunchedEffect(signedIn)` runs on its first composition too). A refresh is not a start.
 */
export function onSessionStart(store: TokenStore, fn: () => void): () => void {
  let signedIn = store.isSignedIn();
  if (signedIn) fn();
  return store.subscribe(() => {
    const was = signedIn;
    signedIn = store.isSignedIn();
    if (!was && signedIn) fn();
  });
}

type Parts = Omit<Services, "http" | "auth" | "push">;

/**
 * MainActivity's wiring between the shell-scoped controllers: no controller reaches into another, so
 * every arrow between them lives here. Returns what undoes it.
 */
export function wireServices({ store, chat, storeApps, notifications, activity, entitlement, profile }: Parts): () => void {
  // One source for "may this premium app open": the plan last read. Every My apps tile and chat card
  // follows it the moment it moves, pushed only when it changes (Kotlin's distinctUntilChanged,
  // which also hands the first value over).
  let premium = entitlement.getState()?.premium_active ?? null;
  storeApps.premiumChanged(premium);
  // The allowance Chat and Profile show is only as fresh as the last plan read, and a turn is what
  // spends it: re-read once a turn settles, and when a refusal says it is gone. Each state is compared
  // with the one before it, so subscribing fires nothing.
  let lastChat = chat.getState();
  // True only through onSessionStart's own call for a page opened signed in.
  let opening = true;
  const offs = [
    entitlement.subscribe(() => {
      const next = entitlement.getState()?.premium_active ?? null;
      if (next === premium) return;
      premium = next;
      storeApps.premiumChanged(next);
    }),
    // A catalogue load or an install: a fresher server answer than the plan the tiles follow.
    storeApps.onPlanStale(() => entitlement.refresh()),
    chat.subscribe(() => {
      const last = lastChat;
      const now = (lastChat = chat.getState());
      const settled = last.streaming && !now.streaming;
      const refused = !last.quotaExhausted && now.quotaExhausted;
      // Not after the session end: chat.signOut settles a cut-off turn before entitlement.signOut runs.
      if ((settled || refused) && store.isSignedIn()) entitlement.refresh();
    }),
    // One place for every session end: logout, account deletion, or a refresh the server refused.
    onSessionEnd(store, () => {
      chat.signOut();
      storeApps.signOut();
      notifications.signOut();
      activity.signOut();
      entitlement.signOut();
      profile.signOut();
      // The last user's name and email go here too, not at the sign-out button.
      clearIdentity();
      // And every offline copy: the next account must never see this one's data (Plan 5).
      void clearSnapshots();
    }),
    onSessionStart(store, () => {
      // A fresh sign-in, not this page opening signed in, clears too: a sign-out killed before its clear finished
      // must not hand the next account the last one's copies. Called before any of the session's loads starts, and
      // IndexedDB runs one store's transactions in the order they were opened, so no read of theirs sees the old copies.
      if (!opening) void clearSnapshots();
      entitlement.signIn();
    }),
  ];
  opening = false;
  return () => offs.forEach((off) => off());
}

let services: Promise<Services> | null = null;

export function getServices(): Promise<Services> {
  services ??= (async () => {
    const store = await TokenStore.open(idbKv);
    const http = createHttp({ baseUrl: process.env.NEXT_PUBLIC_API_BASE_URL!, store });
    // The app language's tag, the one the server writes proactive pushes in (Android: Locale.getDefault()).
    const deviceLocale = () => localesFor(loadLanguage(), navigator.languages)[0] ?? navigator.language;
    const registrar = new PushRegistrar(createDeviceApi(http, deviceLocale), fcmToken);
    const push = new Push({ registrar });
    // Logout unregisters this device first, while the bearer that call needs is still there.
    const auth = new AuthService(http, store, { beforeLogout: () => registrar.unregisterCurrentToken() });
    const parts: Parts = {
      store,
      chat: new ChatController(createChatApi(http)),
      storeApps: new StoreController(createStoreApi(http), http.onEntitlementRejected, () => push.ask()),
      notifications: new NotificationsController(createNotificationApi(http), () => push.ask()),
      activity: new ActivityController(createActivityApi(http)),
      entitlement: new EntitlementController(createBillingApi(http)),
      profile: new ProfileController(() => auth.deleteAccount()),
    };
    wireServices(parts);
    // Every sign-in, and every launch already signed in, registers again: the token may have rotated.
    onSessionStart(store, () => push.sessionStarted());
    return { ...parts, http, auth, push };
  })();
  return services;
}
