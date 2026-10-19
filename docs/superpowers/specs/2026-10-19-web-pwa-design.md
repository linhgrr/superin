# Web PWA Client — Design

**Status:** approved section by section in chat by the owner on 2026-10-19.

**Goal:** the owner uses Superin on their own iPhone as a home-screen PWA, hosted on
Vercel. It is a second client written in React/Next.js, beside the Android app, and talks
to the same production server. The owner accepted maintaining two clients. Compose
Multiplatform (wasm) was considered and rejected in favour of native DOM, for iOS feel and
text input.

**Binding decisions**

1. **Personal use only.** The owner is the only intended user. There is no purchase flow on
   the web. Premium comes from the existing account entitlement (bought on Android), and
   the Billing screen only shows status from `GET /v1/billing/entitlement`. There is no
   public launch, no store listing and no onboarding beyond what Android already has.
2. **Feature parity with Android**, except purchase. That covers Google sign-in, Chat
   (SSE, tool trace, cards, app suggestions, copy, report), Store, My apps, Profile,
   Activity, the 7 plugins (todo, notes, reminders, expenses, habits, journal, shopping),
   EN/VI and light/dark.
3. **Push notifications are in.** They use Web Push via Firebase JS, on iOS 16.4+ and only
   for the installed PWA.
4. **Offline is read-only.** Data loaded last stays viewable. Writes and chat sends are
   disabled while offline. There is no offline write queue.
5. **Voice input is out.** The iOS keyboard already has dictation.
6. **Static export, client-only.** Next.js App Router with `output: "export"`. Vercel serves
   files only, with no server functions. The browser calls the API directly.
7. **Same look as Android.** Flat-frosted tokens, Inter, Material Symbols Rounded and the
   mascot.

## 1. Architecture

```
web/                         Next.js app; Vercel Root Directory = web/
  src/generated/             written by tools/codegen/generate.py, committed, never hand-edited
    api.d.ts                   openapi-typescript over build/codegen/openapi.json
    strings/{en,vi}.json       every values*/strings.xml (shell, sdk, 7 plugins), keys unchanged, plurals included
  src/platform/              the :platform-sdk counterpart
    http.ts                    openapi-fetch + bearer; refresh on 401; requests bound to the session that sent them
    session.ts                 TokenStore in IndexedDB; sign-in, sign-out
    errors.ts                  PLATFORM_ERROR_CODES -> string, like toUserMessage(pluginMessages)
    i18n.ts                    t(key, args), plural(key, n); vi when navigator.language starts with "vi", else en
    theme/                     tokens (Tailwind v4 @theme) ported from Color/Type/Shape/Spacing/Motion.kt
    ui/                        Mascot, ScreenContent, cards, sheets, CapsuleTabBar, icons
    AppEntry.ts                plugin interface: id, titleKey, icon, accent, toolLabel, notification, ChatCard, Content
  src/shell/                 the :app counterpart: auth/ chat/ store/ apps/ profile/ activity/ billing/
  src/apps/<id>/             one folder per plugin: Entry, Screen(s), query hooks
  public/                    manifest.webmanifest, icons, Inter, Material Symbols SVGs, mascot
```

**Server changes**, the only two:
- Add the Vercel origin to prod `cors_origins`.
- In `server/push.py` `_send_payload`, add `webpush.headers` (`Urgency`, `TTL`; `Urgency:
  high` when `high_priority`), with a test. Android payloads are unchanged.

**Isolation:** `web/src/apps/<id>` may import `web/src/platform` and third-party packages
only. It may not import `shell/` or another plugin. `tools/lint/check_isolation.py` is
extended to enforce this.

**Routing:** a single client-side catch-all route, because a static export has no dynamic
routes. Route strings are Android's: `chat`, `store`, `apps`, `profile`, `activity`,
`apps/<id>?params=<base64url(form-urlencoded map)>`. Encode and decode match
`PluginDestinations.kt` byte for byte. A chat card opens its plugin the way `routeForCard`
does, and only for plugins bundled in the web build.

## 2. Data, auth and chat

- **Auth:**
  - Google Identity Services gives an ID token for the existing Web client ID
    (`497645582952-2aes…`). That is already the server's `google_client_id`, so the
    audience matches.
  - Sign-in posts `POST /v1/auth/google` with an `X-Device-Id` from IndexedDB.
  - The client stores the `TokenPair`.
  - On a 401 it posts `/v1/auth/refresh` once and retries. Only a 401 from refresh clears
    the session. A retry is refused if the session changed meanwhile.
  - Logout unregisters the push device, then posts `/v1/auth/logout`.
- **Data:**
  - TanStack Query for every GET, typed through `openapi-fetch` and `api.d.ts`.
  - Mutations invalidate their queries.
  - `app_not_installed` or `premium_required` from a plugin route reloads the store
    catalogue, like `entitlementRejected`.
