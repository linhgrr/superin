# Web PWA — Plan 4: push notifications

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** the installed iPhone Home Screen app (iOS 16.4+) receives Superin's pushes — a Todo coming due, a Reminder, an agent-composed message — as notifications worded in the app language, and a tap opens the right screen. The server adds the `webpush` delivery headers. This is the spec's phase "5. Push, including the server `webpush` headers".

**Architecture:**
- **Server (Task 1).** `FcmPush._send_payload` adds `webpush.headers` (`Urgency`, `TTL`) to the message for a device whose `platform` is `"web"` only. An Android message stays byte for byte what it was.
- **Push text (Task 2).** A React-free `platform/strings.ts` (split out of `i18n.ts`) and `shell/push/pushContent.ts`, the port of `NotificationPresenter.resolve`. That file holds `NOTIFIERS`, each bundled plugin's own `notification` builder, and a test pins that map to `BUNDLED`.
- **Service worker (Task 3).** `shell/push/sw.ts` uses the plain Push API with no Firebase. `vite build` turns it into a gitignored `public/sw.js` on every `npm run build` and `npm run dev`. The worker's testable half is `shell/push/swHandlers.ts`: one push in, exactly one notification out, and a tap that focuses or opens the app on the route.
- **Registration (Task 4).** `firebase` is used on the page only and loaded lazily. It provides `getToken` with the VAPID key, which mints the FCM registration token that `POST /v1/devices {platform: "web"}` sends. `PushRegistrar` ports Android's best-effort registrar.
- **The ask and the wiring (Task 5).** The `Push` class holds the device's push status and the one permission ask, which runs only inside a tap and only in the Home Screen app. Installing an app that notifies, switching notifications on, or tapping the Profile row asks. Every session start registers again, and logout unregisters first.
- **Profile and the shell (Task 6).** Profile gets its "notifications off" row in three web states. A notification tapped while the app is open navigates in place. The app language is mirrored to IndexedDB for the worker.
- **Ship (Task 7).** The full gate, then merge and deploy, then the owner's Firebase steps and the iPhone checklist.

**Tech Stack:**
- Next.js 16 static export, React 19, TypeScript, Tailwind v4, `motion`.
- `firebase` 12.19.0: `firebase/app` and `firebase/messaging`, on the page only.
- `vite` 8.3.4 for the service-worker bundle. It is already installed as vitest's dependency, and this plan only declares it.
- vitest in the node environment.
- FastAPI and pytest for `server/push.py`.

**Spec:** `docs/superpowers/specs/2026-10-19-web-pwa-design.md`. The parts this plan covers:
- §4 "PWA: push and offline", the push half;
- §1 "Server changes", the `webpush` headers;
- §5, the env and the owner's one-time steps.

**Later plans:** Plan 5 covers offline read-only and polish. It brings Serwist, whose worker must keep this plan's handlers: either it imports `src/shell/push/swHandlers.ts` and registers the same four listeners, or it bundles `src/shell/push/sw.ts` as one of its entries. `public/sw.js` stays the one worker at scope `/`.

## Global Constraints

Everything in Plans 1–3's Global Constraints still binds. The lines that matter here are copied below; push-specific lines are new.

- **Location and tooling.**
  - Everything web lives in `web/`, and the package manager is **npm**.
  - It is a static export only: no route handlers, server actions, middleware or `next/image` optimisation.
  - **Dependencies:** exactly two `package.json` changes in this plan:
    - `firebase@12.19.0`, a dependency (Task 4);
    - `vite@8.3.4`, a devDependency (Task 3). That is the version `package-lock.json` already holds as vitest's dependency, so the lockfile gains a root entry and nothing is downloaded.

    Nothing else is added.
- **Generated files.** `web/src/generated/**` is written only by `uv run python tools/codegen/generate.py` and never hand-edited.
  - Every user-visible string comes from `src/generated/strings/{en,vi}.json` through `t()` or `plural()`. Components contain no literal user-facing text.
  - Those JSON files are built only from Android's `values{,-vi}/strings.xml`.
  - This plan adds exactly two keys, `settings_notifications_install_body` and `settings_notifications_blocked_body`, to `app/src/main/res/values{,-vi}/strings.xml` in Task 6, then runs codegen. Any other missing key: stop and report.
- **Theme.**
  - Colours come only from the theme tokens in `src/app/globals.css`.
  - Gaps use only Tailwind steps 1, 2, 3, 4, 5, 6 and 8.
  - No raw hex.
- **Motion.** Every UI state change animates (owner rule).
  - List rows use `rowMotion` from `@/platform/ui/motion`.
  - `prefers-reduced-motion` is honoured through the root `MotionConfig reducedMotion="user"`.
- **Route/Screen split** (AGENTS.md).
  - A `…Screen` is a pure function of its props.
  - Only a `…Route` touches a controller, a service, `navigate` or browser storage.
- **Isolation** (`tools/lint/check_isolation.py`).
  - `platform/` imports neither `shell/` nor `apps/`.
  - Push code lives in `web/src/shell/push/`. Android's `push/` package is in `:app`, and the shell may import plugins' pure logic files.
- **Push rules.**
  - **iOS 16.4+ APIs only**, and nothing newer:
    - `Notification.requestPermission()` in its promise form, `Notification.permission`;
    - `navigator.serviceWorker.register`, `.ready` and `.startMessages()`, and `PushManager` (through Firebase);
    - in the worker: `registration.showNotification(title, { body, data })`, `clients.matchAll`, `clients.openWindow`, `WindowClient.focus`, `Client.postMessage`, `clients.claim` and `skipWaiting`.
    - Never notification `actions`, `image`, `requireInteraction`, `silent`, `renotify` or `vibrate` (iOS ignores or rejects them).
    - Never `AbortSignal.any` or `AbortSignal.timeout` (iOS 17.4+).
  - **Every push shows exactly one notification**, with the generic fallback for anything unknown or unreadable. iOS revokes the push subscription of a site whose pushes show nothing.
  - **The permission is asked only from a user gesture**, synchronously inside the tap handler before any `await`, and only in the installed Home Screen app (`display-mode: standalone` or `navigator.standalone`).
  - **With the `NEXT_PUBLIC_FIREBASE_*` env absent, everything ships inert**:
    - no notifications row in Profile, and no ask;
    - no service worker is registered, and Firebase is never loaded;
    - no console error.
  - **`firebase` is imported only by `web/src/shell/push/fcm.ts`, only through dynamic `import()`, and never from the service worker.**
  - **The service-worker bundle is React-free.** `src/shell/push/sw.ts` and everything it imports touch no React, no `document`/`window` and no `process.env`.
- **Tests.**
  - vitest runs in the node environment, on `.test.ts` files only.
  - A Kotlin test whose subject is logic is ported **by name**: same title, as `test("…")`, asserting what the Kotlin asserts.
  - A Compose UI test is ported as a report checklist: each title, plus the file and line that implements it.
  - A test that cannot apply on the web is listed in the report with the reason.
- **Visual checks.**
  - A UI task adds a scratch route `web/src/app/scratch/page.tsx` and checks it in the Browser pane at **375×812, light and dark**.
  - Screenshots go to `.superpowers/screens/web-pwa/p4-t<N>-*.png`.
  - Delete the scratch route before the commit.
  - Use either `preview_start name=web`, which is `.claude/launch.json`'s `npm --prefix web run dev` on port 3000, or a background `cd web && npm run dev -- -p 3100`. Each step below says 3100; with `preview_start`, read 3000. Stop the server afterwards.
  - Never attempt a Google sign-in.
- **Commits and gates.**
  - Commits are conventional and end with the trailer `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. Every commit command below passes it as a second `-m`.
  - **Stage explicit paths only.** Never stage `app-marketing-context.md`, `.claude/` or `.superpowers/`.
  - Web: from `web/`, before every commit that touches it, run `npm run typecheck && npm run lint && npm test && npm run build`.
  - Python, from the repo root:
    - `uv run ruff check && uv run ruff format --check`;
    - pytest against a **private** Mongo: start `docker run -d --rm --name superin-gate-mongo -p 27019:27017 mongo:7`, prefix the run with `SUPERIN_MONGODB_URI=mongodb://localhost:27019`, and `docker stop superin-gate-mongo` afterwards. Never use a shared `:27017`.
  - Gradle runs only through `bash /c/dev/gradle-locked.sh <tasks>`, which takes the machine-wide lock and sets JDK 21.
  - **Local traps on this machine:**
    - `uv` is not on the Bash PATH. If `uv` is not found, run `~/.local/bin/uv.exe run …` in its place.
    - No emulator may be running during a `gradle-locked.sh` run, or the machine runs out of RAM and the task is killed.
    - A full `pytest -v` takes about 21 minutes.
- **Ports are line for line.** Where a task names a Kotlin source, every rule in its KDoc applies, and the task's summary does not replace reading the file:
  - `app/src/main/kotlin/com/superin/app/push/{NotificationPresenter,PushRegistrar,DeviceApi}.kt`;
  - `app/src/main/kotlin/com/superin/app/{NotificationPermission,ProfileScreen,MainActivity}.kt`.
- **Branch:**
  - `feat/web-pwa-plan4`, cut from master, where Plan 3 is merged at `377c3d2a` (every name this plan consumes was checked against it), before Task 1: `git checkout master && git pull --ff-only && git checkout -b feat/web-pwa-plan4`.
  - Implementers commit there and never push. The controller merges at Task 7.

**Deliberate deviations from Android, each narrower:**
- **The ask happens at the tap, not after the install lands.**
  - Android asks once `installed` fires, and when a notification switch goes on.
  - iOS shows the dialog only inside a user gesture, so the web asks inside these taps:
    - the Install tap of an app whose catalogue row has `notifications: true`;
    - the switch turning on;
    - First apps' Start;
    - Profile's row.
  - A failed install has therefore already asked. The dialog is the OS's, and it stays harmless.
- **First apps hands over at once.**
  - Android waits for the dialog's answer, because tearing the gate down would cancel its permission launcher.
  - On the web, the ask lives in the `Push` singleton and survives the gate unmounting, and the iOS dialog is system-modal.
  - The three `FirstAppsScreenTest` notification titles are therefore listed as not ported (Task 5).
- **Profile's row has three states, where Android has one:**
  - `off`: tap to ask, Android's own row and words;
  - `blocked`: the web cannot open Settings, so the row says where to go and is not tappable;
  - `needsInstall`: a browser tab has no Web Push on iOS, so the row explains Add to Home Screen.
- **An unreadable payload, a missing language or a builder that throws still shows the fallback.** Android's `runCatching` shows nothing there, and iOS would revoke the subscription for it.
- **The device registers with `platform: "web"` sent explicitly.** Android omits it because the server defaults to `"android"`.
- **There is no `onNewToken`.** Firebase JS rotates the token inside `getToken`, and every session start calls it.
  - The web registers again only at page load or sign-in (`onSessionStart`) and after a grant.
  - Two cases wait for the next cold open:
    - a `pushsubscriptionchange`, which is rare on iOS, and which `getToken` heals on its next call;
    - iOS Settings' "Allow Notifications" going off then on, which may have dropped the subscription.
  - `ponytail:` the upgrade path is one line, `onPermissionChange(() => push.sessionStarted())` in `services.ts`. It costs a `getToken` plus a `POST /v1/devices` on every return to the page.
- **Logout's unregister gives up after 5 s.** A service worker that never activates must not leave the user unable to sign out.
- **The worker reads the app language from IndexedDB** (`superin.pushLocale`, which Shell writes), because a worker cannot read `localStorage`.
- **Web pushes carry `TTL: 86400`.** Every push is time-bound (a task coming due, a reminder, a composed nudge), so one still undelivered after a day is noise. Android's FCM default stays untouched.

## Rulings made while writing this plan

