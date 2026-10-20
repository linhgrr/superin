"use client";

// Inlined by Next at build (each read must stay a literal `process.env.NEXT_PUBLIC_…`). Set by the owner
// (plan 4, "Owner steps to turn push on"); until then push stays out of sight.
const FIREBASE = {
  apiKey: process.env.NEXT_PUBLIC_FIREBASE_API_KEY,
  projectId: process.env.NEXT_PUBLIC_FIREBASE_PROJECT_ID,
  messagingSenderId: process.env.NEXT_PUBLIC_FIREBASE_MESSAGING_SENDER_ID,
  appId: process.env.NEXT_PUBLIC_FIREBASE_APP_ID,
};
const VAPID_KEY = process.env.NEXT_PUBLIC_FIREBASE_VAPID_KEY;

export const pushConfigured = (): boolean =>
  [...Object.values(FIREBASE), VAPID_KEY].every((v) => typeof v === "string" && v.trim() !== "");

/** The worker pushes arrive at, built from src/shell/push/sw.ts by `npm run sw`. */
export const SW_URL = "/sw.js";

/**
 * Registers the worker at boot, push or not (Plan 5): it precaches the app shell, so the next cold open works offline.
 * Production only: `next dev` serves files a precache would pin. Registering the URL fcmToken registers too is a
 * no-op. Never `updateViaCache: "all"`: the default re-checks sw.js past the HTTP cache on every navigation.
 */
export function registerServiceWorker(production = process.env.NODE_ENV === "production"): void {
  if (!production || typeof navigator === "undefined" || !("serviceWorker" in navigator)) return;
  navigator.serviceWorker.register(SW_URL).catch((e: unknown) => console.error("service worker registration failed", e));
}

/**
 * This install's FCM registration token, or null while push is not set up or not allowed. Firebase keeps the token
 * in its own IndexedDB and rotates it inside getToken, so each call answers the current one. Firebase loads only
 * here, on first use; the worker never loads it.
 */
export async function fcmToken(): Promise<string | null> {
  if (!pushConfigured() || typeof Notification === "undefined" || Notification.permission !== "granted") return null;
  if (!("serviceWorker" in navigator)) return null;
  await navigator.serviceWorker.register(SW_URL);
  // pushManager.subscribe needs an active worker; `ready` is the registration once it has one.
  const registration = await navigator.serviceWorker.ready;
  const [{ getApps, initializeApp }, { getMessaging, getToken, isSupported }] = await Promise.all([
    import("firebase/app"),
    import("firebase/messaging"),
  ]);
  if (!(await isSupported())) return null;
  const app = getApps()[0] ?? initializeApp(FIREBASE);
  return getToken(getMessaging(app), { vapidKey: VAPID_KEY, serviceWorkerRegistration: registration });
}
