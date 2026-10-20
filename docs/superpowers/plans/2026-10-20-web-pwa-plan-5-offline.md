# Web PWA — Plan 5: offline read-only, then polish

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** the installed iPhone Home Screen app opens with no network. A cold open offline boots from the service worker's cache and shows what each screen loaded last (up to 7 days old), with one "You're offline" note. Every write is refused with "Needs a connection.", and the add, install and send controls rest. When the connection comes back, everything re-reads the server. This is the spec's phase "6. Offline read-only, then polish". The polish is one bounded item, Plan 4 final review #6.

**Architecture:**
- **Online state and the note (Task 1).**
  - `platform/online.ts` reads `navigator.onLine` and hears its `online` and `offline` events through `useSyncExternalStore`, with no polling.
  - `shell/OfflineNote.tsx` is a frosted capsule just above the tab bar. While it shows, it sets `--offline-note` on `<html>`, which lifts the snackbar, a plugin's accessory, Chat's composer and every scroll end by its height.
  - Two new strings are added to the SDK's `strings.xml`.
- **Writes refused (Task 2).**
  - Writes are refused where they converge:
    - `PluginController.guarded` (every plugin write, and Todo's and Notes' Load more, the two reads that share it);
    - `StoreController`'s `mutate`;
    - `NotificationsController.setEnabled`;
    - `ChatController`'s `send`, `retry`, `report` and `deleteConversation`;
    - each chat card controller.
  - Each refusal surfaces through the write's own error path.
  - `launchLoad` is never refused. Offline, a failed load over standing content keeps that content and says nothing.
  - The composer's send button, `AccessoryButton`, `AccessoryField` and `StoreActionButton`'s Install are disabled while offline.
- **Snapshots (Tasks 3, 4).**
  - `platform/snapshots.ts` is an idb-keyval store, `superin-cache`/`snapshots`. Each entry is `{savedAt, value}`, and an entry 7 days old or older is never shown.
  - `PluginController` gains an opt-in `snapshotKey()`. A load that starts on `loading` first paints the saved content, and a successful load saves what it shows.
  - The 7 plugins and the shell's catalogue, activity, plan, notification switches, chat history and conversations do the same.
  - The session end wipes every snapshot. Boot prunes the expired ones. Coming back online re-reads.
- **Service worker (Task 5).**
  - `shell/push/sw.ts` becomes a Serwist worker that keeps Plan 4's `push` and `notificationclick` listeners.
  - `npm run build` = `npm run sw && next build && node scripts/inject-sw.mjs`. The last step writes the build's file list into `out/sw.js`.
  - `skipWaiting: false` and `clientsClaim: true`.
  - The Shell registers the worker at boot in production.
- **Polish (Task 6).** A notification for the plugin already on screen remounts it, so its data is re-read.
- **Ship (Task 7).** Run the full gate, merge, deploy, then the owner's iPhone offline checklist.

**Tech Stack:**
- Next.js 16.4.2 static export, React 19.3, TypeScript, Tailwind v4, `motion`.
- `idb-keyval` 6.3.0 (already a dependency), through its own `createStore`.
- `serwist` 9.5.13 for the worker runtime and `@serwist/build` 9.5.13 for `injectManifest`. Both were published 2026-10-04, 16 days before this plan.
- `vite` 8.3.4 for the worker bundle, as in Plan 4.
- vitest in the node environment.

**Spec:** `docs/superpowers/specs/2026-10-19-web-pwa-design.md`. The parts this plan covers:
- binding decision 4: "Offline is read-only. Data loaded last stays viewable. Writes and chat sends are disabled while offline. There is no offline write queue.";
- §4 "PWA: push and offline", its **Offline** half:
  - "Serwist precaches the app shell.";
  - "The TanStack Query cache persists to IndexedDB with a 7-day max age.";
  - "When offline (`onlineManager`), mutation controls and chat send are disabled with a 'needs a connection' note. Cached data still renders.";
- §6 phase "6. Offline read-only, then polish".

**Inputs this plan was checked against:**
- the research file `.superpowers/sdd/plan-5-research.md`, re-verified against the code;
- Plan 4's `sdk-interfaces.md`;
- Plan 4 final review finding #6;
- the Serwist 9.5.x `index.d.mts`, `index.mjs` and `@serwist/build` sources, read from an installed copy of 9.5.11. Task 5 Step 2 re-reads 9.5.13.

**Later plans:** none. This is the last plan of the web PWA.

## Global Constraints

Everything in Plans 1–4's Global Constraints still binds. The lines that matter here are copied below; the offline lines are new.

- **Location and tooling.**
  - Everything web lives in `web/`, and the package manager is **npm**.
  - It is a static export only: no route handlers, server actions, middleware or `next/image` optimisation.
  - **Dependencies:** exactly two `package.json` changes in this plan, both pinned exact (Task 5):
    - `serwist@9.5.13`, a dependency: the worker runtime, bundled into `sw.js`;
    - `@serwist/build@9.5.13`, a devDependency: `injectManifest` at build time.

    Nothing else is added. No TanStack Query and no `fake-indexeddb`.
- **Generated files.** `web/src/generated/**` is written only by `uv run python tools/codegen/generate.py` and never hand-edited.
  - Every user-visible string comes from `src/generated/strings/{en,vi}.json` through `t()`. Components contain no literal user-facing text.
  - This plan adds exactly two keys, `superin_offline_banner` and `superin_offline_write`, to `platform/android/sdk/src/main/res/values{,-vi}/strings.xml` in Task 1, then runs codegen. Any other missing key: stop and report.
- **Theme.**
  - Colours come only from the theme tokens in `src/app/globals.css`.
  - Gaps use only Tailwind steps 1, 2, 3, 4, 5, 6 and 8.
  - No raw hex.
- **Motion.** Every UI state change animates (owner rule).
  - The offline note fades and slides with `fast`.
  - Everything it lifts moves with a 200 ms CSS transition.
  - A control that rests eases to 38% (40% for the send button, as today).
  - `prefers-reduced-motion` is honoured by the root `MotionConfig reducedMotion="user"` and the `globals.css` rule that zeroes transitions.
- **Inputs keep a font size of at least 16px.** The `@layer base` rule in `globals.css` already does this, so add no font-size workaround.
- **Route/Screen split** (AGENTS.md).
  - A `…Screen` is a pure function of its props: `ChatScreen` takes `online` as a prop from `ChatRoute`.
  - The shared primitives `AccessoryButton`, `AccessoryField` and `StoreActionButton` read `useOnline()` themselves (Ruling R5-5).
- **Isolation** (`tools/lint/check_isolation.py`).
  - `platform/` imports neither `shell/` nor `apps/`.
  - `apps/<id>` imports `platform/` and packages only.
- **Offline rules (new).**
  - **Offline is read-only.** There is no write queue, and nothing written offline is retried later. Only loads re-run when the connection comes back.
  - **A refused write sends nothing.** It shows `OFFLINE_WRITE` ("Needs a connection.") wherever that write's own failure would show.
  - **A snapshot is plain data**: structured-clone safe, with no class instance, function, `Set`, `Map` or `AbortController`. Each content type is checked in Task 3 and Task 4.
  - It is shown only under its own key and only when it is less than 7 days old.
  - Every snapshot is wiped when the session ends.
  - **The worker caches no cross-origin request**: no API, Google or Firebase. It never precaches `sw.js`. It runs with `skipWaiting: false` and `clientsClaim: true`.
  - **The worker bundle stays React-free.** The purity check in the `sw` script must keep passing.
  - **iOS 16.4+ APIs only.** Never `AbortSignal.any` or `AbortSignal.timeout`.
- **Tests.**
  - vitest runs in the node environment, on `.test.ts` files only. Node has no IndexedDB.
    - A test that exercises snapshots installs an in-memory table with `memSnapshots()`.
    - A test that goes offline stubs `navigator.onLine` with `setOnline()`. Both helpers live in `platform/fakeHttp.ts` and undo themselves when the test finishes.
  - No Kotlin source is ported in this plan.
- **Visual checks.**
  - A UI task adds a scratch route `web/src/app/scratch/page.tsx` and checks it in the Browser pane at **375×812, light and dark**.
  - Screenshots go to `.superpowers/screens/web-pwa/p5-t<N>-*.png`.
  - Delete the scratch route before the commit.
  - Use either `preview_start name=web` (port 3000) or a background `cd web && npm run dev -- -p 3100`. Each step below says 3100; with `preview_start`, read 3000. Stop the server afterwards.
  - Never attempt a Google sign-in.
  - The Browser pane cannot register a service worker. Task 5 checks the worker in headless Chrome instead.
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
- **Branch:**
  - **First, commit this plan file to master as a docs commit**, as Plans 3 and 4 entered git, before the branch is cut: `git add docs/superpowers/plans/2026-10-20-web-pwa-plan-5-offline.md && git commit -m "docs(plans): web PWA plan 5, offline read-only and polish" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"`. With the plan tracked, Task 1 Step 1's and Task 7 Step 1's `git status --short` expectations (only the untracked `app-marketing-context.md`) hold as written.
  - `feat/web-pwa-plan5`, cut from master after that commit, where Plan 4 is merged at `374865d5` (every name this plan consumes was checked against it), before Task 1: `git checkout master && git pull --ff-only && git checkout -b feat/web-pwa-plan5`.
  - Implementers commit there and never push. The controller merges at Task 7.

**Deliberate deviations from the spec, each narrower:**
- **No TanStack Query and no `onlineManager`** (Ruling R5-1). Plan 2 replaced Query with controllers.
  - "The Query cache persists 7 days" becomes "each controller persists what it shows, as a snapshot with a 7-day max age".
  - `onlineManager` becomes `platform/online.ts`.
- **Not every mutation control is disabled.** Only the composer's send, the plugins' Add accessory and the Store's Install are disabled (Ruling R5-5). Every other write, such as a row's tick or a sheet's Save, is refused at its controller with the same "Needs a connection." line. That covers every path with no per-control prop threading.
- **The note is one line above the tab bar, for the whole app**, not one per control.

## Rulings

The controller made R5-1 to R5-8 before this plan was written, and this plan does not reopen them. P5-1 to P5-12 were made while writing it, against the code.

- **R5-1. No TanStack Query and no `onlineManager`.** The spec's persisted Query cache becomes persisted controller snapshots with a 7-day max age.
- **R5-2. Online state is `navigator.onLine` plus the `online` and `offline` events** through `useSyncExternalStore`, with a server snapshot of `true` and no polling.
  - `false` is certain.
  - `true` can be wrong, for example on a dead Wi-Fi. A wrong `true` costs nothing new: the request fails as it does today, with "Connection error."
- **R5-3. Two strings in the Android SDK's `strings.xml`** (`values` and `values-vi`):
  - `superin_offline_banner`: "You're offline. Showing saved data." / "Bạn đang ngoại tuyến. Đang hiện dữ liệu đã lưu.";
  - `superin_offline_write`: "Needs a connection." / "Cần có kết nối mạng.".

  Both names are free (no hit in any `strings.xml`). Android lint's `UnusedResources` is warning-severity, as Plan 4 Task 6 confirmed.