1. **`firebase` on the page; the plain Push API in the worker.**
   - The server sends through FCM v1 `message.token` (`server/push.py`), which must be an FCM registration token.
   - Minting one from a Web Push subscription is the Firebase Installations plus FCM Registrations handshake that `getToken` implements: installation auth tokens, then registration and weekly rotation, on endpoints Google does not document for direct use. Hand-rolling it is a protocol re-implementation.
   - Plain VAPID Web Push would make the server send Web Push itself. That means a new Python dependency and key handling, beyond the spec's two server changes.
   - The worker needs no Firebase. FCM's web payload is JSON `{"data": {...}, "from": …, "fcmMessageId": …}`, which `event.data.json()` reads. This keeps the worker small and keeps `importScripts` from gstatic out, so the CSP keeps `script-src 'self'`.
   - Version 12.19.0 (2026-09-09), because 13.0.0 is a 13-day-old major.
2. **The worker is built by `vite build` (lib mode, iife) into a gitignored `public/sw.js`.**
   - `npm run build` and `npm run dev` run it, so Vercel and CI build it with no new step.
   - Vite 8.3.4 is already installed, so it is declared rather than added. `esbuild` is not installed.
   - A committed generated worker would need its own drift gate, and the Python codegen cannot bundle TypeScript.
   - The builders stay single-sourced: the worker imports the very `todoNotification`/`remindersNotification` functions and the same generated JSON the app uses.
3. **`NOTIFIERS` in `shell/push/pushContent.ts`, pinned to `BUNDLED` by a test.**
   - An `AppEntry` carries React components, so bundling the registry would put every screen into the worker.
   - The map holds the same function objects, and the test asserts `NOTIFIERS[id] === entry.notification` for every bundled entry, and the reverse.
4. **`platform/strings.ts` is split out of `i18n.ts`, which re-exports it.** The service worker bundles this file. Vite's lib build leaves `process.env.NODE_ENV` unreplaced, and React reads it at load, so React must stay out of this module and everything it imports.
5. **The ask is an injected callback.**
   - `StoreController` (third constructor parameter) and `NotificationsController` (second constructor parameter) take `askNotifications: () => void`, defaulting to a no-op.
   - Every Install path and every switch already ends in these two controllers. One synchronous call there covers Store, My apps, the detail sheet, chat suggestion cards and First apps, with no prop threading.
6. **`webpush` goes only on `platform == "web"` devices**, so Android messages are provably unchanged. `platform: "web"` is already accepted by the free-string `DeviceRegisterIn.platform`; Task 1 pins it with a test, and there is no model change.
7. **The two new strings live in Android's `app/src/main/res/values{,-vi}/strings.xml`** as plain `<string>` entries, under a "Web client only" comment. Web strings come only from Android resources through codegen (spec §1), so this is the only path. They need no `tools:ignore`, because `UnusedResources` is only a warning under this project's lint settings.
8. **A notification tap goes to an open window by `postMessage`, and to a closed app by `openWindow("/#/<route>")`.**
   - The open window keeps its state, and a plugin route is pushed, so Back returns where the user was.
   - A cold open relies on Plan 3 Task 4's fix, verified in `web/src/shell/router.ts`: `back()` falls to `navigate("chat", { replace: true })` when `history.state?.pushed` is missing.
9. **Deploy needs no new step.** `.github/workflows/deploy-server.yml` triggers on `server/**`, so Task 1 ships with the merge, and prod already runs `SUPERIN_FCM_ENABLED`. Vercel builds `web/` on every master push.

---

## File structure (this plan)

```
server/push.py, server/tests/test_push.py, server/tests/test_devices.py    (Task 1)

web/src/platform/
  strings.ts                 (new, Task 2) Locale, format, pickLocale, Translator, makeTranslator — React-free
  i18n.ts                    (modify, Task 2) re-exports strings.ts; keeps the React context
  notificationPermission.ts  (modify, Task 5) permissionChanged, onPermissionChange

web/src/shell/push/
  pushContent.ts (+test)     (Task 2) NOTIFIERS, pushData, pushContent, fallbackContent
  swHandlers.ts (+test)      (Task 3) PUSH_LOCALE_KEY, OPEN_MESSAGE, showPush, openRoute
  sw.ts                      (Task 3) the worker's listeners -> public/sw.js
  fcm.ts (+test)             (Task 4) pushConfigured, SW_URL, fcmToken (the only firebase import)
  deviceApi.ts (+test)       (Task 4) DeviceApi.kt
  PushRegistrar.ts (+test)   (Task 4) PushRegistrar.kt
  push.ts (+test)            (Task 5) PushStatus, pushStatus, readPushEnv, Push, usePushStatus, onNotificationOpen;
                             (Task 6) notificationsRowOf

web/sw.vite.config.mts       (Task 3)
web/package.json, package-lock.json, .gitignore, eslint.config.mjs   (Tasks 3, 4)
web/vercel.json              (Task 4) CSP connect-src += Firebase
web/src/shell/services.ts    (Task 5) Push, PushRegistrar, logout hook, session start
web/src/shell/store/StoreController.ts, NotificationsController.ts (+tests)  (Task 5) the ask
web/src/shell/store/AppDetailSheet.tsx, FirstAppsScreen.tsx          (Task 5) comments only
web/src/shell/profile/ProfileScreen.tsx, web/src/shell/Shell.tsx     (Task 6)
app/src/main/res/values{,-vi}/strings.xml, web/src/generated/strings/{en,vi}.json   (Task 6)
```

---

### Task 1: Server — Web Push headers for web devices

**Files:**
- Modify: `server/push.py` (`send_data_to_user`, `_send_payload`, one new constant)
- Test: `server/tests/test_push.py`, `server/tests/test_devices.py`

**Interfaces:**
- Consumes: `Device.platform` (`server/models.py:195`, a free `str` defaulting to `"android"`); `DeviceRegisterIn.platform` (`server/devices_routes.py`).
- Produces:
  - `FcmPush._send_payload(self, user_id: str, payload: dict[str, Any], *, high_priority: bool = False) -> None`.
  - For a device with `platform == "web"`, the posted message gains `"webpush": {"headers": {"Urgency": "high" | "normal", "TTL": "86400"}}`.
  - Every other device's message is unchanged.
  - The wire contract Task 4 relies on: `POST /v1/devices {"fcm_token", "platform": "web", "locale", "timezone"}` → 204, stored as `platform == "web"`.

- [ ] **Step 1: Write the failing tests.**

Append to `server/tests/test_push.py`:

```python
async def test_web_devices_get_webpush_headers_and_android_messages_stay_unchanged(core_db):
    await Device(user_id="user-a", fcm_token="android-token").insert()
    await Device(user_id="user-a", fcm_token="web-token", platform="web").insert()
    session = FakeSession()
    push = FcmPush("test-project", session)

    await push.send_data_to_user("user-a", {"type": "reminder", "text": "Gym"}, high_priority=True)
    await push.send_data_to_user("user-a", {"type": "todo_due", "todo_id": "42"})

    timed = {payload["message"]["token"]: payload["message"] for _url, payload in session.calls[:2]}
    normal = {payload["message"]["token"]: payload["message"] for _url, payload in session.calls[2:]}
    assert timed == {
        "android-token": {
            "token": "android-token",
            "data": {"type": "reminder", "text": "Gym"},
            "android": {"priority": "high"},
        },
        "web-token": {
            "token": "web-token",
            "data": {"type": "reminder", "text": "Gym"},
            "android": {"priority": "high"},
            "webpush": {"headers": {"Urgency": "high", "TTL": "86400"}},
        },
    }
    assert normal == {
        "android-token": {"token": "android-token", "data": {"type": "todo_due", "todo_id": "42"}},
        "web-token": {
            "token": "web-token",
            "data": {"type": "todo_due", "todo_id": "42"},
            "webpush": {"headers": {"Urgency": "normal", "TTL": "86400"}},
        },
    }
```

Append to `server/tests/test_devices.py`:

```python
async def test_a_web_client_registers_its_token_as_web(client):
    payload = {"fcm_token": "web-token", "platform": "web", "locale": "vi-VN", "timezone": "Asia/Ho_Chi_Minh"}

    response = await client.post("/v1/devices", json=payload, headers=auth_headers("user-a"))

    assert response.status_code == 204
    device = await Device.find_one(Device.fcm_token == "web-token")
    assert device is not None
    assert (device.user_id, device.platform, device.locale, device.timezone) == (
        "user-a",
        "web",
        "vi-VN",
        "Asia/Ho_Chi_Minh",
    )
```

- [ ] **Step 2: Run them; the push test fails, the devices test passes.**

```bash
docker run -d --rm --name superin-gate-mongo -p 27019:27017 mongo:7
SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest server/tests/test_push.py server/tests/test_devices.py -v
```

Expected:
- `test_web_devices_get_webpush_headers_and_android_messages_stay_unchanged` FAILS: the web message has no `webpush` key.
- `test_a_web_client_registers_its_token_as_web` PASSES already. It pins the contract the web relies on, and `platform` is a free string, so the route needs no change.

- [ ] **Step 3: Implement.**

In `server/push.py`, after `_DEAD_TOKEN_CODES`:

```python
# Web Push (the iPhone Home Screen app, reached through FCM): every push is time-bound -- a task
# coming due, a reminder, a composed nudge -- so one still undelivered after a day is noise.
_WEB_TTL_SECONDS = "86400"
```

In `send_data_to_user`, pass the flag on:

```python
        await self._send_payload(user_id, payload, high_priority=high_priority)
```

Then replace `_send_payload` with:

```python
    async def _send_payload(self, user_id: str, payload: dict[str, Any], *, high_priority: bool = False) -> None:
        try:
            devices = await Device.find(Device.user_id == user_id).to_list()
        except Exception:
            logger.exception("push_device_lookup_failed", user_id=user_id)
            return

        url = _SEND_URL.format(project_id=self._project_id)
        # Web Push's own delivery headers, the web's counterpart of Android's priority. Only a web
        # token gets them, so an Android message stays exactly what it was.
        webpush = {"headers": {"Urgency": "high" if high_priority else "normal", "TTL": _WEB_TTL_SECONDS}}

        # ponytail: sequential sync-in-threadpool is fine for low notification volume;
        # batch or async HTTP if volume grows.
        for device in devices:
            message: dict[str, Any] = {"token": device.fcm_token, **payload}
            if device.platform == "web":
                message["webpush"] = webpush
            try:
                response = await run_in_threadpool(self._session.post, url, json={"message": message})
                if response.status_code == 404 or _has_dead_token_error(response):
                    await device.delete()
                elif response.status_code >= 400:
                    logger.warning(
                        "push_send_rejected",
                        user_id=user_id,
                        status_code=response.status_code,
                    )
            except Exception:
                logger.exception("push_send_failed", user_id=user_id)
```

`send_to_user` keeps calling `_send_payload(user_id, {...})`, so its web messages get `Urgency: normal`.

- [ ] **Step 4: Run the push and device tests, then the whole suite and the linters.**

```bash
SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest server/tests/test_push.py server/tests/test_devices.py -v
SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest -v
uv run ruff check && uv run ruff format --check
docker stop superin-gate-mongo
```

Expected: all PASS, and every existing `test_push.py` assertion (Android messages) is unchanged. If `ruff format --check` reports a diff in the files you touched, run `uv run ruff format server/push.py server/tests/test_push.py server/tests/test_devices.py` and check again.

- [ ] **Step 5: Commit.**