- **Chat:**
  - `fetch` POST `/v1/chat` and read the body stream line by line, parsing `data:` lines
    into the flat `ChatEvent`. `EventSource` cannot POST or send a bearer token.
  - Exactly one `done` or `error` ends a turn. A stream ending without one is a failure.
    Unknown `type`s are ignored.
  - A retry resends the same `client_message_id`.
  - The request carries `timezone` (`Intl`) and `clock` (`12h` or `24h` from
    `Intl.DateTimeFormat().resolvedOptions().hourCycle`).
  - History comes from `/v1/conversations` and its `/messages`.

## 3. UI

- **Screens:**
  - The Intro and Sign-in gates, then the First-apps gate.
  - The `CapsuleTabBar` with Chat, Store, My apps and Profile.
  - Activity, the Billing status screen, the chat-history, apps and report sheets, and the
    7 plugin screens.
- **Styling:**
  - Tailwind v4. The tokens are ported once, by hand, from `platform/android/sdk/.../ui/theme/*.kt`
    and the approved mock CSS (`.superpowers/screens/glass-lite/chat.tpl.html`).
  - Light/dark follows `prefers-color-scheme` plus the Profile override, like
    `AppearanceStore`.
  - No raw colours and no ad-hoc gap values in screens.
- **Assets:** `tools/assets/fetch_design_assets.py` also writes Inter and the
  Material Symbols Rounded SVGs into `web/public/`, from the same sources and licences.
- **Motion:** every state change animates, per the owner's rule.
  - `motion` (`AnimatePresence`, `layout`) for content swaps and list items.
  - `vaul` for bottom sheets, with drag to dismiss.
  - `prefers-reduced-motion` turns animation off.
- **iOS:**
  - `viewport-fit=cover` with safe-area insets, and `display: standalone`.
  - Inputs use font-size ≥16px, so iOS does not zoom.
  - Apple touch icons and a splash screen.
- **Chat rendering:** `react-markdown`. Each plugin provides its `ChatCard`, with a default
  card for the rest.

## 4. PWA: push and offline

- **Push:**
  - Profile has an "Enable notifications" button. iOS grants permission only from a user
    gesture, and only in the installed PWA.
  - Firebase JS `getToken` (VAPID) → `POST /v1/devices {fcm_token, platform: "web",
    locale, timezone}`.
  - The service worker receives the data-only message and builds the text through the
    plugin's `notification(data)` and the generated strings. For `agent_message` it uses
    `title`/`body`.
  - **Every push shows a notification**, with a generic fallback for unknown types. iOS
    revokes push for silent ones.
  - A click opens the plugin route.
- **Offline:**
  - Serwist precaches the app shell.
  - The TanStack Query cache persists to IndexedDB with a 7-day max age.
  - When offline (`onlineManager`), mutation controls and chat send are disabled with a
    "needs a connection" note. Cached data still renders.
- **Security:** a strict CSP whose `connect-src` allows only the API, Google and Firebase.
  Tokens live in IndexedDB, which is an accepted risk for a personal client.

## 5. Testing, CI and deploy

- **Vitest** for logic:
  - Refresh and session binding.
  - The SSE parser: truncated stream, unknown type, `done`/`error`.
  - `params` base64url round-trip against fixtures produced from the Kotlin encoder.
  - Strings codegen, including plurals and VI.
  - Notification building for each plugin type and the fallback.
- **Gates:** `tsc --noEmit`, `next build`, `eslint`, and `vitest run`.
- **CI:** a new `web` job in `ci.yml`. The codegen drift gate also covers
  `web/src/generated`.
- **UI checks:** manual, in the Browser pane at iPhone viewport. The owner signs off on
  the device.
- **Deploy:**
  - Vercel Git integration, Root Directory `web/`. Pushing master deploys it.
  - Env: `NEXT_PUBLIC_API_BASE_URL`, `NEXT_PUBLIC_GOOGLE_CLIENT_ID` and
    `NEXT_PUBLIC_FIREBASE_*` (including the VAPID key).
- **Owner's one-time steps:**
  - Create the Vercel project linked to the repo.
  - Add the Vercel origin to the Web client ID's Authorized JavaScript origins in GCP.
  - Register a Firebase Web app and create its Web Push (VAPID) key.
  - Add the origin to prod `cors_origins`.

## 6. Phases

1. Skeleton, codegen, auth, http, tab shell, deployed to Vercel, and **sign-in checked on
   the iPhone**.
2. Chat.
3. Store, My apps, Profile, Activity and Billing status.
4. The 7 plugins, each with its screen, ChatCard, toolLabel and notification.
5. Push, including the server `webpush` headers.
6. Offline read-only, then polish.

## Out of scope

- Web purchase.
- Voice input.
- Offline writes.
- A public launch.
- A native iOS app.
- Sharing UI code with Android.