- **R5-4. One global, animated note**, announced with `role="status"`. It sits above the tab bar; see P5-1 for why not at the top.
- **R5-5. Writes are refused at the convergence points.** Only the mutation-only controls are disabled. Logout stays allowed offline: `AuthService.logout` already swallows a failed revoke and always clears the local session.
- **R5-6. Snapshots** live in `platform/snapshots.ts`, through idb-keyval `createStore("superin-cache", "snapshots")`.
  - Plugins: Expenses and Journal save per month, Notes only with no search and no tag, and Todo, Habits, Reminders and Shopping one key each.
  - Shell: the Store catalogue (from the holder's `screen`, never the published state), the Activity first page, the entitlement, the notification preferences, the chat history and each conversation.
  - `onSessionEnd` wipes them.
- **R5-7. The worker is Serwist**, the owner's standing preference for a standard library over hand-rolled code, and the library the spec names.
  - **Update policy:** `skipWaiting: false`, `clientsClaim: true`.
    - An open page never loses its hashed lazy chunks. Vercel serves only the current deployment's files, so an older page asking for its own chunk after a deploy would get a 404.
    - **The cost:** a deploy reaches the iPhone on the *second* cold open. The first open after a deploy installs the new worker, which waits. It takes over once every window of the app is closed.
  - **Build:** `npm run sw` stays (vite, `public/sw.js`, no manifest in dev). `npm run build` gains `node scripts/inject-sw.mjs`, which writes the manifest into `out/sw.js`.
  - **Registration:** at boot, in production, never with `updateViaCache: "all"`. `fcm.ts`'s own register stays, because registering the same URL is idempotent.
  - The CSP needs no change. `worker-src` falls back through `script-src 'self' 'unsafe-inline'`, which allows `/sw.js`. Inside the worker, `connect-src 'self'` allows its precache fetches.
- **R5-8. Polish is one item:** Plan 4 final review #6. Anything else found while reading goes to "Not in this plan".

- **P5-1. The note sits above the tab bar, not at the top.**
  - At the top it would cover something on every screen:
    - the 52px agent avatar centred in Chat's header;
    - the tab screens' `LargeTitle` ("Ứng dụng của tôi" runs about 270px);
    - DetailChrome's two 44px circles.
  - Above the bar, it would collide with the snackbar, a plugin's accessory and Chat's composer. Those all sit at `62px+8px+…` over the bar, so the note lifts them instead.
  - It sets one CSS variable, `--offline-note: 40px` (its 32px plus an 8px gap), on `<html>`. The five places that place themselves over the bar add `+var(--offline-note,0px)`:
    - `TAB_SCROLL` and the `SnackbarHost` in `Shell.tsx`;
    - `DetailChrome`'s scroll padding;
    - `ChatScreen`'s composer column;
    - `PluginScaffold`'s accessory.
  - The keyboard variants are untouched, because the bar and the note hide with the keyboard.
- **P5-2. A write that takes a flag before `guarded` asks `refusedOffline()` first.**
  - Expenses and Journal set `writing`, and Habits and Shopping set `writing.add(key)`, then release the flag inside the block's `finally`.
  - A `guarded` that refuses never runs the block, so on its own the flag would stay set forever and wedge every later write.
  - Shopping's swipe delete takes its row off before it calls `mutate`, so it asks first too and returns `false`, which puts the row back.
- **P5-3. The snapshot is read *before* the request, never beside it.** On iOS, an offline `fetch` rejects at once, often before IndexedDB has even opened, so a parallel read would lose to a "Connection error" screen.
  - The read happens only when `canSnapshot()` is true: a test table is installed, or IndexedDB exists.
  - In node, every existing test therefore runs exactly as before, with no extra `await`.
- **P5-4. `snapshotOf(content)` trims what is saved.**
  - Habits drops its open sheet (`detail: null`), or a cold open would reopen it.
  - Todo and Notes save `hasMore: false`, because the cursor behind "Load more" is private and not saved, so the row would be dead.
- **P5-5. A snapshot epoch.** `clearSnapshots()` bumps it.
  - `PluginController.launchLoad` reads it when the load starts and hands it to `writeSnapshot`.
  - A plugin load can land in the frame between the session end and the plugin screen's unmount. Without the epoch, it would write the old account's list after the wipe.
  - Shell controllers need no epoch: `signOut` aborts their scope before `clearSnapshots` runs.
- **P5-6. A conversation's copy is painted only while offline.** Online, the server's answer is awaited as today, so a conversation deleted on another device is never shown back.
  - The copy is written when the conversation loads, and again when a turn in it ends, so what was just said is there offline too.
- **P5-7. Shell loads also stay quiet offline over content.** They use the same `loadFailed`, so a snapshot painted by Store, Activity or the history sheet does not get a "Connection error" snackbar with Retry on top.
- **P5-8. Back online re-reads.**
  - `onReconnect` in `usePluginController` refreshes the mounted plugin.
  - `SignedIn` refreshes the catalogue, the notification switches, the activity and the plan.
  - Without this, a snapshot painted on a cold open offline stays until a pull. `refreshIfUnloaded` sees data and does nothing.
- **P5-9. `StoreActionButton` rests only for Install.** Open and Upgrade navigate and work offline.
- **P5-10. A notification switch refused offline says nothing.** `NotificationsController` has no error path (Kotlin's either), so the switch simply does not move. The ask for the OS permission is skipped too. The note explains.
- **P5-11. `registerServiceWorker()` lives in `shell/push/fcm.ts`, beside `SW_URL`.** It is the one file that names the worker. The Shell's root mount calls it once.
- **P5-12. Polish #6 remounts the plugin through a visit count in its cross-fade key** (`plugin:${route}:${visit}`).
  - `navigate` keeps de-duplicating the same hash.
  - A tab never remounts, because Chat's draft lives in its screen.
  - The remount paints the plugin's own snapshot first, so it does not blink.
  - (Android's deep link navigates with `launchSingleTop`, which keeps the entry. Re-reading is still what the owner asked for.)

---

## File structure (this plan)

```
platform/android/sdk/src/main/res/values{,-vi}/strings.xml, web/src/generated/strings/{en,vi}.json   (Task 1)

web/src/platform/
  online.ts (+test)            (Task 1) OFFLINE_WRITE, isOnline, subscribeOnline, onReconnect, useOnline
  screenState.ts (+test)       (Task 2) loadFailed
  PluginController.ts (+test)  (Task 2) refusedOffline, attempt, quiet offline loads
                               (Task 3) snapshotKey, snapshotOf, the paint and the save in launchLoad
                               (Task 4) usePluginController re-reads on reconnect
  snapshots.ts (+test)         (Task 3) the store: read, write, delete, clear, prune, epoch, canSnapshot, setSnapshotTable
  fakeHttp.ts                  (Task 2) setOnline   (Task 3) memSnapshots          — tests only
  ui/PluginScaffold.tsx        (Task 1) lifted by the note   (Task 2) accessory rests offline

web/src/apps/{expenses,journal,habits,shopping}/…Controller.ts (+tests)   (Task 2) refusedOffline before the flag
web/src/apps/{todo,notes,reminders,shopping,habits,expenses,journal}/…Controller.ts (+tests)   (Task 3) keys
web/src/apps/{todo,shopping,habits,expenses,reminders}/…CardController.ts (+tests)   (Task 2) refusal

web/src/shell/
  OfflineNote.tsx              (Task 1)
  Shell.tsx                    (Task 1) note + lifts  (Task 4) prune, reconnect  (Task 5) register  (Task 6) visit
  DetailChrome.tsx             (Task 1) lift
  chat/ChatScreen.tsx          (Task 1) lift  (Task 2) online prop, canSend
  chat/ChatController.ts (+test)            (Task 2) refusals  (Task 4) history + conversation copies
  store/StoreController.ts (+test)          (Task 2) refusal   (Task 4) catalogue copy
  store/NotificationsController.ts (+test)  (Task 2) refusal   (Task 4) switches copy
  store/StoreActionButton.tsx               (Task 2) Install rests offline
  activity/ActivityController.ts (+test)    (Task 4)
  billing/EntitlementController.ts (+test)  (Task 4)
  services.ts (+test)          (Task 4) clearSnapshots at the session end
  navigation.ts (+test)        (Task 6) reopensInPlace
  push/sw.ts                   (Task 5) Serwist + Plan 4's push listeners
  push/fcm.ts (+test)          (Task 5) registerServiceWorker

web/scripts/inject-sw.mjs      (Task 5)
web/sw.vite.config.mts, web/package.json, web/package-lock.json   (Task 5)
```

---

### Task 1: Online state, the two strings, and the offline note

**Files:**
- Create: `web/src/platform/online.ts`, `web/src/platform/online.test.ts`, `web/src/shell/OfflineNote.tsx`
- Modify:
  - `platform/android/sdk/src/main/res/values/strings.xml` (after `superin_error_network`, l.25);
  - `platform/android/sdk/src/main/res/values-vi/strings.xml` (after `superin_error_network`, l.23);
  - `web/src/generated/strings/en.json` and `vi.json` (by codegen only);
  - `web/src/shell/Shell.tsx`: `TAB_SCROLL` (l.104-105), the tab bar container (l.284-286), and `SnackbarHost` (l.292);
  - `web/src/shell/DetailChrome.tsx` (l.54);
  - `web/src/shell/chat/ChatScreen.tsx` (l.426);
  - `web/src/platform/ui/PluginScaffold.tsx` (l.29).
- Scratch (deleted before the commit): `web/src/app/scratch/page.tsx`

**Interfaces:**
- Consumes: `UserMessage` (`platform/userMessage.ts`); `useT` (`platform/i18n`); `fast` (`platform/ui/motion`); `CapsuleTabBar`; `SnackbarHost`; `PluginScaffold`, `AccessoryButton`.
- Produces, in `web/src/platform/online.ts`:
  ```ts
  export const OFFLINE_WRITE: UserMessage;                     // { key: "superin_offline_write" }
  export const isOnline: () => boolean;                         // navigator.onLine !== false; no navigator → true
  export function subscribeOnline(fn: () => void): () => void;  // window "online" + "offline" events
  export const onReconnect: (fn: () => void) => () => void;     // fn only on coming back online
  export const useOnline: () => boolean;                        // useSyncExternalStore, server snapshot true
  ```
- Produces `web/src/shell/OfflineNote.tsx`: `export function OfflineNote(): JSX.Element`.
  - While offline it renders the note and sets `--offline-note: 40px` on `document.documentElement`.
  - Online, it removes the variable.
- Produces the CSS contract: anything placed over the tab bar adds `+var(--offline-note,0px)` to its bottom offset or bottom padding.
- Produces the string keys `superin_offline_banner` and `superin_offline_write`, in en and vi.

- [ ] **Step 1: Add the two strings and regenerate.**

In `platform/android/sdk/src/main/res/values/strings.xml`, after `<string name="superin_error_network">Connection error.</string>`, add:

```xml
    <!-- Web client only (web/src/platform/online.ts, web/src/shell/OfflineNote.tsx): the web app's offline mode.
         Android has none, so it never shows these. -->
    <string name="superin_offline_banner">You\'re offline. Showing saved data.</string>
    <string name="superin_offline_write">Needs a connection.</string>
```

In `platform/android/sdk/src/main/res/values-vi/strings.xml`, after `<string name="superin_error_network">Lỗi kết nối.</string>`, add:

```xml
    <string name="superin_offline_banner">Bạn đang ngoại tuyến. Đang hiện dữ liệu đã lưu.</string>
    <string name="superin_offline_write">Cần có kết nối mạng.</string>
```

Then, from the repo root:

```bash
uv run python tools/codegen/generate.py
git status --short
grep -o '"superin_offline_[a-z]*": "[^"]*"' web/src/generated/strings/en.json web/src/generated/strings/vi.json
bash /c/dev/gradle-locked.sh :platform-sdk:lintDebug
```

Expected:
- `git status` lists only the two `strings.xml`, `web/src/generated/strings/{en,vi}.json`, and the untracked `app-marketing-context.md`. If anything else changed, stop and report.
- The grep prints four lines, and the English banner reads `You're offline. Showing saved data.` with a plain apostrophe.
- `lintDebug` ends with BUILD SUCCESSFUL.

- [ ] **Step 2: Write the failing tests**, `web/src/platform/online.test.ts`:

```ts
import { afterEach, expect, test, vi } from "vitest";
import en from "@/generated/strings/en.json";
import viStrings from "@/generated/strings/vi.json";
import { isOnline, OFFLINE_WRITE, onReconnect, subscribeOnline } from "./online";

afterEach(() => void vi.unstubAllGlobals());

/** The page's online/offline events, on a target the test fires; each fire also sets what navigator.onLine says. */
function stubEvents() {
  const target = new EventTarget();
  vi.stubGlobal("addEventListener", target.addEventListener.bind(target));
  vi.stubGlobal("removeEventListener", target.removeEventListener.bind(target));
  return (type: "online" | "offline", onLine: boolean) => {
    vi.stubGlobal("navigator", { onLine });
    target.dispatchEvent(new Event(type));
  };
}

test("online follows navigator.onLine, and a navigator that does not say counts as online", () => {
  vi.stubGlobal("navigator", { onLine: false });
  expect(isOnline()).toBe(false);
  vi.stubGlobal("navigator", { onLine: true });
  expect(isOnline()).toBe(true);
  vi.stubGlobal("navigator", {});
  expect(isOnline()).toBe(true);
});

test("every online and offline event is heard until unsubscribed", () => {
  const fire = stubEvents();
  const heard: boolean[] = [];
  const off = subscribeOnline(() => void heard.push(isOnline()));
  fire("offline", false);
  fire("online", true);
  off();
  fire("offline", false);
  expect(heard).toEqual([false, true]);
});

test("a reconnect fires only on coming back online", () => {
  const fire = stubEvents();
  let back = 0;
  const off = onReconnect(() => back++);
  fire("offline", false);
  fire("online", true);
  off();
  fire("online", true);
  expect(back).toBe(1);
});

test("both offline lines exist in both languages", () => {
  for (const key of ["superin_offline_banner", OFFLINE_WRITE.key]) {
    expect(key in en.strings && key in viStrings.strings, key).toBe(true);
  }
});
```

- [ ] **Step 3: Run it.** `cd web && npm test -- src/platform/online.test.ts`. Expected: FAIL, because `./online` cannot be resolved.

- [ ] **Step 4: Implement** `web/src/platform/online.ts`:

```ts
"use client";
import { useSyncExternalStore } from "react";
import type { UserMessage } from "./userMessage";

/** What a write refused offline shows, where its own failure would (spec decision 4: offline is read-only). */
export const OFFLINE_WRITE: UserMessage = { key: "superin_offline_write" };

/**
 * The browser's own word, `navigator.onLine`: false is certain (no network at all); true is not (a dead Wi-Fi still
 * says true). A wrong true costs nothing new: the request fails as before this plan, with "Connection error".
 * A navigator without the property (node, where the tests run) counts as online.
 */
export const isOnline = (): boolean => typeof navigator === "undefined" || navigator.onLine !== false;

/** Calls `fn` on every `online` and `offline` event of the page; returns what stops it. No polling. */
export function subscribeOnline(fn: () => void): () => void {
  addEventListener("online", fn);
  addEventListener("offline", fn);
  return () => {
    removeEventListener("online", fn);
    removeEventListener("offline", fn);
  };
}

/** Calls `fn` each time the page comes back online: what showed from the offline copy reads the server again. */
export const onReconnect = (fn: () => void): (() => void) =>
  subscribeOnline(() => {
    if (isOnline()) fn();
  });

/** isOnline() as React state. The server snapshot is online: a static export has no network to judge at build. */
export const useOnline = (): boolean => useSyncExternalStore(subscribeOnline, isOnline, () => true);
```

- [ ] **Step 5: Run the test.** `cd web && npm test -- src/platform/online.test.ts`. Expected: PASS, 4 tests.

- [ ] **Step 6: Write the note**, `web/src/shell/OfflineNote.tsx`:

```tsx
"use client";
import { useEffect } from "react";
import { AnimatePresence, motion } from "motion/react";
import { useT } from "@/platform/i18n";
import { useOnline } from "@/platform/online";
import { fast } from "@/platform/ui/motion";

/** The note's 32px and the 8px gap under it: what everything else above the tab bar is lifted by. */
const NOTE_SPACE = "40px";

/**
 * The one offline note (spec §4, "a needs-a-connection note"): a frosted capsule just above the tab bar while the
 * browser is offline, saying the screens show saved data. While it shows it sets `--offline-note` on <html>, which
 * lifts what else sits over the bar (the snackbar, a plugin's accessory, Chat's composer) and the scroll ends, so
 * nothing covers it. The live region stays mounted, so the note is announced, politely, as it appears.
 */
export function OfflineNote() {
  const online = useOnline();
  const { t } = useT();
  useEffect(() => {
    const root = document.documentElement;
    if (online) root.style.removeProperty("--offline-note");
    else root.style.setProperty("--offline-note", NOTE_SPACE);
    return () => root.style.removeProperty("--offline-note");
  }, [online]);
  return (
    <div role="status" aria-live="polite" className="flex justify-center">
      <AnimatePresence initial={false}>
        {!online && (
          <motion.p
            key="offline"
            initial={{ opacity: 0, y: 8 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: 8 }}
            transition={fast}
            className="mb-2 h-8 max-w-full truncate rounded-full border border-hairline bg-frosted px-4 text-label-medium leading-8 text-label2 backdrop-blur-xl"
          >
            {t("superin_offline_banner")}
          </motion.p>
        )}
      </AnimatePresence>
    </div>
  );
}
```

- [ ] **Step 7: Mount it and lift the bottom chrome.** In `web/src/shell/Shell.tsx`:

Add the import `import { OfflineNote } from "./OfflineNote";`.

Replace `TAB_SCROLL` (l.104-105) with:

```ts
const TAB_SCROLL =
  "flex h-full flex-col overflow-y-auto pt-[max(16px,env(safe-area-inset-top))] pb-[calc(62px+16px+max(8px,calc(env(safe-area-inset-bottom)-16px))+var(--offline-note,0px))] transition-[padding] duration-200";
```

In the tab bar container (l.284-286), put the note above the bar:

```tsx
      <div className="absolute inset-x-0 bottom-0 px-4 pt-2 pb-[max(8px,calc(env(safe-area-inset-bottom)-16px))] [[data-keyboard]_&]:hidden">
        <OfflineNote />
        <CapsuleTabBar selected={litTab(screen, lastTab)} onSelect={(r) => navigate(r, { replace: true })} />
      </div>
```

In the `SnackbarHost` className (l.292), change the two non-keyboard offsets, and leave the two keyboard ones as they are:
- `bottom-[calc(62px+8px+max(8px,calc(env(safe-area-inset-bottom)-16px)))]` becomes `bottom-[calc(62px+8px+max(8px,calc(env(safe-area-inset-bottom)-16px))+var(--offline-note,0px))]`;
- `[[data-accessory]_&]:bottom-[calc(62px+8px+max(8px,calc(env(safe-area-inset-bottom)-16px))+56px)]` becomes `[[data-accessory]_&]:bottom-[calc(62px+8px+max(8px,calc(env(safe-area-inset-bottom)-16px))+56px+var(--offline-note,0px))]`.

Extend the comment above the host with one sentence: "While offline it also clears the offline note (`--offline-note`, OfflineNote)."

In `web/src/shell/DetailChrome.tsx` (l.54), the scroll column's `pb-[calc(62px+16px+max(8px,calc(env(safe-area-inset-bottom)-16px)))]` becomes `pb-[calc(62px+16px+max(8px,calc(env(safe-area-inset-bottom)-16px))+var(--offline-note,0px))] transition-[padding] duration-200`.

In `web/src/shell/chat/ChatScreen.tsx` (l.426), the composer column's class becomes:

```tsx
      <div className="flex flex-col gap-2 px-4 pt-2 pb-[calc(62px+16px+max(8px,calc(env(safe-area-inset-bottom)-16px))+var(--offline-note,0px))] transition-[padding] duration-200 [[data-keyboard]_&]:pb-2 [[data-keyboard]_&]:transition-none">
```

The transition is off while a keyboard is up, so the composer never trails the iOS keyboard.

In `web/src/platform/ui/PluginScaffold.tsx` (l.29), the accessory box's `bottom-[calc(62px+8px+max(8px,calc(env(safe-area-inset-bottom)-16px)))]` becomes `bottom-[calc(62px+8px+max(8px,calc(env(safe-area-inset-bottom)-16px))+var(--offline-note,0px))]`. It already has `transition-[bottom] duration-200`. In the component's KDoc, after "…not over it.", add: "Offline it rides above the shell's offline note (`--offline-note`)."

- [ ] **Step 8: Visual check.** Create `web/src/app/scratch/page.tsx`:

```tsx
"use client";
import { useMemo, useState } from "react";
import { MotionConfig } from "motion/react";
import { I18nProvider, makeTranslator, useT } from "@/platform/i18n";
import { AccessoryButton, PluginScaffold } from "@/platform/ui/PluginScaffold";
import { SnackbarHost, SnackbarProvider, useSnackbar } from "@/platform/ui/Snackbar";
import { CapsuleTabBar } from "@/shell/CapsuleTabBar";
import { OfflineNote } from "@/shell/OfflineNote";

// Plan 5 Task 1 scratch: the bottom chrome as SignedIn and DetailChrome lay it out. Deleted before the commit.
function Chrome({ onLocale }: { onLocale: () => void }) {
  const { t } = useT();
  const snackbar = useSnackbar();
  return (
    <div className="relative h-full">
      <div className="flex h-full flex-col overflow-y-auto pt-[calc(env(safe-area-inset-top)+62px)] pb-[calc(62px+16px+max(8px,calc(env(safe-area-inset-bottom)-16px))+var(--offline-note,0px))] transition-[padding] duration-200">
        <PluginScaffold accessory={<AccessoryButton icon="superin_ic_add" label="Add" onClick={() => {}} />}>
          <div className="flex gap-4 px-4">
            <button type="button" className="text-tint" onClick={() => snackbar.show({ text: t("superin_offline_write") })}>
              snackbar
            </button>
            <button type="button" className="text-tint" onClick={onLocale}>
              en/vi
            </button>
          </div>
          {Array.from({ length: 30 }, (_, i) => (
            <p key={i} className="px-4 py-2 text-body-large text-label">
              Row {i + 1}
            </p>
          ))}
        </PluginScaffold>
      </div>
      <div className="absolute inset-x-0 bottom-0 px-4 pt-2 pb-[max(8px,calc(env(safe-area-inset-bottom)-16px))]">
        <OfflineNote />
        <CapsuleTabBar selected="apps" onSelect={() => {}} />
      </div>
      <SnackbarHost className="absolute inset-x-4 transition-[bottom] duration-200 bottom-[calc(62px+8px+max(8px,calc(env(safe-area-inset-bottom)-16px))+var(--offline-note,0px))] [[data-accessory]_&]:bottom-[calc(62px+8px+max(8px,calc(env(safe-area-inset-bottom)-16px))+56px+var(--offline-note,0px))]" />
    </div>
  );
}

export default function Scratch() {
  const [vi, setVi] = useState(false);
  const translator = useMemo(() => makeTranslator(vi ? "vi" : "en"), [vi]);
  return (
    <I18nProvider value={translator}>
      <MotionConfig reducedMotion="user">
        <SnackbarProvider>
          <div className="fixed inset-0 bg-grouped">
            <Chrome onLocale={() => setVi(!vi)} />
          </div>
        </SnackbarProvider>
      </MotionConfig>
    </I18nProvider>
  );
}
```

Run `cd web && npm run dev -- -p 3100`, and open `http://localhost:3100/scratch` at 375×812.
- Take the page offline with `javascript_tool`:

  ```js
  Object.defineProperty(navigator, "onLine", { configurable: true, get: () => false }); dispatchEvent(new Event("offline")); getComputedStyle(document.documentElement).getPropertyValue("--offline-note")
  ```

  Expected: `"40px"`.
- Bring it back online:

  ```js
  Object.defineProperty(navigator, "onLine", { configurable: true, get: () => true }); dispatchEvent(new Event("online")); getComputedStyle(document.documentElement).getPropertyValue("--offline-note")
  ```

  Expected: `""`.

Check, in light and in dark:
- Offline:
  - the note fades and rises in just above the tab bar, with an 8px gap;
  - the Add accessory slides up by the same 40px and never overlaps the note.
- Tap "snackbar": the snackbar sits above the accessory and never covers the note or the accessory.
- Scroll to the end: "Row 30" clears the accessory.
- Back online: the note fades out, and the accessory and snackbar slide back down.
- Tap "en/vi" while offline: the Vietnamese line fits on one line at 375 wide, or ends in an ellipsis inside its capsule. It never overflows the screen. Report which.
- With reduced motion (DevTools rendering emulation, or the OS setting), the note only fades.

Save `.superpowers/screens/web-pwa/p5-t1-{online,offline,offline-snackbar,offline-vi}-{light,dark}.png`. Delete `web/src/app/scratch/`, and stop the server.

- [ ] **Step 9: Run the gates.** From `web/`: `npm run typecheck && npm run lint && npm test && npm run build`. From the root: `uv run python tools/lint/check_isolation.py`. Expected: all PASS.

- [ ] **Step 10: Commit.**

```bash
git add platform/android/sdk/src/main/res/values/strings.xml platform/android/sdk/src/main/res/values-vi/strings.xml web/src/generated/strings/en.json web/src/generated/strings/vi.json web/src/platform/online.ts web/src/platform/online.test.ts web/src/shell/OfflineNote.tsx web/src/shell/Shell.tsx web/src/shell/DetailChrome.tsx web/src/shell/chat/ChatScreen.tsx web/src/platform/ui/PluginScaffold.tsx
git commit -m "feat(web): an offline note above the tab bar, and the online state behind it" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 2: Offline is read-only — writes refused, loads quiet, the add, install and send controls rest

**Files:**
- Modify (tests beside each):
  - `web/src/platform/screenState.ts` (+`.test.ts`): add `loadFailed`;
  - `web/src/platform/PluginController.ts` (+`.test.ts`): `guarded` (l.63-77), `launchLoad` (l.79-97), new `refusedOffline` and private `attempt`;
  - `web/src/platform/fakeHttp.ts`: add `setOnline`;
  - `web/src/apps/expenses/ExpensesController.ts` (`mutate`, l.124-137) (+test), `web/src/apps/journal/JournalController.ts` (`mutate`, l.104-117) (+test), `web/src/apps/habits/HabitsController.ts` (`mutate`, l.124-137) (+test), `web/src/apps/shopping/ShoppingController.ts` (`delete`, `mutate`) (+test);
  - `web/src/apps/{expenses/ExpenseCardController,habits/HabitCardController,reminders/ReminderCardController,shopping/ShoppingCardController,todo/TodoCardController}.ts` (+tests);
  - `web/src/shell/store/StoreController.ts` (`mutate`, l.176-209) (+test);
  - `web/src/shell/store/NotificationsController.ts` (`setEnabled`, l.52-80) (+test);
  - `web/src/shell/chat/ChatController.ts` (`send`, `retry`, `deleteConversation`, `report`) (+test);
  - `web/src/platform/ui/PluginScaffold.tsx` (`AccessoryField`, `AccessoryButton`);
  - `web/src/shell/store/StoreActionButton.tsx`;
  - `web/src/shell/chat/ChatScreen.tsx` (`ChatScreenProps`, `ChatRoute`, `canSend` l.203).
- Scratch (deleted before the commit): `web/src/app/scratch/page.tsx`

**Interfaces:**
- Consumes: `isOnline`, `OFFLINE_WRITE`, `useOnline` (Task 1); `failing`, `ScreenState` (`platform/screenState.ts`); `toUserMessage`.
- Produces, in `web/src/platform/screenState.ts`:
  ```ts
  /** offline && data → { ...s, refreshing: false }; anything else → failing(s, message, reload). */
  export function loadFailed<T>(s: ScreenState<T>, message: UserMessage, offline: boolean, reload?: boolean /* true */): ScreenState<T>;
  ```
- Produces, on `PluginController<C>`:
  ```ts
  protected refusedOffline(): boolean;   // offline: updateState(failing(s, OFFLINE_WRITE)) and true; online: false
  protected guarded(block, opts?): Promise<boolean>;   // unchanged signature; offline → refusedOffline(), block never runs
  private attempt(block, opts: { reload?: boolean; current?: () => boolean }, load: boolean): Promise<boolean>;
  // launchLoad: unchanged signature; never refused; a failure goes through loadFailed(…, !isOnline(), reload)
  ```
- Produces, in `web/src/platform/fakeHttp.ts` (tests only): `export function setOnline(online: boolean): void`. It stubs `navigator` as `{ onLine: online }` until the test finishes.
- Produces `ChatScreenProps.online: boolean`. `ChatRoute` passes `useOnline()`.
- Behaviour other tasks rely on:
  - an offline write sends no request;
  - a flagged write (`writing`) stays usable after an offline refusal;
  - an offline load over data leaves `{ ...data, refreshing: false }` with no `error`.

- [ ] **Step 1: Add the test helper.** Append to `web/src/platform/fakeHttp.ts`, and add `import { onTestFinished, vi } from "vitest";` at its top:

```ts
/** Stubs navigator.onLine (what isOnline reads) for the rest of the test. */
export function setOnline(online: boolean): void {
  vi.stubGlobal("navigator", { onLine: online });
  onTestFinished(() => void vi.unstubAllGlobals());
}
```

- [ ] **Step 2: Write the failing platform tests.**

In `web/src/platform/screenState.test.ts`, change the import from `./screenState` to `import { errorShown, failing, loadFailed, refreshing, type ScreenState } from "./screenState";`, and append:

```ts
test("a load that fails offline over content keeps it quietly and stops the pull", () => {
  const shown: ScreenState<number> = { kind: "data", value: 1, refreshing: true };
  expect(loadFailed(shown, msg, true)).toEqual({ kind: "data", value: 1, refreshing: false });
});

test("a load that fails online, or over nothing, is failing()", () => {
  const shown: ScreenState<number> = { kind: "data", value: 1 };
  expect(loadFailed(shown, msg, false)).toEqual(failing(shown, msg, true));
  expect(loadFailed(shown, msg, false, false)).toEqual(failing(shown, msg, false));
  expect(loadFailed({ kind: "loading" }, msg, true)).toEqual({ kind: "error", message: msg });
});
```

In `web/src/platform/PluginController.test.ts`, add the imports `import { setOnline } from "./fakeHttp";` and `import { OFFLINE_WRITE } from "./online";`, and append:

```ts
/** A Probe with one write, through guarded. */
class Writer extends Probe {
  ran = 0;
  write(): Promise<boolean> {
    return this.guarded(async () => void this.ran++);
  }
}

test("offline, a write runs nothing and says it needs a connection over the content", async () => {
  const c = new Writer(async () => ["a"]);
  c.refresh();
  await flush();
  setOnline(false);
  expect(await c.write()).toBe(false);
  expect(c.ran).toBe(0);
  expect(c.getState()).toEqual({ kind: "data", value: { rows: ["a"] }, error: OFFLINE_WRITE, refreshing: false, reloadFailed: false });
});

test("offline, a load that fails over content keeps it and says nothing", async () => {
  const c = new Probe(async () => ["a"]);
  c.refresh();
  await flush();
  setOnline(false);
  c.load = () => Promise.reject(new TypeError("Failed to fetch"));
  c.refresh();
  await flush();
  expect(c.getState()).toEqual({ kind: "data", value: { rows: ["a"] }, refreshing: false });
});

test("offline, a first load that fails is still the connection error, with nothing to keep", async () => {
  setOnline(false);
  const c = new Probe(() => Promise.reject(new TypeError("Failed to fetch")));
  c.refresh();
  await flush();
  expect(c.getState()).toEqual({ kind: "error", message: { key: "superin_error_network" } });
});
```

- [ ] **Step 3: Run them.** `cd web && npm test -- src/platform/screenState.test.ts src/platform/PluginController.test.ts`. Expected: FAIL:
  - `loadFailed` is not exported;
  - the offline write runs (`ran` is 1);
  - the offline reload shows an error.

  (The third new `PluginController` test, with nothing to keep, already passes: it pins that `loadFailed` from `loading` is still the error screen.)

- [ ] **Step 4: Implement the platform half.**

Append to `web/src/platform/screenState.ts`:

```ts
/**
 * A load's failure. Offline over standing content (what the last load or the offline copy showed) it keeps that
 * content, says nothing and stops the pull's spinner: the shell's offline note already says why (spec decision 4).
 * Anything else is failing(), with Retry by default.
 */
export function loadFailed<T>(s: ScreenState<T>, message: UserMessage, offline: boolean, reload = true): ScreenState<T> {
  return offline && s.kind === "data" ? { ...s, refreshing: false } : failing(s, message, reload);
}
```

In `web/src/platform/PluginController.ts`:
- change the screenState import to `import { errorShown, failing, loadFailed, type ScreenState } from "./screenState";`;
- add `import { isOnline, OFFLINE_WRITE } from "./online";`.

Then replace `guarded` (l.63-77) with:

```ts
  /**
   * Offline is read-only (spec decision 4): offline this shows "Needs a connection" where a failed write shows its
   * error, and answers true, so the caller starts nothing. `guarded` asks it first. A write that takes a flag before
   * `guarded` (a `writing` bit or set) asks it before taking the flag: a refused block never runs, so it could never
   * release one.
   */
  protected refusedOffline(): boolean {
    if (isOnline()) return false;
    this.updateState((s) => failing(s, OFFLINE_WRITE));
    return true;
  }

  /** Kotlin's launchGuarded: true when `block` finished, the scope is alive and `current()` holds; a throw
   *  becomes failing(toUserMessage(e, messages), reload) unless aborted or no longer current. Offline it runs
   *  nothing (refusedOffline). */
  protected async guarded(
    block: (signal: AbortSignal) => Promise<void>,
    opts: { reload?: boolean; current?: () => boolean } = {},
  ): Promise<boolean> {
    if (this.refusedOffline()) return false;
    return this.attempt(block, opts, false);
  }

  /** `guarded`'s body, shared with `launchLoad`. `load` marks the screen's one load, never refused, whose failure
   *  offline over standing content says nothing (loadFailed). */
  private async attempt(
    block: (signal: AbortSignal) => Promise<void>,
    { reload = false, current = () => true }: { reload?: boolean; current?: () => boolean },
    load: boolean,
  ): Promise<boolean> {
    const signal = this.scope.signal;
    try {
      await block(signal);
      return !signal.aborted && current();
    } catch (e) {
      if (!signal.aborted && current()) {
        const message = toUserMessage(e, this.messages);
        this.updateState((s) => (load ? loadFailed(s, message, !isOnline(), reload) : failing(s, message, reload)));
      }
      return false;
    }
  }
```

In `launchLoad` (l.79-97), the inner call becomes:

```ts
      return await this.attempt(() => block(job.signal), { reload, current: () => !job.signal.aborted }, true);
```

Also extend `launchLoad`'s KDoc with: "Never refused offline: a load that fails offline over content keeps it, quietly."

- [ ] **Step 5: Run the platform tests.** `cd web && npm test -- src/platform`. Expected: PASS. The existing `PluginController` tests are unchanged.

- [ ] **Step 6: Write the failing plugin tests.** In each file below:
  - add `setOnline` to the existing `@/platform/fakeHttp` import;
  - add `import { OFFLINE_WRITE } from "@/platform/online";`;
  - append the test.

`web/src/apps/expenses/ExpensesController.test.ts`:

```ts
test("offline, a save sends nothing, says it needs a connection, and the next save online still goes out", async () => {
  const { c, log } = await server();
  c.refresh();
  await flush();
  const input = { amount: "5", currency: "USD", title: "Tea", category: "food", spent_on: "2026-10-05" } as const;
  setOnline(false);
  c.create(input);
  await flush();
  expect(log.filter((l) => !l.startsWith("GET"))).toEqual([]);
  expect(data(c).error).toEqual(OFFLINE_WRITE);
  setOnline(true);
  c.create(input);
  await flush();
  expect(log.filter((l) => l.startsWith("POST"))).toHaveLength(1);
});
```

`web/src/apps/journal/JournalController.test.ts`:

```ts
test("offline, a save sends nothing, says it needs a connection, and the next save online still goes out", async () => {
  const { c, log } = await server();
  c.refresh();
  await flush();
  setOnline(false);
  c.create(RUN);
  await flush();
  expect(log.filter((l) => !l.startsWith("GET"))).toEqual([]);
  expect(data(c).error).toEqual(OFFLINE_WRITE);
  setOnline(true);
  c.create(RUN);
  await flush();
  expect(log.filter((l) => l.startsWith("POST"))).toHaveLength(1);
});
```

`web/src/apps/habits/HabitsController.test.ts`:

```ts
test("offline, a check-in sends nothing, says it needs a connection, and the next one online still goes out", async () => {
  const { http, seen } = await fakeHttp((req) => json(200, req.method === "GET" ? [habit("1")] : habit("1", { checked_today: true })));
  const c = new HabitsController(createHabitsApi(http), () => "2026-10-07");
  c.refresh();
  await flush();
  setOnline(false);
  c.toggle("1", "2026-10-07", true);
  await flush();
  expect(seen.map((r) => r.method)).toEqual(["GET"]);
  expect(c.getState()).toMatchObject({ kind: "data", error: OFFLINE_WRITE });
  setOnline(true);
  c.toggle("1", "2026-10-07", true);
  await flush();
  expect(seen.map((r) => r.method)).toEqual(["GET", "PUT", "GET"]);
});
```

`web/src/apps/shopping/ShoppingController.test.ts`:

```ts
test("offline, a tick and a swipe send nothing and keep the row; online the tick still goes out", async () => {
  const listed = [item("i1")];
  const { http, seen } = await fakeHttp((req) =>
    json(200, req.method === "GET" ? { items: listed } : item("i1", "Item i1", { checked: true })));
  const c = new ShoppingController(createShoppingApi(http));
  c.refresh();
  await flush();
  setOnline(false);
  c.setChecked("i1", true);
  expect(c.delete(listed[0])).toBe(false);
  await flush();
  expect(seen.map((r) => r.method)).toEqual(["GET"]);
  expect(c.getState()).toMatchObject({ kind: "data", value: { items: listed }, error: OFFLINE_WRITE });
  setOnline(true);
  c.setChecked("i1", true);
  await flush();
  expect(seen.map((r) => r.method)).toEqual(["GET", "PATCH", "GET"]);
});
```

Run `cd web && npm test -- src/apps/expenses/ExpensesController.test.ts src/apps/journal/JournalController.test.ts src/apps/habits/HabitsController.test.ts src/apps/shopping/ShoppingController.test.ts`. Expected: FAIL. The refusal itself already holds through `guarded`, but the second, online write never goes out, because the flag the refused write took is still set. In Shopping, the swipe also took the row off.

- [ ] **Step 7: Refuse before the flag.**
  - In `ExpensesController.mutate` and `JournalController.mutate`, `if (this.writing) return;` becomes `if (this.writing || this.refusedOffline()) return;`.
  - In `HabitsController.mutate` and `ShoppingController.mutate`, `if (this.writing.has(key)) return;` becomes `if (this.writing.has(key) || this.refusedOffline()) return;`.
  - In `ShoppingController.delete`, `if (this.writing.has(item.id)) return false;` becomes `if (this.writing.has(item.id) || this.refusedOffline()) return false;`.
  - Add one sentence to each of these four `mutate` KDocs: "Offline it is refused before the flag is taken (refusedOffline): a refused block never runs, so it could not release one."
  - In `delete`'s KDoc, change "False when dropped (a write on the item is in flight)" to "False when dropped (a write on the item is in flight, or offline)".

Run the four test files again. Expected: PASS.

- [ ] **Step 8: Write the failing card tests.** In each card test file:
  - add `setOnline` to its `@/platform/fakeHttp` import;
  - add `import { OFFLINE_WRITE } from "@/platform/online";`;
  - append the test.

`web/src/apps/todo/TodoCardController.test.ts`:

```ts
test("offline, a tick sends nothing, keeps the box as it was, and says it needs a connection", async () => {
  const { http, seen } = await fakeHttp(() => json(200, {}));
  const c = new TodoCardController(createTodoApi(http), "t1", false);
  setOnline(false);
  c.toggle();
  await flush();
  expect(seen).toHaveLength(0);
  expect(c.getState()).toEqual({ done: false, pending: false, error: OFFLINE_WRITE });
});
```

`web/src/apps/shopping/ShoppingCardController.test.ts`:

```ts
test("offline, a tick sends nothing, keeps the row unticked, and says it needs a connection", async () => {
  const { http, seen } = await fakeHttp(() => json(200, {}));
  const c = new ShoppingCardController(createShoppingApi(http));
  setOnline(false);
  c.toggle("i1");
  await flush();
  expect(seen).toHaveLength(0);
  expect(c.getState()).toEqual({ checked: new Set(), pending: new Set(), error: OFFLINE_WRITE });
});
```

`web/src/apps/habits/HabitCardController.test.ts`:

```ts
test("offline, Undo sends nothing, keeps the week as it was, and says it needs a connection", async () => {
  const { http, seen } = await fakeHttp(() => json(200, {}));
  const week = [false, false, false, false, false, false, true];
  const c = new HabitCardController(
    createHabitsApi(http),
    { habitId: "h1", name: "Run", day: "2026-10-05", streak: 2, week, event: "checked_in", cardId: null },
    () => "2026-10-05",
  );
  setOnline(false);
  c.toggle();
  await flush();
  expect(seen).toHaveLength(0);
  expect(c.getState()).toEqual({ streak: 2, week, checked: true, pending: false, error: OFFLINE_WRITE });
});
```

`web/src/apps/expenses/ExpenseCardController.test.ts`:

```ts
test("offline, Delete sends nothing and says it needs a connection", async () => {
  const { http, seen } = await fakeHttp(() => json(200, {}));
  const c = new ExpenseCardController(createExpensesApi(http), "e1");
  setOnline(false);
  c.delete();
  await flush();
  expect(seen).toHaveLength(0);
  expect(c.getState()).toEqual({ deleted: false, pending: false, error: OFFLINE_WRITE });
});
```

`web/src/apps/reminders/ReminderCardController.test.ts`:

```ts
test("offline, Delete reads and sends nothing and says it needs a connection", async () => {
  const { http, seen } = await fakeHttp(() => json(200, { items: [] }));
  const c = new ReminderCardController(createRemindersApi(http), "r1");
  setOnline(false);
  c.delete();
  await flush();
  expect(seen).toHaveLength(0);
  expect(c.getState()).toEqual({ id: "r1", deleted: false, canUndo: false, pending: false, error: OFFLINE_WRITE });
});
```

Run `cd web && npm test -- src/apps`. Expected: FAIL, 5 tests: each card sends its request.

- [ ] **Step 9: Refuse in the five card controllers.** In each, add `import { isOnline, OFFLINE_WRITE } from "@/platform/online";`.

`ExpenseCardController.run` and `ReminderCardController.run`, right after `if (this.state.pending) return;`:

```ts
    // Offline is read-only (spec decision 4): nothing starts, and the card says why.
    if (!isOnline()) {
      this.set({ ...this.state, error: OFFLINE_WRITE });
      return;
    }
```

`HabitCardController.toggle`, right after `if (before.pending) return;`:

```ts
    // Offline is read-only (spec decision 4): nothing starts, and the card says why.
    if (!isOnline()) {
      this.set({ ...before, error: OFFLINE_WRITE });
      return;
    }
```

`ShoppingCardController.toggle`, right after `if (this.state.pending.has(id)) return;`, and `TodoCardController.toggle`, right after `if (this.state.pending) return;`:

```ts
    // Offline is read-only (spec decision 4): nothing starts, and the card says why.
    if (!isOnline()) {
      this.set({ ...this.state, error: OFFLINE_WRITE });
      return;
    }
```

Run `cd web && npm test -- src/apps`. Expected: PASS.

- [ ] **Step 10: Write the failing shell tests.** In each file below:
  - add `import { setOnline } from "@/platform/fakeHttp";` (each of these files defines its own `json` and `flush`, so import nothing else from there);
  - add `import { OFFLINE_WRITE } from "@/platform/online";`;
  - append the tests.

`web/src/shell/store/StoreController.test.ts`:

```ts
test("offline, an install sends nothing, nothing goes pending, and the catalogue says it needs a connection", async () => {
  const { api, calls } = fakeApi();
  const c = make(api);
  c.refresh();
  await flush();
  setOnline(false);
  c.install("todo");
  expect(calls.install).toEqual([]);
  expect(data(c).value.pending.size).toBe(0);
  expect(data(c).error).toEqual(OFFLINE_WRITE);
});
```

`web/src/shell/store/NotificationsController.test.ts`:

```ts
test("offline, a switch does not move, asks nothing and sends nothing", async () => {
  const seen: string[] = [];
  let asked = 0;
  const c = await controller(
    (req) => (seen.push(req.method), req.method === "GET" ? json(200, PREFS_BODY) : noContent()),
    () => void asked++,
  );
  c.refresh();
  await flush();
  setOnline(false);
  c.setEnabled("calendar", true);
  await flush();
  expect(c.getState()).toEqual({ todo: true, calendar: false });
  expect(seen).toEqual(["GET"]);
  expect(asked).toBe(0);
});
```

`web/src/shell/chat/ChatController.test.ts`:

```ts
test("offline, a send sends nothing, adds no bubble, and says it needs a connection", async () => {
  const api = fakeApi(() => events({ type: "done" } as ChatEvent));
  const c = make(api);
  setOnline(false);
  c.send("hi");
  await flush();
  expect(api.sends).toHaveLength(0);
  expect(c.getState().messages).toEqual([]);
  expect(c.getState().streaming).toBe(false);
  expect(c.getState().error).toEqual(OFFLINE_WRITE);
});

test("offline, Retry sends nothing and stays offered for when the connection is back", async () => {
  let attempt = 0;
  const api = fakeApi(async function* () {
    attempt++;
    if (attempt <= 2) throw new ChatStreamTruncatedError();
    yield { type: "done" } as ChatEvent;
  });
  const c = make(api);
  c.send("x");
  await flush();
  await flush();
  setOnline(false);
  c.retry();
  await flush();
  expect(api.sends).toHaveLength(2);
  expect(c.getState()).toMatchObject({ retryable: true, error: OFFLINE_WRITE });
  setOnline(true);
  c.retry();
  await flush();
  expect(api.sends).toHaveLength(3);
  expect(api.sends[2][2]).toBe(api.sends[0][2]);
});

test("offline, a report and a delete send nothing and say they need a connection", async () => {
  let reports = 0;
  let deletes = 0;
  const api = fakeApi(() => events(), {
    conversations: async () => ({ items: [{ id: "c1", title: "Milk", updated_at: "2026-10-04T01:00:00Z" }], next_cursor: null }) as never,
    report: async () => void reports++,
    deleteConversation: async () => void deletes++,
  });
  const c = make(api);
  c.openHistory();
  await flush();
  setOnline(false);
  c.report("m1", "other", "");
  c.deleteConversation("c1");
  await flush();
  expect([reports, deletes]).toEqual([0, 0]);
  expect(c.getState().notice).toEqual(OFFLINE_WRITE);
  expect(c.getState().history).toMatchObject({ kind: "data", value: { items: [{ id: "c1" }] }, error: OFFLINE_WRITE });
});
```

Run `cd web && npm test -- src/shell/store src/shell/chat/ChatController.test.ts`. Expected: FAIL, 5 tests.

- [ ] **Step 11: Refuse in the shell controllers.**

`web/src/shell/store/StoreController.ts`:
- add `import { isOnline, OFFLINE_WRITE } from "@/platform/online";`;
- in `mutate`, right after `if (this.snap.pending.has(appId)) return;`, add:

```ts
    // Offline is read-only (spec decision 4): nothing goes pending, and the catalogue says why, as a failed install would.
    if (!isOnline()) {
      this.write((s) => ({ ...s, screen: failing(s.screen, OFFLINE_WRITE) }));
      return;
    }
```

`install` still asks for the notification permission before `mutate` refuses. That path is reachable offline only from First apps, right after a sign-in, and the OS dialog is harmless.

`web/src/shell/store/NotificationsController.ts`:
- add `import { isOnline } from "@/platform/online";`;
- make the first lines of `setEnabled`:

```ts
  setEnabled(appId: string, enabled: boolean): void {
    // Offline is read-only (spec decision 4): the switch stays where it was, nothing is asked or sent, and the shell's
    // offline note says why; this controller has no error line (NotificationsViewModel.kt has none either).
    if (!isOnline()) return;
    // MainActivity's onToggleNotifications: switching one on asks for the OS permission first, inside the tap.
```

`web/src/shell/chat/ChatController.ts`:
- add `import { isOnline, OFFLINE_WRITE } from "@/platform/online";`;
- in `send`, after `if (this.state.streaming || text.trim() === "") return;`:

```ts
    // Offline is read-only (spec decision 4): nothing is sent and no bubble appears; the error row says why.
    if (!isOnline()) {
      this.update((s) => ({ ...s, error: OFFLINE_WRITE }));
      return;
    }
```

- in `retry`, after `if (!turn || this.state.streaming) return;` (before `this.failedTurn = null`):

```ts
    // Offline the turn stays failed, its Retry still offered for when the connection is back.
    if (!isOnline()) {
      this.update((s) => ({ ...s, error: OFFLINE_WRITE }));
      return;
    }
```

- make the first lines of `deleteConversation`:

```ts
  deleteConversation(id: string): void {
    // Offline the row stays, and the sheet says why over its list, as a failed delete does.
    if (!isOnline()) {
      this.update((s) => (s.history?.kind === "data" ? { ...s, history: failing(s.history, OFFLINE_WRITE) } : s));
      return;
    }
```

- make the first lines of `report`:

```ts
  report(messageId: string, reason: ReportReason, note: string): void {
    // Offline nothing is sent; the outcome line says why.
    if (!isOnline()) {
      this.update((s) => ({ ...s, notice: OFFLINE_WRITE }));
      return;
    }
```

Run `cd web && npm test -- src/shell`. Expected: PASS.

- [ ] **Step 12: The controls that rest offline.**

In `web/src/platform/ui/PluginScaffold.tsx`, add `import { useOnline } from "../online";`. Then:
- in `AccessoryField`, add `const online = useOnline();` as the first line of the body, and change the input's `disabled={disabled}` to `disabled={disabled || !online}`;
- in `AccessoryButton`, add `const online = useOnline();` as the first line of the body, and change the button's `disabled={disabled}` to `disabled={disabled || !online}`;
- add one sentence to each KDoc: "Offline it rests (spec decision 4: no write starts offline)."

In `web/src/shell/store/StoreActionButton.tsx`, add `import { useOnline } from "@/platform/online";`. In the body, after `const name = …`, add `const online = useOnline();` and then `// Offline, Install rests (spec decision 4); Open and Upgrade only navigate, so they stay. Dimmed, unlike busy, which keeps its colours under the spinner.` followed by `const resting = action === "install" && !online;`. Then:
- `disabled={busy}` becomes `disabled={busy || resting}`;
- the className template becomes `` `relative z-10 grid min-h-10 shrink-0 place-items-center rounded-full px-5 text-label-large transition-opacity duration-200 ${resting ? "opacity-38" : ""} ${colors(variant, action)}` ``.

In `web/src/shell/chat/ChatScreen.tsx`:
- in `ChatScreenProps`, after `entitlement`, add:

  ```ts
    /** False while the browser is offline: the composer cannot send (spec decision 4). */
    online: boolean;
  ```

- add `online` to `ChatScreen`'s destructured props, after `entitlement`;
- `const canSend = !state.streaming && draft.trim() !== "";` (l.203) becomes `const canSend = online && !state.streaming && draft.trim() !== "";`;
- in `ChatRoute`:
  - add `import { useOnline } from "@/platform/online";`;
  - add `const online = useOnline();` after `const state = useChatState(controller);`;
  - pass `online={online}` to `<ChatScreen`.

The send button already eases with `transition-opacity duration-200 disabled:opacity-40`.

- [ ] **Step 13: Visual check.** Create `web/src/app/scratch/page.tsx`:

```tsx
"use client";
import { useState } from "react";
import { MotionConfig } from "motion/react";
import { AccessoryButton, AccessoryField } from "@/platform/ui/PluginScaffold";
import { StoreActionButton } from "@/shell/store/StoreActionButton";

// Plan 5 Task 2 scratch: the controls that rest offline. Deleted before the commit.
export default function Scratch() {
  const [text, setText] = useState("Milk");
  return (
    <MotionConfig reducedMotion="user">
      <div className="fixed inset-0 flex flex-col gap-4 bg-grouped p-4">
        <AccessoryButton icon="superin_ic_add" label="Add expense" onClick={() => {}} />
        <AccessoryField value={text} onChange={setText} placeholder="Add item" onSubmit={() => {}} />
        <div className="flex gap-2">
          <StoreActionButton action="install" busy={false} onAction={() => {}} variant="gray" />
          <StoreActionButton action="open" busy={false} onAction={() => {}} variant="gray" />
          <StoreActionButton action="install" busy={false} onAction={() => {}} variant="tint" />
        </div>
      </div>
    </MotionConfig>
  );
}
```

At `http://localhost:3100/scratch`, 375×812, take the page offline and back with the two `javascript_tool` snippets from Task 1 Step 8. Check, in light and in dark:
- offline:
  - Add expense and the field ease to 38%, and the field takes no focus;
  - both Installs ease to 38% and do nothing on tap;
  - Open stays as it was;
- online again: everything eases back.

Save `.superpowers/screens/web-pwa/p5-t2-{online,offline}-{light,dark}.png`. Delete `web/src/app/scratch/`, and stop the server.

- [ ] **Step 14: Run the gates.** From `web/`: `npm run typecheck && npm run lint && npm test && npm run build`. From the root: `uv run python tools/lint/check_isolation.py`. Expected: all PASS, with every pre-existing test unchanged.

- [ ] **Step 15: Commit.**

```bash
git add web/src/platform/screenState.ts web/src/platform/screenState.test.ts web/src/platform/PluginController.ts web/src/platform/PluginController.test.ts web/src/platform/fakeHttp.ts web/src/apps/expenses/ExpensesController.ts web/src/apps/expenses/ExpensesController.test.ts web/src/apps/journal/JournalController.ts web/src/apps/journal/JournalController.test.ts web/src/apps/habits/HabitsController.ts web/src/apps/habits/HabitsController.test.ts web/src/apps/shopping/ShoppingController.ts web/src/apps/shopping/ShoppingController.test.ts web/src/apps/expenses/ExpenseCardController.ts web/src/apps/expenses/ExpenseCardController.test.ts web/src/apps/habits/HabitCardController.ts web/src/apps/habits/HabitCardController.test.ts web/src/apps/reminders/ReminderCardController.ts web/src/apps/reminders/ReminderCardController.test.ts web/src/apps/shopping/ShoppingCardController.ts web/src/apps/shopping/ShoppingCardController.test.ts web/src/apps/todo/TodoCardController.ts web/src/apps/todo/TodoCardController.test.ts web/src/shell/store/StoreController.ts web/src/shell/store/StoreController.test.ts web/src/shell/store/NotificationsController.ts web/src/shell/store/NotificationsController.test.ts web/src/shell/chat/ChatController.ts web/src/shell/chat/ChatController.test.ts web/src/platform/ui/PluginScaffold.tsx web/src/shell/store/StoreActionButton.tsx web/src/shell/chat/ChatScreen.tsx
git commit -m "feat(web): offline is read-only: writes say they need a connection, and add, install and send rest" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 3: The snapshot store, the `PluginController` hook, and the 7 plugins' keys

**Files:**
- Create: `web/src/platform/snapshots.ts`, `web/src/platform/snapshots.test.ts`
- Modify:
  - `web/src/platform/fakeHttp.ts` (add `memSnapshots`);
  - `web/src/platform/PluginController.ts` (+`.test.ts`): `launchLoad`, plus new `snapshotKey` and `snapshotOf`;
  - `web/src/apps/{todo/TodoController,notes/NotesController,reminders/RemindersController,shopping/ShoppingController,habits/HabitsController,expenses/ExpensesController,journal/JournalController}.ts` (+ each `.test.ts`).

**Interfaces:**
- Consumes: `PluginController.attempt` and `loadFailed` (Task 2); `setOnline` (Task 2); idb-keyval `createStore`, `get`, `set`, `entries`, `delMany`, `clear` and `UseStore` (6.3.0, checked in `node_modules/idb-keyval/dist/index.d.ts`).
- Produces, in `web/src/platform/snapshots.ts`:
  ```ts
  export const SNAPSHOT_MAX_AGE_MS: number;                       // 7 days
  export type SnapshotTable = {                                   // the five idb-keyval calls; tests install a Map
    get(key: string): Promise<unknown>; set(key: string, value: unknown): Promise<void>;
    entries(): Promise<[IDBValidKey, unknown][]>; delMany(keys: IDBValidKey[]): Promise<void>; clear(): Promise<void>;
  };
  export function setSnapshotTable(t: SnapshotTable | null): void;   // tests only; null = IndexedDB again
  export const canSnapshot: () => boolean;                         // a test table, or IndexedDB exists
  export const snapshotEpoch: () => number;
  export function readSnapshot<T>(key: string): Promise<T | undefined>;     // undefined: none, ≥ 7 days, or failed
  export function writeSnapshot(key: string, value: unknown, since?: number): Promise<void>;  // never rejects
  export function deleteSnapshot(key: string): Promise<void>;       // forgets one key; never rejects
  export function clearSnapshots(): Promise<void>;                 // bumps the epoch, then clears
  export function pruneSnapshots(): Promise<void>;                 // deletes expired and malformed entries
  ```
- Produces, on `PluginController<C>`:
  ```ts
  protected snapshotKey(): string | null;   // default null: nothing saved
  protected snapshotOf(content: C): C;      // default identity
  ```
- Produces, in `web/src/platform/fakeHttp.ts` (tests only): `export function memSnapshots(): Map<string, unknown>`. It installs a Map table until the test finishes and returns the Map.
- Produces the plugin keys:
  - `"todo"`, `"reminders"`, `"shopping"`, `"habits"`;
  - `"notes"`, only when there is no query and no tag;
  - `` `expenses:${month}` `` and `` `journal:${month}` `` (`YYYY-MM`).
- **Plain data, checked per type.** Every field is a string, number, boolean, null, array or plain object, so all survive structured clone:
  - `TodoContent { tasks: TodoTask[] (API JSON), hasMore }`;
  - `NotesContent { notes: NoteRow { id, title, body, tags: string[], updatedAtMillis: number }[], hasMore, query, tag, tags }`;
  - `RemindersContent { items: Reminder[] (API JSON) }`;
  - `ShoppingContent { items: ShoppingItem[] (API JSON) }`;
  - `HabitsContent { habits: Habit[] (API JSON), today, detail }`, saved with `detail: null`;
  - `ExpensesContent { month, currentMonth, items: Expense[], totals, previousTotals: CurrencyTotal[] (API JSON), selectedCurrency }`;
  - `JournalContent { month, currentMonth, entries: Entry[] (API JSON) }`.

- [ ] **Step 1: Write the failing store tests.** Append to `web/src/platform/fakeHttp.ts`, and add `import { setSnapshotTable } from "./snapshots";` at its top:

```ts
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
```

Create `web/src/platform/snapshots.test.ts`:

```ts
import { afterEach, expect, onTestFinished, test, vi } from "vitest";
import { memSnapshots } from "./fakeHttp";
import {
  canSnapshot, clearSnapshots, deleteSnapshot, pruneSnapshots, readSnapshot, setSnapshotTable, SNAPSHOT_MAX_AGE_MS, snapshotEpoch,
  writeSnapshot,
} from "./snapshots";

afterEach(() => void vi.useRealTimers());

test("a snapshot reads back as it was written, and another key reads as none", async () => {
  memSnapshots();
  await writeSnapshot("todo", { tasks: [{ id: "1" }], hasMore: false });
  expect(await readSnapshot("todo")).toEqual({ tasks: [{ id: "1" }], hasMore: false });
  expect(await readSnapshot("notes")).toBeUndefined();
});

test("a snapshot 7 days old is never shown, and pruning deletes it", async () => {
  const saved = memSnapshots();
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-10-01T00:00:00Z"));
  await writeSnapshot("old", 1);
  vi.setSystemTime(new Date("2026-10-07T23:59:00Z"));
  await writeSnapshot("young", 2);
  expect(await readSnapshot("old")).toBe(1);
  vi.setSystemTime(new Date(Date.parse("2026-10-01T00:00:00Z") + SNAPSHOT_MAX_AGE_MS));
  expect(await readSnapshot("old")).toBeUndefined();
  expect(await readSnapshot("young")).toBe(2);
  await pruneSnapshots();
  expect([...saved.keys()]).toEqual(["young"]);
});

test("a clear forgets everything, and a write begun before it never lands", async () => {
  const saved = memSnapshots();
  await writeSnapshot("todo", 1);
  const before = snapshotEpoch();
  await clearSnapshots();
  expect(saved.size).toBe(0);
  await writeSnapshot("habits", 2, before);
  expect(saved.size).toBe(0);
  await writeSnapshot("habits", 3);
  expect(await readSnapshot("habits")).toBe(3);
});

test("an entry that is not a snapshot reads as none and is pruned", async () => {
  const saved = memSnapshots();
  saved.set("junk", "not a snapshot");
  expect(await readSnapshot("junk")).toBeUndefined();
  await pruneSnapshots();
  expect(saved.size).toBe(0);
});

test("a table that throws reads as empty and never rejects", async () => {
  const blocked = async (): Promise<never> => {
    throw new Error("IndexedDB blocked");
  };
  setSnapshotTable({ get: blocked, set: blocked, entries: blocked, delMany: blocked, clear: blocked });
  onTestFinished(() => setSnapshotTable(null));
  expect(await readSnapshot("todo")).toBeUndefined();
  await expect(writeSnapshot("todo", 1)).resolves.toBeUndefined();
  await expect(clearSnapshots()).resolves.toBeUndefined();
  await expect(pruneSnapshots()).resolves.toBeUndefined();
});

test("without IndexedDB and with no table installed there is nothing to snapshot", () => {
  expect(canSnapshot()).toBe(false);
});

test("a snapshot can be forgotten on its own", async () => {
  const saved = memSnapshots();
  await writeSnapshot("a", 1);
  await writeSnapshot("b", 2);
  await deleteSnapshot("a");
  expect([...saved.keys()]).toEqual(["b"]);
});
```

- [ ] **Step 2: Run them.** `cd web && npm test -- src/platform/snapshots.test.ts`. Expected: FAIL, because `./snapshots` cannot be resolved.

- [ ] **Step 3: Implement** `web/src/platform/snapshots.ts`:

```ts
import { clear, createStore, delMany, entries, get, set, type UseStore } from "idb-keyval";

/**
 * The offline copy (spec §4, "persisted … with a 7-day max age"): the content each screen loaded last, under a key the
 * screen names, in IndexedDB database "superin-cache", store "snapshots" (its own database: the session's tokens and
 * the worker's language stay in idb-keyval's default one). A value goes in by structured clone, so it is plain data
 * only: no class instance, function, Set or AbortController. Best effort throughout: a cache that fails is an empty
 * cache, and no caller waits on a write.
 */
export const SNAPSHOT_MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000;

type Saved = { savedAt: number; value: unknown };

/** The five idb-keyval calls this file makes; tests install a Map-backed one (node has no IndexedDB). */
export type SnapshotTable = {
  get(key: string): Promise<unknown>;
  set(key: string, value: unknown): Promise<void>;
  entries(): Promise<[IDBValidKey, unknown][]>;
  delMany(keys: IDBValidKey[]): Promise<void>;
  clear(): Promise<void>;
};

let db: UseStore | undefined;
// Opened on first use, never at import: the page may never need it, and node has no indexedDB.
const store = (): UseStore => (db ??= createStore("superin-cache", "snapshots"));
const idbTable: SnapshotTable = {
  get: (k) => get(k, store()),
  set: (k, v) => set(k, v, store()),
  entries: () => entries(store()),
  delMany: (ks) => delMany(ks, store()),
  clear: () => clear(store()),
};
let table: SnapshotTable = idbTable;
/** Bumped by every clear: a write a load started before a sign-out must not land after it. */
let epoch = 0;

/** Tests only: a table of their own, or null for IndexedDB again. */
export function setSnapshotTable(t: SnapshotTable | null): void {
  table = t ?? idbTable;
}

/**
 * Whether there is anywhere to keep a snapshot: a test's table, or IndexedDB. Callers skip the read, and its await,
 * when there is not, so in node every test that installs no table runs exactly as it did before snapshots existed.
 */
export const canSnapshot = (): boolean => table !== idbTable || typeof indexedDB !== "undefined";

/** The epoch now: a load takes it when it starts and hands it to writeSnapshot when it lands. */
export const snapshotEpoch = (): number => epoch;

const fresh = (s: unknown): s is Saved =>
  typeof s === "object" && s !== null && typeof (s as Saved).savedAt === "number" &&
  Date.now() - (s as Saved).savedAt < SNAPSHOT_MAX_AGE_MS;

/** What was saved under `key`, or undefined: nothing saved, saved 7 days ago or more, or IndexedDB failed. */
export async function readSnapshot<T>(key: string): Promise<T | undefined> {
  if (!canSnapshot()) return undefined;
  try {
    const saved = await table.get(key);
    return fresh(saved) ? (saved.value as T) : undefined;
  } catch {
    return undefined;
  }
}

/** Saves `value` under `key`, stamped now. Dropped when a clear came after `since`. Never rejects. */
export async function writeSnapshot(key: string, value: unknown, since = epoch): Promise<void> {
  if (since !== epoch || !canSnapshot()) return;
  try {
    await table.set(key, { savedAt: Date.now(), value });
  } catch {}
}

/** Forgets one snapshot: what a delete of its subject calls. Never rejects. */
export async function deleteSnapshot(key: string): Promise<void> {
  if (!canSnapshot()) return;
  try {
    await table.delMany([key]);
  } catch {}
}

/** Forgets every snapshot: the shell calls it when the session ends, so the next account never sees this one's data. */
export async function clearSnapshots(): Promise<void> {
  epoch++;
  try {
    await table.clear();
  } catch {}
}

/** Deletes every snapshot past its age, and anything that is not one: once per boot, so nothing unshowable is kept. */
export async function pruneSnapshots(): Promise<void> {
  try {
    const stale = (await table.entries()).filter(([, s]) => !fresh(s)).map(([k]) => k);
    if (stale.length > 0) await table.delMany(stale);
  } catch {}
}
```

- [ ] **Step 4: Run the store tests.** `cd web && npm test -- src/platform/snapshots.test.ts`. Expected: PASS, 7 tests.

- [ ] **Step 5: Write the failing hook tests.** In `web/src/platform/PluginController.test.ts`:
- change the fakeHttp import to `import { memSnapshots, setOnline } from "./fakeHttp";`;
- add `import { clearSnapshots, writeSnapshot } from "./snapshots";`;
- append:

```ts
/** A Probe saved under "probe", keeping only its first row (snapshotOf). */
class Kept extends Probe {
  protected override snapshotKey(): string | null {
    return "probe";
  }
  protected override snapshotOf(content: Rows): Rows {
    return { rows: content.rows.slice(0, 1) };
  }
}

test("a cold open paints the saved content, then the server's answer replaces it and is saved", async () => {
  const saved = memSnapshots();
  await writeSnapshot("probe", { rows: ["old"] });
  const gate = Promise.withResolvers<string[]>();
  const c = new Kept(() => gate.promise);
  c.refresh();
  await flush();
  expect(c.getState()).toEqual({ kind: "data", value: { rows: ["old"] } });
  gate.resolve(["new", "more"]);
  await flush();
  expect(c.getState()).toEqual({ kind: "data", value: { rows: ["new", "more"] } });
  expect(saved.get("probe")).toMatchObject({ value: { rows: ["new"] } });
});

test("offline, a cold open shows the saved content and no error", async () => {
  memSnapshots();
  await writeSnapshot("probe", { rows: ["old"] });
  setOnline(false);
  const c = new Kept(() => Promise.reject(new TypeError("Failed to fetch")));
  c.refresh();
  await flush();
  expect(c.getState()).toEqual({ kind: "data", value: { rows: ["old"] }, refreshing: false });
});

test("online, a failed load over the saved content says why and offers Retry", async () => {
  memSnapshots();
  await writeSnapshot("probe", { rows: ["old"] });
  const c = new Kept(() => Promise.reject(new ApiError("internal_error", 500)));
  c.refresh();
  await flush();
  expect(c.getState()).toMatchObject({ kind: "data", value: { rows: ["old"] }, error: { key: expect.any(String) }, reloadFailed: true });
});

test("a controller with no key reads and saves nothing", async () => {
  const saved = memSnapshots();
  const c = new Probe(async () => ["a"]);
  c.refresh();
  await flush();
  expect(saved.size).toBe(0);
});

test("a load that lands after the session ended saves nothing", async () => {
  const saved = memSnapshots();
  const gate = Promise.withResolvers<string[]>();
  const c = new Kept(() => gate.promise);
  c.refresh();
  await flush();
  await clearSnapshots();
  gate.resolve(["a"]);
  await flush();
  expect(saved.size).toBe(0);
});
```

Run `cd web && npm test -- src/platform/PluginController.test.ts`. Expected: FAIL, because `snapshotKey` is not a member to override and nothing is painted or saved.

- [ ] **Step 6: Implement the hook.** In `web/src/platform/PluginController.ts`, add `import { canSnapshot, readSnapshot, snapshotEpoch, writeSnapshot } from "./snapshots";`. Add these two members right before `launchLoad`:

```ts
  /**
   * The key this screen's content is saved under for offline (spec §4), or null to save nothing: a plugin opts in,
   * and a key per month or per filter keeps one content from standing in for another. Read once, as a load starts,
   * so the copy a load paints and the one it saves are the same.
   */
  protected snapshotKey(): string | null {
    return null;
  }

  /** What of the content is worth saving: an open sheet or a page cursor means nothing on the next open. */
  protected snapshotOf(content: C): C {
    return content;
  }
```

Replace `launchLoad` with:

```ts
  /** `guarded` as the screen's one load: it supersedes the load before it, and `block`'s signal also
   *  aborts when a later load starts, so a stale response is dropped at its next signal check. Never refused
   *  offline: a load that fails offline over content keeps it, quietly. A first load paints the saved copy
   *  (snapshotKey) before it asks, and a load that lands saves what it shows. */
  protected async launchLoad(block: (signal: AbortSignal) => Promise<void>, { reload = false } = {}): Promise<boolean> {
    this.loadJob?.abort();
    const job = new AbortController();
    this.loadJob = job;
    // A child of the scope by hand: AbortSignal.any needs iOS 17.4, older than the PWA's floor.
    const scope = this.scope.signal;
    if (scope.aborted) job.abort();
    else scope.addEventListener("abort", () => job.abort(), { once: true, signal: job.signal });
    const key = canSnapshot() ? this.snapshotKey() : null;
    const epoch = snapshotEpoch();
    try {
      // Before the request, never beside it: offline, iOS rejects a fetch before IndexedDB has even opened.
      if (key !== null && this.state.kind === "loading") {
        const saved = await readSnapshot<C>(key);
        if (job.signal.aborted) return false;
        if (saved !== undefined && this.state.kind === "loading") this.set({ kind: "data", value: saved });
      }
      const ok = await this.attempt(() => block(job.signal), { reload, current: () => !job.signal.aborted }, true);
      if (ok && key !== null && this.state.kind === "data") void writeSnapshot(key, this.snapshotOf(this.state.value), epoch);
      return ok;
    } finally {
      if (this.loadJob === job) this.loadJob = null;
    }
  }
```

Run `cd web && npm test -- src/platform`. Expected: PASS.

- [ ] **Step 7: Write the failing plugin key tests.** In each file below:
  - add `memSnapshots` to the existing `@/platform/fakeHttp` import;
  - append the test.

`web/src/apps/todo/TodoController.test.ts`:

```ts
test("the list is saved under todo without its Load more, and a cold open paints it before the server answers", async () => {
  const saved = memSnapshots();
  const first = await make(() => page([task("1", "a")], "c1"));
  first.c.refresh();
  await flush();
  expect(saved.get("todo")).toMatchObject({ value: { tasks: [{ id: "1", title: "a" }], hasMore: false } });
  const cold = await make(() => new Promise<Response>(() => {}));
  cold.c.refresh();
  await flush();
  expect(cold.c.getState()).toEqual({ kind: "data", value: { tasks: [task("1", "a")], hasMore: false } });
});
```

`web/src/apps/reminders/RemindersController.test.ts`:

```ts
test("the list is saved under reminders, and a cold open paints it before the server answers", async () => {
  const saved = memSnapshots();
  const first = await make(() => list(reminder("r1", "2026-10-06T09:00:00Z")));
  first.c.refresh();
  await flush();
  expect(saved.get("reminders")).toMatchObject({ value: { items: [{ id: "r1" }] } });
  const cold = await make(() => new Promise<Response>(() => {}));
  cold.c.refresh();
  await flush();
  expect(ids(cold.c)).toEqual(["r1"]);
});
```

`web/src/apps/shopping/ShoppingController.test.ts`:

```ts
test("the list is saved under shopping, and a cold open paints it before the server answers", async () => {
  const saved = memSnapshots();
  const { http } = await fakeHttp(() => json(200, { items: [item("i1")] }));
  const c = new ShoppingController(createShoppingApi(http));
  c.refresh();
  await flush();
  expect(saved.get("shopping")).toMatchObject({ value: { items: [{ id: "i1" }] } });
  const { http: silent } = await fakeHttp(() => new Promise<Response>(() => {}));
  const cold = new ShoppingController(createShoppingApi(silent));
  cold.refresh();
  await flush();
  expect(ids(cold)).toEqual(["i1"]);
});
```

`web/src/apps/habits/HabitsController.test.ts`:

```ts
test("the list is saved under habits without the open sheet, and a cold open paints it", async () => {
  const saved = memSnapshots();
  const { http } = await fakeHttp((req) => json(200, new URL(req.url).pathname.endsWith("/stats") ? STATS : [habit("1")]));
  const c = new HabitsController(createHabitsApi(http), () => "2026-10-07");
  c.refresh();
  await flush();
  c.openHabit("1");
  await flush();
  c.refresh();
  await flush();
  expect(saved.get("habits")).toMatchObject({ value: { habits: [{ id: "1" }], today: "2026-10-07", detail: null } });
  const { http: silent } = await fakeHttp(() => new Promise<Response>(() => {}));
  const cold = new HabitsController(createHabitsApi(silent), () => "2026-10-07");
  cold.refresh();
  await flush();
  expect(cold.getState()).toMatchObject({ kind: "data", value: { habits: [{ id: "1" }], detail: null } });
});
```

`web/src/apps/notes/NotesController.test.ts`:

```ts
test("only the unfiltered list is saved, without its Load more", async () => {
  const saved = memSnapshots();
  const { http } = await fakeHttp(() => page([note("1")], "c1"));
  const c = new NotesController(createNotesApi(http), 0);
  c.refresh();
  await flush();
  expect(saved.get("notes")).toMatchObject({ value: { notes: [{ id: "1" }], hasMore: false, query: "", tag: null } });
  saved.clear();
  c.search("milk");
  await flush();
  c.selectTag("home");
  await flush();
  expect(saved.size).toBe(0);
});
```

`web/src/apps/expenses/ExpensesController.test.ts`:

```ts
test("each month is saved under its own key, and a cold open on that month paints it", async () => {
  const saved = memSnapshots();
  const { http } = await fakeHttp(() => month([row("1", "5")]));
  const c = new ExpensesController(createExpensesApi(http), clock);
  c.refresh();
  await flush();
  c.previousMonth();
  await flush();
  expect([...saved.keys()].sort()).toEqual(["expenses:2026-09", "expenses:2026-10"]);
  const { http: silent } = await fakeHttp(() => new Promise<Response>(() => {}));
  const cold = new ExpensesController(createExpensesApi(silent), clock, "2026-09");
  cold.refresh();
  await flush();
  expect(cold.getState()).toMatchObject({ kind: "data", value: { month: "2026-09", items: [{ id: "1" }] } });
});
```

`web/src/apps/journal/JournalController.test.ts`:

```ts
test("each month is saved under its own key, and a cold open on that month paints it", async () => {
  const saved = memSnapshots();
  const { c } = await server({ "2026-10": [row("1")] });
  c.refresh();
  await flush();
  expect([...saved.keys()]).toEqual(["journal:2026-10"]);
  const { http: silent } = await fakeHttp(() => new Promise<Response>(() => {}));
  const cold = new JournalController(createJournalApi(silent), clock);
  cold.refresh();
  await flush();
  expect(content(cold).entries.map((e) => e.id)).toEqual(["1"]);
});
```

Run `cd web && npm test -- src/apps`. Expected: FAIL, 7 tests: nothing is saved.

- [ ] **Step 8: Give each plugin its key.** Add the members right after each constructor.

`TodoController`:

```ts
  /** The first page, kept for offline (Plan 5); saved without Load more, since its cursor is not kept. */
  protected override snapshotKey(): string | null {
    return "todo";
  }

  protected override snapshotOf(content: TodoContent): TodoContent {
    return { ...content, hasMore: false };
  }
```

`NotesController`:

```ts
  /** Only the unfiltered list is kept for offline: a search or a tag must not stand in for it on the next open. */
  protected override snapshotKey(): string | null {
    return this.query === "" && this.tag === null ? "notes" : null;
  }

  /** Saved without Load more, since its cursor is not kept. */
  protected override snapshotOf(content: NotesContent): NotesContent {
    return { ...content, hasMore: false };
  }
```

`RemindersController`:

```ts
  /** The whole list, kept for offline (Plan 5). */
  protected override snapshotKey(): string | null {
    return "reminders";
  }
```

`ShoppingController`:

```ts
  /** The whole list, kept for offline (Plan 5). */
  protected override snapshotKey(): string | null {
    return "shopping";
  }
```

`HabitsController`:

```ts
  /** The list, kept for offline (Plan 5); saved with no sheet open, or the next open would reopen it. */
  protected override snapshotKey(): string | null {
    return "habits";
  }

  protected override snapshotOf(content: HabitsContent): HabitsContent {
    return { ...content, detail: null };
  }
```

`ExpensesController`:

```ts
  /** One copy per month for offline (Plan 5): a chat card's month opens on its own copy. */
  protected override snapshotKey(): string | null {
    return `expenses:${this.month}`;
  }
```

`JournalController`:

```ts
  /** One copy per month for offline (Plan 5): a chat card's month opens on its own copy. */
  protected override snapshotKey(): string | null {
    return `journal:${this.month}`;
  }
```

Run `cd web && npm test -- src/apps`. Expected: PASS.

- [ ] **Step 9: Run the gates.** From `web/`: `npm run typecheck && npm run lint && npm test && npm run build`. From the root: `uv run python tools/lint/check_isolation.py`. Expected: all PASS, with every pre-existing test unchanged.

  `canSnapshot()` is false in node unless a test installs a table, so no existing test gains an `await` (Ruling P5-3). If an existing test still fails, use superpowers:systematic-debugging. Do not edit it to fit.

- [ ] **Step 10: Commit.**

```bash
git add web/src/platform/snapshots.ts web/src/platform/snapshots.test.ts web/src/platform/fakeHttp.ts web/src/platform/PluginController.ts web/src/platform/PluginController.test.ts web/src/apps/todo/TodoController.ts web/src/apps/todo/TodoController.test.ts web/src/apps/notes/NotesController.ts web/src/apps/notes/NotesController.test.ts web/src/apps/reminders/RemindersController.ts web/src/apps/reminders/RemindersController.test.ts web/src/apps/shopping/ShoppingController.ts web/src/apps/shopping/ShoppingController.test.ts web/src/apps/habits/HabitsController.ts web/src/apps/habits/HabitsController.test.ts web/src/apps/expenses/ExpensesController.ts web/src/apps/expenses/ExpensesController.test.ts web/src/apps/journal/JournalController.ts web/src/apps/journal/JournalController.test.ts
git commit -m "feat(web): plugin screens keep their last content for 7 days and show it offline" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: Shell snapshots, the wipe at session end, the prune at boot, and re-reading when back online

**Files:**
- Modify (tests beside each):
  - `web/src/shell/store/StoreController.ts` (`loadCatalog`, l.223-241);
  - `web/src/shell/activity/ActivityController.ts` (`refresh`, l.40-60);
  - `web/src/shell/billing/EntitlementController.ts` (`refresh`, l.38-52);
  - `web/src/shell/store/NotificationsController.ts` (`refresh`, l.37-50);
  - `web/src/shell/chat/ChatController.ts`: `openHistory`, `deleteConversation`, `loadConversation`, the end of `runTurn`, and a new private `showConversation`;
  - `web/src/shell/services.ts` (`onSessionEnd` in `wireServices`, l.95-104) (+`services.test.ts`);
  - `web/src/platform/PluginController.ts` (`usePluginController`, l.118-123);
  - `web/src/shell/Shell.tsx` (`boot`, `SignedIn`).

**Interfaces:**
- Consumes:
  - `canSnapshot`, `readSnapshot`, `writeSnapshot`, `deleteSnapshot`, `clearSnapshots`, `pruneSnapshots`, `memSnapshots` (Task 3);
  - `loadFailed`, `setOnline` (Task 2);
  - `isOnline`, `onReconnect` (Task 1).
- Produces these shell keys, each with its plain-data check:
  - `"shell:store"`: `StoreAppOut[]` (API JSON). It never holds `pending`, which is a `Set`.
  - `"shell:activity"`: `ActivityContent { items: ActivityOut[] (API JSON), nextCursor: string | null }`.
  - `"shell:entitlement"`: `EntitlementOut` (API JSON).
  - `"shell:notifications"`: `Readonly<Record<string, boolean>>`.
  - `"shell:chat-history"`: `ChatHistoryContent { items: ConversationRow { id, title, updatedAtMillis: number }[], nextCursor }`.
  - `` `shell:chat:${conversationId}` ``: `{ messages: ChatMessage[], cursor: string | null }`. A `ChatMessage` is `{ text, fromUser, id, displayKey, cards: ChatCard[] (API JSON), steps: { tool, ok }[], suggestedApps: string[], at: number }`.
- Behaviour:
  - Each shell load paints its copy first when it has nothing to show.
  - Store, Activity and the history sheet fail quietly offline over content (`loadFailed`).
  - The entitlement and the switches stay silent as before.
  - A conversation's copy paints only while offline (Ruling P5-6).
  - `onSessionEnd` calls `clearSnapshots()`. `boot()` calls `pruneSnapshots()` once.
  - `usePluginController<T extends { dispose(): void; refresh(): void }>` re-reads on reconnect, and `SignedIn` refreshes `storeApps`, `notifications`, `activity` and `entitlement` on reconnect.

- [ ] **Step 1: Write the failing tests.** In each file below:
  - add `import { memSnapshots, setOnline } from "@/platform/fakeHttp";`, or only `memSnapshots` where `setOnline` is not used and is not already imported from Task 2;
  - append the tests.

`web/src/shell/store/StoreController.test.ts`:

```ts
test("a cold open paints the catalogue saved last time, and offline it stays, quietly", async () => {
  const saved = memSnapshots();
  const first = make(fakeApi({ listApps: () => Promise.resolve(INSTALLED) }).api);
  first.refresh();
  await flush();
  expect(saved.get("shell:store")).toMatchObject({ value: INSTALLED });
  setOnline(false);
  const cold = make(fakeApi({ listApps: () => Promise.reject(new TypeError("Failed to fetch")) }).api);
  cold.refresh();
  await flush();
  expect(cold.getState()).toMatchObject({ kind: "data", value: { apps: INSTALLED } });
  expect(data(cold).error).toBeUndefined();
  expect(cold.entitledAppIds()).toEqual(new Set(["todo"]));
});
```

`web/src/shell/activity/ActivityController.test.ts`:

```ts
test("a cold open paints the first page saved last time, and offline it stays, quietly", async () => {
  const saved = memSnapshots();
  const first = vm(async () => page("a1", null));
  first.c.refresh();
  await flush();
  expect(saved.get("shell:activity")).toMatchObject({ value: { items: [{ id: "a1" }], nextCursor: null } });
  setOnline(false);
  const cold = vm(() => Promise.reject(new TypeError("Failed to fetch")));
  cold.c.refresh();
  await flush();
  expect(ids(cold.c)).toEqual(["a1"]);
  expect(data(cold.c).error).toBeUndefined();
});
```

`web/src/shell/billing/EntitlementController.test.ts`:

```ts
test("until the server answers, the plan saved last time stands; a failed read keeps it", async () => {
  const saved = memSnapshots();
  const first = make(async () => PREMIUM_PLAN);
  first.c.signIn();
  await flush();
  expect(saved.get("shell:entitlement")).toMatchObject({ value: PREMIUM_PLAN });
  const cold = make(() => Promise.reject(new TypeError("Failed to fetch")));
  cold.c.signIn();
  await flush();
  expect(cold.c.getState()).toEqual(PREMIUM_PLAN);
});
```

`web/src/shell/store/NotificationsController.test.ts`:

```ts
test("until the server answers, the switches saved last time show, and the next visit asks again", async () => {
  const saved = memSnapshots();
  const first = await controller(() => json(200, PREFS_BODY));
  first.refresh();
  await flush();
  expect(saved.get("shell:notifications")).toMatchObject({ value: { todo: true, calendar: false } });
  let asks = 0;
  const cold = await controller(() => (asks++, Promise.reject(new TypeError("Failed to fetch"))));
  cold.refresh();
  await flush();
  expect(cold.getState()).toEqual({ todo: true, calendar: false });
  cold.refreshIfUnloaded();
  await flush();
  expect(asks).toBe(2);
});
```

`web/src/shell/chat/ChatController.test.ts`. Its `memSnapshots` import goes beside the Task 2 `setOnline` import:

```ts
test("the history saved last time shows at once; offline it stays, quietly", async () => {
  const saved = memSnapshots();
  const rows = { items: [{ id: "c1", title: "Milk", updated_at: "2026-10-04T01:00:00Z" }], next_cursor: null };
  const first = make(fakeApi(() => events(), { conversations: async () => rows as never }));
  first.openHistory();
  await flush();
  expect(saved.get("shell:chat-history")).toMatchObject({ value: { items: [{ id: "c1", title: "Milk" }], nextCursor: null } });
  setOnline(false);
  const cold = make(fakeApi(() => events(), { conversations: () => Promise.reject(new TypeError("Failed to fetch")) }));
  cold.openHistory();
  await flush();
  expect(cold.getState().history).toMatchObject({ kind: "data", value: { items: [{ id: "c1", title: "Milk" }] } });
  expect(cold.getState().history).not.toHaveProperty("error");
});

test("offline, a conversation opened before shows its saved transcript", async () => {
  const saved = memSnapshots();
  const stored = { items: [{ id: "m1", role: "user", content: "hi", created_at: "2026-10-04T01:00:00Z" }], next_cursor: null };
  const first = make(fakeApi(() => events(), { messages: async () => stored as never }));
  first.loadConversation("c1");
  await flush();
  expect(saved.get("shell:chat:c1")).toMatchObject({ value: { messages: [{ id: "m1", text: "hi" }], cursor: null } });
  setOnline(false);
  const cold = make(fakeApi(() => events(), { messages: () => Promise.reject(new TypeError("Failed to fetch")) }));
  cold.loadConversation("c1");
  await flush();
  expect(cold.getState().messages.map((m) => m.text)).toEqual(["hi"]);
  expect(cold.getState().error).toBeNull();
  expect(cold.getState().history).toBeNull();
});

test("a finished turn saves the transcript under its conversation", async () => {
  const saved = memSnapshots();
  const c = make(fakeApi(() =>
    events({ type: "text", text: "a" } as ChatEvent, { type: "done", conversation_id: "c9", message_id: "m2" } as ChatEvent)));
  c.send("hi");
  await flush();
  expect(saved.get("shell:chat:c9")).toMatchObject({ value: { messages: [{ text: "hi" }, { text: "a", id: "m2" }] } });
});
```

`web/src/shell/services.test.ts`:

```ts
test("the session end forgets every offline copy", async () => {
  const saved = memSnapshots();
  const s = await wired();
  s.storeApps.refresh();
  await flush();
  expect(saved.has("shell:store")).toBe(true);
  s.store.clearSession(s.store.snapshot()!);
  await flush();
  expect(saved.size).toBe(0);
});
```

Run `cd web && npm test -- src/shell`. Expected: FAIL, 8 tests: nothing is saved or painted, and nothing is wiped.

- [ ] **Step 2: The catalogue.** In `web/src/shell/store/StoreController.ts`:
- add `import { canSnapshot, readSnapshot, writeSnapshot } from "@/platform/snapshots";`;
- add `isOnline` to the Task 2 online import;
- add `loadFailed` to the screenState import;
- import `type StoreAppOut` beside `StoreApi` from `./storeApi`;
- below `SIGNED_OUT`, add:

```ts
/** The catalogue's offline copy (Plan 5): its rows only, never the in-flight set. */
const SNAPSHOT = "shell:store";
```

Replace `loadCatalog` with:

```ts
  private async loadCatalog(id: number, signal: AbortSignal): Promise<void> {
    // One microtask first, as Kotlin's dispatched launch: refreshes in the same turn send one request.
    await Promise.resolve();
    const current = () => !signal.aborted && id === this.loadId;
    if (!current()) return;
    // With nothing to show yet, the catalogue saved last time first, so My apps and the chat cards work offline.
    if (canSnapshot() && this.snap.screen.kind === "loading") {
      const saved = await readSnapshot<StoreAppOut[]>(SNAPSHOT);
      if (!current()) return;
      if (saved !== undefined && this.snap.screen.kind === "loading") {
        this.write((s) => ({ ...s, screen: { kind: "data", value: { apps: saved, pending: NONE } } }));
      }
    }
    let screen: (s: ScreenState<StoreContent>) => ScreenState<StoreContent>;
    let loaded: StoreAppOut[] | null = null;
    try {
      const apps = await this.api.listApps();
      loaded = apps;
      // The catalogue replaced, `pending` kept: a mutation still in flight is not this response's business.
      screen = () => ({ kind: "data", value: { apps, pending: NONE } });
    } catch (e) {
      // A refresh that fails over a standing catalogue keeps it and offers Retry; offline it says nothing.
      const message = toUserMessage(e);
      screen = (s) => loadFailed(s, message, !isOnline());
    }
    if (!current()) return;
    this.loading = false;
    this.write((s) => ({ ...s, screen: screen(s.screen) }));
    if (loaded !== null) void writeSnapshot(SNAPSHOT, loaded);
  }
```

- [ ] **Step 3: The activity.** In `web/src/shell/activity/ActivityController.ts`:
- add `import { isOnline } from "@/platform/online";` and `import { canSnapshot, readSnapshot, writeSnapshot } from "@/platform/snapshots";`;
- add `loadFailed` to the screenState import;
- below `type Job = object;`, add `/** The feed's first page, kept for offline (Plan 5); My apps' Recent activity row reads it too. */` and `const SNAPSHOT = "shell:activity";`.

Replace `refresh` with:

```ts
  /** The first page. Over standing rows it refreshes in place, so the strip never blinks. */
  refresh(): void {
    const job: Job = {};
    this.refreshJob = job;
    // A page fetched for the old cursor must not land on the fresh list.
    this.loadMoreJob = null;
    this.update(refreshing);
    const signal = this.scope.signal;
    const current = () => !signal.aborted && this.refreshJob === job;
    void (async () => {
      // With nothing to show yet, the page saved last time first.
      if (canSnapshot() && this.state.kind === "loading") {
        const saved = await readSnapshot<ActivityContent>(SNAPSHOT);
        if (!current()) return;
        if (saved !== undefined && this.state.kind === "loading") this.update(() => ({ kind: "data", value: saved }));
      }
      let next: (s: ScreenState<ActivityContent>) => ScreenState<ActivityContent>;
      let loaded: ActivityContent | null = null;
      try {
        const page = await this.api.activity();
        const content: ActivityContent = { items: page.items, nextCursor: page.next_cursor ?? null };
        loaded = content;
        next = () => ({ kind: "data", value: content });
      } catch (e) {
        const message = toUserMessage(e);
        next = (s) => loadFailed(s, message, !isOnline());
      }
      if (!current()) return;
      this.update(next);
      if (loaded !== null) void writeSnapshot(SNAPSHOT, loaded);
    })();
  }
```

- [ ] **Step 4: The plan.** In `web/src/shell/billing/EntitlementController.ts`:
- add `import { canSnapshot, readSnapshot, writeSnapshot } from "@/platform/snapshots";`;
- above the class, add `/** The plan as last read, kept for offline (Plan 5): a premium app stays open with no network. */` and `const SNAPSHOT = "shell:entitlement";`.

Replace `refresh`'s body with:

```ts
    // A signed-out account reads no plan (see signOut).
    if (!this.active) return;
    const id = ++this.readId;
    const signal = this.scope.signal;
    const current = () => !signal.aborted && id === this.readId;
    void (async () => {
      // Until the server answers, the plan saved last time.
      if (canSnapshot() && this.plan === null) {
        const saved = await readSnapshot<EntitlementOut>(SNAPSHOT);
        if (!current()) return;
        if (saved !== undefined && this.plan === null) this.set(saved);
      }
      try {
        const plan = await this.api.entitlement();
        if (!current()) return;
        this.set(plan);
        void writeSnapshot(SNAPSHOT, plan);
      } catch {
        // Keep the last known plan; see the KDoc.
      }
    })();
```

- [ ] **Step 5: The switches.** In `web/src/shell/store/NotificationsController.ts`:
- add `import { canSnapshot, readSnapshot, writeSnapshot } from "@/platform/snapshots";`;
- below `const NONE`, add `/** The switches as last read, kept for offline (Plan 5). */` and `const SNAPSHOT = "shell:notifications";`.

Replace `refresh` with:

```ts
  /** Supersedes any load in flight: only the newest may write. */
  refresh(): void {
    const id = ++this.loadId;
    const signal = this.scope.signal;
    const current = () => !signal.aborted && id === this.loadId;
    void (async () => {
      // Until the server answers, the switches saved last time. `loaded` stays false, so the next visit asks again;
      // a switch flipped meanwhile is newer than the copy.
      if (canSnapshot() && !this.loaded) {
        const saved = await readSnapshot<Prefs>(SNAPSHOT);
        if (!current()) return;
        if (saved !== undefined && !this.loaded && this.pending.size === 0) this.update(() => saved);
      }
      try {
        const out = await this.api.prefs();
        if (!current()) return;
        const prefs: Prefs = Object.fromEntries(out.prefs.map((p) => [p.app_id, p.enabled]));
        this.update(() => prefs);
        this.loaded = true;
        void writeSnapshot(SNAPSHOT, prefs);
      } catch {
        // The Apps tab keeps working without toggles when this optional list fails.
      }
    })();
  }
```

- [ ] **Step 6: The chat history and the conversations.** In `web/src/shell/chat/ChatController.ts`:
- add `import { canSnapshot, deleteSnapshot, readSnapshot, writeSnapshot } from "@/platform/snapshots";`;
- change the screenState import to `import { failing, loadFailed, type ScreenState } from "@/platform/screenState";`.

Below `REATTACH_DELAY_MS`, add:

```ts
/** The history sheet's first page, kept for offline (Plan 5). */
const HISTORY_SNAPSHOT = "shell:chat-history";
/** One conversation's transcript, kept for offline: saved when it loads and when a turn in it ends. */
const conversationKey = (id: string) => `shell:chat:${id}`;
type SavedConversation = { messages: ChatMessage[]; cursor: string | null };
```

Replace `openHistory` with:

```ts
  /** Opens the history sheet on its first page; also the retry path out of its error state. The list saved last
   *  time shows at once; offline it is the list. */
  openHistory(): void {
    this.update((s) => ({ ...s, history: { kind: "loading" } }));
    this.launch(async (signal) => {
      if (canSnapshot()) {
        const saved = await readSnapshot<ChatHistoryContent>(HISTORY_SNAPSHOT);
        if (signal.aborted) return;
        if (saved !== undefined) {
          this.update((s) => (s.history?.kind === "loading" ? { ...s, history: { kind: "data", value: saved } } : s));
        }
      }
      let next: (h: ScreenState<ChatHistoryContent>) => ScreenState<ChatHistoryContent>;
      let loaded: ChatHistoryContent | null = null;
      try {
        const page = await this.api.conversations();
        const content: ChatHistoryContent = { items: toRows(page), nextCursor: page.next_cursor ?? null };
        loaded = content;
        next = () => ({ kind: "data", value: content });
      } catch (e) {
        // From loading this is the sheet's error state; over the saved list, its error line, or nothing offline.
        const message = toUserMessage(e);
        next = (h) => loadFailed(h, message, !isOnline(), false);
      }
      if (signal.aborted) return;
      // A sheet closed while the page was in flight stays closed.
      this.update((s) => (s.history === null ? s : { ...s, history: next(s.history) }));
      if (loaded !== null) void writeSnapshot(HISTORY_SNAPSHOT, loaded);
    });
  }
```

In `deleteConversation`, after the `this.update(...)` that filters the row out, and before `if (this.conversationId === id) this.newConversation();`, add:

```ts
      // The saved list follows, or an offline open would offer the conversation just deleted.
      const shown = this.state.history;
      if (shown?.kind === "data") void writeSnapshot(HISTORY_SNAPSHOT, shown.value);
      // and its transcript's copy: the user asked for it to be gone.
      void deleteSnapshot(conversationKey(id));
```

Replace `loadConversation` with the method below, and add `showConversation` after it:

```ts
  /**
   * Replaces the transcript with a stored conversation and adopts its id for the next turn. Offline, the copy saved
   * when it last loaded or last had a turn stands in (Plan 5). Online the server's answer is awaited, as before, so
   * a conversation deleted on another device is never shown back.
   */
  loadConversation(id: string): void {
    const generation = ++this.generation;
    // The sheet closes now, not on success; its rows are kept to put back if the load fails.
    const kept = this.state.history?.kind === "data" ? this.state.history : null;
    this.update((s) => ({ ...s, loadingOlderMessages: false, history: null }));
    this.launch(async (signal) => {
      const current = () => !signal.aborted && this.generation === generation;
      const saved = canSnapshot() && !isOnline() ? await readSnapshot<SavedConversation>(conversationKey(id)) : undefined;
      if (saved !== undefined && current()) this.showConversation(id, saved.messages, saved.cursor);
      try {
        const page = await this.api.messages(id);
        const loaded = page.items.map(toChatMessage);
        if (!current()) return;
        this.showConversation(id, loaded, page.next_cursor ?? null);
        void writeSnapshot(conversationKey(id), { messages: loaded, cursor: page.next_cursor ?? null });
      } catch (e) {
        // The transcript on screen stays exactly as it was: a 404 here is a normal outcome. Offline over the saved
        // copy there is nothing to add: the shell's offline note says why.
        if (current() && !(saved !== undefined && !isOnline())) this.showHistoryError(e, kept, id);
      }
    });
  }

  private showConversation(id: string, messages: ChatMessage[], cursor: string | null): void {
    this.conversationId = id;
    this.failedTurn = null;
    this.update((s) => ({
      ...s,
      messages,
      error: null,
      retryable: false,
      history: null,
      messageCursor: cursor,
      loadingOlderMessages: false,
      dismissedSuggestions: [],
    }));
  }
```

In `runTurn`'s `finally`, inside `if (!signal.aborted) { … }`, after the `this.update(...)` that clears `streaming`, add:

```ts
          // The transcript as it now stands is its conversation's offline copy.
          const id = this.conversationId;
          if (id !== null && this.generation === generation) {
            void writeSnapshot(conversationKey(id), { messages: this.state.messages, cursor: this.state.messageCursor });
          }
```

- [ ] **Step 7: The wipe, the prune, and the reconnect.**

In `web/src/shell/services.ts`, add `import { clearSnapshots } from "@/platform/snapshots";`. In `wireServices`' `onSessionEnd` callback, after `clearIdentity();`, add:

```ts
      // And every offline copy: the next account must never see this one's data (Plan 5).
      void clearSnapshots();
```

In `web/src/platform/PluginController.ts`:
- add `onReconnect` to the online import;
- replace `usePluginController` with:

```ts
/** One controller per mount (Android's destination-scoped `viewModel { }`), disposed on unmount, and re-read when the
 *  page comes back online (Plan 5): what it shows may be the offline copy, which refreshIfUnloaded would keep. */
export function usePluginController<T extends { dispose(): void; refresh(): void }>(make: () => T): T {
  const [c] = useState(make);
  useEffect(() => () => c.dispose(), [c]);
  useEffect(() => onReconnect(() => c.refresh()), [c]);
  return c;
}
```

In `web/src/shell/Shell.tsx`:
- add `import { onReconnect } from "@/platform/online";` and `import { pruneSnapshots } from "@/platform/snapshots";`;
- in `boot()`, make the first line inside the `(async () => {` body:

```ts
    // Once per page load: the offline copies past their 7 days go (they would never be shown).
    void pruneSnapshots();
```

- in `SignedIn`, after the `visibilitychange` effect, add:

```ts
  // Back online: what showed from the offline copy reads the server again. A plugin screen re-reads its own
  // (usePluginController); Chat's live transcript has nothing to re-read.
  useEffect(
    () =>
      onReconnect(() => {
        services.storeApps.refresh();
        services.notifications.refresh();
        services.activity.refresh();
        services.entitlement.refresh();
      }),
    [services],
  );
```

- [ ] **Step 8: Run the tests.** `cd web && npm test -- src/shell src/platform`. Expected: PASS, with every pre-existing test unchanged.

- [ ] **Step 9: Run the gates.** From `web/`: `npm run typecheck && npm run lint && npm test && npm run build`. From the root: `uv run python tools/lint/check_isolation.py`. Expected: all PASS.

- [ ] **Step 10: Commit.**

```bash
git add web/src/shell/store/StoreController.ts web/src/shell/store/StoreController.test.ts web/src/shell/activity/ActivityController.ts web/src/shell/activity/ActivityController.test.ts web/src/shell/billing/EntitlementController.ts web/src/shell/billing/EntitlementController.test.ts web/src/shell/store/NotificationsController.ts web/src/shell/store/NotificationsController.test.ts web/src/shell/chat/ChatController.ts web/src/shell/chat/ChatController.test.ts web/src/shell/services.ts web/src/shell/services.test.ts web/src/platform/PluginController.ts web/src/shell/Shell.tsx
git commit -m "feat(web): the shell's lists, plan and switches show offline; sign-out wipes the copies; back online re-reads" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: Serwist worker, build pipeline, and boot registration

**Files:**
- Create: `web/scripts/inject-sw.mjs`
- Modify:
  - `web/package.json` (dependencies; the `sw` and `build` scripts);
  - `web/package-lock.json`;
  - `web/sw.vite.config.mts` (`define`);
  - `web/src/shell/push/sw.ts` (rewritten around Serwist, keeping Plan 4's listeners);
  - `web/src/shell/push/fcm.ts` (+`fcm.test.ts`): `registerServiceWorker`;
  - `web/src/shell/Shell.tsx` (the root's mount effect).
- Not committed: `.superpowers/sdd/2026-10-20-web-pwa-plan-5-offline/sw-offline-check.mjs`

**Interfaces:**
- Consumes: Plan 4's `showPush`, `openRoute`, `PUSH_LOCALE_KEY`, `ClientsLike` (`shell/push/swHandlers.ts`); `pickLocale`, `Locale` (`platform/strings.ts`); `SW_URL` (`shell/push/fcm.ts`).
- Consumes, from `serwist` 9.5.13. These were checked in 9.5.11's `dist/index.d.mts` and `dist/index.mjs`, and Step 2 re-checks them:
  - `class Serwist { constructor(options?: SerwistOptions); addEventListeners(): void }`;
  - `SerwistOptions { precacheEntries?: (PrecacheEntry | string)[]; precacheOptions?: PrecacheOptions; skipWaiting?: boolean; clientsClaim?: boolean; … }`;
  - `PrecacheOptions { navigateFallback?: string; … }`;
  - `type PrecacheEntry`.
  - With `navigateFallback` set and that URL not precached, the constructor throws `non-precached-url`.
  - `addEventListeners()` registers `install`, `activate`, `fetch` and `message`.
  - With `skipWaiting: false`, the constructor listens for a `{type: "SKIP_WAITING"}` message, which nothing in this app sends.
- Consumes, from `@serwist/build` 9.5.13: `injectManifest({ swSrc, swDest, globDirectory, globPatterns, globIgnores }): Promise<{ count, size, warnings, filePaths }>`.
  - The injection point defaults to `"self.__SW_MANIFEST"`.
  - `swSrc === swDest` is allowed. The `same-src-and-dest` error fires only when the point is missing.
  - `maximumFileSizeToCacheInBytes` defaults to 2097152, and the largest file in `out/` is Inter.ttf at 876 KB.
- Produces, in `web/src/shell/push/fcm.ts`: `export function registerServiceWorker(production?: boolean /* = process.env.NODE_ENV === "production" */): void`.
- Produces the npm scripts:
  - `"build": "npm run sw && next build && node scripts/inject-sw.mjs"`;
  - `"sw"` keeps its purity check, with `importScripts` narrowed (Step 7).
- Produces `out/sw.js`, which precaches the app shell. Navigations are answered from the precache, and fall back to `/index.html`. Nothing cross-origin is cached.

- [ ] **Step 1: Add the two packages.**

```bash
cd web && npm install --save-exact serwist@9.5.13 && npm install --save-exact --save-dev @serwist/build@9.5.13
git diff package.json
```

Expected: `package.json` gains exactly `"serwist": "9.5.13"` under `dependencies` and `"@serwist/build": "9.5.13"` under `devDependencies`. Nothing else in it changes. If npm resolves another version or changes an existing entry, stop and report.

- [ ] **Step 2: Read the installed API before writing against it.**

```bash
cd web
grep -n "precacheEntries?\|precacheOptions?\|skipWaiting?\|clientsClaim?\|addEventListeners()" node_modules/serwist/dist/index.d.mts
grep -n "navigateFallback?" node_modules/serwist/dist/chunks/*.d.ts
grep -n "non-precached-url\|process.env.NODE_ENV" node_modules/serwist/dist/index.mjs | head -5
grep -rn 'default("self.__SW_MANIFEST")' node_modules/@serwist/build/dist/chunks/
grep -n "same-src-and-dest" node_modules/@serwist/build/dist/index.mjs
grep -n "reference lib" node_modules/serwist/dist/*.d.mts node_modules/serwist/dist/chunks/*.d.ts
```

Expected:
- the first grep shows all five members;
- `navigateFallback?: string;` is in a `PrecacheOptions` chunk;
- `index.mjs` has both `non-precached-url` and `process.env.NODE_ENV` (the dev-only logging, which Step 6's `define` removes);
- the injection point default is `self.__SW_MANIFEST`;
- `same-src-and-dest` appears only beside the "injection point not found" error;
- there is no `reference lib`.

If a name differs or `navigateFallback` has moved, stop and report the lines. Do not guess.

- [ ] **Step 3: Write the failing registration tests.** Append to `web/src/shell/push/fcm.test.ts`:

```ts
test("the worker registers at boot in production only", async () => {
  const register = vi.fn(async () => ({}));
  vi.stubGlobal("navigator", { serviceWorker: { register } });
  const { registerServiceWorker } = await fcmWith({});
  registerServiceWorker(false);
  expect(register).not.toHaveBeenCalled();
  registerServiceWorker(true);
  expect(register).toHaveBeenCalledWith("/sw.js");
});

test("a browser without service workers registers nothing and does not throw", async () => {
  vi.stubGlobal("navigator", {});
  const { registerServiceWorker } = await fcmWith({});
  expect(() => registerServiceWorker(true)).not.toThrow();
});
```

Run `cd web && npm test -- src/shell/push/fcm.test.ts`. Expected: FAIL, because `registerServiceWorker` is not a function.

- [ ] **Step 4: Implement registration.** Append to `web/src/shell/push/fcm.ts`, after `SW_URL`:

```ts
/**
 * Registers the worker at boot, push or not (Plan 5): it precaches the app shell, so the next cold open works offline.
 * Production only: `next dev` serves files a precache would pin. Registering the URL fcmToken registers too is a
 * no-op. Never `updateViaCache: "all"`: the default re-checks sw.js past the HTTP cache on every navigation.
 */
export function registerServiceWorker(production = process.env.NODE_ENV === "production"): void {
  if (!production || typeof navigator === "undefined" || !("serviceWorker" in navigator)) return;
  navigator.serviceWorker.register(SW_URL).catch((e: unknown) => console.error("service worker registration failed", e));
}
```

Run the test again. Expected: PASS.

- [ ] **Step 5: Rewrite the worker**, `web/src/shell/push/sw.ts`, in full:

```ts
// The service worker, built into public/sw.js by `npm run sw` (sw.vite.config.mts); `npm run build` then writes this
// build's file list into out/sw.js (scripts/inject-sw.mjs). Serwist owns install, activate and fetch: it precaches the
// app shell, so a cold open offline still boots (Plan 5). The push listeners are Plan 4's: plain Push API, no
// Firebase (FCM delivers a web push as JSON {"data": {...}}). Everything here stays React-free (the `sw` script checks).
import { get } from "idb-keyval";
import { Serwist, type PrecacheEntry } from "serwist";
import { pickLocale, type Locale } from "@/platform/strings";
import { openRoute, PUSH_LOCALE_KEY, showPush, type ClientsLike } from "./swHandlers";

type Waitable = { waitUntil(p: Promise<unknown>): void };
type WorkerGlobal = {
  addEventListener(type: "push", fn: (e: Waitable & { data: { json(): unknown } | null }) => void): void;
  addEventListener(type: "notificationclick", fn: (e: Waitable & { notification: Notification }) => void): void;
  clients: ClientsLike;
  registration: ServiceWorkerRegistration;
  navigator: { language: string };
  /** scripts/inject-sw.mjs replaces `self.__SW_MANIFEST` with this build's file list; absent in `npm run dev`. */
  __SW_MANIFEST?: (PrecacheEntry | string)[];
};
// The DOM lib types `self` as a Window, and adding the webworker lib conflicts with dom, so the worker's globals are
// described here. Named `self`, because the injection point must read `self.__SW_MANIFEST` in the bundle.
declare const self: WorkerGlobal;

const manifest = self.__SW_MANIFEST;
new Serwist({
  precacheEntries: manifest,
  // A new worker waits until no window of the app is open (Ruling R5-7): an open page keeps the hashed chunks it was
  // built with, which the next deploy no longer serves. A deploy therefore lands on the second cold open.
  skipWaiting: false,
  // The first worker takes the page it was registered from at once, so the first visit is already offline-ready.
  clientsClaim: true,
  // Hash routing: every navigation is "/", which the precache answers through its index.html. Anything else falls
  // back to the shell. Only with a manifest: Serwist throws for a fallback it has not precached (`npm run dev`).
  precacheOptions: manifest?.length ? { navigateFallback: "/index.html" } : undefined,
}).addEventListeners();

const locale = async (): Promise<Locale> => {
  const saved = await get(PUSH_LOCALE_KEY);
  return saved === "en" || saved === "vi" ? saved : pickLocale([self.navigator.language]);
};

self.addEventListener("push", (e) =>
  e.waitUntil(
    showPush(() => e.data?.json(), {
      locale,
      show: (title, options) => self.registration.showNotification(title, options),
    }),
  ),
);
self.addEventListener("notificationclick", (e) => {
  e.notification.close();
  const route = (e.notification.data as { route?: unknown } | null)?.route;
  e.waitUntil(openRoute(typeof route === "string" ? route : null, self.clients));
});
```

- [ ] **Step 6: Strip Serwist's dev logging from the bundle.** In `web/sw.vite.config.mts`, add a `define` beside `resolve`:

```ts
  // Serwist guards its dev-only logging with process.env.NODE_ENV, which a lib build leaves in place and a worker
  // cannot read (there is no `process`): fixed at build, the guarded code is dropped instead of throwing at load.
  define: { "process.env.NODE_ENV": JSON.stringify("production") },
```

- [ ] **Step 7: Build the worker and keep the purity check honest.**

```bash
cd web && npm run sw && echo "sw clean"
```

Expected: FAIL with `public/sw.js must stay free of React and page globals, but it contains importScripts`. Serwist's constructor calls `self.importScripts(...importScripts)` only when its `importScripts` option is given, and this worker never gives it.

The check's purpose is to keep out a literal remote script, such as a Firebase compat worker's `importScripts("https://www.gstatic.com/…")`. So narrow that one alternative to a call on a string literal. In `web/package.json`, the `"sw"` script becomes:

```json
    "sw": "vite build --config sw.vite.config.mts --logLevel warn && node --check public/sw.js && node -e \"const m=require('fs').readFileSync('public/sw.js','utf8').match(/process\\.env|createContext|\\bdocument\\.|\\bwindow\\.|localStorage|importScripts\\(\\s*[\\x22\\x27\\x60]/);if(m){console.error('public/sw.js must stay free of React and page globals, but it contains '+m[0]);process.exit(1)}\"",
```

The other alternatives stay as they are.
- If the first run did not fail, skip the narrowing and say so in the report.
- If it fails on anything else, stop and report:
  - `process.env` would mean the `define` did not apply;
  - `window.`, `document.`, `localStorage` or `createContext` would mean a page global or React reached the worker.

Then:

```bash
cd web && npm run sw && echo "sw clean" && grep -o "self.__SW_MANIFEST" public/sw.js | wc -l
```

Expected: `sw clean`, then `1`.

- [ ] **Step 8: Inject the manifest after `next build`.** Create `web/scripts/inject-sw.mjs`:

```js
// After `next build`: writes this build's file list into the service worker, so a cold open offline boots from the
// cache (Plan 5). out/sw.js is public/sw.js as `npm run sw` built it and Next copied it; Serwist's injectManifest
// replaces its `self.__SW_MANIFEST` in place.
import { injectManifest } from "@serwist/build";

const { count, size, warnings } = await injectManifest({
  swSrc: "out/sw.js",
  swDest: "out/sw.js",
  globDirectory: "out",
  // The shell and all it may load, lazy chunks included (the Shell itself is one): Vercel serves only the current
  // deployment's files, so a chunk left out is one an offline page, or an older one, can never get. The RSC .txt
  // payloads, which a hash-routed export never fetches, stay out.
  globPatterns: ["**/*.{html,js,css,ttf,webp,png,ico,webmanifest}"],
  // Never the worker itself.
  globIgnores: ["sw.js"],
});
// A file skipped (over the 2 MiB cap) would break the offline boot without a sound: fail the build instead.
if (warnings.length > 0) throw new Error(`sw precache: ${warnings.join("; ")}`);
console.log(`sw: precached ${count} files, ${Math.round(size / 1024)} KiB`);
```

In `web/package.json`, `"build"` becomes:

```json
    "build": "npm run sw && next build && node scripts/inject-sw.mjs",
```

`"dev"` stays `npm run sw && next dev`, with no manifest, so the dev worker precaches nothing.

Then:

```bash
cd web && npm run build && grep -c "self.__SW_MANIFEST" out/sw.js; grep -c "index.html" out/sw.js; grep -c "_next/static/chunks/" out/sw.js; grep -c '\.txt"' out/sw.js
```

Expected:
- the build ends with `sw: precached N files, M KiB`, where N is in the 30s and M is under 3500;
- then `0`, at least `1`, at least `1`, and `0`.

- [ ] **Step 9: Register at boot.** In `web/src/shell/Shell.tsx`, add `import { registerServiceWorker } from "./push/fcm";`. The root `Shell`'s mount effect becomes:

```ts
  useEffect(() => {
    void boot().then(setState);
    // The offline app shell (Plan 5): once per page load, push or not.
    registerServiceWorker();
  }, []);
```

- [ ] **Step 10: Check the CSP needs nothing.** Run `grep -o "default-src 'self'; script-src 'self' 'unsafe-inline'" web/vercel.json`. Expected: one match.
  - `worker-src` falls back to `script-src`, which allows the same-origin `/sw.js`.
  - The worker's precache fetches are same-origin `connect-src 'self'`.

  Make no change.

- [ ] **Step 11: Check offline boot in headless Chrome.** The Browser pane cannot register service workers.

Run `mkdir -p .superpowers/sdd/2026-10-20-web-pwa-plan-5-offline`. Then create `.superpowers/sdd/2026-10-20-web-pwa-plan-5-offline/sw-offline-check.mjs`. It is not committed:

```js
// Plan 5 Task 5: the built app boots with the network gone. Usage: node sw-offline-check.mjs <chrome.exe> <url>
import { spawn } from "node:child_process";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const [chrome, url] = process.argv.slice(2);
const port = 9333;
const proc = spawn(chrome, [
  "--headless=new", `--remote-debugging-port=${port}`, `--user-data-dir=${mkdtempSync(join(tmpdir(), "sw-check-"))}`,
  "--no-first-run", "about:blank",
], { stdio: "ignore" });
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let target;
for (let i = 0; i < 50 && !target; i++) {
  await sleep(200);
  try {
    target = (await (await fetch(`http://127.0.0.1:${port}/json/list`)).json()).find((t) => t.type === "page");
  } catch {}
}
if (!target) throw new Error("Chrome did not start");
const ws = new WebSocket(target.webSocketDebuggerUrl);
await new Promise((r) => ws.addEventListener("open", r, { once: true }));
let next = 0;
const pending = new Map();
ws.addEventListener("message", (e) => {
  const m = JSON.parse(e.data);
  if (m.id && pending.has(m.id)) {
    pending.get(m.id)(m);
    pending.delete(m.id);
  }
});
const send = (method, params = {}) =>
  new Promise((resolve) => {
    const id = ++next;
    pending.set(id, resolve);
    ws.send(JSON.stringify({ id, method, params }));
  });
const evaluate = async (expression) =>
  (await send("Runtime.evaluate", { expression, awaitPromise: true, returnByValue: true })).result.result.value;

await send("Page.enable");
await send("Network.enable");
await send("Page.navigate", { url });
await sleep(3000);
const worker = await evaluate(
  `Promise.race([navigator.serviceWorker.ready.then((r) => r.active.state), new Promise((r) => setTimeout(() => r("never"), 10000))])`,
);
await sleep(4000);
const controlled = await evaluate(`navigator.serviceWorker.controller !== null`);
const urls = await evaluate(
  `caches.keys().then((ks) => Promise.all(ks.map((k) => caches.open(k).then((c) => c.keys())))).then((ls) => ls.flat().map((r) => r.url))`,
);
await send("Network.emulateNetworkConditions", { offline: true, latency: 0, downloadThroughput: -1, uploadThroughput: -1 });
await send("Page.reload", { ignoreCache: false });
await sleep(4000);
const booted = await evaluate(`document.querySelector(".fixed.inset-0.bg-grouped") !== null`);
console.log(JSON.stringify({
  worker, controlled, cached: urls.length, sameOrigin: urls.every((u) => u.startsWith(new URL(url).origin)), booted,
}));
ws.close();
proc.kill();
```

Run:
- in the background, from the repo root: `~/.local/bin/uv.exe run python -m http.server 3200 --bind 127.0.0.1 --directory web/out`;
- then: `node .superpowers/sdd/2026-10-20-web-pwa-plan-5-offline/sw-offline-check.mjs "C:/Program Files/Google/Chrome/Application/chrome.exe" http://127.0.0.1:3200/`.

Expected: `{"worker":"activated","controlled":true,"cached":N,"sameOrigin":true,"booted":true}`, with N equal to Step 8's count.
- `booted` true means that, with the network gone, the reload got `index.html` and every chunk from the cache and the Shell mounted.
- `worker` `"never"` means the registration failed: check `curl -sI http://127.0.0.1:3200/sw.js` shows a JavaScript content type (Python 3.13.5 on this machine serves `.js` as `text/javascript`; checked) and read the Chrome console.
- Stop the server afterwards.
- If Chrome processes linger (`tasklist | grep -i chrome`), end only those started from the temp profile.

- [ ] **Step 12: Run the gates.** From `web/`: `npm run typecheck && npm run lint && npm test && npm run build`. Expected: PASS.

  If `typecheck` fails inside `src/shell/push/sw.ts` on Serwist's types, stop and report the first 20 lines. The `serwist` d.ts was checked to carry no `reference lib`, and `skipLibCheck` is on, so no such failure is expected.

- [ ] **Step 13: Commit.**

```bash
git add web/package.json web/package-lock.json web/sw.vite.config.mts web/scripts/inject-sw.mjs web/src/shell/push/sw.ts web/src/shell/push/fcm.ts web/src/shell/push/fcm.test.ts web/src/shell/Shell.tsx
git commit -m "feat(web): a Serwist worker precaches the app shell, so a cold open offline boots" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: Polish — a notification for the plugin already on screen re-reads it

**Files:**
- Modify: `web/src/shell/navigation.ts` (+`navigation.test.ts`), `web/src/shell/Shell.tsx` (the `onNotificationOpen` effect, l.150-152, and the cross-fade `key`, l.205-206)

**Interfaces:**
- Consumes: `screenOf` (`shell/navigation.ts`); `parseRoute`, `navigate` (`shell/router.ts`); `onNotificationOpen` (`shell/push/push.ts`).
- Produces, in `web/src/shell/navigation.ts`: `export const reopensInPlace: (route: string, current: string) => boolean`. It is true only when both routes are the same plugin route.
- Produces the Shell's plugin key `` `plugin:${route}:${visit}` ``, where `visit` grows on each in-place reopen.

- [ ] **Step 1: Write the failing test.** In `web/src/shell/navigation.test.ts`, add `reopensInPlace` to the import from `./navigation`, and append:

```ts
test("a notification for the plugin on screen reopens it; a tab, a detail or another route does not", () => {
  expect(reopensInPlace("apps/reminders", "apps/reminders")).toBe(true);
  expect(reopensInPlace("chat", "chat")).toBe(false);
  expect(reopensInPlace("activity", "activity")).toBe(false);
  expect(reopensInPlace("apps/todo", "apps/reminders")).toBe(false);
});
```

Run `cd web && npm test -- src/shell/navigation.test.ts`. Expected: FAIL, because `reopensInPlace` is not exported.

- [ ] **Step 2: Implement.** Append to `web/src/shell/navigation.ts`:

```ts
/**
 * A notification for the plugin already on screen (Plan 4 final review #6): it opens afresh, so its data is read
 * again. `navigate` de-duplicates the same route, so the Shell remounts it instead. A tab never reopens: Chat's draft
 * lives in its screen. A push names only Chat or a plugin.
 */
export const reopensInPlace = (route: string, current: string): boolean =>
  route === current && screenOf(route).kind === "plugin";
```

Run the test again. Expected: PASS.

- [ ] **Step 3: Wire it.** In `web/src/shell/Shell.tsx`:
- add `reopensInPlace` to the import from `./navigation`;
- add `parseRoute` to the import from `./router`.

Replace the `onNotificationOpen` effect (l.150-152) with:

```ts
  // A notification tapped while the app is open (the worker's openRoute). A tab replaces; anything else pushes, so
  // Back returns where the user was. The plugin already on screen opens afresh instead (a new visit remounts it,
  // its saved copy painted first), so what the notification is about is read again.
  const [visit, setVisit] = useState(0);
  useEffect(
    () =>
      onNotificationOpen((r) => {
        if (reopensInPlace(r, parseRoute(location.hash))) setVisit((v) => v + 1);
        else navigate(r, { replace: screenOf(r).kind === "tab" });
      }),
    [],
  );
```

In the cross-fade key (l.206), the plugin branch `` `plugin:${route}` `` becomes `` `plugin:${route}:${visit}` ``. Update its comment to: "A plugin keys on its whole route, params too, and on its visit: a card opening another item of the same app, or a notification for the one on screen, mounts a fresh screen."

- [ ] **Step 4: Run the gates.** From `web/`: `npm run typecheck && npm run lint && npm test && npm run build`. Expected: PASS.

  The remount needs a signed-in Shell and a real notification, so the owner checks it on the device (Task 7 checklist, item 7).

- [ ] **Step 5: Commit.**

```bash
git add web/src/shell/navigation.ts web/src/shell/navigation.test.ts web/src/shell/Shell.tsx
git commit -m "fix(web): a notification for the plugin already on screen reopens it, so its data is read again" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 7: Full gate, merge, deploy, and the owner's iPhone offline checklist

- [ ] **Step 1: Run the full local gate** on `feat/web-pwa-plan5`, from the repo root:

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
- `lintDebug` runs because Task 1 touched `platform/android/sdk/src/main/res`;
- `npm run build` ends with `sw: precached N files, …`, and `web/out/sw.js` holds no `self.__SW_MANIFEST`.

The report lists:
- the new tests by file;
- that no pre-existing test changed;
- Task 5 Step 11's headless JSON;
- whether Task 5 Step 7 had to narrow the purity check.

- [ ] **Step 2: Merge into master and push.** The owner's standing authorization for this effort covers this. The push deploys the web through Vercel. `server/**` is untouched, so the server does not deploy.

```bash
git checkout master && git pull --ff-only
git merge --no-ff feat/web-pwa-plan5 -m "Merge feat/web-pwa-plan5: offline read-only, the Serwist app shell, and the notification reopen"
git push origin master
```

- [ ] **Step 3: Verify CI and Vercel.**
  - Run `gh run list --branch master --limit 3` with gh account `linhgrr` (`gh auth switch -u linhgrr` if needed). `ci` should be green on all jobs: `backend`, `android` and `web`. A red CI means: read its log, fix forward on master, and never force.
  - The Vercel deployment for the merge commit should be Ready, and then:
    - `curl -sI https://superin-web.vercel.app/sw.js` returns `200`, with a JavaScript content type and a `cache-control` that is not `immutable`;
    - `curl -s https://superin-web.vercel.app/sw.js | grep -c "self.__SW_MANIFEST"` prints `0`, and `… | grep -c "index.html"` prints at least `1`. This proves Vercel served the injected worker, not the bare one;
    - running Task 5 Step 11's script against production prints `"worker":"activated"` and `"booted":true`: `node .superpowers/sdd/2026-10-20-web-pwa-plan-5-offline/sw-offline-check.mjs "C:/Program Files/Google/Chrome/Application/chrome.exe" https://superin-web.vercel.app/`.

- [ ] **Step 4: Write the owner's checklist.**
  - Write the section below to `.superpowers/sdd/2026-10-20-web-pwa-plan-5-offline/owner-checklist.md`, and paste it into the report.
  - Agents perform none of these steps.
  - Do not stage the file.

#### iPhone offline checks (the Home Screen app)

Open Superin from the Home Screen icon for every step. Safari and the Home Screen app keep separate caches.

1. **Prime it, online.**
   - Open Superin. Wait about 10 seconds: the first open after this release downloads the app shell in the background.
   - Then visit each place you want offline:
     - open Chat's history sheet, and open one conversation from it;
     - open Todo, Notes, Reminders, Shopping, Habits, Expenses and Journal once each.
2. **Cold open offline.**
   - Swipe Superin away in the app switcher, then turn on **Airplane Mode** (Wi-Fi off too).
   - Open Superin. It boots, not Safari's "You are not connected" page.
   - Just above the tab bar, "You're offline. Showing saved data." fades in. In Vietnamese it reads "Bạn đang ngoại tuyến. Đang hiện dữ liệu đã lưu."
3. **Saved data shows.**
   - My apps shows your apps and its Recent activity.
   - Each plugin you opened in step 1 shows its list as it was, with no "Connection error".
   - Chat's history sheet lists your conversations. The conversation you opened in step 1 shows its messages.
   - A plugin you did *not* open in step 1 shows "Connection error" with Try again. That is expected.
4. **Writes are refused.**
   - Chat's send button stays dimmed, even with text typed.
   - The plugins' Add button and Todo's and Shopping's add field are dimmed.
   - In the Store, Install is dimmed and Open still works.
   - Tick a task in Todo: the box does not change, and "Needs a connection." appears above the note.
   - A notification switch in My apps does not move.
   - Sign out is still allowed (try it in step 6, not now).
5. **Back online.** Turn Airplane Mode off and wait a few seconds.
   - The note fades out.
   - The open plugin and My apps refresh by themselves, with no pull needed.
   - Tick the task again: it now works.

   5b. **Online change while suspended.**
   - Still online, put Superin in the background (Home), turn Airplane Mode on, wait 5 seconds, return to Superin: the note fades in.
   - Turn Airplane Mode off while Superin is in the background, return: the note fades out within a few seconds and the open plugin refreshes.
   - If either stays wrong, report it. The held fix is in "Not in this plan".
6. **Sign out wipes the cache.**
   - Sign out, then sign back in, online.
   - Do *not* open Todo. Turn Airplane Mode on, swipe Superin away and open it.
   - Signed in, open Todo: it shows "Connection error", not the old list.
   - Turn Airplane Mode off.
7. **A notification for the screen you are on** (needs the Plan 4 Firebase steps done).
   - With Reminders open, let a reminder notification arrive and tap it.
   - Reminders fades and reloads, and the new state shows.
8. **A deploy reaches the phone on the second cold open.** On the next web release the agent tells you about:
   - the first cold open still shows the previous version;
   - swipe Superin away and open it again: the new version shows.

   This is the price of never breaking an open app mid-session (Ruling R5-7).
9. **Still open from earlier plans:** Plan 4's iPhone push checklist (`.superpowers/sdd/2026-10-20-web-pwa-plan-4-push/owner-checklist.md`), and the Plan 3 per-plugin list in `.superpowers/sdd/2026-10-20-web-pwa-plan-3-plugins/iphone-checklist.md`.

If step 2 shows Safari's offline page:
- open Superin once online;
- wait 30 seconds;
- swipe it away and try again.

If it still fails, report the time. The agent will check `https://superin-web.vercel.app/sw.js` and the worker's precache.

---

## Not in this plan

Found while reading. None is a clear bug; each is a ceiling this plan accepts.

- **Switching month offline (Expenses, Journal) stays on the month shown**, even when the other month has a saved copy. A copy is read only when a screen opens with nothing to show.
  - Upgrade path: read whenever the key differs from the one the shown content came from.
- **A write that applies its own result without reloading** (Todo, Notes, Reminders) reaches the saved copy at the next load, not at once. An offline cold open right after shows the list as last loaded.
  - Upgrade path: also save in `updateState` while the key holds.
- **Delete account offline** still fails, behind its confirm dialog, with "Connection error", not the refusal line. It is not one of R5-5's convergence points.
- **A "Try saying" chip that sends at once**, tapped offline, is refused with the error row. It is not placed in the composer.
- **Habit statistics in the detail sheet** say "Connection error" offline, inside the sheet. They are a read with no saved copy.
- **Load more offline (Todo, Notes)** is refused with the write's line, since it shares `guarded`. The saved copy carries `hasMore: false`, so the row exists only after an online load.
  - Upgrade path: route it through `attempt` with `load: true`.
- **Install from Chat's empty state or a suggestion card offline** is refused on the catalogue state and surfaces on the next visit to Store or My apps, as a failed install from Chat does today. Only the Install capsules rest there; the plain rows do not.
- **A change of connection while the app is suspended** may not reach the page: iOS does not guarantee delivering `online`/`offline` events missed in the background. Checklist step 5b tells. If it fails, the fix is edge-triggered reconnect plus a visibility re-check in `online.ts`:
  ```ts
  export function subscribeOnline(fn: () => void): () => void {
    addEventListener("online", fn);
    addEventListener("offline", fn);
    // iOS may not deliver a change that happened while the app was suspended: re-read on every return.
    document.addEventListener("visibilitychange", fn);
    return () => {
      removeEventListener("online", fn);
      removeEventListener("offline", fn);
      document.removeEventListener("visibilitychange", fn);
    };
  }
  export const onReconnect = (fn: () => void): (() => void) => {
    let was = isOnline();
    return subscribeOnline(() => {
      const now = isOnline();
      if (!was && now) fn();
      was = now;
    });
  };
  ```
  `online.test.ts`'s `stubEvents` would then also stub `document` as `{ addEventListener, removeEventListener }` bound to the same target. Not built now: speculative until step 5b says otherwise.
- **Plan 4 final review #6's premise:** Android's deep link navigates with `launchSingleTop`, which keeps the existing entry. Task 6 re-reads anyway, as R5-8 asks.