```bash
git add server/push.py server/tests/test_push.py server/tests/test_devices.py
git commit -m "feat(server): web devices get Web Push Urgency and TTL headers; Android messages unchanged" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: Push text — React-free strings and the content builder

**Files:**
- Create: `web/src/platform/strings.ts`, `web/src/shell/push/pushContent.ts`, `web/src/shell/push/pushContent.test.ts`
- Modify: `web/src/platform/i18n.ts`

**Interfaces:**
- Consumes:
  - `AppNotification` (`@/platform/AppEntry`);
  - `routeOf(appId, params)` (`@/platform/routes`);
  - `todoNotification` (`@/apps/todo/todoLogic`) and `remindersNotification` (`@/apps/reminders/remindersLogic`);
  - `BUNDLED` (`@/shell/bundled`), in the test only.
- Produces, in `web/src/platform/strings.ts`. These are moved verbatim from `i18n.ts`, which re-exports all of them, so every existing import of `@/platform/i18n` keeps working:
  ```ts
  export type Locale = "en" | "vi";
  export function format(template: string, args: readonly (string | number)[]): string;
  export function pickLocale(langs: readonly string[]): Locale;
  export type Translator = { locale: Locale; t(key: string, ...args: (string | number)[]): string; plural(key: string, count: number, ...args: (string | number)[]): string };
  export function makeTranslator(locale: Locale): Translator;
  ```
- Produces, in `web/src/shell/push/pushContent.ts`:
  ```ts
  export type Notifier = (data: Readonly<Record<string, string>>) => AppNotification | null;
  export const NOTIFIERS: Readonly<Record<string, Notifier>>;        // { reminders: remindersNotification, todo: todoNotification }
  export type PushContent = { title: string; body: string | null; route: string | null };
  export function pushData(payload: unknown): Record<string, string>;  // FCM's {data: {...}} -> its string entries
  export const fallbackContent: (t: Translator["t"]) => PushContent;  // push_notification_fallback_title, no body, no route
  export function pushContent(data: Readonly<Record<string, string>>, t: Translator["t"],
    notifiers?: Readonly<Record<string, Notifier>>): PushContent;     // NotificationPresenter.resolve
  ```

- [ ] **Step 1: Split `i18n.ts`.**

Create `web/src/platform/strings.ts` by **moving** these from `web/src/platform/i18n.ts`, unchanged:
- the two JSON imports;
- `Locale`, `Table` and `TABLES`;
- `format`, `pickLocale`, `Translator` and `makeTranslator`.

Give the file a header comment:

```ts
// The React-free half of i18n. The service worker (shell/push/sw.ts) bundles this file; Vite's lib build leaves
// `process.env.NODE_ENV` unreplaced, and React reads it at load, so React must stay out of this module and
// everything it imports.
```

`web/src/platform/i18n.ts` keeps only the React part:

```ts
"use client";
import { createContext, createElement, useContext, type ReactNode } from "react";
import { makeTranslator, type Translator } from "./strings";

export { format, makeTranslator, pickLocale, type Locale, type Translator } from "./strings";

const I18nContext = createContext<Translator>(makeTranslator("en"));

export function I18nProvider({ value, children }: { value: Translator; children: ReactNode }) {
  return createElement(I18nContext.Provider, { value }, children);
}

export const useT = (): Translator => useContext(I18nContext);
```

Run `cd web && npm test -- src/platform/i18n.test.ts && npm run typecheck`. Expected: PASS, with no other file changed.

- [ ] **Step 2: Write the failing tests**, `web/src/shell/push/pushContent.test.ts`. The first six are ported from `app/src/test/kotlin/com/superin/app/push/PushNotificationTest.kt`.

```ts
import { expect, test } from "vitest";
import { routeOf } from "@/platform/routes";
import { makeTranslator } from "@/platform/strings";
import { BUNDLED } from "../bundled";
import { NOTIFIERS, pushContent, pushData } from "./pushContent";

const en = makeTranslator("en");
const vi = makeTranslator("vi");
const FALLBACK = { title: en.t("push_notification_fallback_title"), body: null, route: null };

// PushNotificationTest.kt
test("remote message data passes through unchanged", () => {
  const data = { type: "todo_due", todo_id: "42", title: "Buy milk" };
  expect(pushData({ data, from: "497645582952", fcmMessageId: "m1" })).toEqual(data);
});

test("todo due presentation is localized and carries the plugin route", () => {
  const data = { app_id: "todo", type: "todo_due", todo_id: "42", title: "Buy milk" };
  const n = NOTIFIERS.todo(data)!;
  expect(pushContent(data, en.t)).toEqual({
    title: en.t(n.titleKey),
    body: en.t(n.bodyKey, "Buy milk"),
    route: routeOf("todo", { taskId: "42" }),
  });
});

test("unknown notification type uses fallback content without a deep link", () => {
  expect(pushContent({ type: "future_type", title: "Ignored" }, en.t)).toEqual(FALLBACK);
});

test("missing notification type uses fallback content without a deep link", () => {
  expect(pushContent({ title: "Ignored" }, en.t)).toEqual(FALLBACK);
});

test("agent message renders verbatim title and body and opens chat", () => {
  expect(pushContent({ type: "agent_message", title: "Reminder", body: "Buy milk is due soon" }, en.t)).toEqual({
    title: "Reminder",
    body: "Buy milk is due soon",
    route: "chat",
  });
});

test("agent message with a blank title uses the fallback title", () => {
  expect(pushContent({ type: "agent_message", title: "", body: "some body" }, en.t).title).toBe(FALLBACK.title);
  expect(pushContent({ type: "agent_message", title: "  ", body: "some body" }, en.t).title).toBe(FALLBACK.title); // ifBlank
});

// Web only.
test("the fallback title is the real string, not its key", () => {
  expect(FALLBACK.title).toBe("Superin");
});

test("a reminder reads the user's own words in the app language and opens Reminders", () => {
  expect(pushContent({ app_id: "reminders", type: "reminder", text: "Đi tắm" }, vi.t)).toEqual({
    title: vi.t("reminders_push_title"),
    body: vi.t("reminders_push_body", "Đi tắm"),
    route: routeOf("reminders"),
  });
});

test("an app this build does not bundle, a push its plugin refuses, or a prototype key falls back", () => {
  expect(pushContent({ app_id: "calendar", type: "event" }, en.t)).toEqual(FALLBACK);
  expect(pushContent({ app_id: "todo", type: "todo_due" }, en.t)).toEqual(FALLBACK); // no todo_id
  expect(pushContent({ app_id: "constructor", type: "x" }, en.t)).toEqual(FALLBACK);
});

test("a payload with no data map reads as empty, and non-string values are dropped", () => {
  expect(pushData(undefined)).toEqual({});
  expect(pushData("text")).toEqual({});
  expect(pushData({ notification: { title: "x" } })).toEqual({});
  expect(pushData({ data: { type: "todo_due", n: 3, o: { a: "b" } } })).toEqual({ type: "todo_due" });
});

// The worker cannot reach AppEntry (it carries React), so NOTIFIERS is a copy. It must stay the same functions.
test("every bundled plugin's push builder is the service worker's, and nothing more", () => {
  for (const e of BUNDLED) expect(NOTIFIERS[e.appId], e.appId).toBe(e.notification);
  for (const id of Object.keys(NOTIFIERS)) expect(BUNDLED.some((e) => e.appId === id), id).toBe(true);
});
```

- [ ] **Step 3: Run it.** `cd web && npm test -- src/shell/push/pushContent.test.ts`. Expected: FAIL, because `./pushContent` cannot be resolved.

- [ ] **Step 4: Implement** `web/src/shell/push/pushContent.ts`:

```ts
import { remindersNotification } from "@/apps/reminders/remindersLogic";
import { todoNotification } from "@/apps/todo/todoLogic";
import type { AppNotification } from "@/platform/AppEntry";
import { routeOf } from "@/platform/routes";
import type { Translator } from "@/platform/strings";

export type Notifier = (data: Readonly<Record<string, string>>) => AppNotification | null;

/**
 * Each bundled plugin's push builder, by app id: what AppRegistry's entries hand NotificationPresenter, without the
 * React every AppEntry carries, so the service worker can bundle it. pushContent.test.ts pins it to BUNDLED.
 */
export const NOTIFIERS: Readonly<Record<string, Notifier>> = { reminders: remindersNotification, todo: todoNotification };

/** What one push shows (NotificationPresenter.Content). A null route opens the app where it is. */
export type PushContent = { title: string; body: string | null; route: string | null };

/**
 * The data map of an FCM web push, which arrives as `{"data": {...}, "from": …, "fcmMessageId": …}`. Anything
 * else reads as empty, and a non-string value is dropped rather than shown.
 */
export function pushData(payload: unknown): Record<string, string> {
  const data = typeof payload === "object" && payload !== null ? (payload as { data?: unknown }).data : undefined;
  if (typeof data !== "object" || data === null) return {};
  return Object.fromEntries(Object.entries(data).filter((e): e is [string, string] => typeof e[1] === "string"));
}

export const fallbackContent = (t: Translator["t"]): PushContent => ({
  title: t("push_notification_fallback_title"),
  body: null,
  route: null,
});

/** NotificationPresenter.resolve: a composed message verbatim, else the plugin's own builder, else the fallback. */
export function pushContent(
  data: Readonly<Record<string, string>>,
  t: Translator["t"],
  notifiers: Readonly<Record<string, Notifier>> = NOTIFIERS,
): PushContent {
  if (data.type === "agent_message") {
    // Already localized by the agent and shown verbatim; the composed path always opens Chat.
    return { title: data.title?.trim() ? data.title : t("push_notification_fallback_title"), body: data.body ?? null, route: "chat" };
  }
  const appId = data.app_id;
  const n = appId !== undefined && Object.hasOwn(notifiers, appId) ? notifiers[appId](data) : null;
  return appId !== undefined && n
    ? { title: t(n.titleKey), body: t(n.bodyKey, ...n.bodyArgs), route: routeOf(appId, n.params) }
    : fallbackContent(t);
}
```

- [ ] **Step 5: Run the test and the gates.** `cd web && npm test -- src/shell/push/pushContent.test.ts`, then `npm run typecheck && npm run lint && npm test && npm run build`. Expected: all PASS.

- [ ] **Step 6: Commit.**

```bash
git add web/src/platform/strings.ts web/src/platform/i18n.ts web/src/shell/push/pushContent.ts web/src/shell/push/pushContent.test.ts
git commit -m "feat(web): push text from each plugin's builder, React-free strings for the service worker" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: Service worker — handlers, listeners and its build

**Files:**
- Create: `web/src/shell/push/swHandlers.ts`, `web/src/shell/push/swHandlers.test.ts`, `web/src/shell/push/sw.ts`, `web/sw.vite.config.mts`
- Modify: `web/package.json` (scripts; `vite` devDependency), `web/package-lock.json`, `web/.gitignore`, `web/eslint.config.mjs`

**Interfaces:**
- Consumes:
  - `makeTranslator`, `pickLocale` and `Locale` (`@/platform/strings`, Task 2);
  - `pushData`, `pushContent`, `fallbackContent`, `Notifier` and `PushContent` (Task 2);
  - `get` from `idb-keyval` (already a dependency).
- Produces, in `web/src/shell/push/swHandlers.ts`, which is React-free and shared by the worker and the page:
  ```ts
  export const PUSH_LOCALE_KEY = "superin.pushLocale";   // IndexedDB (idb-keyval default store): "en" | "vi"
  export const OPEN_MESSAGE = "superin.open";
  export type OpenMessage = { type: typeof OPEN_MESSAGE; route: string };
  export type WindowLike = { focus(): Promise<unknown>; postMessage(message: OpenMessage): void };
  export type ClientsLike = {
    matchAll(options: { type: "window"; includeUncontrolled: boolean }): Promise<readonly WindowLike[]>;
    openWindow(url: string): Promise<unknown>;
  };
  export function showPush(read: () => unknown, deps: {
    locale(): Promise<Locale>;
    show(title: string, options: NotificationOptions): Promise<void>;
    notifiers?: Readonly<Record<string, Notifier>>;
  }): Promise<void>;                                       // always shows exactly one notification
  export function openRoute(route: string | null, clients: ClientsLike): Promise<void>;
  ```
- Produces `public/sw.js`, built by `npm run sw` and served at `/sw.js` with scope `/`:
  - `install` calls `skipWaiting()`, and `activate` calls `clients.claim()`;
  - `push` calls `showPush`;
  - `notificationclick` closes the notification, then calls `openRoute(notification.data.route)`.
- Produces the npm scripts:
  - `"sw": "vite build --config sw.vite.config.mts --logLevel warn"`;
  - `"dev": "npm run sw && next dev"`;
  - `"build": "npm run sw && next build"`.

- [ ] **Step 1: Write the failing tests**, `web/src/shell/push/swHandlers.test.ts`:

```ts
import { expect, test } from "vitest";
import { routeOf } from "@/platform/routes";
import { makeTranslator } from "@/platform/strings";
import { OPEN_MESSAGE, openRoute, showPush, type ClientsLike, type WindowLike } from "./swHandlers";

const en = makeTranslator("en");
const vi = makeTranslator("vi");
const FALLBACK = { title: en.t("push_notification_fallback_title"), options: { body: undefined, data: { route: null } } };

function notifications() {
  const shown: { title: string; options: NotificationOptions }[] = [];
  return { shown, show: async (title: string, options: NotificationOptions) => void shown.push({ title, options }) };
}

test("a push is worded in the app language and carries its route", async () => {
  const n = notifications();
  await showPush(() => ({ data: { app_id: "reminders", type: "reminder", text: "Đi tắm" } }), {
    locale: async () => "vi",
    show: n.show,
  });
  expect(n.shown).toEqual([
    { title: vi.t("reminders_push_title"), options: { body: vi.t("reminders_push_body", "Đi tắm"), data: { route: routeOf("reminders") } } },
  ]);
});

test("a payload that is not JSON still shows the fallback, exactly once", async () => {
  const n = notifications();
  await showPush(() => {
    throw new SyntaxError("Unexpected token");
  }, { locale: async () => "en", show: n.show });
  expect(n.shown).toEqual([FALLBACK]);
});

test("a push with no payload still shows the fallback", async () => {
  const n = notifications();
  await showPush(() => undefined, { locale: async () => "en", show: n.show });
  expect(n.shown).toEqual([FALLBACK]);
});

test("an unreadable language words the push in English rather than dropping it", async () => {
  const n = notifications();
  await showPush(() => ({ data: { type: "agent_message", title: "", body: "Hi" } }), {
    locale: async () => {
      throw new Error("IndexedDB blocked");
    },
    show: n.show,
  });
  expect(n.shown).toEqual([{ title: FALLBACK.title, options: { body: "Hi", data: { route: "chat" } } }]);
});

test("a plugin builder that throws still shows the fallback", async () => {
  const n = notifications();
  await showPush(() => ({ data: { app_id: "todo", type: "todo_due", todo_id: "1" } }), {
    locale: async () => "en",
    show: n.show,
    notifiers: {
      todo: () => {
        throw new Error("bug");
      },
    },
  });
  expect(n.shown).toEqual([FALLBACK]);
});

function clientsWith(windowCount: number) {
  const log: string[] = [];
  const windows: WindowLike[] = Array.from({ length: windowCount }, (_, i) => ({
    focus: async () => void log.push(`focus ${i}`),
    postMessage: (m) => void log.push(`post ${i} ${m.type} ${m.route}`),
  }));
  const clients: ClientsLike = {
    matchAll: async (o) => (log.push(`matchAll ${o.type} ${o.includeUncontrolled}`), windows),
    openWindow: async (url) => void log.push(`open ${url}`),
  };
  return { clients, log };
}

test("a tap with the app open focuses it and hands it the route", async () => {
  const { clients, log } = clientsWith(2);
  await openRoute("apps/todo?params=abc", clients);
  expect(log).toEqual(["matchAll window true", "focus 0", `post 0 ${OPEN_MESSAGE} apps/todo?params=abc`]);
});

test("a tap with the app closed opens it on the route", async () => {
  const { clients, log } = clientsWith(0);
  await openRoute("chat", clients);
  expect(log).toEqual(["matchAll window true", "open /#/chat"]);
});

test("a tap without a route only brings the app forward", async () => {
  const open = clientsWith(1);
  await openRoute(null, open.clients);
  expect(open.log).toEqual(["matchAll window true", "focus 0"]);
  const closed = clientsWith(0);
  await openRoute(null, closed.clients);
  expect(closed.log).toEqual(["matchAll window true", "open /"]);
});
```

- [ ] **Step 2: Run it.** `cd web && npm test -- src/shell/push/swHandlers.test.ts`. Expected: FAIL, because `./swHandlers` cannot be resolved.

- [ ] **Step 3: Implement** `web/src/shell/push/swHandlers.ts`:

```ts
// Shared by the service worker (sw.ts) and the page (Shell, push.ts): React-free, no side effects.
import { makeTranslator, type Locale } from "@/platform/strings";
import { fallbackContent, pushContent, pushData, type Notifier, type PushContent } from "./pushContent";

/** The app language, mirrored into IndexedDB by Shell: a worker cannot read localStorage. */
export const PUSH_LOCALE_KEY = "superin.pushLocale";
/** What the worker posts to an open window on a notification tap: show `route`. */
export const OPEN_MESSAGE = "superin.open";
export type OpenMessage = { type: typeof OPEN_MESSAGE; route: string };

export type WindowLike = { focus(): Promise<unknown>; postMessage(message: OpenMessage): void };
export type ClientsLike = {
  matchAll(options: { type: "window"; includeUncontrolled: boolean }): Promise<readonly WindowLike[]>;
  openWindow(url: string): Promise<unknown>;
};

/**
 * One push in, exactly one notification out, whatever arrives: iOS revokes the push subscription of a site whose
 * pushes show nothing. An unreadable payload, an unreadable language or a builder that throws ends in the fallback,
 * where Android's runCatching would show nothing.
 */
export async function showPush(
  read: () => unknown,
  deps: {
    locale(): Promise<Locale>;
    show(title: string, options: NotificationOptions): Promise<void>;
    notifiers?: Readonly<Record<string, Notifier>>;
  },
): Promise<void> {
  let data: Record<string, string> = {};
  try {
    data = pushData(read());
  } catch {}
  let locale: Locale = "en";
  try {
    locale = await deps.locale();
  } catch {}
  const { t } = makeTranslator(locale);
  let content: PushContent;
  try {
    content = pushContent(data, t, deps.notifiers);
  } catch {
    content = fallbackContent(t);
  }
  await deps.show(content.title, { body: content.body ?? undefined, data: { route: content.route } });
}

/**
 * A notification tap (NotificationPresenter's content intent). An open window is focused and told where to go, so it
 * keeps its state and Back returns where the user was; with none, the app opens on the route, and the router's Back
 * falls to Chat there. A null route only brings the app forward, as Android's intent without a deep link does.
 * ponytail: trusts openWindow's URL; if iOS opens start_url instead, stash the route in IndexedDB and consume it at boot.
 */
export async function openRoute(route: string | null, clients: ClientsLike): Promise<void> {
  const [open] = await clients.matchAll({ type: "window", includeUncontrolled: true });
  if (open) {
    await open.focus();
    if (route !== null) open.postMessage({ type: OPEN_MESSAGE, route });
    return;
  }
  await clients.openWindow(route === null ? "/" : `/#/${route}`);
}
```

- [ ] **Step 4: Run the test.** `cd web && npm test -- src/shell/push/swHandlers.test.ts`. Expected: PASS.

- [ ] **Step 5: Write the worker's listeners**, `web/src/shell/push/sw.ts`.
  - The DOM lib types `self` as a `Window`, and adding the `webworker` lib to the project conflicts with `dom`.
  - So the worker's globals are described locally, and the file declares nothing global.

```ts
// The service worker, built into public/sw.js by `npm run sw` (sw.vite.config.mts). Plain Push API, no Firebase:
// FCM delivers a web push as JSON {"data": {...}}. Everything here must stay React-free (plan 4 Global Constraints).
import { get } from "idb-keyval";
import { pickLocale, type Locale } from "@/platform/strings";
import { openRoute, PUSH_LOCALE_KEY, showPush, type ClientsLike } from "./swHandlers";

type Waitable = { waitUntil(p: Promise<unknown>): void };
type WorkerGlobal = {
  addEventListener(type: "install", fn: () => void): void;
  addEventListener(type: "activate", fn: (e: Waitable) => void): void;
  addEventListener(type: "push", fn: (e: Waitable & { data: { json(): unknown } | null }) => void): void;
  addEventListener(type: "notificationclick", fn: (e: Waitable & { notification: Notification }) => void): void;
  skipWaiting(): Promise<void>;
  clients: ClientsLike & { claim(): Promise<void> };
  registration: ServiceWorkerRegistration;
  navigator: { language: string };
};
const sw = globalThis as unknown as WorkerGlobal;

const locale = async (): Promise<Locale> => {
  const saved = await get(PUSH_LOCALE_KEY);
  return saved === "en" || saved === "vi" ? saved : pickLocale([sw.navigator.language]);
};

// A new worker takes over at once: it carries no caches yet (Plan 5), so there is nothing to keep consistent.
sw.addEventListener("install", () => void sw.skipWaiting());
sw.addEventListener("activate", (e) => e.waitUntil(sw.clients.claim()));
sw.addEventListener("push", (e) =>
  e.waitUntil(
    showPush(() => e.data?.json(), {
      locale,
      show: (title, options) => sw.registration.showNotification(title, options),
    }),
  ),
);
sw.addEventListener("notificationclick", (e) => {
  e.notification.close();
  const route = (e.notification.data as { route?: unknown } | null)?.route;
  e.waitUntil(openRoute(typeof route === "string" ? route : null, sw.clients));
});
```

- [ ] **Step 6: Add the build.**

From `web/`, declare the vite that is already installed: `npm install --save-dev vite@8.3.4`. Then check with `git diff --stat package-lock.json`: only the lockfile's root `devDependencies` gains `vite`, and no package version changes. If `npm` wants another vite version, stop and report.

Create `web/sw.vite.config.mts`:

```ts
import { fileURLToPath } from "node:url";
import { defineConfig } from "vite";

// The service worker as one classic script at public/sw.js (scope "/"), bundled from src/shell/push/sw.ts with the
// same plugin builders and generated strings the app uses. `npm run build` and `npm run dev` run this first.
export default defineConfig({
  resolve: { alias: { "@": fileURLToPath(new URL("./src", import.meta.url)) } },
  publicDir: false,
  build: {
    outDir: "public",
    emptyOutDir: false,
    target: "safari16.4",
    lib: {
      entry: fileURLToPath(new URL("./src/shell/push/sw.ts", import.meta.url)),
      formats: ["iife"],
      name: "superinSw",
      fileName: () => "sw.js",
    },
  },
});
```

In `web/package.json` `"scripts"`, add `"sw"` and change `"dev"` and `"build"`:

```json
    "sw": "vite build --config sw.vite.config.mts --logLevel warn",
    "dev": "npm run sw && next dev",
    "build": "npm run sw && next build",
```

Append to `web/.gitignore`:

```
# service worker, built from src/shell/push/sw.ts by `npm run sw`
/public/sw.js
```

In `web/eslint.config.mjs`, add `"public/sw.js",` to the `globalIgnores([...])` list, after `"next-env.d.ts",`.

- [ ] **Step 7: Build the worker and check it is a React-free classic script.**

```bash
cd web && npm run sw && node --check public/sw.js && ! grep -qE "createContext|process\.env|document\.|window\.|localStorage|firebase" public/sw.js && echo "sw clean"
```

Expected: `sw clean`, with `public/sw.js` present and `git status --short` not listing it.

- [ ] **Step 8: Check it installs in a browser.**
  - Start the dev server in the background with `cd web && npm run dev -- -p 3100`.
  - In the Browser pane, open `http://localhost:3100`, and with `javascript_tool` run:

    ```js
    const r = await navigator.serviceWorker.register("/sw.js"); await navigator.serviceWorker.ready; const out = [r.active?.state, r.scope]; await r.unregister(); out
    ```

    Expected: `["activated", "http://localhost:3100/"]`.
  - `read_console_messages` with `onlyErrors` should show nothing from `sw.js`.
  - Stop the server.

- [ ] **Step 9: Run the gates** from `web/`: `npm run typecheck && npm run lint && npm test && npm run build`. Expected: PASS, and `out/sw.js` exists after the build.

- [ ] **Step 10: Commit.**

```bash
git add web/src/shell/push/swHandlers.ts web/src/shell/push/swHandlers.test.ts web/src/shell/push/sw.ts web/sw.vite.config.mts web/package.json web/package-lock.json web/.gitignore web/eslint.config.mjs
git commit -m "feat(web): service worker shows every push in the app language and opens its route on tap" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: Device registration — Firebase token, device API, registrar, CSP

**Files:**
- Create: `web/src/shell/push/fcm.ts`, `web/src/shell/push/fcm.test.ts`, `web/src/shell/push/deviceApi.ts`, `web/src/shell/push/deviceApi.test.ts`, `web/src/shell/push/PushRegistrar.ts`, `web/src/shell/push/PushRegistrar.test.ts`
- Modify: `web/package.json`, `web/package-lock.json` (`firebase`), `web/vercel.json` (CSP)

**Interfaces:**
- Consumes:
  - `Http` (`@/platform/http`);
  - `deviceTimeZone` (`@/platform/dates`);
  - `fakeHttp`, `noContent` and `flush` (`@/platform/fakeHttp`), in tests;
  - `public/sw.js` (Task 3).
- Produces:
  ```ts
  // fcm.ts: the only file that imports firebase, and only through import()
  export const pushConfigured: () => boolean;     // all five NEXT_PUBLIC_FIREBASE_* values non-blank
  export const SW_URL = "/sw.js";
  export function fcmToken(): Promise<string | null>;  // null unless configured and permission is granted
  // deviceApi.ts: DeviceApi.kt
  export interface DeviceApi { register(fcmToken: string): Promise<void>; unregister(fcmToken: string): Promise<void> }
  export function createDeviceApi(http: Http, locale: () => string): DeviceApi;
  // PushRegistrar.ts: PushRegistrar.kt
  export class PushRegistrar {
    constructor(api: DeviceApi, currentToken: () => Promise<string | null>, giveUpMs?: number /* 5000 */);
    registerCurrentToken(): void;           // fire and forget, never rejects
    unregisterCurrentToken(): Promise<void>; // never rejects; resolves by giveUpMs at the latest
  }
  ```
- The env names, which the owner sets in Task 7:
  - `NEXT_PUBLIC_FIREBASE_API_KEY`
  - `NEXT_PUBLIC_FIREBASE_PROJECT_ID`
  - `NEXT_PUBLIC_FIREBASE_MESSAGING_SENDER_ID`
  - `NEXT_PUBLIC_FIREBASE_APP_ID`
  - `NEXT_PUBLIC_FIREBASE_VAPID_KEY`

- [ ] **Step 1: Add the dependency.** From `web/`, run `npm install firebase@12.19.0`. Check that `package.json` gains `"firebase": "^12.19.0"` and that the lockfile pins `12.19.0`.

- [ ] **Step 2: Write the failing tests.**

`web/src/shell/push/deviceApi.test.ts`, ported from `app/src/test/kotlin/com/superin/app/push/DeviceApiTest.kt`:

```ts
import { expect, test } from "vitest";
import { deviceTimeZone } from "@/platform/dates";
import { fakeHttp, noContent } from "@/platform/fakeHttp";
import { createDeviceApi } from "./deviceApi";

async function make(locale = "en-US") {
  const { http, seen } = await fakeHttp(() => noContent());
  return { api: createDeviceApi(http, () => locale), seen };
}

// DeviceApiTest.kt
test("register posts the web token", async () => {
  const { api, seen } = await make();
  await api.register("fcm-token");
  expect(seen[0].method).toBe("POST");
  expect(new URL(seen[0].url).pathname).toBe("/v1/devices");
  const body = await seen[0].json();
  expect(body.fcm_token).toBe("fcm-token");
  // Android leaves platform out because the server defaults to "android"; the web must name itself.
  expect(body.platform).toBe("web");
});

test("register sends the device locale and timezone", async () => {
  const { api, seen } = await make("vi-VN");
  await api.register("fcm-token");
  const body = await seen[0].json();
  expect(body.locale).toBe("vi-VN");
  expect(body.timezone).toBe(deviceTimeZone());
});

test("unregister posts the token", async () => {
  const { api, seen } = await make();
  await api.unregister("old-token");
  expect(seen[0].method).toBe("POST");
  expect(new URL(seen[0].url).pathname).toBe("/v1/devices/unregister");
  expect((await seen[0].json()).fcm_token).toBe("old-token");
});
```

`web/src/shell/push/PushRegistrar.test.ts`, ported from `app/src/test/kotlin/com/superin/app/push/PushRegistrarTest.kt`:

```ts
import { expect, test, vi } from "vitest";
import { flush } from "@/platform/fakeHttp";
import type { DeviceApi } from "./deviceApi";
import { PushRegistrar } from "./PushRegistrar";

class FakeDeviceApi implements DeviceApi {
  registered: string[] = [];
  unregistered: string[] = [];
  unregisterAttempts: string[] = [];
  constructor(private fail = false) {}
  async register(token: string) {
    if (this.fail) throw new Error("register failed");
    this.registered.push(token);
  }
  async unregister(token: string) {
    this.unregisterAttempts.push(token);
    if (this.fail) throw new Error("unregister failed");
    this.unregistered.push(token);
  }
}

// PushRegistrarTest.kt
test("registerCurrentToken registers the fetched token", async () => {
  const api = new FakeDeviceApi();
  new PushRegistrar(api, async () => "current-token").registerCurrentToken();
  await flush();
  expect(api.registered).toEqual(["current-token"]);
});

test("registerCurrentToken ignores a missing token", async () => {
  const api = new FakeDeviceApi();
  new PushRegistrar(api, async () => null).registerCurrentToken();
  await flush();
  expect(api.registered).toEqual([]);
});

// vitest fails the run on an unhandled rejection, so reaching the end is the assertion.
test("transport failures do not escape the app scope", async () => {
  const api = new FakeDeviceApi(true);
  const registrar = new PushRegistrar(api, async () => "token");
  registrar.registerCurrentToken();
  await registrar.unregisterCurrentToken();
  await flush();
  expect(api.unregisterAttempts).toEqual(["token"]);
});

test("logout unregistration waits for the current token and swallows failure", async () => {
  const api = new FakeDeviceApi(true);
  await new PushRegistrar(api, async () => "current-token").unregisterCurrentToken();
  expect(api.unregisterAttempts).toEqual(["current-token"]);
  expect(api.unregistered).toEqual([]);
});

// Web only.
test("a token source that throws (no service worker, Firebase refused) escapes neither path", async () => {
  const api = new FakeDeviceApi();
  const registrar = new PushRegistrar(api, async () => {
    throw new Error("messaging/permission-blocked");
  });
  registrar.registerCurrentToken();
  await registrar.unregisterCurrentToken();
  await flush();
  expect(api.registered).toEqual([]);
});

test("logout unregistration gives up after five seconds, so sign-out never hangs", async () => {
  vi.useFakeTimers();
  try {
    const api = new FakeDeviceApi();
    let done = false;
    void new PushRegistrar(api, () => new Promise<string | null>(() => {})).unregisterCurrentToken().then(() => (done = true));
    await vi.advanceTimersByTimeAsync(4_999);
    expect(done).toBe(false);
    await vi.advanceTimersByTimeAsync(1);
    expect(done).toBe(true);
    expect(api.unregisterAttempts).toEqual([]);
  } finally {
    vi.useRealTimers();
  }
});
```

These `PushRegistrarTest.kt` titles are not ported. List them in the report with these reasons:
- "register and unregister forward their tokens": there is no `onNewToken` on the web. Firebase JS rotates inside `getToken`, which every registration calls.
- "logout unregistration never swallows cancellation": JavaScript has no structured cancellation to keep.

`web/src/shell/push/fcm.test.ts`:

```ts
import { afterEach, expect, test, vi } from "vitest";

const KEYS = [
  "NEXT_PUBLIC_FIREBASE_API_KEY",
  "NEXT_PUBLIC_FIREBASE_PROJECT_ID",
  "NEXT_PUBLIC_FIREBASE_MESSAGING_SENDER_ID",
  "NEXT_PUBLIC_FIREBASE_APP_ID",
  "NEXT_PUBLIC_FIREBASE_VAPID_KEY",
];
afterEach(() => {
  vi.unstubAllEnvs();
  vi.resetModules();
});

/** fcm.ts reads its env once, at load, as Next inlines it at build. */
async function fcmWith(env: Record<string, string>) {
  for (const k of KEYS) vi.stubEnv(k, env[k] ?? "");
  vi.resetModules();
  return import("./fcm");
}

test("push stays out of sight until every Firebase value is set", async () => {
  const all = Object.fromEntries(KEYS.map((k) => [k, "x"]));
  expect((await fcmWith(all)).pushConfigured()).toBe(true);
  for (const k of KEYS) expect((await fcmWith({ ...all, [k]: " " })).pushConfigured(), k).toBe(false);
  expect((await fcmWith({})).pushConfigured()).toBe(false);
});

test("with nothing configured there is no token, and nothing is asked of the browser", async () => {
  expect(await (await fcmWith({})).fcmToken()).toBeNull();
});
```

- [ ] **Step 3: Run them.** `cd web && npm test -- src/shell/push`. Expected: the three new files FAIL on unresolved imports, and the Task 2 and 3 files PASS.

- [ ] **Step 4: Implement.**

`web/src/shell/push/deviceApi.ts`:

```ts
import { deviceTimeZone } from "@/platform/dates";
import type { Http } from "@/platform/http";

/** DeviceApi.kt: this install's FCM token, filed under the signed-in account so the server can push to it. */
export interface DeviceApi {
  register(fcmToken: string): Promise<void>;
  unregister(fcmToken: string): Promise<void>;
}

/** `locale` is the app language's tag: the server writes its composed pushes in it. */
export function createDeviceApi(http: Http, locale: () => string): DeviceApi {
  return {
    register: async (fcmToken) => {
      // Sent, never defaulted: the server's default platform is "android", and only "web" gets Web Push headers.
      await http.api.POST("/v1/devices", {
        body: { fcm_token: fcmToken, platform: "web", locale: locale(), timezone: deviceTimeZone() },
      });
    },
    unregister: async (fcmToken) => {
      await http.api.POST("/v1/devices/unregister", { body: { fcm_token: fcmToken } });
    },
  };
}
```

`web/src/shell/push/PushRegistrar.ts`:

```ts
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
```

`web/src/shell/push/fcm.ts`:

```ts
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
```

In `web/vercel.json`, extend `connect-src` in the `Content-Security-Policy` value to exactly:

```
connect-src 'self' https://superin-api.rinkuzu.app https://firebaseinstallations.googleapis.com https://fcmregistrations.googleapis.com
```

Those are the two hosts `getToken` calls. The subscription itself goes through the browser's own push service, outside CSP. Leave every other directive unchanged. Check the JSON: `node -e "JSON.parse(require('fs').readFileSync('vercel.json','utf8'))"`.

- [ ] **Step 5: Run the tests and the gates.** `cd web && npm test -- src/shell/push`, then `npm run typecheck && npm run lint && npm test && npm run build`. Expected: all PASS.

- [ ] **Step 6: Commit.**

```bash
git add web/src/shell/push/fcm.ts web/src/shell/push/fcm.test.ts web/src/shell/push/deviceApi.ts web/src/shell/push/deviceApi.test.ts web/src/shell/push/PushRegistrar.ts web/src/shell/push/PushRegistrar.test.ts web/package.json web/package-lock.json web/vercel.json
git commit -m "feat(web): FCM web token through Firebase, best-effort device registration as platform web" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: The permission ask, the status, and the wiring

**Files:**
- Create: `web/src/shell/push/push.ts`, `web/src/shell/push/push.test.ts`
- Modify:
  - `web/src/platform/notificationPermission.ts`;
  - `web/src/shell/store/StoreController.ts` and `StoreController.test.ts`;
  - `web/src/shell/store/NotificationsController.ts` and `NotificationsController.test.ts`;
  - `web/src/shell/services.ts`.
- Modify (doc comments only):
  - `web/src/shell/store/AppDetailSheet.tsx`, the `{/* … (Plan 4). */}` comment above the notification `SwitchRow`;
  - `web/src/shell/store/FirstAppsScreen.tsx`, the KDoc line "The notification ask after Start is Plan 4.";
  - `web/src/shell/store/detail.ts:10`, "(where Plan 4 asks for the permission)".

**Interfaces:**
- Consumes:
  - `pushConfigured`, `fcmToken`, `createDeviceApi` and `PushRegistrar` (Task 4);
  - `OPEN_MESSAGE` and `OpenMessage` (Task 3);
  - `onSessionStart` (`services.ts`);
  - `loadLanguage` and `localesFor` (`shell/profile/language.ts`);
  - `catalogueApps` (`shell/store/storeLogic.ts`).
- Produces, in `web/src/platform/notificationPermission.ts` (`osNotificationsAllowed` is unchanged):
  ```ts
  export function permissionChanged(): void;                      // the dialog was answered: readers re-read now
  export function onPermissionChange(fn: () => void): () => void; // every return to the page + every answer
  export const useOsNotificationsAllowed: () => boolean;          // now subscribes through onPermissionChange
  ```
- Produces, in `web/src/shell/push/push.ts`:
  ```ts
  export type PushStatus = "unavailable" | "needsInstall" | "off" | "blocked" | "on";
  export type PushEnv = { configured: boolean; standalone: boolean; supported: boolean; permission: NotificationPermission };
  export function pushStatus(env: PushEnv): PushStatus;
  export function readPushEnv(): PushEnv;
  export class Push {
    constructor(deps: {
      registrar: Pick<PushRegistrar, "registerCurrentToken">;
      env?: () => PushEnv;                                   // default readPushEnv
      request?: () => Promise<NotificationPermission>;       // default () => Notification.requestPermission()
      onAnswered?: () => void;                               // default permissionChanged
    });
    status: () => PushStatus;    // a stable arrow property, used as a useSyncExternalStore snapshot
    ask(): void;                 // call only from a tap handler, before any await
    sessionStarted(): void;      // registers when status is "on"
  }
  export function usePushStatus(push: Push): PushStatus;
  export function onNotificationOpen(fn: (route: string) => void): () => void;
  ```
- Produces, in the controllers:
  - `new StoreController(api, entitlementRejected, askNotifications: () => void = () => {})`. `install(appId)` calls `askNotifications()` synchronously when the catalogue row for `appId` has `notifications: true`.
  - `new NotificationsController(api, askNotifications: () => void = () => {})`. `setEnabled(appId, true)` calls `askNotifications()` synchronously first, even when that app's write is still pending.
- Produces, in `services.ts`:
  - `Services` gains `push: Push`;
  - `type Parts = Omit<Services, "http" | "auth" | "push">`, so `wireServices` and its tests are unchanged;
  - logout's `beforeLogout` is `() => registrar.unregisterCurrentToken()`;
  - `onSessionStart(store, () => push.sessionStarted())`.

- [ ] **Step 1: Write the failing tests.**

`web/src/shell/push/push.test.ts`:

```ts
import { expect, test } from "vitest";
import { flush } from "@/platform/fakeHttp";
import { Push, pushStatus, type PushEnv } from "./push";

const ENV: PushEnv = { configured: true, standalone: true, supported: true, permission: "default" };

test("push is offered only in the Home Screen app, once the Firebase values are set", () => {
  expect(pushStatus({ ...ENV, configured: false })).toBe("unavailable");
  expect(pushStatus({ ...ENV, configured: false, standalone: false })).toBe("unavailable");
  expect(pushStatus({ ...ENV, standalone: false })).toBe("needsInstall");
  expect(pushStatus({ ...ENV, standalone: false, supported: false })).toBe("needsInstall");
  expect(pushStatus({ ...ENV, supported: false })).toBe("unavailable"); // a Home Screen app on iOS < 16.4
  expect(pushStatus(ENV)).toBe("off");
  expect(pushStatus({ ...ENV, permission: "denied" })).toBe("blocked");
  expect(pushStatus({ ...ENV, permission: "granted" })).toBe("on");
});

function make(env: PushEnv) {
  const log: string[] = [];
  const dialog = Promise.withResolvers<NotificationPermission>();
  const push = new Push({
    registrar: { registerCurrentToken: () => void log.push("register") },
    env: () => env,
    request: () => (log.push("request"), dialog.promise),
    onAnswered: () => void log.push("answered"),
  });
  return { push, log, dialog };
}

test("the dialog opens inside the tap, and a grant registers this device and tells every reader", async () => {
  const { push, log, dialog } = make(ENV);
  push.ask();
  expect(log).toEqual(["request"]); // synchronously: iOS keeps the gesture only until the first await
  dialog.resolve("granted");
  await flush();
  expect(log).toEqual(["request", "register", "answered"]);
});

test("a denial registers nothing", async () => {
  const { push, log, dialog } = make(ENV);
  push.ask();
  dialog.resolve("denied");
  await flush();
  expect(log).toEqual(["request", "answered"]);
});

test("a second tap while the dialog is up asks nothing more", async () => {
  const { push, log, dialog } = make(ENV);
  push.ask();
  push.ask();
  dialog.resolve("granted");
  await flush();
  expect(log).toEqual(["request", "register", "answered"]);
});

test("a dialog that fails to open frees the next tap", async () => {
  const { push, log, dialog } = make(ENV);
  push.ask();
  dialog.reject(new TypeError("no gesture"));
  await flush();
  push.ask();
  expect(log).toEqual(["request", "answered", "request"]);
});

test("nothing is asked in a browser tab, when refused, when already on, or before push is set up", () => {
  for (const env of [
    { ...ENV, standalone: false },
    { ...ENV, permission: "denied" as const },
    { ...ENV, permission: "granted" as const },
    { ...ENV, configured: false },
  ]) {
    const { push, log } = make(env);
    push.ask();
    expect(log, JSON.stringify(env)).toEqual([]);
  }
});

test("a session start registers only when notifications are already on", () => {
  const on = make({ ...ENV, permission: "granted" });
  on.push.sessionStarted();
  expect(on.log).toEqual(["register"]);
  const off = make(ENV);
  off.push.sessionStarted();
  expect(off.log).toEqual([]);
});
```

Append to `web/src/shell/store/StoreController.test.ts` (it already has `row`, `fakeApi`, `rejectionSignal` and `flush`):

```ts
// MainActivity asks once an app that notifies is installed; iOS shows the dialog only inside the tap.
test("installing an app that notifies asks for the notification permission inside the tap", async () => {
  const { api } = fakeApi({ listApps: () => Promise.resolve([row("reminders", { notifications: true }), row("notes")]) });
  let asks = 0;
  const c = new StoreController(api, rejectionSignal().on, () => asks++);
  c.refresh();
  await flush();

  c.install("notes");
  expect(asks).toBe(0);
  c.install("reminders");
  expect(asks).toBe(1); // before any await
});
```

In `web/src/shell/store/NotificationsController.test.ts`, give the `controller` helper an ask parameter:

```ts
async function controller(handler: (req: Request) => Response | Promise<Response>, ask: () => void = () => {}) {
  // …unchanged…
  return new NotificationsController(createNotificationApi(http), ask);
}
```

Then append:

```ts
// MainActivity's onToggleNotifications: switching one on asks first; the switch records the intent either way.
test("switching notifications on asks for the permission first; switching off asks nothing", async () => {
  let asks = 0;
  const c = await controller(() => noContent(), () => asks++);
  c.setEnabled("todo", false);
  expect(asks).toBe(0);
  c.setEnabled("todo", true); // still pending: the write is guarded, the ask is not
  expect(asks).toBe(1);
  await flush();
});
```

- [ ] **Step 2: Run them.** `cd web && npm test -- src/shell/push/push.test.ts src/shell/store`. Expected: FAIL. `./push` is unresolved, and the two controllers ignore the new argument.

- [ ] **Step 3: Implement.**

In `web/src/platform/notificationPermission.ts`, replace the `onVisible` helper and the hook with:

```ts
const answered = new Set<() => void>();

/** The permission dialog was just answered: every reader re-reads now, not at the next return to the page. */
export function permissionChanged(): void {
  answered.forEach((fn) => fn());
}

/** Fires on every return to the page (the user flips it in Settings) and on every dialog answer. */
export function onPermissionChange(fn: () => void): () => void {
  answered.add(fn);
  document.addEventListener("visibilitychange", fn);
  return () => {
    answered.delete(fn);
    document.removeEventListener("visibilitychange", fn);
  };
}

/** Re-read on every return to the page and every answer, as Android re-reads on resume. */
export const useOsNotificationsAllowed = (): boolean =>
  useSyncExternalStore(onPermissionChange, osNotificationsAllowed, () => false);
```

`web/src/shell/push/push.ts`:

```ts
"use client";
import { useSyncExternalStore } from "react";
import { onPermissionChange, permissionChanged } from "@/platform/notificationPermission";
import { pushConfigured } from "./fcm";
import type { PushRegistrar } from "./PushRegistrar";
import { OPEN_MESSAGE, type OpenMessage } from "./swHandlers";

/**
 * Where push stands on this device:
 * - `unavailable`: the Firebase values are not set (owner steps), or this Home Screen app has no Web Push (iOS < 16.4);
 * - `needsInstall`: a browser tab, where iOS gives no Web Push at all;
 * - `off`: never asked, so one tap asks;
 * - `blocked`: refused, which only Settings can undo;
 * - `on`: granted.
 */
export type PushStatus = "unavailable" | "needsInstall" | "off" | "blocked" | "on";
export type PushEnv = { configured: boolean; standalone: boolean; supported: boolean; permission: NotificationPermission };

export function pushStatus({ configured, standalone, supported, permission }: PushEnv): PushStatus {
  if (!configured) return "unavailable";
  if (!standalone) return "needsInstall";
  if (!supported) return "unavailable";
  return permission === "granted" ? "on" : permission === "denied" ? "blocked" : "off";
}

export function readPushEnv(): PushEnv {
  const supported = typeof Notification !== "undefined" && "serviceWorker" in navigator && "PushManager" in window;
  return {
    configured: pushConfigured(),
    // iOS reports a Home Screen app through navigator.standalone; the media query is the standard spelling.
    standalone:
      matchMedia("(display-mode: standalone)").matches || (navigator as Navigator & { standalone?: boolean }).standalone === true,
    supported,
    permission: supported ? Notification.permission : "default",
  };
}

/** The shell's push: the status every screen reads, the one permission ask, and registration at session start. */
export class Push {
  private asking = false;
  private readonly registrar: Pick<PushRegistrar, "registerCurrentToken">;
  private readonly env: () => PushEnv;
  private readonly request: () => Promise<NotificationPermission>;
  private readonly onAnswered: () => void;

  constructor({
    registrar,
    env = readPushEnv,
    request = () => Notification.requestPermission(),
    onAnswered = permissionChanged,
  }: {
    registrar: Pick<PushRegistrar, "registerCurrentToken">;
    env?: () => PushEnv;
    request?: () => Promise<NotificationPermission>;
    onAnswered?: () => void;
  }) {
    this.registrar = registrar;
    this.env = env;
    this.request = request;
    this.onAnswered = onAnswered;
  }

  status = (): PushStatus => pushStatus(this.env());

  /**
   * Asks for the permission (rememberNotificationPermissionAsk). Call it only from a tap handler, before any await:
   * iOS shows the dialog to a user gesture alone, and only in a Home Screen app. One dialog at a time; a grant
   * registers this device.
   */
  ask(): void {
    if (this.asking || this.status() !== "off") return;
    this.asking = true;
    void this.request()
      .then((answer) => {
        if (answer === "granted") this.registrar.registerCurrentToken();
      })
      .catch(() => {})
      .finally(() => {
        this.asking = false;
        this.onAnswered();
      });
  }

  /** A session began, or the app opened signed in: register again, since the token may have rotated. */
  sessionStarted(): void {
    if (this.status() === "on") this.registrar.registerCurrentToken();
  }
}

export const usePushStatus = (push: Push): PushStatus =>
  useSyncExternalStore(onPermissionChange, push.status, () => "unavailable");

/** A notification tapped while the app is open (swHandlers' openRoute): `fn` gets the route to show. */
export function onNotificationOpen(fn: (route: string) => void): () => void {
  if (!("serviceWorker" in navigator)) return () => {};
  const container = navigator.serviceWorker;
  const listener = (e: MessageEvent) => {
    const m = e.data as Partial<OpenMessage> | null;
    if (m?.type === OPEN_MESSAGE && typeof m.route === "string") fn(m.route);
  };
  container.addEventListener("message", listener);
  // A worker's messages queue until the page says it listens; addEventListener alone does not say so.
  container.startMessages();
  return () => container.removeEventListener("message", listener);
}
```

In `web/src/shell/store/StoreController.ts`:
- Import `catalogueApps` from `./storeLogic`, next to `entitledApps`.
- Extend the constructor and `install`:

```ts
  constructor(
    private api: StoreApi,
    entitlementRejected: (fn: () => void) => () => void,
    private askNotifications: () => void = () => {},
  ) {
    entitlementRejected(() => this.refresh());
  }
```

```ts
  install(appId: string): void {
    // MainActivity asks once an app that notifies lands; iOS shows the dialog only inside the tap, so it is asked
    // here, synchronously, before the request goes out. Push.ask asks once however many installs follow.
    if (catalogueApps(this.state).find((a) => a.id === appId)?.notifications) this.askNotifications();
    this.mutate(appId, true, () => this.api.install(appId));
  }
```

Also extend the constructor's KDoc with this line: "`askNotifications` is `Push.ask`, called inside the Install tap of an app that notifies."

In `web/src/shell/store/NotificationsController.ts`:

```ts
  constructor(private api: NotificationApi, private askNotifications: () => void = () => {}) {}
```

```ts
  setEnabled(appId: string, enabled: boolean): void {
    // MainActivity's onToggleNotifications: switching one on asks for the OS permission first, inside the tap.
    // The switch records the intent whatever the answer.
    if (enabled) this.askNotifications();
    if (this.pending.has(appId)) return;
    // …rest unchanged…
```

In `web/src/shell/services.ts`:
- Add the imports `createDeviceApi` from `./push/deviceApi`, `fcmToken` from `./push/fcm`, `Push` from `./push/push`, `PushRegistrar` from `./push/PushRegistrar`, and `loadLanguage, localesFor` from `./profile/language`.
- Add `push: Push;` to `Services`.
- Change `type Parts = Omit<Services, "http" | "auth" | "push">;`.
- In `getServices`, after `const http = …`:

```ts
    // The app language's tag, the one the server writes proactive pushes in (Android: Locale.getDefault()).
    const deviceLocale = () => localesFor(loadLanguage(), navigator.languages)[0] ?? navigator.language;
    const registrar = new PushRegistrar(createDeviceApi(http, deviceLocale), fcmToken);
    const push = new Push({ registrar });
    // Logout unregisters this device first, while the bearer that call needs is still there.
    const auth = new AuthService(http, store, { beforeLogout: () => registrar.unregisterCurrentToken() });
```

Then pass the ask into the two controllers in `parts`:

```ts
      storeApps: new StoreController(createStoreApi(http), http.onEntitlementRejected, () => push.ask()),
      notifications: new NotificationsController(createNotificationApi(http), () => push.ask()),
```

After `wireServices(parts);`:

```ts
    // Every sign-in, and every launch already signed in, registers again: the token may have rotated.
    onSessionStart(store, () => push.sessionStarted());
    return { ...parts, http, auth, push };
```

Remove the old `new AuthService(http, store, { beforeLogout: async () => {} })` line.

Comment edits:
- In `AppDetailSheet.tsx`, the comment above the notification `SwitchRow` becomes `{/* Turning it on routes through onToggleNotifications → NotificationsController.setEnabled, which asks for the OS permission inside the tap. */}`.
- In `FirstAppsScreen.tsx`, the KDoc line becomes " * Start asks for the notification permission when a picked app notifies: StoreController.install asks inside the tap."
- In `detail.ts`, "(where Plan 4 asks for the permission)" becomes "(where `NotificationsController.setEnabled` asks for the permission)".

- [ ] **Step 4: Run the tests and the gates.** `cd web && npm test -- src/shell`, then `npm run typecheck && npm run lint && npm test && npm run build`. Expected: all PASS, including `services.test.ts` and `authService.test.ts` unchanged.

- [ ] **Step 5: Check it stays inert without the env.**
  - Start `npm run dev -- -p 3100` (no `NEXT_PUBLIC_FIREBASE_*` in `web/.env*`).
  - Open `http://localhost:3100` in the Browser pane.
  - `javascript_tool`: `(await navigator.serviceWorker.getRegistrations()).length` should be `0`.
  - `read_console_messages` with `onlyErrors` should show nothing.
  - Stop the server.

- [ ] **Step 6: Write the report checklist.**
  - `ProfileScreenTest.kt`'s two notification titles are ported in Task 6.
  - These `FirstAppsScreenTest.kt` titles are not ported, with the reason given in the Deviations ("First apps hands over at once"):
    - "a notifying pick waits for the permission dialog before handing over";
    - "a notifying pick with the permission granted hands over at once" (holds trivially);
    - "a non-notifying pick hands over at once even without the permission" (holds trivially).
  - `AppDetailSheetTest.kt` "notifications on but OS permission denied reads off, and one tap asks to enable" maps to the `NotificationsController` test above plus `AppDetailSheet.tsx`'s `SwitchRow` → `onToggleNotifications`.

- [ ] **Step 7: Commit.**

```bash
git add web/src/shell/push/push.ts web/src/shell/push/push.test.ts web/src/platform/notificationPermission.ts web/src/shell/store/StoreController.ts web/src/shell/store/StoreController.test.ts web/src/shell/store/NotificationsController.ts web/src/shell/store/NotificationsController.test.ts web/src/shell/services.ts web/src/shell/store/AppDetailSheet.tsx web/src/shell/store/FirstAppsScreen.tsx web/src/shell/store/detail.ts
git commit -m "feat(web): ask for notifications inside the tap, register on grant and every session start, unregister before logout" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: Profile's notifications row, its strings, and the shell hookup

**Files:**
- Modify:
  - `app/src/main/res/values/strings.xml` and `app/src/main/res/values-vi/strings.xml`;
  - `web/src/generated/strings/en.json` and `vi.json` (by codegen only);
  - `web/src/shell/push/push.ts` and `push.test.ts`;
  - `web/src/shell/profile/ProfileScreen.tsx`;
  - `web/src/shell/Shell.tsx`.
- Scratch (deleted before the commit): `web/src/app/scratch/page.tsx`

**Interfaces:**
- Consumes:
  - `Push`, `PushStatus`, `usePushStatus` and `onNotificationOpen` (Task 5);
  - `PUSH_LOCALE_KEY` (Task 3);
  - `idbKv` (`@/platform/session`);
  - `screenOf` (`shell/navigation.ts`), `navigate` (`shell/router.ts`) and `rowMotion` (`@/platform/ui/motion`).
- Produces:
  - The string keys `settings_notifications_install_body` and `settings_notifications_blocked_body`, in en and vi.
  - In `push.ts`: `export function notificationsRowOf(status: PushStatus): { bodyKey: string; tap: boolean } | null`.
  - `ProfileScreen` gains the props `notifications: PushStatus` and `onEnableNotifications: () => void`.
  - `ProfileRoute` gains the prop `push: Push`.
  - Shell writes `PUSH_LOCALE_KEY` whenever the app language changes, and navigates on `onNotificationOpen`.

- [ ] **Step 1: Add the two strings and regenerate.**

In `app/src/main/res/values/strings.xml`, leave the root as `<resources>`. After `settings_notifications_off_body`, add:

```xml
    <!-- Web client only (web/src/shell/profile): the iPhone Home Screen app's other two ways to be off. Android opens its own settings screen instead, so it never shows these. -->
    <string name="settings_notifications_install_body">Add Superin to your Home Screen to get reminders: tap Share, then Add to Home Screen.</string>
    <string name="settings_notifications_blocked_body">Turn them on in Settings, then Notifications, then Superin.</string>
```

`UnusedResources` is a warning-severity check, and `app/build.gradle.kts` sets only `abortOnError = true`, so `lintDebug` passes without any `tools:ignore`.

In `app/src/main/res/values-vi/strings.xml`, after `settings_notifications_off_body`, add:

```xml
    <string name="settings_notifications_install_body">Thêm Superin vào Màn hình chính để nhận nhắc việc: chạm Chia sẻ, rồi Thêm vào MH chính.</string>
    <string name="settings_notifications_blocked_body">Bật lại trong Cài đặt, rồi Thông báo, rồi Superin.</string>
```

Then run:

```bash
uv run python tools/codegen/generate.py
git status --short
bash /c/dev/gradle-locked.sh :app:lintDebug
```

Expected:
- `git status` lists only the two `strings.xml`, `web/src/generated/strings/{en,vi}.json`, and the untracked `app-marketing-context.md`. If anything else changed, stop and report.
- `lintDebug` ends with BUILD SUCCESSFUL.

- [ ] **Step 2: Write the failing tests.** In `web/src/shell/push/push.test.ts`:
- add `notificationsRowOf` to the existing import from `./push`;
- add these two lines to the file's imports, at the top:

```ts
import en from "@/generated/strings/en.json";
import vi from "@/generated/strings/vi.json";
```

Then append:

```ts
// ProfileScreenTest.kt's notifications row, as the status it reads (the Compose half is the report checklist).
test("with notifications off, the row asks for the permission", () => {
  expect(notificationsRowOf("off")).toEqual({ bodyKey: "settings_notifications_off_body", tap: true });
});

test("the notifications row is absent while they are on, or while push is not set up", () => {
  expect(notificationsRowOf("on")).toBeNull();
  expect(notificationsRowOf("unavailable")).toBeNull();
});

test("refused, the row says where Settings is and asks nothing", () => {
  expect(notificationsRowOf("blocked")).toEqual({ bodyKey: "settings_notifications_blocked_body", tap: false });
});

test("in a browser tab, the row explains Add to Home Screen and asks nothing", () => {
  expect(notificationsRowOf("needsInstall")).toEqual({ bodyKey: "settings_notifications_install_body", tap: false });
});

test("every row's words exist in both languages", () => {
  for (const s of ["off", "blocked", "needsInstall"] as const) {
    const key = notificationsRowOf(s)!.bodyKey;
    expect(key in en.strings && key in vi.strings, key).toBe(true);
  }
});
```

Run `cd web && npm test -- src/shell/push/push.test.ts`. Expected: FAIL, because `notificationsRowOf` is not exported.

- [ ] **Step 3: Implement the row mapping.** Append to `web/src/shell/push/push.ts`:

```ts
/**
 * Profile's notifications row for a status (ProfileScreen.kt's row, plus the web's other two ways to be off); null
 * hides it. The headline is always settings_notifications_off. Only `off` is tappable: the web cannot open Settings.
 */
export function notificationsRowOf(status: PushStatus): { bodyKey: string; tap: boolean } | null {
  switch (status) {
    case "off":
      return { bodyKey: "settings_notifications_off_body", tap: true };
    case "blocked":
      return { bodyKey: "settings_notifications_blocked_body", tap: false };
    case "needsInstall":
      return { bodyKey: "settings_notifications_install_body", tap: false };
    default:
      return null;
  }
}
```

Run the test again. Expected: PASS.

- [ ] **Step 4: Profile's row.** In `web/src/shell/profile/ProfileScreen.tsx`:

Add the imports:

```ts
import { rowMotion } from "@/platform/ui/motion";   // merge into the existing `fast, medium` import
import { notificationsRowOf, usePushStatus, type Push, type PushStatus } from "../push/push";
```

`ProfileRoute` takes `push: Push`, reads the status, and passes two props on:

```tsx
  const notifications = usePushStatus(push);
  // …
      notifications={notifications}
      // Synchronous inside the row's tap: iOS shows the dialog only to a user gesture.
      onEnableNotifications={() => push.ask()}
```

`ProfileScreen` takes `notifications: PushStatus` and `onEnableNotifications: () => void`. Document them in the props type:
- `/** Where push stands on this device; drives the notifications row. */`
- `/** Asks for the permission; called inside the row's tap. */`

Then render the row as the Settings group's last row, after Language:

```tsx
        {/* Pushes silently never arrive while notifications are off, so the way back is a row of its own, its
            headline in red: the group's last row, easing in and out (ProfileScreen.kt). */}
        <AnimatePresence initial={false}>
          {row && (
            <motion.div key={notifications} {...rowMotion}>
              <InsetRow
                title={t("settings_notifications_off")}
                subtitle={t(row.bodyKey)}
                tone="red"
                chevron={row.tap}
                separator
                onClick={row.tap ? onEnableNotifications : undefined}
              />
            </motion.div>
          )}
        </AnimatePresence>
```

Here `const row = notificationsRowOf(notifications);` sits beside `valueOf` in the component body.

- [ ] **Step 5: The shell hookup.** In `web/src/shell/Shell.tsx`:

Add the imports:

```ts
import { idbKv } from "@/platform/session";
import { onNotificationOpen } from "./push/push";
import { PUSH_LOCALE_KEY } from "./push/swHandlers";
```

`screenOf` and `navigate` are already imported there.

In `SignedIn`, beside the other effects:

```ts
  // A notification tapped while the app is open (the worker's openRoute). A tab replaces; anything else pushes, so
  // Back returns where the user was.
  useEffect(() => onNotificationOpen((r) => navigate(r, { replace: screenOf(r).kind === "tab" })), []);
```

`ProfileRoute` gets `push={services.push}`.

In `Shell`, the language effect also mirrors the language for the worker:

```ts
  useEffect(() => {
    document.documentElement.lang = translator.locale;
    // The service worker words pushes in this language, and it cannot read localStorage.
    idbKv.set(PUSH_LOCALE_KEY, translator.locale).catch(() => {});
  }, [translator]);
```

- [ ] **Step 6: Visual check.** Create `web/src/app/scratch/page.tsx`:

```tsx
"use client";
import { useState } from "react";
import { MotionConfig } from "motion/react";
import { SnackbarProvider } from "@/platform/ui/Snackbar";
import { ProfileScreen } from "@/shell/profile/ProfileScreen";
import type { PushStatus } from "@/shell/push/push";

const STATUSES: PushStatus[] = ["off", "blocked", "needsInstall", "on", "unavailable"];
const noop = () => {};

export default function Scratch() {
  const [i, setI] = useState(0);
  return (
    <MotionConfig reducedMotion="user">
      <SnackbarProvider>
        <div className="fixed inset-0 overflow-y-auto bg-grouped">
          <button type="button" className="m-4 text-tint" onClick={() => setI((i + 1) % STATUSES.length)}>
            {STATUSES[i]}
          </button>
          <ProfileScreen
            state={{ deleting: false, deleteError: null }}
            identity={{ displayName: "Linh", email: "linh@example.com", givenName: "Linh" }}
            entitlement={null}
            appearance="system"
            onAppearance={noop}
            language=""
            onLanguage={noop}
            onSignOut={noop}
            onDeleteAccount={noop}
            onClearDeleteError={noop}
            onUpgrade={noop}
            version="0.1.0"
            notifications={STATUSES[i]}
            onEnableNotifications={() => setI(STATUSES.indexOf("on"))}
          />
        </div>
      </SnackbarProvider>
    </MotionConfig>
  );
}
```

Run `cd web && npm run dev -- -p 3100` and open `http://localhost:3100/scratch` at 375×812. Check, in light and in dark:
- `off`: a red "Notifications are off" headline, the grey "Tap to turn on" line, and a chevron.
  - Tapping the row makes it fade and the group close up, because it calls `onEnableNotifications`, which flips to `on`.
- `blocked` and `needsInstall` show their own lines with no chevron, and tapping them does nothing.
- `on` and `unavailable` show no row.
- Each switch between statuses animates.
- The row is the group's last row, and `InsetGroup` clips with `overflow-hidden`, so its exit fade may look cut short. That is Plan 3's open "last row's exit is clipped" item. Report what you see, and do not add a one-off wrapper here.

Save `.superpowers/screens/web-pwa/p4-t6-{off,blocked,install}-{light,dark}.png`. Delete `web/src/app/scratch/`, and stop the server.

- [ ] **Step 7: Write the report checklist** (Compose UI tests from `ProfileScreenTest.kt`):
  - "with notifications off, the row opens this app's notification settings" → the web row asks instead. See `ProfileScreen.tsx`'s row, `onClick={row.tap ? onEnableNotifications : undefined}`, plus `ProfileRoute`'s `push.ask()`.
  - "the notifications row is absent while they are on, and appears on return with them off" → `usePushStatus` subscribes through `onPermissionChange`, which listens to `visibilitychange`. Give the file and line.

- [ ] **Step 8: Run the gates.** From `web/`: `npm run typecheck && npm run lint && npm test && npm run build`. From the root: `uv run python tools/lint/check_isolation.py`. Expected: all PASS.

- [ ] **Step 9: Commit.**

```bash
git add app/src/main/res/values/strings.xml app/src/main/res/values-vi/strings.xml web/src/generated/strings/en.json web/src/generated/strings/vi.json web/src/shell/push/push.ts web/src/shell/push/push.test.ts web/src/shell/profile/ProfileScreen.tsx web/src/shell/Shell.tsx
git commit -m "feat(web): Profile's notifications row in its three web states; taps on a notification open their route in place" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 7: Full gate, merge, deploy, and the owner's checklist

- [ ] **Step 1: Run the full local gate** on `feat/web-pwa-plan4`, from the repo root:

```bash
docker run -d --rm --name superin-gate-mongo -p 27019:27017 mongo:7
SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest -v
docker stop superin-gate-mongo
uv run ruff check && uv run ruff format --check
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
uv run python tools/codegen/generate.py && git status --short
bash /c/dev/gradle-locked.sh lintDebug
cd web && npm ci && npm run typecheck && npm run lint && npm test && npm run build
```

Expected:
- everything is green;
- `git status --short` after codegen shows nothing but the untracked `app-marketing-context.md`;
- `lintDebug` runs because Task 6 touched `app/src/main/res`;
- `web/out/sw.js` exists.

The report lists the ported titles against their Kotlin files:
- `PushNotificationTest.kt`: 6 of 6;
- `DeviceApiTest.kt`: 3 of 3;
- `PushRegistrarTest.kt`: 4 of 6, with the two reasons;
- `ProfileScreenTest.kt` notification titles: 2, as a checklist;
- `FirstAppsScreenTest.kt`: 3 not ported, with the reason.

- [ ] **Step 2: Merge into master and push.** The owner's standing authorization for this effort covers this. The push deploys the server (`deploy-server.yml` triggers on `server/**`) and the web (Vercel).

```bash
git checkout master && git pull --ff-only
git merge --no-ff feat/web-pwa-plan4 -m "Merge feat/web-pwa-plan4: web push on the installed iPhone app, server webpush headers"
git push origin master
```

- [ ] **Step 3: Verify CI, the server deploy and Vercel.**
  - Run `gh run list --branch master --limit 3` with gh account `linhgrr` (`gh auth switch -u linhgrr` if needed).
    - `ci` should be green on all jobs: `backend`, `android` and `web`.
    - `deploy-server` should be green. It can take about 10 min, and the VPS relay can drop SSH. A red deploy that rolled back means: read its log, fix forward on master, and never force.
  - `curl -s https://superin-api.rinkuzu.app/health` should answer healthy.
  - The Vercel deployment for the merge commit should be Ready, and then:
    - `curl -sI https://superin-web.vercel.app/sw.js` should return `200` with a JavaScript content type;
    - `curl -sI https://superin-web.vercel.app/ | grep -i content-security-policy` should include `https://fcmregistrations.googleapis.com`.
  - Until the owner sets the Firebase env, Profile on prod shows no notifications row. That is expected, not a defect.

- [ ] **Step 4: Write the owner's checklist.**
  - Write the section below to `.superpowers/sdd/2026-10-20-web-pwa-plan-4-push/owner-checklist.md`, and paste it into the report.
  - Agents perform none of these steps.
  - Do not stage the file.

#### Owner steps to turn push on

**A. Register the Firebase Web app.** Use Google account `ngtuanlinh.148@gmail.com`; project `superin-507610` is the one FCM already uses.
1. Open https://console.firebase.google.com/project/superin-507610/settings/general.
2. In the **Your apps** card, click **Add app**, then the **Web** icon (`</>`).
3. Set App nickname to `Superin Web`. Leave **Also set up Firebase Hosting for this app** unticked, and click **Register app**.
4. Step 2, "Add Firebase SDK", shows `const firebaseConfig = { … }`. Copy four values:
   - `apiKey`;
   - `projectId`, which is `superin-507610`;
   - `messagingSenderId`, which is `497645582952`;
   - `appId`, of the form `1:497645582952:web:…`.

   Click **Continue to console**.

**B. Create the Web Push (VAPID) key.**
1. Open https://console.firebase.google.com/project/superin-507610/settings/cloudmessaging.
2. Under **Web configuration**, then **Web Push certificates**, click **Generate key pair**.
3. Copy the **Key pair** value: one long string starting with `B`.

**C. Make sure the two Google APIs the web token needs are on.** Each page either shows **Enable** (click it) or **Manage** (already on).
1. https://console.cloud.google.com/apis/library/fcmregistrations.googleapis.com?project=superin-507610
2. https://console.cloud.google.com/apis/library/firebaseinstallations.googleapis.com?project=superin-507610

**D. Give the values to Vercel, then rebuild.**
1. Open https://vercel.com/linhs-projects-d9c7e3ca/superin-web/settings/environment-variables.
2. Add these five variables, each for **Production**, **Preview** and **Development**:

   | Name | Value |
   |---|---|
   | `NEXT_PUBLIC_FIREBASE_API_KEY` | `apiKey` from A4 |
   | `NEXT_PUBLIC_FIREBASE_PROJECT_ID` | `superin-507610` |
   | `NEXT_PUBLIC_FIREBASE_MESSAGING_SENDER_ID` | `497645582952` |
   | `NEXT_PUBLIC_FIREBASE_APP_ID` | `appId` from A4 |
   | `NEXT_PUBLIC_FIREBASE_VAPID_KEY` | the key pair from B3 |

   None of these is a secret: they ship inside the page.
3. Open the **Deployments** tab. On the newest Production deployment, click **⋯**, then **Redeploy**. The values are baked in at build time, so the redeploy is required. Wait for **Ready**.
4. The server needs nothing: `SUPERIN_FCM_ENABLED` is already on in prod, and the Web Push headers shipped with this merge.

#### iPhone push checks (iOS 16.4 or later)

1. **In a Safari tab**, open https://superin-web.vercel.app and sign in, then go to Profile. The red "Notifications are off" row explains Add to Home Screen, and tapping it does nothing.
2. Tap **Share**, then **Add to Home Screen**, then **Add**. From now on, open Superin from the Home Screen icon. An icon added before this release works too.
3. **In the Home Screen app**, go to Profile. The row reads "Reminders won't reach this device. Tap to turn on." Tap it: the iOS dialog appears, so tap **Allow**. The row slides away.
4. **Reminder:** in Reminders, create a one-time reminder 2 minutes ahead, then lock the phone.
   - It arrives on time, titled "Reminder", with your text, in the app language.
   - Tap it: Superin comes to the front on Reminders.
5. **Todo:** add a task with a deadline a few minutes ahead. The due push comes on the server's next scan, which can take up to about 15 minutes. Tap it: Todo opens.
6. **App in the foreground:** keep Superin open on Chat while a push arrives. A banner still shows. Tap it: Superin moves to the route, and Back returns to Chat.
7. **Language:** in Profile, set Language to Tiếng Việt. The next push arrives in Vietnamese.
8. **Cold open:** swipe Superin away in the app switcher, trigger a reminder, and tap its notification. Superin opens directly on Reminders, and Back goes to Chat.
9. **Install ask:** remove Superin from the Home Screen and add it again, which forgets the permission (iOS Settings can only switch between allowed and denied). Sign in, uninstall Reminders if it is installed, then tap Install on it in the Store. The iOS dialog appears from the Install tap.
10. **Sign out:** create a reminder 3 minutes ahead, then sign out at once. No notification reaches this iPhone. Sign back in: pushes resume, because the device registers again.
11. **Refused:** go to iOS Settings, then Notifications, then Superin, and turn **Allow Notifications** off. Return to Superin's Profile. The row now says "Turn them on in Settings, then Notifications, then Superin", and tapping it does nothing. Turn it back on and return: the row is gone. Then create a reminder 2 minutes ahead. If it does not arrive, swipe Superin away and reopen it (a cold open registers again), and note it in the report.
12. **Still open from earlier plans:** the keyboard after an apps-sheet fill chip (Plan 2), and the Plan 3 per-plugin list in `.superpowers/sdd/2026-10-20-web-pwa-plan-3-plugins/iphone-checklist.md`.

If step 3's tap does nothing, or step 4 never arrives:
- Open Superin once, wait 10 s, and retry;
- confirm sections C and D are done;
- report the time, so the agent can read the server's `push_send_rejected` log.
