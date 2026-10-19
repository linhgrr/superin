# Web PWA — Plan 3: the 7 plugins

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** the web client gets Android's seven bundled mini-apps — Todo, Notes, Shopping, Habits, Expenses, Journal and Reminders. Each one comes with its screen(s), its chat card, its step labels and, for Todo and Reminders, its push-text builder. The plan also adds the install pop and re-checks the Store and Chat states that only appear once apps are bundled. This is the spec's phase "4. The 7 plugins".

**Architecture:**
- **A plugin SDK in `web/src/platform`** (Tasks 1, 1b, 2 and 3), the `:platform-sdk` counterpart:
  - the `AppEntry` contract with a `PlatformContext`;
  - a `PluginController` base for the per-screen controllers, and a keyed cache for chat-card controllers;
  - calendar and zone helpers;
  - a real `Http` over a fake transport for tests;
  - the shared UI: action cards, segmented control, chips, the bottom accessory, the editor sheet with its discard guard, native date and time rows, and the month switcher.
- **One folder per plugin, `web/src/apps/<id>/`**, ported line for line from `apps/<id>/ui/src/main/kotlin/`:
  - an Api object over `platform.http`;
  - a controller ported from the ViewModel, plus a card controller where the card acts in place;
  - pure logic with its Kotlin tests;
  - a Route/Screen pair, the chat card and the `AppEntry`.
- **Registration.** Each entry joins `PLUGINS` in `web/src/apps/registry.ts`. `shell/bundled.ts` imports that list, so `platform/` never imports a plugin.
- **The shell hosts a plugin route** inside `DetailChrome`, with Back and Ask Superin, exactly as `PluginDestinations.kt` does.
- **Order.** Plugins go simplest first: Todo, Notes, Shopping, Habits, Expenses, Journal, Reminders. Each is split into a logic task (Api, controllers, pure functions, ported tests) and a UI task (screen, editor, chat card, entry, registration).

**Tech Stack:**
- Next.js 16 static export, React 19, TypeScript, Tailwind v4.
- `motion` and `vaul`.
- `openapi-fetch` through `Http`.
- vitest in the node environment.
- The Python isolation lint (`tools/lint/check_isolation.py`, pytest).
- No new dependency.

**Spec:** `docs/superpowers/specs/2026-10-19-web-pwa-design.md`

**Later plans:**
- Plan 4: push. It covers the service worker that calls each entry's `notification(data)`, the generic fallback, deep-link Back, and the server `webpush` headers.
- Plan 5: offline read-only and polish.

## Global Constraints

Everything in Plan 1's and Plan 2's Global Constraints still binds. The relevant lines are copied here.

- **Location and tooling.**
  - Everything web lives in `web/`, and the package manager is **npm**.
  - It is a static export only: no route handlers, server actions, middleware or `next/image` optimisation.
  - No new npm dependency.
- **Generated files.** `web/src/generated/**` is written only by codegen and never hand-edited.
  - Every user-visible string comes from `src/generated/strings/{en,vi}.json` through `t()` or `plural()`. Components contain no literal user-facing text, and no string is invented.
  - The keys are Android's. **Verified while writing this plan:**
    - every key in `apps/*/ui/src/main/res/values{,-vi}/strings.xml` and in the SDK's `strings.xml` is already in the generated JSON;
    - every `R.drawable` a plugin uses (`<id>_ic_*` and `superin_ic_*`) is in `generated/icons.ts`;
    - every plugin path and schema is in `api.d.ts`.
  - So this plan has no codegen task. If a key or icon a task names is missing, stop and report; do not hand-edit.
- **Theme.**
  - Colours come only from the theme tokens in `src/app/globals.css`, including `--color-accent-*`. The one precedent for a fixed colour is `text-white` on an accent fill, as in `AppTile`.
  - A hue is always `bg-accent-<hue>` / `text-accent-<hue>`; `bg-green`, `bg-orange` etc. do not exist in this theme.
  - Gaps use only Tailwind steps 1, 2, 3, 4, 5, 6 and 8.
  - No raw hex.
- **Motion.** Every UI state change animates (owner rule). `prefers-reduced-motion` disables animation through the root `MotionConfig reducedMotion="user"`.
  - List rows use `rowMotion`.
  - An element that resizes while its content grows uses `layout="position"`, never full `layout`.
  - A spinner never sits under `AnimatePresence initial={false}`.
- **iOS.**
  - Inputs use a font size of at least 16px (`text-base` or `text-body-large`).
  - The layout respects `env(safe-area-inset-*)`.
  - Enter while an IME is composing (`e.nativeEvent.isComposing`, Vietnamese Telex) never submits.
- **Route/Screen split** (AGENTS.md).
  - A `…Screen` is a pure function of its props.
  - Only a `…Route` touches a controller, `platform.http`, `navigate` or browser storage.
  - A plugin's `Content` *is* its Route.
- **Controllers.**
  - There is no TanStack Query. Controllers are framework-free classes with `getState()` and `subscribe()`, read through `useControllerState` (`useSyncExternalStore`).
  - Each async body checks the `AbortSignal` it captured, after every `await`, before it writes.
  - A plugin screen controller extends `PluginController` (Task 1) and is created per mount through `usePluginController`. That mirrors Android's destination-scoped `viewModel { }`.
  - Unmounting calls `dispose()`, which aborts the scope and **renews** it. This is the plugin's signOut: session end unmounts every plugin screen, and React StrictMode's dev remount keeps working.
  - Chat-card controllers come from `useCardController(key, make)`, a keyed cache. That mirrors `viewModel(key = …)` on the chat entry, so a PATCH in flight outlives a tab switch.
- **Plugin isolation** (`tools/lint/check_isolation.py`).
  - `web/src/apps/<id>/**` imports only `@/platform/**`, `@/generated/**`, its own folder and npm packages.
  - `web/src/apps/registry.ts` (and its test) are the only files directly under `web/src/apps/`.
  - `platform/` imports neither `shell/` nor `apps/`.
  - A plugin's Api is built from `platform.http`, never from `createHttp`.
- **Plugin errors.** A plugin's own codes (`<id>_*`) map to their same-named string keys in its `<ID>_MESSAGES`, passed to `PluginController` (and to `toUserMessage` in card controllers). The platform never learns them.
- **Dates.**
  - A calendar day is a `"YYYY-MM-DD"` string, a month a `"YYYY-MM"` string, a wall time `"HH:mm"`, and an instant is epoch milliseconds.
  - Zone math goes only through `@/platform/dates`, and the device zone is `deviceTimeZone()`.
  - Never `new Date("YYYY-MM-DD")`.
  - Text is formatted in the **app** language (`useT().locale`) with `Intl`.
- **Shared pieces from the Plan 2 final-review refactor** (commit `427614cb`, named in `.superpowers/sdd/2026-10-20-web-pwa-plan-2-store-apps-profile/final-fix-report.md`). Plugin screens use these, never copies:
  - **`useErrorSnackbar({ error, reloadFailed, onRetry, onErrorShown })`** in `platform/ui/Snackbar.tsx`, the one way a data error reaches the user. A plugin calls it as `useErrorSnackbar({ error: data?.error, reloadFailed: data?.reloadFailed === true, onRetry, onErrorShown })`.
  - **`CircleButton({ label, disabled?, onClick, children })`** in `platform/ui/CircleButton.tsx`, with the icon as a child.
  - **`SwitchRow({ label, checked, onChange })`** in `platform/ui/Switch.tsx`. `Switch` is gone.
  - **`InsetRow`'s `href`** (it renders an `<a target="_blank">`). No `window.open`.
  - **`useDetailSheet({ store, notifications, bundled, onOpenApp, onPrompt, onSheetShown })`** in `shell/store/AppDetailSheet.tsx`, the one owner of the Store/My apps detail sheet. It returns `{ sheetOpen, open(appId), hostProps }`, and each Route renders `<AppDetailSheetHost {...detail.hostProps} />`.
  - **The `SnackbarHost` in `Shell.tsx`** already rides the iOS keyboard (`[[data-keyboard]_&]:bottom-[calc(100%-var(--vv-top)-var(--vv-height)+8px)]`).

  If the code has moved on since, `rg -n "export" web/src/platform/ui web/src/shell/store/AppDetailSheet.tsx` is the truth. Use the real name and say so in your report.
- **Tests.**
  - vitest runs in the node environment, on `.test.ts` files only. A test may import a `.tsx` module, as `ChatMarkdown.test.ts` does.
  - A Kotlin test whose subject is logic (ViewModel, Api, card ViewModel, pure function) is ported **by name**: same title, as `test("…")`, asserting what the Kotlin asserts.
  - A Compose UI test is ported as a report checklist: each title, plus the file and line that implements it (Plan 2 Ruling 1).
  - A test about Activity recreation, `rememberSaveable` or a dp measurement does not port. List it in the report with the reason.
- **Visual checks.**
  - Each UI task adds a scratch route `web/src/app/scratch/page.tsx` with literal props and fixtures, and checks it in the Browser pane at **375×812, light and dark**.
  - Save screenshots to `.superpowers/screens/web-pwa/p3-t<N>-*.png`.
  - **Delete the scratch route before the commit.**
  - Use a dev-server port other than 3000, and stop it afterwards.
- **Commits and gates.**
  - Commits are conventional and end with `Co-Authored-By: <the model that wrote it> <noreply@anthropic.com>` (Plan 2 Ruling 2).
  - **Stage explicit paths only.** Never stage `app-marketing-context.md`, `.claude/` or `.superpowers/`.
  - From `web/`, before every commit that touches it: `npm run typecheck && npm run lint && npm test && npm run build`.
  - Python changes also run `uv run pytest tools -v`.
- **Ports are line for line.** Where a task names a Kotlin source, every rule in its KDoc applies, and the task's summary does not replace reading the file.

**Deliberate deviations from Android, each narrower:**
- **Pickers.** Native `<input type="date|time|datetime-local">` replaces Material's date and time pickers. Rows show the value formatted in the app language, with a transparent native input laid over them that opens the iOS wheel.
  - Todo's two-step date-then-time dialog becomes one `datetime-local` field in a `FormDialog`.
- **The bottom accessory field is one line** (`<input>`), not a six-line field. Return submits; a pasted newline is still split or flattened by the same pure functions.
- **Shopping's swipe-to-delete** is a `motion` horizontal drag. Its accessibility path is a delete button that is visually hidden until focused, because VoiceOver has no custom actions on the web.
- **Week start** is the app language's: `vi` starts on Monday, `en` on Sunday.
- **Default currency** is the newest expense's, else `VND` for `vi`, else `USD`. The web app language carries no region.
- **Push builders.** Only Todo (`todo_due`) and Reminders (`reminder`) have one, as on Android. The other five leave `notification` unset, and the generic fallback is Plan 4's.
  - `AppNotification` carries route **params**, not a route string. The shell builds the route with `routeOf`, because `AppRegistry` owns every route string.
- **The default chat card gains Android's header** (app tile, name, event). `DefaultChatCard` replaces the shell's bare `ChatCardView`.

- **Branch:** `feat/web-pwa-plan3`, cut from master after Plan 2 is merged, before Task 1. Implementers commit there and never push. The controller merges at Task 21.

---

## File structure (this plan)

```
web/src/platform/
  AppEntry.ts                 (modify) PlatformContext, ChatCardProps.platform, Content props, AppNotification
  routes.ts, routes.test.ts   (modify) validateEntries
  PluginController.ts (+test) Observable, useControllerState, PluginController, usePluginController,
                              useResume, cardControllerFor, useCardController
  dates.ts (+test)            calendar/zone/format helpers
  fakeHttp.ts                 a real Http over a fake transport, for tests only
  ui/ActionCard.tsx           ActionCard, CardAction, CardPill, DefaultChatCard
  ui/CapsuleSegmentedControl.tsx, ui/CapsuleChip.tsx, ui/SearchField.tsx, ui/AnimatedRow.tsx
  ui/InsetGroup.tsx           (modify) + RaisedCard, LoadMoreRow
  ui/PluginScaffold.tsx       PluginScaffold, AccessoryField, AccessoryButton
  ui/EditorSheet.tsx, ui/InsetTextField.tsx, ui/DateTimeRows.tsx, ui/MonthSwitcher.tsx
  ui/Sheet.tsx, ui/Dialog.tsx (modify) dismissible + outside tap; FormDialog

web/src/apps/
  registry.ts (+ registry.test.ts conformance)
  todo/ notes/ shopping/ habits/ expenses/ journal/ reminders/
    <id>Api.ts  <Id>Controller.ts (+test)  <id>Logic.ts (+test)  [<Id>CardController.ts (+test)]
    <Id>Screen.tsx  <Id>ChatCard.tsx  [editor/sheet .tsx]  <Id>AppEntry.ts

web/src/shell/
  bundled.ts                  (modify) BUNDLED = validateEntries(PLUGINS)
  Shell.tsx                   (modify) plugin route host, platform context, snackbar lift
  chat/ChatScreen.tsx, chat/ChatBubble.tsx (modify) platform prop, DefaultChatCard; ChatCardView.tsx deleted
  store/StoreScreen.tsx       (modify) shared segmented control and search field; popping tile (Task 7)
  store/AppsScreen.tsx        (modify) popping tile (Task 7)
  store/InstallMoment.tsx, store/installMoment.ts (+test)

tools/lint/check_isolation.py, test_check_isolation.py   (modify) the registry rule
```

---

### Task 1: Plugin SDK — contract, controllers, test transport

**Files:**
- Modify: `web/src/platform/AppEntry.ts`, `web/src/platform/routes.ts`, `web/src/platform/routes.test.ts`
- Create: `web/src/platform/PluginController.ts`, `web/src/platform/PluginController.test.ts`, `web/src/platform/fakeHttp.ts`
- Modify, to thread `platform` to the cards: `web/src/shell/Shell.tsx`, `web/src/shell/chat/ChatScreen.tsx` (`ChatRoute` and `ChatScreen` props), `web/src/shell/chat/ChatBubble.tsx`

**Interfaces:**
- Consumes:
  - `Http` and `must` (`platform/http.ts`);
  - `createHttp` and `TokenStore` (`platform/session.ts`);
  - `ScreenState`, `failing`, `refreshing` and `errorShown` (`platform/screenState.ts`);
  - `toUserMessage` (`platform/errors.ts`);
  - `UserMessage`.
- Produces, in `AppEntry.ts` (rest of the file unchanged):
  ```ts
  import type { Http } from "./http";
  /** The process-wide services a plugin may use (AppEntry.kt PlatformContext): the one Http, never a second. */
  export type PlatformContext = { readonly http: Http };
  export type ChatCardProps = { card: components["schemas"]["ChatCard"]; platform: PlatformContext; onOpen: (() => void) | null };
  /** A push resolved into this plugin's strings and its own route params (AppEntry.kt AppNotification); the shell builds the route. */
  export type AppNotification = { titleKey: string; bodyKey: string; bodyArgs: string[]; params: Record<string, string> };
  // in AppEntry:
  notification?(data: Readonly<Record<string, string>>): AppNotification | null;
  Content: ComponentType<{ platform: PlatformContext; params: Record<string, string> }>;
  ```
- Produces, in `routes.ts`: `validateEntries<T extends { appId: string }>(entries: readonly T[]): T[]`, the port of `AppRegistry.validate`.
  - It throws `Error` on a blank id, naming the offender.
  - It throws on duplicate ids, listing them sorted.
  - Otherwise it returns a new array sorted by `appId`.
- Produces, in `PluginController.ts`:
  ```ts
  export class Observable<T> {
    constructor(protected state: T);
    getState: () => T;                         // stable between writes
    subscribe: (fn: () => void) => () => void;
    protected set(next: T): void;              // replaces and notifies
  }
  export function useControllerState<T>(c: Observable<T>): T;   // useSyncExternalStore(c.subscribe, c.getState, c.getState)

  export abstract class PluginController<C> extends Observable<ScreenState<C>> {
    constructor(messages?: Readonly<Record<string, UserMessage>>);   // starts { kind: "loading" }
    protected get signal(): AbortSignal;       // the current scope's
    protected update(fn: (s: ScreenState<C>) => ScreenState<C>): void;
    /** Kotlin's launchGuarded: true when `block` finished, the scope is alive and `current()` holds; a throw
     *  becomes failing(toUserMessage(e, messages), reload) unless aborted or no longer current. */
    protected guarded(block: (signal: AbortSignal) => Promise<void>, opts?: { reload?: boolean; current?: () => boolean }): Promise<boolean>;
    abstract refresh(): void;
    refreshIfUnloaded(): void;                 // refresh() unless state is data
    errorShown(): void;                        // update(errorShown)
    dispose(): void;                           // abort the scope, then renew it
  }
  export function usePluginController<T extends { dispose(): void }>(make: () => T): T;  // useState(make) + unmount dispose
  /** Runs `fn` on mount and on every return to the page (Android's LifecycleResumeEffect). */
  export function useResume(fn: () => void): void;
  /** One controller per key for the page session (viewModel(key = …) on the chat entry). */
  export function cardControllerFor<T>(key: string, make: () => T): T;
  export function useCardController<T>(key: string, make: () => T): T;
  /** Forgets every card controller; the shell calls it when the signed-in session ends. */
  export function clearCardControllers(): void;
  ```
- Produces, in `fakeHttp.ts`, used by tests only:
  ```ts
  export const memKv: () => Kv;
  export const json: (status: number, body: unknown) => Response;
  export const noContent: () => Response;                                   // 204
  export const envelope: (code: string, status?: number) => Response;       // the server's error body, default 400
  export function fakeHttp(handler: (req: Request) => Response | Promise<Response>): Promise<{ http: Http; seen: Request[] }>;
  export const flush: () => Promise<void>;                                   // lets every pending fetch and parse settle
  ```
- Produces, in `ChatRoute`/`ChatScreen`/`ChatBubble`: a new required prop `platform: PlatformContext`. Each card renders as `<Card card={card} platform={platform} onOpen={…} />`.
  - `Shell` builds `const platform = useMemo<PlatformContext>(() => ({ http: services.http }), [services])` and passes it to `ChatRoute`.

- [ ] **Step 1: Write the failing tests.**

`web/src/platform/routes.test.ts` (add), ported from `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/AppRegistryTest.kt`:

```ts
import { validateEntries } from "./routes";

test("duplicate app ids fail loudly instead of one silently winning", () => {
  expect(() => validateEntries([{ appId: "todo" }, { appId: "notes" }, { appId: "todo" }])).toThrow(/todo/);
});

test("distinct app ids validate and come back sorted", () => {
  expect(validateEntries([{ appId: "todo" }, { appId: "expenses" }, { appId: "notes" }]).map((e) => e.appId))
    .toEqual(["expenses", "notes", "todo"]);
});

test("a blank app id is rejected", () => {
  expect(() => validateEntries([{ appId: "  " }])).toThrow(/blank/);
});
```

`web/src/platform/PluginController.test.ts`:

```ts
import { expect, test } from "vitest";
import { ApiError } from "./errors";
import { cardControllerFor, PluginController } from "./PluginController";

type Rows = { rows: string[] };
const msg = { plug_gone: { key: "plug_gone" } };

/** The smallest PluginController: refresh loads through `load`, which the test controls. */
class Probe extends PluginController<Rows> {
  constructor(public load: () => Promise<string[]>) { super(msg); }
  refresh(): void {
    this.update((s) => (s.kind === "data" ? { ...s, refreshing: true } : s));
    void this.guarded(async (signal) => {
      const rows = await this.load();
      if (signal.aborted) return;
      this.update(() => ({ kind: "data", value: { rows } }));
    }, { reload: true });
  }
}
const flush = () => new Promise((r) => setTimeout(r, 0));

test("a load that lands after dispose writes nothing", async () => {
  const gate = Promise.withResolvers<string[]>();
  const c = new Probe(() => gate.promise);
  c.refresh();
  c.dispose();
  gate.resolve(["a"]);
  await flush();
  expect(c.getState()).toEqual({ kind: "loading" });
});

test("a disposed controller works again once its scope is renewed", async () => {
  const c = new Probe(async () => ["a"]);
  c.dispose();
  c.refreshIfUnloaded();
  await flush();
  expect(c.getState()).toMatchObject({ kind: "data", value: { rows: ["a"] } });
});

test("a failure is the screen over nothing and the content's error over data", async () => {
  let fail = true;
  const c = new Probe(async () => {
    if (fail) throw new ApiError("internal_error", 500);
    return ["a"];
  });
  c.refresh();
  await flush();
  expect(c.getState()).toEqual({ kind: "error", message: { key: "superin_error_server_down" } });
  fail = false;
  c.refreshIfUnloaded();
  await flush();
  fail = true;
  c.refresh();
  await flush();
  expect(c.getState()).toMatchObject({ kind: "data", value: { rows: ["a"] }, reloadFailed: true, error: { key: "superin_error_server_down" } });
  c.errorShown();
  expect(c.getState()).toMatchObject({ kind: "data", error: undefined, reloadFailed: false });
});

test("a plugin's own code reads its own message", async () => {
  const c = new Probe(async () => { throw new ApiError("plug_gone", 404); });
  c.refresh();
  await flush();
  expect(c.getState()).toEqual({ kind: "error", message: { key: "plug_gone" } });
});

test("refreshIfUnloaded never reloads standing data", async () => {
  let calls = 0;
  const c = new Probe(async () => (calls++, ["a"]));
  c.refreshIfUnloaded();
  await flush();
  c.refreshIfUnloaded();
  await flush();
  expect(calls).toBe(1);
});

test("the same card key hands back the same controller, another key another", () => {
  const a = cardControllerFor("todo-card:1", () => ({ n: 1 }));
  expect(cardControllerFor("todo-card:1", () => ({ n: 2 }))).toBe(a);
  expect(cardControllerFor("todo-card:2", () => ({ n: 3 }))).not.toBe(a);
});
```

- [ ] **Step 2: Run them and see them fail.** Run `cd web && npx vitest run src/platform`. Expected: FAIL, because the imports are missing.

- [ ] **Step 3: Implement.**
  - **`validateEntries`.** Port `AppRegistry.validate`.
  - **`PluginController.ts`.**
    - `guarded`:
      ```ts
      protected async guarded(block: (signal: AbortSignal) => Promise<void>, { reload = false, current = () => true } = {}): Promise<boolean> {
        const signal = this.scope.signal;
        try {
          await block(signal);
          return !signal.aborted && current();
        } catch (e) {
          if (!signal.aborted && current()) this.update((s) => failing(s, toUserMessage(e, this.messages), reload));
          return false;
        }
      }
      ```
    - `dispose()` is `this.scope.abort(); this.scope = new AbortController();`.
    - `usePluginController` is `const [c] = useState(make); useEffect(() => () => c.dispose(), [c]); return c;`.
    - `useResume` uses `useEffectEvent`: run once in an effect, then on each `visibilitychange` to `"visible"`.
    - `cardControllerFor` keeps one module-level `Map<string, unknown>`, with `// ponytail: unbounded per-session map; an LRU if a chat session ever holds thousands of cards`. `useCardController` is `useState(() => cardControllerFor(key, make))[0]`.
    - `clearCardControllers` empties that map. In `Shell.tsx`, `SignedIn` calls it from an unmount effect (`useEffect(() => clearCardControllers, [])`), so a second account never sees the first one's card state.
  - **`fakeHttp.ts`.**
    - Build a signed-in `TokenStore` over `memKv` (`save({ access_token: "a", refresh_token: "r", user_id: "u" })`) and `createHttp({ baseUrl: "https://api.test", store, fetchImpl })`. `fetchImpl` pushes `req.clone()` onto `seen`, then answers with `handler(req)`.
    - `flush` awaits `setTimeout(0)` five times.
    - Move nothing from the existing tests. Their private `memKv` copies stay as they are (Plan 2 parked that).
  - **Thread `platform`** through `Shell` → `ChatRoute` → `ChatScreen` → `ChatBubble` → the card component. `ChatCardView` already takes `ChatCardProps`; it just ignores `platform` until Task 2 replaces it.

- [ ] **Step 4: Run the tests, then the gates.** Run `cd web && npx vitest run src/platform`, then `npm run typecheck && npm run lint && npm test && npm run build`. Expected: all green.

- [ ] **Step 5: Commit.**

```bash
git add web/src/platform/AppEntry.ts web/src/platform/routes.ts web/src/platform/routes.test.ts web/src/platform/PluginController.ts web/src/platform/PluginController.test.ts web/src/platform/fakeHttp.ts web/src/shell/Shell.tsx web/src/shell/chat/ChatScreen.tsx web/src/shell/chat/ChatBubble.tsx
git commit -m "feat(web): plugin SDK contract, plugin controllers and a test transport"
```

---

### Task 1b: Calendar and zone helpers

**Files:**
- Create: `web/src/platform/dates.ts`, `web/src/platform/dates.test.ts`
- Modify: `web/src/shell/chat/presentation.ts` (three helpers move out; it re-exports them)

**Interfaces:**
- Consumes: `Locale` (`platform/i18n.ts`); `dayNumber`, `dayOfYear` and `relativeTimeOf` from `web/src/shell/chat/presentation.ts`, which move here.
- Produces, in `web/src/platform/dates.ts`:
  ```ts
  export const deviceTimeZone: () => string;
  export function ymdIn(ms: number, timeZone: string): string;            // "YYYY-MM-DD"
  export function hmIn(ms: number, timeZone: string): string;             // "HH:mm", h23
  export function instantOf(ymd: string, hm: string, timeZone: string): number;  // wall time in zone -> epoch ms
  export function addDays(ymd: string, n: number): string;
  export function daysBetween(from: string, to: string): number;           // to - from, in days
  export function isoWeekday(ymd: string): number;                          // 1 Monday … 7 Sunday
  export function monthOf(ymd: string): string;                             // "YYYY-MM"
  export function addMonths(ym: string, n: number): string;
  export function daysInMonth(ym: string): number;
  export type RelativeDay = "today" | "yesterday" | "other";
  export function relativeDay(day: string, today: string): RelativeDay;
  export function firstDayOfWeek(locale: Locale): 1 | 7;                    // vi Monday, en Sunday
  export function formatDate(ymd: string, locale: Locale): string;          // dateStyle "medium"
  export function formatTime(hm: string, locale: Locale): string;           // timeStyle "short"
  export function formatDateTime(ms: number, locale: Locale, timeZone: string): string; // medium + short
  export function monthYearLabel(ym: string, locale: Locale): string;       // "October 2026", "Tháng 10 năm 2026"
  export function monthName(ym: string, locale: Locale): string;            // "October", "Tháng 10"
  export function weekdayName(isoDay: number, locale: Locale, style: "short" | "narrow"): string;
  // Moved from shell/chat/presentation.ts (which imports and re-exports them, so its tests and callers are unchanged):
  export function dayNumber(ms: number, timeZone: string | undefined): number;   // days since the epoch of ms's day in the zone
  export function dayOfYear(now: number, timeZone: string): number;
  export function relativeTimeOf(at: number, now: number, locale: string, timeZone?: string): string; // "Yesterday, 2:30 PM"; absolute past 7 days
  export const clampDay: (day: string, max: string) => string;              // a picked day above max becomes max
  ```

- [ ] **Step 1: Write the failing tests.**

`web/src/platform/dates.test.ts`:

```ts
import { expect, test } from "vitest";
import {
  addDays, addMonths, clampDay, daysBetween, daysInMonth, firstDayOfWeek, formatDate, formatTime, hmIn, instantOf, isoWeekday,
  monthName, monthOf, monthYearLabel, relativeDay, weekdayName, ymdIn,
} from "./dates";

const sp = (s: string) => s.replace(/\s/g, " ");

test("a wall day and time are read in the zone, not in UTC", () => {
  const ms = Date.UTC(2026, 9, 19, 18, 0); // 01:00 on the 20th in Ho Chi Minh City
  expect(ymdIn(ms, "Asia/Ho_Chi_Minh")).toBe("2026-10-20");
  expect(hmIn(ms, "Asia/Ho_Chi_Minh")).toBe("01:00");
  expect(ymdIn(ms, "UTC")).toBe("2026-10-19");
});

test("a wall time in a zone is the instant it names", () => {
  expect(instantOf("2026-10-20", "09:00", "Asia/Ho_Chi_Minh")).toBe(Date.UTC(2026, 9, 20, 2, 0));
  expect(instantOf("2026-07-01", "09:30", "America/New_York")).toBe(Date.UTC(2026, 6, 1, 13, 30));
  expect(ymdIn(instantOf("2026-12-31", "23:59", "Asia/Ho_Chi_Minh"), "Asia/Ho_Chi_Minh")).toBe("2026-12-31");
});

test("calendar arithmetic crosses months and years", () => {
  expect(addDays("2026-10-31", 1)).toBe("2026-11-01");
  expect(addDays("2026-03-01", -1)).toBe("2026-02-28");
  expect(daysBetween("2026-10-01", "2026-10-06")).toBe(5);
  expect(isoWeekday("2026-10-05")).toBe(1);
  expect(isoWeekday("2026-10-04")).toBe(7);
  expect(monthOf("2026-10-05")).toBe("2026-10");
  expect(addMonths("2026-01", -1)).toBe("2025-12");
  expect(addMonths("2026-12", 1)).toBe("2027-01");
  expect(daysInMonth("2026-02")).toBe(28);
  expect(daysInMonth("2028-02")).toBe(29);
});

// ExpenseFormatTest / JournalFormatTest "relative day"
test("relative day", () => {
  expect(relativeDay("2026-10-05", "2026-10-05")).toBe("today");
  expect(relativeDay("2026-10-04", "2026-10-05")).toBe("yesterday");
  expect(relativeDay("2026-10-03", "2026-10-05")).toBe("other");
  expect(relativeDay("2026-10-06", "2026-10-05")).toBe("other");
});

// MonthSwitcherTest
test("the label reads the Vietnamese way", () => {
  expect(monthYearLabel("2026-10", "vi")).toBe("Tháng 10 năm 2026");
});

test("the label reads the English way", () => {
  expect(monthYearLabel("2026-10", "en")).toBe("October 2026");
});

test("dates, times, month names and weekdays follow the app language", () => {
  expect(sp(formatDate("2026-10-05", "en"))).toBe("Oct 5, 2026");
  expect(sp(formatDate("2026-10-05", "vi"))).toBe("5 thg 10, 2026");
  expect(sp(formatTime("14:30", "en"))).toBe("2:30 PM");
  expect(formatTime("14:30", "vi")).toBe("14:30");
  expect(monthName("2026-10", "en")).toBe("October");
  expect(monthName("2026-10", "vi")).toBe("Tháng 10");
  expect(weekdayName(1, "en", "short")).toBe("Mon");
  expect(weekdayName(7, "en", "narrow")).toBe("S");
  expect(firstDayOfWeek("vi")).toBe(1);
  expect(firstDayOfWeek("en")).toBe(7);
});

test("a picked day never passes the latest allowed one", () => {
  expect(clampDay("2026-10-06", "2026-10-05")).toBe("2026-10-05");
  expect(clampDay("2026-10-04", "2026-10-05")).toBe("2026-10-04");
});
```

- [ ] **Step 2: Run them and see them fail.** Run `cd web && npx vitest run src/platform/dates.test.ts`. Expected: FAIL, because `./dates` is missing.

- [ ] **Step 3: Implement.**
  - Read zoned parts with one `Intl.DateTimeFormat("en-CA", { timeZone, year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23" }).formatToParts`.
  - `instantOf`: `wall = Date.UTC(…)`, then `t = wall - offsetAt(wall)`, then `t = wall - offsetAt(t)`. Here `offsetAt(ms)` is the zoned wall time of `ms`, read as UTC, minus `ms` rounded down to the minute.
    - Add `// ponytail: a wall time inside a DST gap resolves one hour early; java.time moves it later. Vietnam has no DST.`
  - Date-only arithmetic uses `Date.UTC` on the parsed parts and formats back with `toISOString().slice(0, 10)`.
  - Formatters build `Intl.DateTimeFormat(locale, { …, timeZone: "UTC" })` over `Date.UTC(parts)` for date-only values.
  - `monthYearLabel` and `monthName` upper-case the first letter, as Kotlin's `replaceFirstChar { titlecase }` does.
  - `weekdayName(iso, …)` formats the day `addDays("2026-10-05", iso - 1)` (2026-10-05 is a Monday) with `{ weekday: style }`.
  - Move `dayNumber`, `dayOfYear` and `relativeTimeOf` from `web/src/shell/chat/presentation.ts` into `dates.ts` unchanged. `presentation.ts` then imports what it still uses itself (`historyBucket` needs `dayNumber`) and adds `export { dayNumber, dayOfYear, relativeTimeOf } from "@/platform/dates";`, so `ActivityScreen`, `activityPresentation`, `ChatEmptyState`, `ChatHistorySheet`, `ChatScreen` and `presentation.test.ts` stay as they are.
  - `firstDayOfWeek` is `locale === "vi" ? 1 : 7`.
  - `clampDay` is `day > max ? max : day` (ISO strings compare as dates).

- [ ] **Step 4: Run the tests, then the gates.** Run `npx vitest run src/platform/dates.test.ts src/shell/chat`, then `npm run typecheck && npm run lint && npm test && npm run build`. Expected: all green, `presentation.test.ts` unchanged.

- [ ] **Step 5: Commit.**

```bash
git add web/src/platform/dates.ts web/src/platform/dates.test.ts web/src/shell/chat/presentation.ts
git commit -m "feat(web): calendar and zone helpers in platform, relative time moved out of chat"
```

---

### Task 2: Shared plugin UI — cards, segments, chips, search, rows

**Files:**
- Create in `web/src/platform/ui/`: `ActionCard.tsx`, `CapsuleSegmentedControl.tsx`, `CapsuleChip.tsx`, `SearchField.tsx`, `AnimatedRow.tsx`
- Modify: `web/src/platform/ui/InsetGroup.tsx`, adding `RaisedCard` and `LoadMoreRow`
- Modify: `web/src/shell/chat/ChatBubble.tsx`, so the default card is `DefaultChatCard`
- Delete: `web/src/shell/chat/ChatCardView.tsx`
- Modify: `web/src/shell/store/StoreScreen.tsx`. The Store's own segmented control and search field become the shared ones.

**Interfaces:**
- Consumes:
  - `AppTile`, `AppIcon`, `appIconOf`, `accentOf` and `appNameOf`;
  - `Icon`, `rowMotion`, `fast` and `medium`;
  - `ChatCardProps` (Task 1);
  - `CircleButton` (Plan 2 refactor).
- Produces:
  ```ts
  // ActionCard.tsx — SDK ActionCard.kt
  export function ActionCard(props: {
    icon: AppIcon; accent: Accent; appName: string;
    event: string | null;                // after the name, with a 14px check
    onClick?: (() => void) | null;       // the whole card; null = inert
    actions?: ReactNode;                 // right-aligned footer row of CardActions
    children: ReactNode;
  }): JSX.Element;
  export function CardAction(props: { label: string; onClick(): void; disabled?: boolean; destructive?: boolean }): JSX.Element;
  export function CardPill(props: { children: ReactNode }): JSX.Element;   // gray capsule, text-label-medium
  export function DefaultChatCard(props: { icon: AppIcon; accent: Accent; appName: string;
    card: components["schemas"]["ChatCard"]; onOpen: (() => void) | null }): JSX.Element;
  // CapsuleSegmentedControl.tsx — FloatingChrome.kt CapsuleSegmentedControl
  export function CapsuleSegmentedControl<T extends string>(props: {
    options: readonly { value: T; label: string }[]; selected: T; onSelect(v: T): void;
    role?: "tab" | "radio"; label?: string;  // radio = a form choice (repeat kind, mood)
  }): JSX.Element;
  // CapsuleChip.tsx — Components.kt CapsuleChip
  export function CapsuleChip(props: { selected: boolean; onClick(): void; label: string;
    icon?: IconName; single?: boolean }): JSX.Element;
  // SearchField.tsx — CapsuleSearchField, moved out of StoreScreen
  export function SearchField(props: { value: string; onChange(v: string): void; placeholder: string;
    inputRef?: RefObject<HTMLInputElement | null>; maxLength?: number }): JSX.Element;
  // AnimatedRow.tsx — Motion.kt AnimatedRow
  export function AnimatedRow(props: { shown: boolean; children: ReactNode; className?: string }): JSX.Element;
  // InsetGroup.tsx additions
  export function RaisedCard(props: { children: ReactNode; className?: string }): JSX.Element;  // rounded-lg bg-card
  export function LoadMoreRow(props: { onClick(): void }): JSX.Element;  // centred text button superin_action_load_more, min-h-12
  ```

**Source of truth:**
- `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ActionCard.kt`, `Components.kt` (`CapsuleChip`, `RaisedCard`) and `FloatingChrome.kt` (`CapsuleSegmentedControl`, `CapsuleSearchField`).
- `theme/Motion.kt` (`AnimatedRow`).
- `ScreenChrome.kt` (`SuperinLoadMoreRow`).

**Rules:**
- **ActionCard.**
  - A `bg-card` card with `rounded-lg`, padding `px-4 py-3` and a `gap-2` column.
  - Header row: a 26px `AppTile`, the name in `text-label-medium font-semibold text-label2` that truncates (`min-w-0 flex-1 truncate`), then, when `event` is set, a 14px `superin_ic_check` and the event text in `text-label-medium text-label2`.
  - Then the children.
  - Then `actions` in a `flex justify-end gap-2` row.
  - With `onClick`, the card is a `<div role="button" tabIndex={0}>` that also handles Enter/Space, because it contains real buttons. Without it, the card is a plain `div`.
  - `CardAction` stops propagation, so a footer tap never opens the card.
- **CardAction.** A tonal capsule `min-h-12 rounded-full px-4`.
  - Default: `bg-tint-soft text-tint`.
  - `destructive`: `bg-red-soft text-red`.
  - It goes to 38% opacity when disabled, with `transition-opacity`.
- **DefaultChatCard.** `ActionCard` with `event={null}`; the title in `text-title-large line-clamp-2`; the subtitle in `text-body-medium text-label2`; and an Open action (`superin_action_open`) only when `onOpen` is set.
- **ChatBubble's default card.**
  - It is `DefaultChatCard` with `icon={appIconOf(card.app_id, BUNDLED_BY_ID, apps.find((a) => a.id === card.app_id)?.icon)}` and `accent={accentOf(card.app_id, BUNDLED_BY_ID)}`.
  - The name is `appName={appNameOf(card.app_id, BUNDLED_BY_ID, apps.find(…)?.name ?? card.app_id, t)}`.
  - A bundled plugin with its own `ChatCard` still uses that.
- **CapsuleSegmentedControl.**
  - Each segment is at least 48px tall. A 34px `bg-gray-fill` track and the thumb are drawn inside it (`inset-y-[7px]`).
  - The thumb is `bg-segment-thumb border border-hairline`, `1/n` wide, and slides with `animate={{ x: `${index * 100}%` }}` and `medium`.
  - `role="tablist"` + `tab`/`aria-selected`, or `role="radiogroup"` + `radio`/`aria-checked`.
  - Labels never ellipsise.
    - With up to 3 options they use `text-label-large`, otherwise `text-label-small`.
    - A label that still does not fit wraps to two lines, and the track and thumb grow with the row.
    - Ruling: CSS cannot measure a shared font size, so the size steps by option count.
  - StoreScreen's two-segment control becomes this component with `role="tab"`.
- **CapsuleChip.**
  - A 32px capsule inside a 48px touch box.
  - Unselected it is `bg-gray-fill text-label`; selected it is `bg-tint-soft text-tint`, with `transition-colors duration-200`.
  - An optional 18px leading icon.
  - With `single`, it is `role="radio"` + `aria-checked`; otherwise `aria-pressed`.
- **SearchField.** Move StoreScreen's capsule search markup here unchanged, including the `isComposing` Enter-blur and the hidden cancel button. Store then imports it.
- **AnimatedRow.** `AnimatePresence initial={false}` around a `motion.div` that animates `{ opacity: 0, height: 0 } ↔ { opacity: 1, height: "auto" }` with `fast`, and `overflow-hidden` while it moves.

- [ ] **Step 1: Build the components and the two adoptions.** Use only tokens and allowed gaps.
- [ ] **Step 2: Port these behaviours as a report checklist.**
  - `ActionCardTest.kt`, all 8 tests.
  - The segmented-control, chip and search-field tests in `FloatingChromeTest.kt` and `ComponentsTest.kt` that are not dp measurements.
- [ ] **Step 3: Visual check.** The scratch route shows:
  - an `ActionCard` with an event and two actions (one destructive), and a long app name;
  - `DefaultChatCard` with and without Open;
  - a 2-option tab control and a 5-option radio control with the Vietnamese mood labels (`journal_mood_*` through `t`);
  - single and multi chips, with an icon;
  - the search field with text;
  - an `AnimatedRow` toggled by a button;
  - `RaisedCard` and `LoadMoreRow`.

  Also check the Store tab still looks and filters as before. Use 375×812, light and dark. Delete the scratch route.
- [ ] **Step 4: Run the gates and commit.**

```bash
git add web/src/platform/ui/ActionCard.tsx web/src/platform/ui/CapsuleSegmentedControl.tsx web/src/platform/ui/CapsuleChip.tsx web/src/platform/ui/SearchField.tsx web/src/platform/ui/AnimatedRow.tsx web/src/platform/ui/InsetGroup.tsx web/src/shell/chat/ChatBubble.tsx web/src/shell/chat/ChatCardView.tsx web/src/shell/store/StoreScreen.tsx
git commit -m "feat(web): shared action cards, segmented control, chips, search field and animated rows"
```

(`git add` of the deleted `ChatCardView.tsx` stages its deletion.)

---

### Task 3: Shared plugin UI — scaffold and accessory, editor sheet, fields, dialog, month switcher

**Files:**
- Create in `web/src/platform/ui/`: `PluginScaffold.tsx`, `EditorSheet.tsx`, `InsetTextField.tsx`, `DateTimeRows.tsx`, `MonthSwitcher.tsx`
- Modify: `web/src/platform/ui/Sheet.tsx` (`dismissible`, `onPointerDownOutside`) and `web/src/platform/ui/Dialog.tsx` (export `FormDialog`)
- Modify: `web/src/shell/Shell.tsx`. The `SnackbarHost` lifts above an accessory.

**Interfaces:**
- Consumes:
  - `Sheet`, `ConfirmDialog`, `ModalDialog` (private, in `Dialog.tsx`), `CircleButton`, `InsetGroup`, `Icon`;
  - from `dates.ts` (Task 1b): `formatDate`, `formatTime`, `monthYearLabel` and `clampDay`.
- Produces:
  ```ts
  // PluginScaffold.tsx — FloatingChrome.kt SuperinScaffold's accessory
  export function PluginScaffold(props: { accessory?: ReactNode; children: ReactNode }): JSX.Element;
  export function AccessoryField(props: {
    value: string; onChange(v: string): void; placeholder: string;
    onSubmit(): void;                     // Return (not while composing) and the leading circle
    leading?: ReactNode;                  // e.g. <CircleButton label=… disabled=… onClick=…><Icon name="superin_ic_add" /></CircleButton>
    disabled?: boolean;
  }): JSX.Element;
  export function AccessoryButton(props: { icon: IconName; label: string; onClick(): void; disabled?: boolean }): JSX.Element;
  // EditorSheet.tsx — EditorSheet.kt SuperinEditorSheet
  export function EditorSheet(props: { open: boolean; title: string; dirty: boolean; onDismiss(): void; children: ReactNode }): JSX.Element;
  // InsetTextField.tsx — a TextField with insetFieldColors inside an InsetGroup
  export function InsetTextField(props: {
    label: string; value: string; onChange(v: string): void;
    multiline?: boolean; minRows?: number; maxLength?: number; help?: string;
    inputMode?: "text" | "decimal"; enterKeyHint?: "next" | "done";
    autoCapitalize?: "sentences" | "none"; onEnter?(): void; separator?: boolean;
  }): JSX.Element;
  // DateTimeRows.tsx
  export function DateRow(props: { label: string; value: string /* YYYY-MM-DD */; max?: string; onChange(v: string): void; separator?: boolean }): JSX.Element;
  export function TimeRow(props: { label: string; value: string /* HH:mm */; onChange(v: string): void; separator?: boolean }): JSX.Element;
  // Dialog.tsx
  export function FormDialog(props: { open: boolean; title: string; confirmLabel: string; cancelLabel: string;
    confirmDisabled?: boolean; onConfirm(): void; onCancel(): void; children: ReactNode }): JSX.Element;
  // MonthSwitcher.tsx — MonthSwitcher.kt
  export function MonthSwitcher(props: { month: string /* YYYY-MM */; canGoNext: boolean; onPrevious(): void; onNext(): void }): JSX.Element;
  // Sheet.tsx: + dismissible?: boolean (default true), + onPointerDownOutside?: (e: Event) => void, passed to Drawer.Root / Drawer.Content
  ```

**Rules:**
- **PluginScaffold.**
  - It renders `children`, then, when an accessory is given:
    - a `h-16 shrink-0` spacer, so the last row scrolls clear of it;
    - the accessory in a `fixed inset-x-4 z-10` box at `bottom-[calc(62px+8px+max(8px,calc(env(safe-area-inset-bottom)-16px)))]`. That is above the tab bar, which is 62px with an 8px gap.
  - While an iOS keyboard is open (`[[data-keyboard]_&]`), the box sits at `bottom-[calc(100%-var(--vv-top)-var(--vv-height)+8px)]`, riding the keyboard as Android's `ime.union` does. The tab bar hides itself then.
  - While it is mounted, it sets `document.documentElement.dataset.accessory = ""` and deletes it on unmount.
  - In `Shell.tsx`, the `SnackbarHost` class gains `[[data-accessory]_&]:bottom-[calc(62px+8px+max(8px,calc(env(safe-area-inset-bottom)-16px))+56px)]`, so a snackbar sits above the accessory, not over it ("the deleted snackbar sits above the accessory, not over it").
  - The host already has the keyboard rule `[[data-keyboard]_&]:bottom-[calc(100%-var(--vv-top)-var(--vv-height)+8px)]` (Plan 2 fix #8). Both selectors have the same specificity, and Tailwind orders the CSS itself, so add a third, more specific rule for both at once: `[[data-accessory][data-keyboard]_&]:bottom-[calc(100%-var(--vv-top)-var(--vv-height)+8px+56px)]`.
  - Check all four combinations in the built CSS and in the Browser pane by setting the attributes and variables by hand, as the fix report did: neither attribute, accessory only, keyboard only, both.
- **AccessoryField.**
  - The `leading` node, then a frosted capsule (`min-h-12 rounded-lg border border-hairline bg-frosted backdrop-blur-xl`) holding one `<input type="text" enterKeyHint="done" autoCapitalize="sentences">` in `text-body-large`, with `aria-label = placeholder`.
  - Enter (when not composing) calls `onSubmit`.
- **AccessoryButton.** A frosted capsule `min-h-12` button: a 24px tint icon plus the label in `text-title-medium text-tint`, easing to 38% when disabled.
- **EditorSheet.**
  - It is `Sheet` with `bare`, `title` (screen-reader only), `open`, `dismissible={!dirty}`, and `onOpenChange={(o) => !o && onDismiss()}` for a clean sheet.
  - On a dirty sheet:
    - `onEscapeKeyDown` and `onPointerDownOutside` call `e.preventDefault()` and open the discard `ConfirmDialog`;
    - the dialog reads title `superin_discard_title`, confirm `superin_action_discard` (destructive), cancel `superin_action_keep_editing`, with no body;
    - Discard closes the dialog, then calls `onDismiss()` once;
    - Keep editing closes only the dialog.
  - An explicit Cancel inside the content calls `onDismiss` itself and asks nothing.
  - Check `dismissible` and `onPointerDownOutside` against `web/node_modules/vaul/dist/index.mjs`. With `dismissible={false}` vaul refuses the drag at `onPress`, so a dirty sheet **does not move** (say "does not move", not "snaps back", in the report).
  - An outside `open=false` (what Discard and an explicit Cancel cause) slides the sheet out but does **not** fire `onClosed`. No `EditorSheet` consumer may rely on `onClosed`.
- **InsetTextField.**
  - A row with `px-4 py-2`: the label in `text-body-small text-label2` above an `<input>` or `<textarea rows={minRows}>` in `text-body-large text-label`, transparent, with `outline-none`.
  - `help` sits under it in `text-body-small text-label2`.
  - `separator` draws the inset hairline the way `InsetRow` does.
  - The `<label>` wraps both, so the label names the field.
- **DateRow / TimeRow.**
  - Like an `InsetRow`: the label on the left in `text-body-large`, and the formatted value (`formatDate`/`formatTime` in `useT().locale`) on the right in `text-tint`.
  - A native `<input type="date|time">` covers the whole row: `absolute inset-0 opacity-0 text-base`, `aria-label={label}`, `max` where given.
  - `onChange` ignores `""` (iOS Clear) and clamps a date with `clampDay(value, max)` from `@/platform/dates`.
  - Each value cross-fades on change (`AnimatePresence mode="popLayout"`, keyed on the value).
- **FormDialog.** `ModalDialog` (dismissible) with the title heading, `children`, then Cancel and Confirm text buttons, with Confirm disabled by `confirmDisabled`.
- **MonthSwitcher.**
  - A 48px row holding a 36px `bg-gray-fill rounded-full` capsule.
  - The previous chevron (`superin_ic_chevron_left`, `superin_month_previous`) and the next chevron (`superin_ic_chevron_right`, `superin_month_next`) have 48px targets; next is disabled with 38% opacity when `!canGoNext`.
  - The centred label is `monthYearLabel(month, locale)` in `text-title-small`. It cross-fades on change (`AnimatePresence mode="popLayout"`, keyed on the month), and only the incoming label carries `role="heading"`.

- [ ] **Step 1: Build the components and the Sheet, Dialog and Shell changes.**
- [ ] **Step 2: Port these behaviours as a report checklist.**
  - All 8 `EditorSheetTest.kt` tests. The two back-gesture tests map to Escape.
  - The four non-label `MonthSwitcherTest.kt` tests. The two label tests are already in `dates.test.ts`.
  - The non-dp tests of `ScaffoldAccessoryTest.kt`: "the accessory field takes text and shows its placeholder", "the last list item scrolls clear of the accessory", "with chrome insets the accessory sits above the tab bar and the list clears it", "a scaffold snackbar shows", "a blank field shows its empty trailing, and words swap in the trailing", "the field is named by its placeholder for TalkBack". The 48dp and midline tests do not port.
- [ ] **Step 3: Visual check.** The scratch route shows:
  - a `PluginScaffold` with 30 rows and an `AccessoryField` with a leading `CircleButton`, plus a second one with an `AccessoryButton`;
  - a snackbar shown over it, which must sit above the accessory;
  - an `EditorSheet` with `InsetTextField`s, a `DateRow` (with `max`) and a `TimeRow`. Dirty it, then tap the scrim: the discard dialog appears. Keep editing keeps the sheet; Discard closes it;
  - a `FormDialog` holding a `datetime-local` input;
  - a `MonthSwitcher` stepping, with next disabled.

  Use 375×812, light and dark, touch emulation on. Delete the scratch route.
- [ ] **Step 4: Run the gates and commit.**

```bash
git add web/src/platform/ui/PluginScaffold.tsx web/src/platform/ui/EditorSheet.tsx web/src/platform/ui/InsetTextField.tsx web/src/platform/ui/DateTimeRows.tsx web/src/platform/ui/MonthSwitcher.tsx web/src/platform/ui/Sheet.tsx web/src/platform/ui/Dialog.tsx web/src/shell/Shell.tsx
git commit -m "feat(web): plugin scaffold and accessory, editor sheet with discard guard, native date and time rows, month switcher"
```

---

### Task 4: Plugin host — registry, BUNDLED, the plugin route, conformance, lint

**Files:**
- Create: `web/src/apps/registry.ts`, `web/src/apps/registry.test.ts`
- Modify: `web/src/shell/bundled.ts`, `web/src/shell/Shell.tsx`
- Modify: `tools/lint/check_isolation.py`, `tools/lint/test_check_isolation.py`

**Interfaces:**
- Consumes: `validateEntries`, `PlatformContext` (Task 1), `DetailChrome`, `screenOf`, and `ChatController.requestComposerFocus()`.
- Produces:
  - `web/src/apps/registry.ts`:
    ```ts
    import type { AppEntry } from "@/platform/AppEntry";
    /** Every plugin this build ships. Each plugin's UI task adds its entry here. */
    export const PLUGINS: readonly AppEntry[] = [];
    ```
  - `web/src/shell/bundled.ts`: `export const BUNDLED: readonly AppEntry[] = validateEntries(PLUGINS);`. `BUNDLED_BY_ID` is unchanged.
  - In `Shell.tsx` (`SignedIn`):
    - `const screen = useMemo(() => screenOf(route), [route]);`. Stable `params` per route, as `PluginDestinations.kt` `remember(raw)` does.
    - A bundled plugin screen renders:
      ```tsx
      <DetailChrome onBack={back} onAskSuperin={askSuperin}>
        <Entry.Content platform={platform} params={screen.params} />
      </DetailChrome>
      ```
      where `Entry = BUNDLED_BY_ID[screen.appId]`, and `askSuperin = () => { navigate("chat", { replace: true }); services.chat.requestComposerFocus(); }`.
    - The cross-fade key for a plugin is `plugin:${route}`, so a card that opens another item of the same app mounts a fresh screen.
    - A stray (unbundled) plugin still renders `null` while it leaves for the Store.
- The lint rule:
  - Directly under `web/src/apps/`, only `registry.ts` and `registry.test.ts` may exist. Anything else there is a violation.
  - Those two files may import `@/apps/**`, `@/platform/**`, `@/generated/**`, relative paths inside `apps/`, and packages, including `node:*`.
  - They may not import `@/shell/**` or `@/app/**`.
  - Messages are in Vietnamese, in the file's style:
    - `f"{src}: registry web import '{spec}' — registry chỉ được @/apps, @/platform và @/generated"`
    - `f"{src}: file nằm thẳng trong web/src/apps — chỉ registry.ts và registry.test.ts được ở đây"`

**Source of truth:**
- `app/src/main/kotlin/com/superin/app/PluginDestinations.kt` (`pluginDestinations`, `DetailChrome`).
- `app/src/test/kotlin/com/superin/app/AppEntryConformanceTest.kt`.

- [ ] **Step 1: Write the failing tests.**

`web/src/apps/registry.test.ts` ports `AppEntryConformanceTest.kt` by name. The first test's web counterpart is "every plugin folder is registered", because a folder is the web's classpath.

```ts
import { readdirSync, readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { expect, test } from "vitest";
import en from "@/generated/strings/en.json";
import vi from "@/generated/strings/vi.json";
import { PLUGINS } from "./registry";

const here = (p: string) => fileURLToPath(new URL(p, import.meta.url));
const has = (table: { strings: Record<string, string>; plurals: Record<string, unknown> }, key: string) =>
  key in table.strings || key in table.plurals;

/** The backend is the source of truth for which tools exist (tools.py), as the Kotlin test reads it. */
function toolNames(appId: string): string[] {
  const source = readFileSync(here(`../../../apps/${appId}/service/tools.py`), "utf8");
  const names = [...source.matchAll(/@tool\(\s*"([a-z0-9_]+\.[a-z0-9_]+)"/g)].map((m) => m[1]);
  expect(names.length, `${appId}: an @tool( in tools.py was not parsed`).toBe([...source.matchAll(/@tool\(/g)].length);
  return names;
}

// A folder counts once it has an entry, so a plugin's logic-only commit stays green until its UI task registers it.
test("every plugin folder is registered", () => {
  const folders = readdirSync(here("."), { withFileTypes: true })
    .filter((d) => d.isDirectory() && readdirSync(here(d.name)).some((f) => f.endsWith("AppEntry.ts")))
    .map((d) => d.name)
    .sort();
  expect(PLUGINS.map((e) => e.appId).sort()).toEqual(folders);
});

test("no two bundled plugins share a hue", () => {
  const accents = PLUGINS.map((e) => e.accent);
  expect(new Set(accents).size).toBe(accents.length);
});

test("every entry's resources are its own", () => {
  for (const e of PLUGINS) {
    const keys = [
      e.titleKey, e.descriptionKey, ...e.abilities, ...e.prompts.map((p) => p.textKey), ...e.dataUse,
      ...toolNames(e.appId).map((tool) => e.toolLabel?.(tool) ?? ""),
    ];
    for (const key of keys) {
      expect(key.startsWith(`${e.appId}_`), `${e.appId} points at '${key}'`).toBe(true);
      expect(has(en, key) && has(vi, key), `${key} missing from the generated strings`).toBe(true);
    }
    expect(e.icon.startsWith(`${e.appId}_ic_`), `${e.appId} icon ${e.icon}`).toBe(true);
  }
});

test("every entry says what it lets Superin do", () => {
  for (const e of PLUGINS) {
    expect(e.abilities.length, `${e.appId}: abilities`).toBeGreaterThanOrEqual(2);
    expect(e.prompts.length, `${e.appId}: prompts`).toBeGreaterThanOrEqual(2);
    expect(e.dataUse.length, `${e.appId}: data use`).toBeGreaterThanOrEqual(1);
  }
});

test("every tool a plugin's backend registers has a label", () => {
  for (const e of PLUGINS) {
    const tools = toolNames(e.appId);
    expect(tools.length, `${e.appId}: no @tool found`).toBeGreaterThan(0);
    for (const tool of tools) {
      expect(tool.startsWith(`${e.appId}.`)).toBe(true);
      expect(e.toolLabel?.(tool), `${e.appId}: no toolLabel for ${tool}`).toBeTruthy();
    }
  }
});
```

`reminders_card_when` is `translatable="false"` and absent from `vi.json`. No entry key points at it, so `has(vi, …)` never meets it.

In `tools/lint/test_check_isolation.py`:

```python
def test_web_registry_importing_plugins_and_platform_passes(tmp_path):
    src = (
        'import { todoEntry } from "@/apps/todo/TodoAppEntry";\nimport type { AppEntry } from "@/platform/AppEntry";\n'
        'import en from "@/generated/strings/en.json";\nimport { readFileSync } from "node:fs";\nimport { PLUGINS } from "./registry";\n'
    )
    assert _web(tmp_path, "apps/registry.test.ts", src) == []


def test_web_registry_importing_shell_is_caught(tmp_path):
    assert len(_web(tmp_path, "apps/registry.ts", 'import { BUNDLED } from "@/shell/bundled";\n')) == 1


def test_web_stray_file_directly_under_apps_is_caught(tmp_path):
    assert len(_web(tmp_path, "apps/helpers.ts", "export const x = 1;\n")) == 1
```

- [ ] **Step 2: Run them and see them fail.**
  - Run `cd web && npx vitest run src/apps`. Expected: FAIL, because `./registry` is missing.
  - Run `uv run pytest tools/lint/test_check_isolation.py -v`. Expected: the three new tests fail.
- [ ] **Step 3: Implement** the registry, `bundled.ts`, the Shell plugin route and the lint rule. In the module docstring, replace the sentence saying a file directly under `web/src/apps/` (a plugin registry) is unchecked by design with: "files directly under `web/src/apps/` are limited to `registry.ts` and `registry.test.ts` by name, and those two may import `@/apps/**`, `@/platform/**`, `@/generated/**` and packages".
- [ ] **Step 4: Check.**
  - Run `uv run pytest tools -v && uv run python tools/lint/check_isolation.py`. Expected: green, with the real tree clean.
  - Run the web gates.
  - Port the plugin-route behaviours as a checklist; Task 6's visual check confirms them on a real plugin:
    - the four `PluginRouteParamsTest.kt` tests;
    - from `ShellNavigationTest.kt`: "a plugin route has Back and Ask Superin circles, no app bar, and its title below them", "a double tap on Back pops the plugin once, not the tab under it too", "TalkBack reads a plugin route's Back and Ask circles before the plugin", "Ask Superin on a plugin screen switches to the Chat tab", "a plugin screen keeps the tab it was opened from selected" and "a tab tap from a plugin screen lands on that tab".
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/registry.ts web/src/apps/registry.test.ts web/src/shell/bundled.ts web/src/shell/Shell.tsx tools/lint/check_isolation.py tools/lint/test_check_isolation.py
git commit -m "feat(web): plugin registry, conformance test and the plugin route with Ask Superin"
```

---

## The plugin folder (every plugin task follows this)

**Controller:** an implementer sees only their task, so paste Global Constraints, this section, and the Produces blocks of Tasks 1, 1b, 2, 3 and 4 verbatim into every brief for Tasks 5–19.

Each plugin `web/src/apps/<id>/` has these files. `<Id>` is the capitalised id.

| File | Holds | Port of |
|---|---|---|
| `<id>Api.ts` | `export interface <Id>Api` and `export function create<Id>Api(http: Http): <Id>Api` over `http.api` with `must(…)` | `<Id>Api.kt` |
| `<id>Logic.ts` | the accent constant, `<ID>_MESSAGES`, the pure functions, the card parser `…CardOf`, `<id>ToolLabel`, and `<id>Notification` where Android has one | everything not Compose and not ViewModel |
| `<Id>Controller.ts` | `class <Id>Controller extends PluginController<<Id>Content>` | `<Id>ViewModel.kt` |
| `<Id>CardController.ts` | `class <Id>CardController extends Observable<…CardUi>`, only where the card acts in place | the card ViewModel in `<Id>ChatCard.kt` |
| `<Id>Screen.tsx` | `export function <Id>Route({ platform, params })` (the entry's `Content`) and the pure `<Id>Screen` | `<Id>Screen.kt` and the `…Route` in `<Id>AppEntry.kt` |
| `<Id>ChatCard.tsx` | `export function <Id>ChatCard(props: ChatCardProps)` | `<Id>ChatCard.kt` |
| `<Id>AppEntry.ts` | `export const <id>Entry: AppEntry` | `<Id>AppEntry.kt` |

- **The accent constant lives in `<id>Logic.ts`**, so the card, the screen and the entry import it without a cycle.
- **`toolLabel(tool)` returns a string key**, as Android's returns `@StringRes`. Plan 2's `stepLabel` in `web/src/shell/chat/presentation.ts` already resolves it (`bundled[appId]?.toolLabel?.(readableToolName(tool))` is a key), and the conformance test reads keys.
- **The Route** creates its controller with `usePluginController(() => new <Id>Controller(create<Id>Api(platform.http)))`, then:
  - calls `refreshIfUnloaded()` from a mount effect;
  - renders the pure Screen inside `ScreenContent` (`state`, `onRetry={() => c.refresh()}`, `inlineError={false}`, because the snackbar is the one way an error reaches the user);
  - passes the Screen `onRefresh={() => c.refresh()}` and `refreshing={data?.refreshing === true}`. **The Screen wraps its data list in `<PullToRefresh refreshing={refreshing} onRefresh={onRefresh}>` from `@/platform/ui/PullToRefresh`**, as `StoreScreen` does and as every Android plugin screen's `SuperinRefreshBox` does. With an accessory, `PullToRefresh` wraps the scrolling content inside `PluginScaffold`, never the accessory;
  - wires `useErrorSnackbar({ error, reloadFailed, onRetry: () => c.refresh(), onErrorShown: () => c.errorShown() })` over a data state's error.
- A screen with a bottom accessory wraps its content in `PluginScaffold`.
- **A chat card whose parser returns `null`** renders `DefaultChatCard` itself, with the plugin's icon, accent and name, as each Android `ChatCard` falls back.
- **Registration** is one import and one array element in `web/src/apps/registry.ts`, in alphabetical order.
- **Controller tests** use `fakeHttp`, so the JSON goes through the real `Http`, as the Kotlin tests drive real Ktor. Each test file starts with this harness, with `<Id>` filled in:
  ```ts
  type Data = Extract<ScreenState<XContent>, { kind: "data" }>;
  const data = (c: XController): Data => {
    const s = c.getState();
    if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
    return s;
  };
  async function make(handler: (req: Request, url: URL) => Response | Promise<Response>) {
    const { http, seen } = await fakeHttp((req) => handler(req, new URL(req.url)));
    return { c: new XController(createXApi(http)), seen };
  }
  ```
- **Porting by title.** Each logic task gives full code for the harness and for the tests that pin the trickiest rules, then lists the remaining titles of the Kotlin file. **Port every listed title from the named Kotlin file**: same title, same requests answered, same assertions.
  - `runCurrent`/`advanceUntilIdle` become `await flush()`.
  - `CompletableDeferred` becomes `Promise.withResolvers()`.
  - `advanceTimeBy(n)` becomes `await vi.advanceTimersByTimeAsync(n)` under `vi.useFakeTimers()`, which you turn on after `fakeHttp` resolves. Under fake timers, `flush()` would hang, so use `await vi.runAllTimersAsync()` instead.
  - An `R.string.x` assertion becomes `{ key: "x" }`.

  **Ruling:** the plan does not inline ~200 near-identical test bodies. The Kotlin file is the spec, and a reviewer checks the count.

---

### Task 5: Todo — Api, controllers and logic

**Files:**
- Create in `web/src/apps/todo/`: `todoApi.ts`, `todoLogic.ts`, `todoLogic.test.ts`, `TodoController.ts`, `TodoController.test.ts`, `TodoCardController.ts`, `TodoCardController.test.ts`
- Source of truth, under `apps/todo/ui/src/main/kotlin/`: `TodoApi.kt`, `TodoViewModel.kt`, `TodoChatCard.kt` (`todoCardOf`, `TodoCardViewModel`), `TodoScreen.kt` (`TodoFilter`, `visibleTasks`) and `TodoAppEntry.kt` (`toolLabel`, `notification`).
- Tests to port, under `apps/todo/ui/src/test/kotlin/`: `TodoViewModelTest.kt` (21), `TodoFilterTest.kt` (5), and the logic tests of `TodoChatCardTest.kt`. Those are "params become the card…", "a second toggle while the patch is in flight is ignored", "a toggle is optimistic and sends the patch" and "a failed toggle puts the box back and says why"; the others are UI and go to Task 6.

**Interfaces:**
- Consumes (Task 1):
  - `PluginController`, `Observable`;
  - from `fakeHttp`: `fakeHttp`, `json`, `envelope`, `noContent`, `flush`;
  - `toUserMessage`, `must`, `Http`, `AppNotification`, `Accent`.
- Produces:
  ```ts
  // todoApi.ts
  export type TodoTask = components["schemas"]["TodoTaskOut"];
  export type TodoPage = components["schemas"]["TodoTaskPage"];
  export interface TodoApi {
    list(cursor?: string | null): Promise<TodoPage>;              // GET /v1/apps/todo/tasks?limit=20[&cursor=]
    create(title: string): Promise<TodoTask>;                     // POST { title }
    setDone(id: string, done: boolean): Promise<TodoTask>;        // PATCH { done }
    setDueAt(id: string, dueAt: string | null): Promise<TodoTask>; // PATCH { due_at }; an explicit null clears
    delete(id: string): Promise<void>;                            // DELETE, 204
  }
  export function createTodoApi(http: Http): TodoApi;
  // todoLogic.ts
  export const TODO_ACCENT: Accent = "green";
  export const TODO_MESSAGES: Record<string, UserMessage> = { todo_task_not_found: { key: "todo_task_not_found" } };
  export type TodoFilter = "all" | "open" | "done";
  export function visibleTasks(tasks: readonly TodoTask[], filter: TodoFilter): TodoTask[];
  export type TodoCardEvent = "added" | "completed" | "reopened";
  export type TodoCard = { taskId: string; title: string; done: boolean; dueAt: number | null; event: TodoCardEvent; cardId: string | null };
  export function todoCardOf(card: ChatCard): TodoCard | null;
  export const todoCardKey: (c: TodoCard) => string;  // `todo-card:${cardId ?? `${taskId}:${event}`}`
  export function todoToolLabel(tool: string): string | null;
  export function todoNotification(data: Readonly<Record<string, string>>): AppNotification | null;
  // TodoController.ts
  export type TodoContent = { tasks: TodoTask[]; hasMore: boolean };
  export class TodoController extends PluginController<TodoContent> {
    constructor(api: TodoApi);
    refresh(): void;
    loadMore(): void;
    add(title: string, onSuccess?: () => void): void;
    toggle(task: TodoTask): void;
    setDueAt(task: TodoTask, dueAt: string | null): void;
    remove(task: TodoTask): void;
  }
  // TodoCardController.ts
  export type TodoCardUi = { done: boolean; pending: boolean; error: UserMessage | null };
  export class TodoCardController extends Observable<TodoCardUi> {
    constructor(api: TodoApi, taskId: string, initialDone: boolean);
    toggle(): void;
  }
  ```
  `ChatCard` is `components["schemas"]["ChatCard"]`.

**Port notes:**
- **`TodoController` is `TodoViewModel` line for line.**
  - It keeps `cursor`, `listGeneration` and `mutationRevision`, plus a `refreshJob` token (`object | null`), as `ActivityController` does.
  - `refresh` replaces the token, captures `expectedRevision` and `++listGeneration`, applies `update(refreshing)`, and calls `this.guarded(…, { reload: true, current: () => this.refreshJob === token })`.
  - The body drops the page when the revision or generation moved.
  - A private `apply(transform)` is Kotlin's `update`: it bumps `mutationRevision` and sets `refreshing: false` on data.
  - `loadMore` drops a page whose cursor or generation moved, and merges by id.
  - Mutations run `this.guarded(block).then((ok) => ok && onSuccess?.())`.
- **`todoCardOf`.**
  - `taskId` is required.
  - `event` is `completed` or `reopened`, else `added`.
  - `done` is `params.done === "true"`.
  - `dueAt` is an integer parse, else `null`. Use `/^-?\d+$/` before `Number`, as `toLongOrNull`.
  - `cardId` is `card.id ?? null`.
- **`todoToolLabel`** maps `todo.add`, `todo.list` and `todo.update` to `todo_tool_add`, `todo_tool_list` and `todo_tool_update`, and anything else to `null`.
- **`todoNotification`** returns `null` unless `data.type === "todo_due"` and `data.todo_id` is set. Otherwise it returns `{ titleKey: "todo_push_due_title", bodyKey: "todo_push_due_body", bodyArgs: [data.title ?? ""], params: { taskId: data.todo_id } }`.
- **`TodoCardController.toggle`.**
  - It is ignored while `pending`.
  - Otherwise it sets `{ done: target, pending: true, error: null }` and calls `api.setDone`.
  - Success gives `{ …s, pending: false }`.
  - Failure gives `{ done: !target, pending: false, error: toUserMessage(e, TODO_MESSAGES) }`.
  - It never aborts: a card controller lives for the page session.

- [ ] **Step 1: Write the failing tests.**

`web/src/apps/todo/TodoController.test.ts`:

```ts
import { expect, test } from "vitest";
import { envelope, fakeHttp, flush, json, noContent } from "@/platform/fakeHttp";
import type { ScreenState } from "@/platform/screenState";
import { createTodoApi, type TodoTask } from "./todoApi";
import { TodoController, type TodoContent } from "./TodoController";

const task = (id: string, title: string, done = false, due_at: string | null = null): TodoTask =>
  ({ id, title, done, due_at, created_at: "now" });
const page = (items: TodoTask[], next_cursor: string | null = null) => json(200, { items, next_cursor });
const notFound = () => new Response("", { status: 404 });

async function make(handler: (req: Request, url: URL) => Response | Promise<Response>) {
  const { http, seen } = await fakeHttp((req) => handler(req, new URL(req.url)));
  return { c: new TodoController(createTodoApi(http)), seen };
}
type Data = Extract<ScreenState<TodoContent>, { kind: "data" }>;
const data = (c: TodoController): Data => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};
const titles = (c: TodoController) => data(c).value.tasks.map((t) => t.title);
/** Page one is "a" with cursor c1, page two is `second`; anything else goes to `rest`. */
const twoPages = (second: TodoTask[], rest: (req: Request, url: URL) => Response | Promise<Response> = notFound) =>
  (req: Request, url: URL) => {
    const cursor = url.searchParams.get("cursor");
    if (req.method === "GET" && cursor === null) return page([task("1", "a")], "c1");
    if (req.method === "GET" && cursor === "c1") return page(second);
    return rest(req, url);
  };

test("refreshIfUnloaded loads once, then not again over a loaded list", async () => {
  let listCalls = 0;
  const { c } = await make(() => (listCalls++, page([])));
  c.refreshIfUnloaded();
  await flush();
  c.refreshIfUnloaded();
  await flush();
  expect(listCalls).toBe(1);
});

test("refreshIfUnloaded loads again after a load that failed", async () => {
  let listCalls = 0;
  const { c } = await make(() => (++listCalls === 1 ? new Response("", { status: 503 }) : page([])));
  c.refreshIfUnloaded();
  await flush();
  c.refreshIfUnloaded();
  await flush();
  expect(listCalls).toBe(2);
});

test("refresh loads the task list from a real json response", async () => {
  const { c, seen } = await make(() => page([task("1", "Mua sua")]));
  c.refresh();
  await flush();
  expect(seen[0].method).toBe("GET");
  expect(new URL(seen[0].url).pathname).toBe("/v1/apps/todo/tasks");
  expect(titles(c)).toEqual(["Mua sua"]);
  expect(data(c).error).toBeUndefined();
});

test("adding a task keeps the pages already loaded", async () => {
  const { c } = await make(twoPages([task("2", "b")], (req) => (req.method === "POST" ? json(201, task("3", "c")) : notFound())));
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  c.add("c");
  await flush();
  expect(titles(c)).toEqual(expect.arrayContaining(["a", "b"]));
});

test("a stale refresh cannot overwrite a mutation that finishes first", async () => {
  const releaseRefresh = Promise.withResolvers<void>();
  let listCalls = 0;
  const { c } = await make(async (req) => {
    if (req.method === "GET") {
      if (++listCalls === 2) await releaseRefresh.promise;
      return page([task("1", "old")]);
    }
    return req.method === "POST" ? json(201, task("2", "new")) : notFound();
  });
  c.refresh();
  await flush();
  c.refresh();
  await flush();
  c.add("new");
  await flush();
  releaseRefresh.resolve();
  await flush();
  expect(titles(c)).toEqual(["new", "old"]);
});

test("toggling a task on page two updates it in place", async () => {
  const { c } = await make(twoPages([task("2", "b")], (req, url) =>
    req.method === "PATCH" && url.pathname === "/v1/apps/todo/tasks/2" ? json(200, task("2", "b", true)) : notFound()));
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  c.toggle(task("2", "b"));
  await flush();
  expect(data(c).value.tasks.map((t) => [t.title, t.done])).toEqual([["a", false], ["b", true]]);
});

test("removing a task on page two makes it disappear", async () => {
  const { c } = await make(twoPages([task("2", "b"), task("3", "c")], (req, url) =>
    req.method === "DELETE" && url.pathname === "/v1/apps/todo/tasks/3" ? noContent() : notFound()));
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  c.remove(task("3", "c"));
  await flush();
  expect(titles(c)).toEqual(["a", "b"]);
});

test("add does not invoke onSuccess when create fails", async () => {
  const { c } = await make(() => envelope("internal_error", 500));
  let onSuccessCalled = false;
  c.add("Mua sua", () => { onSuccessCalled = true; });
  await flush();
  expect(onSuccessCalled).toBe(false);
  expect(c.getState()).toEqual({ kind: "error", message: { key: "superin_error_server_down" } });
});

test("setting and clearing a deadline send due_at and update the task in place", async () => {
  const dueAt = "2026-09-14T10:45:00Z";
  const patchBodies: Record<string, unknown>[] = [];
  const { c } = await make(async (req) => {
    if (req.method === "GET") return page([task("1", "Mua sua")]);
    const body = (await req.json()) as Record<string, unknown>;
    patchBodies.push(body);
    return json(200, task("1", "Mua sua", false, body.due_at === null ? null : dueAt));
  });
  c.refresh();
  await flush();
  c.setDueAt(data(c).value.tasks[0], dueAt);
  await flush();
  expect(data(c).value.tasks[0].due_at).toBe(dueAt);
  c.setDueAt(data(c).value.tasks[0], null);
  await flush();
  expect(data(c).value.tasks[0].due_at).toBeNull();
  expect(patchBodies[0].due_at).toBe(dueAt);
  expect(patchBodies[1]).toHaveProperty("due_at", null);
});

test("a failed toggle over a loaded list surfaces the error without losing the list", async () => {
  const { c } = await make((req) => (req.method === "GET" ? page([task("1", "Mua sua")]) : envelope("todo_task_not_found", 404)));
  c.refresh();
  await flush();
  c.toggle(task("1", "Mua sua"));
  await flush();
  expect(titles(c)).toEqual(["Mua sua"]);
  expect(data(c).error).toEqual({ key: "todo_task_not_found" });
  expect(data(c).reloadFailed).toBeFalsy();
  c.errorShown();
  expect(data(c).error).toBeUndefined();
  expect(titles(c)).toEqual(["Mua sua"]);
});

test("a failed loadMore over a loaded list is an action failure, not a reload failure", async () => {
  let call = 0;
  const { c } = await make(() => (++call === 1 ? page([task("1", "Mua sua")], "c1") : new Response("", { status: 500 })));
  c.refresh();
  await flush();
  c.loadMore();
  await flush();
  expect(data(c).error).toBeDefined();
  expect(data(c).reloadFailed).toBeFalsy();
});
```

Then port these from `TodoViewModelTest.kt`, by title:
- "a new task appears at the head of the list, matching the server's newest-first order"
- "add invokes onSuccess only after create succeeds"
- "toggle marks a task done in place"
- "a failed refresh over a loaded list is a reload failure"
- "a failed add over a loaded list is an action failure, not a reload failure"
- "remove deletes a task from the list"
- "refresh surfaces a 403 app_not_installed as an error". Read the expected key from `toUserMessage` in `web/src/platform/errors.ts`.
- "toggle surfaces a 404 todo_task_not_found through Todo's own message"
- "loadMore appends the next page and stops when the cursor runs out"
- "a page response whose cursor chain a refresh replaced is dropped"

`web/src/apps/todo/todoLogic.test.ts`:

```ts
import { expect, test } from "vitest";
import type { components } from "@/generated/api";
import type { TodoTask } from "./todoApi";
import { todoCardKey, todoCardOf, todoNotification, todoToolLabel, visibleTasks } from "./todoLogic";

const t = (id: string, done: boolean): TodoTask => ({ id, title: id, done, due_at: null, created_at: "now" });
const tasks = [t("1", false), t("2", true), t("3", false)];
const card = (params: Record<string, string>, id?: string): components["schemas"]["ChatCard"] =>
  ({ app_id: "todo", title: "Mua sữa", params, id });

// TodoFilterTest.kt
test("all keeps every task in order", () => {
  expect(visibleTasks(tasks, "all").map((x) => x.id)).toEqual(["1", "2", "3"]);
});
test("open keeps only the unfinished ones", () => {
  expect(visibleTasks(tasks, "open").map((x) => x.id)).toEqual(["1", "3"]);
});
test("done keeps only the finished ones", () => {
  expect(visibleTasks(tasks, "done").map((x) => x.id)).toEqual(["2"]);
});
test("the two halves partition the whole", () => {
  const open = visibleTasks(tasks, "open");
  const done = visibleTasks(tasks, "done");
  expect(open.length + done.length).toBe(tasks.length);
  expect(open.filter((x) => done.includes(x))).toEqual([]);
});
test("an empty list filters to empty rather than throwing", () => {
  expect(visibleTasks([], "open")).toEqual([]);
  expect(visibleTasks([], "done")).toEqual([]);
});

// TodoChatCardTest.kt
test("params become the card, and a card without a task id is not Todo's to draw", () => {
  expect(todoCardOf(card({ taskId: "t1", done: "true", dueAt: "1789291800000", event: "completed" }))).toEqual({
    taskId: "t1", title: "Mua sữa", done: true, dueAt: 1_789_291_800_000, event: "completed", cardId: null,
  });
  expect(todoCardOf(card({ taskId: "t1" }))?.event).toBe("added");
  expect(todoCardOf(card({ taskId: "t1" }, "c1"))?.cardId).toBe("c1");
  expect(todoCardOf(card({}))).toBeNull();
});

// "two cards about the same task and event keep their own state": the key the card cache uses
test("a card's controller key is its card id, else its task and event", () => {
  expect(todoCardKey(todoCardOf(card({ taskId: "t1" }, "c1"))!)).toBe("todo-card:c1");
  expect(todoCardKey(todoCardOf(card({ taskId: "t1" }, "c2"))!)).toBe("todo-card:c2");
  expect(todoCardKey(todoCardOf(card({ taskId: "t1", event: "reopened" }))!)).toBe("todo-card:t1:reopened");
});

// TodoAppEntry.kt toolLabel and notification
test("every todo tool has its own label", () => {
  expect(["todo.add", "todo.list", "todo.update", "todo.other"].map(todoToolLabel))
    .toEqual(["todo_tool_add", "todo_tool_list", "todo_tool_update", null]);
});
test("a due push opens its task, and anything else is not Todo's", () => {
  expect(todoNotification({ type: "todo_due", todo_id: "t1", title: "Mua sữa" })).toEqual({
    titleKey: "todo_push_due_title", bodyKey: "todo_push_due_body", bodyArgs: ["Mua sữa"], params: { taskId: "t1" },
  });
  expect(todoNotification({ type: "todo_due", todo_id: "t1" })?.bodyArgs).toEqual([""]);
  expect(todoNotification({ type: "todo_due" })).toBeNull();
  expect(todoNotification({ type: "reminder", todo_id: "t1" })).toBeNull();
});
```

`web/src/apps/todo/TodoCardController.test.ts`:

```ts
import { expect, test } from "vitest";
import { envelope, fakeHttp, flush, json } from "@/platform/fakeHttp";
import { createTodoApi } from "./todoApi";
import { TodoCardController } from "./TodoCardController";

const done = () => json(200, { id: "t1", title: "Mua sua", done: true, due_at: null, created_at: "now" });

test("a second toggle while the patch is in flight is ignored", async () => {
  let requests = 0;
  const { http } = await fakeHttp(() => (requests++, done()));
  const c = new TodoCardController(createTodoApi(http), "t1", false);
  c.toggle();
  c.toggle();
  await flush();
  expect(requests).toBe(1);
  expect(c.getState().done).toBe(true);
});

test("a toggle is optimistic and sends the patch", async () => {
  const { http, seen } = await fakeHttp(done);
  const c = new TodoCardController(createTodoApi(http), "t1", false);
  c.toggle();
  expect(c.getState().done).toBe(true);
  await flush();
  expect(c.getState()).toEqual({ done: true, pending: false, error: null });
  expect(await seen[0].json()).toEqual({ done: true });
});

test("a failed toggle puts the box back and says why", async () => {
  const { http } = await fakeHttp(() => envelope("todo_task_not_found", 404));
  const c = new TodoCardController(createTodoApi(http), "t1", false);
  c.toggle();
  await flush();
  expect(c.getState().done).toBe(false);
  expect(c.getState().error).toEqual({ key: "todo_task_not_found" });
});
```

- [ ] **Step 2: Run them and see them fail.** Run `cd web && npx vitest run src/apps/todo`. Expected: FAIL, because the modules are missing.
- [ ] **Step 3: Implement** the four modules per the port notes.
  - The Api is, for example, `list: (cursor) => must(http.api.GET("/v1/apps/todo/tasks", { params: { query: { limit: 20, cursor: cursor ?? undefined } } }))`.
  - `delete` is `async (id) => { await http.api.DELETE("/v1/apps/todo/tasks/{task_id}", { params: { path: { task_id: id } } }); }`. `Http` throws on `!ok`.
- [ ] **Step 4: Run the tests, then the gates.** Run `npx vitest run src/apps/todo`, then `npm run typecheck && npm run lint && npm test && npm run build`. Expected: all green.
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/todo/todoApi.ts web/src/apps/todo/todoLogic.ts web/src/apps/todo/todoLogic.test.ts web/src/apps/todo/TodoController.ts web/src/apps/todo/TodoController.test.ts web/src/apps/todo/TodoCardController.ts web/src/apps/todo/TodoCardController.test.ts
git commit -m "feat(web): Todo api, controllers and pure logic, ported from the Android plugin"
```

---

### Task 6: Todo — screen, chat card, entry and registration

**Files:**
- Create in `web/src/apps/todo/`: `TodoScreen.tsx`, `TodoChatCard.tsx`, `TodoAppEntry.ts`
- Modify: `web/src/apps/registry.ts`
- Source of truth: `TodoScreen.kt`, `TodoChatCard.kt` (`TodoChatCardRoute`, `TodoChatCard`) and `TodoAppEntry.kt`.
- UI tests to check off: `TodoScreenTest.kt` (16) and 3 from `TodoChatCardTest.kt`:
  - "the card says what happened and shows the task";
  - "ticking the box asks to toggle, and an uninstalled app shows no Open";
  - "tapping the toggle row toggles and does not open".

**Interfaces:**
- Consumes:
  - Task 5, all of it;
  - `PluginScaffold`, `AccessoryField`, `CircleButton`, `CapsuleSegmentedControl`, `RaisedCard`, `LoadMoreRow`, `FormDialog`, `ActionCard`, `CardAction`, `CardPill`, `DefaultChatCard`, `AnimatedRow`;
  - `LargeTitle`, `InsetGroup`, `IllustratedState`, `ScreenContent`, `useErrorSnackbar`, `rowMotion`, `Icon`;
  - `usePluginController`, `useControllerState`, `useCardController`;
  - from `dates.ts` (Task 1b): `formatDateTime`, `deviceTimeZone`, `ymdIn`, `hmIn`, `instantOf`.
- Produces: `todoEntry: AppEntry`, registered in `PLUGINS`:
  ```ts
  export const todoEntry: AppEntry = {
    appId: "todo", titleKey: "todo_title", descriptionKey: "todo_store_description", icon: "todo_ic_app", accent: TODO_ACCENT,
    abilities: ["todo_ability_add", "todo_ability_review", "todo_ability_complete"],
    prompts: [{ textKey: "todo_prompt_add", sendNow: false }, { textKey: "todo_prompt_focus", sendNow: true }],
    dataUse: ["todo_data_tasks", "todo_data_push"],
    toolLabel: todoToolLabel, notification: todoNotification, ChatCard: TodoChatCard, Content: TodoRoute,
  };
  ```

**Screen (port `TodoScreen.kt`; take every key from it):**
- **Pull to refresh.** The Screen's props include `onRefresh(): void; refreshing: boolean`, and its data list sits in `<PullToRefresh refreshing={refreshing} onRefresh={onRefresh}>` (see "The plugin folder"). The Route renders it in `ScreenContent` with `inlineError={false}`.
- **`TodoRoute({ platform, params })`.**
  - It owns the controller, the `filter` state (`"all"`), the accessory draft, and the deadline-dialog target.
  - Its highlighted task is `params.taskId`.
  - **Add**: when the state is data and the flattened draft is not blank, it calls `c.add(text, () => setDraft(""))`. A newline is flattened with `text.replace(/\s*\n\s*/g, " ").trim()`, the same rule as `TodoScreen.kt`.
- **`TodoScreen` (pure)** renders `LargeTitle` (`todo_title`).
  - **No tasks**: `IllustratedState pose="rest" title={t("todo_empty")} body={t("todo_empty_body")}`.
  - **Otherwise:**
    - **The progress card.** A `RaisedCard` with the `todo_progress` line.
      - The bar is a `bg-gray-fill` track with a `bg-accent-green` fill whose `width` animates through `motion.div animate={{ width: \`${pct}%\` }}`.
      - Its accessible name is `plural("todo_progress_cd", total, done, total)`.
    - **The filter.** `CapsuleSegmentedControl role="tab"` with `todo_filter_all`, `todo_filter_open` and `todo_filter_done`, with counts formatted as Kotlin does.
    - **The list.** `InsetGroup` with rows in `AnimatePresence initial={false} mode="popLayout"`, each a `motion.div {...rowMotion} layout="position"` keyed by id.
      - **The check ring** is a 48px `role="checkbox"` with `aria-checked`. When done it fills `bg-accent-green` with a `text-white` `superin_ic_check`, as `AppTile` does, using `transition-colors`.
      - **The title** is struck through and `text-label2` when done.
      - **The deadline line** is a text button (`todo_due_at`) showing `formatDateTime(Date.parse(due_at), locale, deviceTimeZone())`.
        - It is `text-red` when the deadline is past and the task is open.
        - Beside it is the `todo_clear_deadline` button.
        - A task with no deadline gets the `todo_set_deadline` button.
      - **The trailing delete icon button** is `todo_cd_delete`.
      - **The highlighted row** has a `bg-tint-soft` background and scrolls into view once (`scrollIntoView({ block: "center" })`, guarded by a ref).
    - `LoadMoreRow` when `hasMore`.
  - **The accessory.**
    - An `AccessoryField` with placeholder `todo_input_placeholder` and `onSubmit` set to add.
    - Its leading node is `<CircleButton label={t("todo_cd_add")} disabled={!canAdd} onClick={add}><Icon name="superin_ic_add" /></CircleButton>`.
  - **The deadline dialog** is a `FormDialog` titled `todo_set_deadline`, with Confirm `todo_action_save` and Cancel `todo_action_cancel`. Android's two steps (`todo_choose_date`, `todo_action_next`, `todo_choose_time`) collapse into this one field, so those three keys go unused on the web.
    - It holds an `<input type="datetime-local" className="text-base …">`.
    - The initial value is the task's `due_at`, else the next whole hour, as `${ymdIn(ms, zone)}T${hmIn(ms, zone)}`.
    - Confirm calls `setDueAt(task, new Date(instantOf(day, time, zone)).toISOString())`.
- **`TodoChatCard(props)`.**
  - When `todoCardOf(props.card)` is `null`, it renders `DefaultChatCard` with Todo's icon, accent and `t("todo_title")`.
  - Otherwise `TodoChatCardView` gets its controller from `useCardController(todoCardKey(c), () => new TodoCardController(createTodoApi(platform.http), c.taskId, c.done))`. It renders an `ActionCard`:
    - `event` is `todo_card_added`, `todo_card_completed` or `todo_card_reopened`;
    - **the checkbox row** is `role="checkbox"` with `aria-checked={ui.done}`, disabled while pending. A tap toggles and stops propagation, so it never opens the card;
    - the title, struck through when done;
    - a `CardPill` with `formatDateTime(dueAt, …)` when set;
    - the error, in `text-body-small text-red` inside `AnimatedRow`;
    - an Open `CardAction` (`superin_action_open`) only when `onOpen` is set, and `onClick={onOpen}` on the card.

- [ ] **Step 1: Build** the Route and Screen, the chat card and the entry, and register the entry.
- [ ] **Step 2: Run the gates.** The conformance test now covers Todo: `npm run typecheck && npm run lint && npm test && npm run build`.
- [ ] **Step 3: Visual check.**
  - Pull to refresh spins and settles.
  - A scratch route renders `TodoScreen` with fixture props:
    - empty;
    - three tasks, one done and one overdue;
    - the highlight;
    - load more;
    - the deadline dialog.
  - It also renders `TodoChatCardView` in each state, with a fake `platform` from `fakeHttp`.
  - Check at 375×812, light and dark, with touch emulation: the toggle and filter animations, and the add field's keyboard ride with the snackbar lifted.
  - Delete the scratch route.
- [ ] **Step 4: Write the report checklist.** List each UI test title named under **Files**, with the file and line implementing it.
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/todo/TodoScreen.tsx web/src/apps/todo/TodoChatCard.tsx web/src/apps/todo/TodoAppEntry.ts web/src/apps/registry.ts
git commit -m "feat(web): Todo screen, chat card and entry, registered as the first bundled plugin"
```

---

### Task 7: Install pop, and billing from an install inside the detail sheet

**Files:**
- Create: `web/src/shell/store/installMoment.ts`, `web/src/shell/store/installMoment.test.ts`, `web/src/shell/store/InstallMoment.tsx`
- Modify: `web/src/shell/store/StoreAppRow.tsx`, `web/src/shell/store/AppDetailSheet.tsx`, `web/src/shell/store/StoreScreen.tsx`, `web/src/shell/store/AppsScreen.tsx`, `web/src/shell/Shell.tsx`. Touch only the files the wiring below needs.
- Source of truth: `app/src/main/kotlin/com/superin/app/store/InstallMoment.kt` and its use in `StoreScreen.kt`, `StoreAppRow.kt` and `AppDetailSheet.kt`.
- Tests: `InstallMomentTest.kt`. The first test is ported; the other 4 go to the checklist.

**Interfaces:**
- Consumes:
  - `StoreController.onInstalled(fn)` and `onOpenBilling(fn)`, which are multi-listener and return an unsubscribe;
  - `useDetailSheet(…)` → `{ sheetOpen, open, hostProps }` and `AppDetailSheetHost` (`shell/store/AppDetailSheet.tsx`), the one detail-sheet owner both Routes use;
  - `AppTile`, `Icon`, `useReducedMotion` from `motion/react`.
- Produces:
  ```ts
  // installMoment.ts
  /** InstallMoment.kt shouldPlay: a pop needs a key and animation allowed. */
  export const shouldPlay = (animatorsEnabled: boolean, popKey: unknown): boolean => popKey != null && animatorsEnabled;
  // InstallMoment.tsx
  export function PoppingAppTile(props: { icon: AppIcon; accent: Accent; size: number;
    popKey: string | null; onPopped(): void }): JSX.Element;
  // AppDetailSheet.tsx (additions)
  //   AppDetailSheet props: + leaveWith: (() => void) | null      — slide away, then run it from onClosed
  //   useDetailSheet options: + onOpenBilling(): void              — hostProps carries leaveWith
  ```

**Rules (port `InstallMoment.kt`):**
- **`PoppingAppTile`** renders an `AppTile` in a `relative` box.
  - When `shouldPlay(!(useReducedMotion() ?? false), popKey)` and `popKey` changed, it plays one 500ms pop:
    - the tile scales `[0.85, 1.06, 1]` (`motion` keyframes, ease out);
    - three `superin_ic_auto_awesome` sparkles in `text-accent-<accent>` fly out at −90°, 30° and 150°, with offset `size * 0.6 * progress`, fading out.
  - It then calls `onPopped()` exactly once.
  - With reduced motion, a new key calls `onPopped()` at once and draws nothing extra.
  - At rest it is laid out exactly like a plain `AppTile`: the sparkles are `absolute` and `pointer-events-none`.
- **Wiring.** The Store and My apps Routes each hold `popping: string | null`.
  - They set it from `services.storeApps.onInstalled(id => setPopping(id))`.
  - They pass `popKey={popping === app.id ? popping : null}` to `StoreAppRow`'s tile and to the detail sheet's 72px tile.
  - `onPopped` clears `popping`.
  - This is the Android `Store holds popping from vm.installed`. Keep the Shell's install banner as it is.
- **Billing from inside the detail sheet** (Plan 2 final review, Minor #10: "billing from an install inside the detail sheet unmounts the sheet mid-air; slide first, navigate from onClosed").
  - Today `Shell.tsx` navigates to `billing` the moment `onOpenBilling` fires.
  - vaul fires `onClosed` only for closes the sheet itself made (scrim, swipe, `SheetClose`), not for an outside `open=false`. So the sheet must leave through its own `slideAway`, never by clearing `detailsFor`.
  - `AppDetailSheet` gains `leaveWith: (() => void) | null` and `useEffect(() => { if (leaveWith) slideAway(leaveWith); }, [leaveWith])`. Its existing `slideAway` clicks the hidden `SheetClose`, so `onClosed` fires and runs `leaveWith`.
  - `useDetailSheet` gains `onOpenBilling(): void`. It holds `const [leaveWith, setLeaveWith] = useState<(() => void) | null>(null)`, subscribes with `useEffect(() => (sheetOpen ? store.onOpenBilling(() => setLeaveWith(() => onOpenBilling)) : undefined), [sheetOpen, store, onOpenBilling])`, passes `leaveWith` through `hostProps`, and clears it in `onDismiss`.
  - Shell passes `onOpenBilling: () => navigate("billing")` to both Routes, and turns its own listener into `useEffectEvent(() => { if (sheetFor === null) navigate("billing"); })` (the sheet state Shell already tracks through `onSheetShown`; use its real name).
  - Reduced motion closes at once, so `onClosed` still fires. Plan 2 Task 8 verified vaul's close timer.

- [ ] **Step 1: Write the failing test.**

`web/src/shell/store/installMoment.test.ts`:

```ts
import { expect, test } from "vitest";
import { shouldPlay } from "./installMoment";

test("shouldPlay needs a key and animators on", () => {
  expect(shouldPlay(true, "todo")).toBe(true);
  expect(shouldPlay(true, null)).toBe(false);
  expect(shouldPlay(false, "todo")).toBe(false);
});
```

- [ ] **Step 2: Run it and see it fail.** Run `cd web && npx vitest run src/shell/store/installMoment.test.ts`. Expected: FAIL, because the module is missing.
- [ ] **Step 3: Implement** `shouldPlay`, `PoppingAppTile`, the wiring, and the billing hand-off.
- [ ] **Step 4: Visual check.**
  - Do it with a scratch route that mounts `PoppingAppTile` and a button that changes `popKey`, plus `StoreScreen` with fixture props; use prod only if the Browser pane already holds a signed-in session. Never attempt a sign-in.
  - Trigger an install (fixture or real): the row tile pops, and so does the detail sheet's tile when it is open.
  - Fire `onOpenBilling` while the detail sheet is open (fixture, or a free plan on a signed-in session). The sheet slides down, then Billing opens.
  - Check reduced motion (emulate `prefers-reduced-motion`): no sparkles, and nothing is stuck.
  - Use 375×812, light and dark.
- [ ] **Step 5: Write the report checklist** for the 4 UI titles of `InstallMomentTest.kt`:
  - "at rest the tile is laid out like a plain AppTile";
  - "with animators on a new key bursts sparkles";
  - "with animators off a new key bursts nothing and is popped at once";
  - "a finished pop calls onPopped once".
- [ ] **Step 6: Run the gates and commit.**

```bash
git add web/src/shell/store/installMoment.ts web/src/shell/store/installMoment.test.ts web/src/shell/store/InstallMoment.tsx web/src/shell/store/StoreAppRow.tsx web/src/shell/store/AppDetailSheet.tsx web/src/shell/store/StoreScreen.tsx web/src/shell/store/AppsScreen.tsx web/src/shell/Shell.tsx
git commit -m "feat(web): install pop on store tiles, and billing opens after the detail sheet slides away"
```

(Drop any path you did not change from the `git add`.)

---

### Task 8: Notes — Api, controller and logic

**Files:**
- Create in `web/src/apps/notes/`: `notesApi.ts`, `notesLogic.ts`, `notesLogic.test.ts`, `NotesController.ts`, `NotesController.test.ts`
- Source of truth: `apps/notes/ui/src/main/kotlin/` `NotesApi.kt`, `NotesViewModel.kt`, `NotesEditor.kt` (`parseTags`, caps), `NotesChatCard.kt` (`chatNoteOf`) and `NotesAppEntry.kt`.
- Tests to port:
  - `NotesViewModelTest.kt` (23);
  - `NotesEditorTest.kt` (3);
  - `NotesChatCardTest.kt`: "params become the card" and "blank tag segments are dropped". The other 2 are UI and go to Task 9.

**Interfaces:**
- Consumes: Task 1, and the house Api pattern.
- Produces:
  ```ts
  // notesApi.ts
  export type Note = components["schemas"]["NoteOut"];
  export interface NotesApi {
    list(q: { cursor?: string | null; q?: string | null; tag?: string | null }): Promise<components["schemas"]["NotePage"]>;
    create(title: string, body: string, tags: string[]): Promise<Note>;
    update(id: string, title: string, body: string, tags: string[]): Promise<Note>;   // PATCH, every field
    delete(id: string): Promise<void>;
  }
  export function createNotesApi(http: Http): NotesApi;   // omits q and tag when null or blank
  // notesLogic.ts
  export const NOTES_ACCENT: Accent = "violet";
  export const NOTES_MESSAGES: Record<string, UserMessage>;  // notes_note_not_found
  export const NOTE_TITLE_MAX = 200, NOTE_BODY_MAX = 20_000, NOTE_QUERY_MAX = 200, NOTE_TAG_MAX = 40, NOTE_TAG_LIMIT = 20;
  export function parseTags(field: string): string[];
  export type NoteRow = { id: string; title: string; body: string; tags: string[]; updatedAtMillis: number };
  export function noteRow(n: Note): NoteRow;            // throws on an unparseable updated_at
  export type ChatNote = { noteId: string; title: string; excerpt: string; tags: string[]; cardId: string | null };
  export function chatNoteOf(card: ChatCard): ChatNote | null;
  export function notesToolLabel(tool: string): string | null;   // notes.add, notes.search
  // NotesController.ts
  export type NotesContent = { notes: NoteRow[]; hasMore: boolean; query: string; tag: string | null; tags: string[] };
  export class NotesController extends PluginController<NotesContent> {
    constructor(api: NotesApi, debounceMs?: number);   // 300
    refresh(): void; loadMore(): void;
    search(text: string): void; selectTag(tag: string | null): void;
    create(title: string, body: string, tags: string[], onSuccess?: () => void): void;
    update(id: string, title: string, body: string, tags: string[], onSuccess?: () => void): void;
    delete(id: string, onSuccess?: () => void): void;
  }
  ```

**Port notes:**
- **The controller is `NotesViewModel` line for line.** It keeps:
  - the chain counter, `loadJob` and the debounce job, which is a `setTimeout` handle cleared by the next keystroke, `selectTag`, `refresh` and `dispose`;
  - `knownTags` as a sorted, distinct union;
  - `applyNotes`, which clears the error and re-refreshes if a load was in flight;
  - `matchesFilter`;
  - create prepends only when the note matches the filter;
  - update moves the note to the front, or drops it when it no longer matches.
- **`noteRow` parses** with `Date.parse`. `NaN` throws inside the guarded block, so the load fails (to `toUserMessage`'s fallback).
- **`dispose()` also clears the debounce timer.** Override it and call `super.dispose()`.
- **`parseTags`** splits on `,`, trims, drops empties, cuts each tag to `NOTE_TAG_MAX` characters, removes duplicates, and keeps the first `NOTE_TAG_LIMIT`. Follow the order in `NotesEditor.kt`.
- **`chatNoteOf`** needs `noteId`. Its excerpt is `params.excerpt ?? ""`. Its tags are `params.tags` split on `,`, trimmed, with blanks dropped. Check each against `NotesChatCard.kt`.

- [ ] **Step 1: Write the failing tests.**

`web/src/apps/notes/NotesController.test.ts`:

```ts
import { afterEach, expect, test, vi } from "vitest";
import { envelope, fakeHttp, flush, json } from "@/platform/fakeHttp";
import type { ScreenState } from "@/platform/screenState";
import { createNotesApi } from "./notesApi";
import { NotesController, type NotesContent } from "./NotesController";

const AT = "2026-10-05T09:00:00Z";
const note = (id: string, opts: { title?: string; tags?: string[]; at?: string; updatedAt?: string } = {}) => ({
  id, title: opts.title ?? `n${id}`, body: "", tags: opts.tags ?? [], created_at: opts.at ?? AT,
  updated_at: opts.updatedAt ?? opts.at ?? AT,
});
const page = (notes: unknown[], next: string | null = null) => json(200, { items: notes, next_cursor: next });

async function make(handler: (req: Request, url: URL) => Response | Promise<Response>) {
  const { http, seen } = await fakeHttp((req) => handler(req, new URL(req.url)));
  return { c: new NotesController(createNotesApi(http)), seen };
}
type Data = Extract<ScreenState<NotesContent>, { kind: "data" }>;
const data = (c: NotesController): Data => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};
afterEach(() => vi.useRealTimers());

test("a plain refresh sends neither q nor tag", async () => {
  const { c, seen } = await make(() => page([]));
  c.refresh();
  await flush();
  expect([...new URL(seen[0].url).searchParams.keys()]).toEqual([]);
});

test("a burst of keystrokes costs one request", async () => {
  let calls = 0;
  const { c } = await make(() => (calls++, page([])));
  vi.useFakeTimers();
  c.refresh();
  await vi.runAllTimersAsync();
  c.search("b");
  await vi.advanceTimersByTimeAsync(100);
  c.search("bá");
  await vi.advanceTimersByTimeAsync(100);
  c.search("bánh");
  await vi.runAllTimersAsync();
  expect(calls).toBe(2);
});

test("the tag chip combines with the search box in one request", async () => {
  const sent: [string | null, string | null][] = [];
  const { c } = await make((_req, url) => {
    sent.push([url.searchParams.get("q"), url.searchParams.get("tag")]);
    return page([note("1", { tags: ["work"] })]);
  });
  vi.useFakeTimers();
  c.refresh();
  await vi.runAllTimersAsync();
  c.search("standup");
  await vi.runAllTimersAsync();
  c.selectTag("work");
  await vi.runAllTimersAsync();
  expect(sent.at(-1)).toEqual(["standup", "work"]);
  expect(data(c).value.tag).toBe("work");
});

test("a note created outside the tag filter does not join the list", async () => {
  const { c } = await make((req) =>
    req.method === "POST"
      ? json(201, note("2", { title: "home thing", tags: ["home"] }))
      : page([note("1", { title: "work thing", tags: ["work"] })]));
  c.refresh();
  await flush();
  c.selectTag("work");
  await flush();
  c.create("home thing", "", ["home"]);
  await flush();
  expect(data(c).value.notes.map((n) => n.title)).toEqual(["work thing"]);
});

test("a timestamp the client cannot parse fails the load instead of the composition", async () => {
  const { c } = await make(() => page([note("1", { at: "yesterday" })]));
  c.refresh();
  await flush();
  expect(c.getState().kind).toBe("error");
});

test("the tag row keeps every tag seen while a tag filter narrows the list", async () => {
  const { c } = await make((_req, url) =>
    url.searchParams.get("tag") === null
      ? page([note("1", { tags: ["work"] }), note("2", { tags: ["home"] })])
      : page([note("1", { tags: ["work"] })]));
  c.refresh();
  await flush();
  expect(data(c).value.tags).toEqual(["home", "work"]);
  c.selectTag("work");
  await flush();
  expect(data(c).value.tags).toEqual(["home", "work"]);
  expect(data(c).value.notes.map((n) => n.id)).toEqual(["1"]);
});

test("a failed edit over a loaded list surfaces Notes' own message without losing the list", async () => {
  const { c } = await make((req) => (req.method === "GET" ? page([note("1")]) : envelope("notes_note_not_found", 404)));
  c.refresh();
  await flush();
  c.update("1", "t", "", []);
  await flush();
  expect(data(c).value.notes.map((n) => n.id)).toEqual(["1"]);
  expect(data(c).error).toEqual({ key: "notes_note_not_found" });
});
```

Then port these from `NotesViewModelTest.kt`, by title:
- "the search text reaches the request as q"
- "a new note lands at the head of the list and keeps the pages already loaded"
- "an edit moves its note to the front, where the next refresh will put it"
- "deleting a note on page two leaves page one and its sibling alone"
- "loadMore appends the next page and stops when the cursor runs out"
- "a page response whose cursor chain a refresh replaced is dropped"
- "a failed refresh over a loaded list is a reload failure, and errorShown clears it"
- "a failed load-more is an action failure, not a reload"
- "a mutation that succeeds clears the message a failed one left"
- "refreshIfUnloaded loads once, then not again over a loaded list"
- "refreshIfUnloaded loads again after a load that failed"
- "a stale search response cannot land after a newer one"
- "an edit that drops the filtered tag takes the note out of the list"
- "a page append leaves a refresh in flight still looking like one"
- "a mutation is not clobbered by a load that was already in flight"
- "a load-more from a replaced chain is dropped even when the cursor value repeats"

`web/src/apps/notes/notesLogic.test.ts`:

```ts
import { expect, test } from "vitest";
import type { components } from "@/generated/api";
import { chatNoteOf, NOTE_TAG_LIMIT, NOTE_TAG_MAX, notesToolLabel, parseTags } from "./notesLogic";

const card = (params: Record<string, string>, id?: string): components["schemas"]["ChatCard"] =>
  ({ app_id: "notes", title: "Standup", params, id });

// NotesEditorTest.kt
test("a comma-separated field becomes trimmed tags", () => {
  expect(parseTags(" work ,  standup")).toEqual(["work", "standup"]);
});
test("blank segments and repeats do not become tags", () => {
  expect(parseTags("work,,  ,")).toEqual(["work"]);
  expect(parseTags("work, work")).toEqual(["work"]);
});
test("the server's tag caps are mirrored rather than discovered by a 422", () => {
  expect(parseTags("x".repeat(NOTE_TAG_MAX + 5))[0]).toHaveLength(NOTE_TAG_MAX);
  const many = Array.from({ length: NOTE_TAG_LIMIT + 5 }, (_, i) => `t${i + 1}`).join(",");
  expect(parseTags(many)).toHaveLength(NOTE_TAG_LIMIT);
});

// NotesChatCardTest.kt
test("params become the card", () => {
  expect(chatNoteOf(card({ noteId: "n1", excerpt: "Ship it", tags: "work,standup" }, "c1"))).toEqual({
    noteId: "n1", title: "Standup", excerpt: "Ship it", tags: ["work", "standup"], cardId: "c1",
  });
  expect(chatNoteOf(card({}))).toBeNull();
});
test("blank tag segments are dropped", () => {
  expect(chatNoteOf(card({ noteId: "n1", tags: "work,, ,home" }))?.tags).toEqual(["work", "home"]);
});

test("every notes tool has its own label", () => {
  expect(["notes.add", "notes.search", "notes.other"].map(notesToolLabel)).toEqual(["notes_tool_add", "notes_tool_search", null]);
});
```

Check the two `NotesChatCardTest.kt` bodies before porting them. If the Kotlin asserts a different excerpt default or field, follow the Kotlin.

- [ ] **Step 2: Run them and see them fail.** Run `cd web && npx vitest run src/apps/notes`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run the tests, then the gates.** Expected: green.
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/notes/notesApi.ts web/src/apps/notes/notesLogic.ts web/src/apps/notes/notesLogic.test.ts web/src/apps/notes/NotesController.ts web/src/apps/notes/NotesController.test.ts
git commit -m "feat(web): Notes api, controller and pure logic, ported from the Android plugin"
```

---

### Task 9: Notes — screen, editor, chat card, entry and registration

**Files:**
- Create in `web/src/apps/notes/`: `NotesScreen.tsx`, `NotesEditorSheet.tsx`, `NotesChatCard.tsx`, `NotesAppEntry.ts`
- Modify: `web/src/apps/registry.ts`
- Source of truth: `NotesScreen.kt`, `NotesEditor.kt`, `NotesChatCard.kt` and `NotesAppEntry.kt`.
- UI tests to check off: `NotesScreenTest.kt` (20), plus 2 from `NotesChatCardTest.kt`:
  - "the card shows the note, its excerpt and its first tags";
  - "with nothing to open the card has no Open and no click action".

**Interfaces:**
- Consumes:
  - Task 8;
  - `SearchField`, `CapsuleChip`, `RaisedCard`, `LoadMoreRow`, `PluginScaffold`, `AccessoryButton`;
  - `EditorSheet`, `InsetTextField`, `ConfirmDialog`;
  - `ActionCard`, `CardPill`, `CardAction`, `DefaultChatCard`;
  - `IllustratedState`, `LargeTitle`, `useErrorSnackbar`;
  - from `dates.ts` (Task 1b): `relativeTimeOf`, `deviceTimeZone`.
- Produces `notesEntry`, registered:
  - `appId "notes"`, `titleKey "notes_title"`, `descriptionKey "notes_store_description"`, `icon "notes_ic_app"`, `accent NOTES_ACCENT`;
  - `abilities ["notes_ability_save", "notes_ability_find"]`;
  - `prompts [{ textKey: "notes_prompt_save", sendNow: false }, { textKey: "notes_prompt_find", sendNow: false }]`;
  - `dataUse ["notes_data_items"]`;
  - `toolLabel notesToolLabel`, `ChatCard NotesChatCard`, `Content NotesRoute`, and no `notification`.

**Screen (port `NotesScreen.kt`):**
- **Pull to refresh.** The Screen's props include `onRefresh(): void; refreshing: boolean`, and its data list sits in `<PullToRefresh refreshing={refreshing} onRefresh={onRefresh}>` (see "The plugin folder"). The Route renders it in `ScreenContent` with `inlineError={false}`.
- **`NotesRoute`.**
  - It owns the controller, the editor target (`null`, `"new"` or a `NoteRow`) and `actionAttempted`.
  - `params.noteId` highlights that note and scrolls to it once, when it is in the list.
- **`NotesScreen`.**
  - **Top:** `LargeTitle`, then a `SearchField` (placeholder `notes_search_placeholder`, `maxLength={NOTE_QUERY_MAX}`), then a horizontally scrolling chip row: `notes_filter_all` plus each tag, all `CapsuleChip single`. Tapping the selected tag clears it.
  - **Empty lines:**
    - a search with no results: `t("notes_empty_search", query)`;
    - a tag with no results: `t("notes_empty_tag", tag)`;
    - none at all: `IllustratedState` with `notes_empty` and `notes_empty_body`.
  - **Note cards.** Each is a `RaisedCard` button. It shows:
    - the title in `text-title-medium`;
    - the updated line, the port of `DateUtils.getRelativeDateTimeString(…, DAY_IN_MILLIS, WEEK_IN_MILLIS, 0)`: `relativeTimeOf(updatedAtMillis, Date.now(), locale, deviceTimeZone())` from `@/platform/dates` (for example "Yesterday, 2:30 PM"; an absolute date past 7 days);
    - the body clamped to 2 lines;
    - up to 3 tag `CardPill`s, then `t("notes_tags_more", n)`.

    Rows animate with `rowMotion` and `layout="position"`.
  - `LoadMoreRow` when `hasMore`.
  - **The accessory** is `AccessoryButton icon="superin_ic_add" label={t("notes_action_new")}`.
  - **Inline errors:** the snackbar error shows only after an action was attempted, as Kotlin's `actionAttempted`. Otherwise reload errors go through `useErrorSnackbar`.
- **`NotesEditorSheet`** is an `EditorSheet` (`dirty` = the fields differ from the opened note).
  - **Header row:** Cancel (`notes_action_cancel`), the title (`notes_action_new` or `notes_editor_edit`), and Save (`notes_action_save`, enabled when the trimmed title is non-blank).
  - **Fields in an `InsetGroup`:**
    - `notes_field_title`, max `NOTE_TITLE_MAX`;
    - `notes_field_body`, multiline with 6 rows, max `NOTE_BODY_MAX`;
    - `notes_field_tags`, with help `notes_field_tags_help`.
  - **Tag preview:** `parseTags(field)` as `CardPill`s under the tag field, in `AnimatePresence`.
  - **Delete** (existing notes only): a destructive text row `notes_action_delete`, which calls `delete` then closes. Android's editor deletes without a confirm, so the web does too.
  - Save calls `create` or `update` with `onSuccess` closing the sheet. A failure keeps the sheet open, and the error shows inline at the sheet's top inside `AnimatedRow`, because the scrim hides the snackbar.
- **`NotesChatCard`.**
  - When `chatNoteOf` is `null`, it renders `DefaultChatCard`.
  - Otherwise an `ActionCard`:
    - `event` is `t("notes_card_saved")`;
    - the title;
    - the excerpt, clamped to 3 lines;
    - the first 3 tags as `CardPill`s;
    - an Open action and `onClick` only when `onOpen` is set.

- [ ] **Step 1: Build, and register `notesEntry`.**
- [ ] **Step 2: Run the gates.**
- [ ] **Step 3: Visual check.**
  - Pull to refresh spins and settles.
  - The scratch route shows `NotesScreen` with fixtures:
    - empty;
    - a search with no results;
    - a tag with no results;
    - 6 notes with tags, one highlighted;
    - load more.
  - It also shows the editor (new, edit, dirty with the discard dialog) and the chat card with and without Open.
  - Use 375×812, light and dark, with iOS keyboard emulation on the search field and in the editor. Delete the scratch route.
- [ ] **Step 4: Write the report checklist** of the UI titles named under **Files**.
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/notes/NotesScreen.tsx web/src/apps/notes/NotesEditorSheet.tsx web/src/apps/notes/NotesChatCard.tsx web/src/apps/notes/NotesAppEntry.ts web/src/apps/registry.ts
git commit -m "feat(web): Notes screen, editor, chat card and entry"
```

---

### Task 10: Shopping — Api, controllers and logic

**Files:**
- Create in `web/src/apps/shopping/`: `shoppingApi.ts`, `shoppingLogic.ts`, `shoppingLogic.test.ts`, `ShoppingController.ts`, `ShoppingController.test.ts`, `ShoppingCardController.ts`, `ShoppingCardController.test.ts`
- Source of truth: `ShoppingApi.kt`, `ShoppingAisle.kt`, `ShoppingViewModel.kt`, `ShoppingEditor.kt` (`ItemDraft`), `ShoppingChatCard.kt` (`shoppingCardOf`, `ShoppingCardViewModel`) and `ShoppingAppEntry.kt`.
- Tests to port:
  - `ShoppingViewModelTest.kt` (19);
  - from `ShoppingChatCardTest.kt`, the parse test plus 6 controller tests: "ticking a row PATCHes only checked on that item, and ticking it again unticks it", "a failed tick puts the row back and says why", "a row tapped while its PATCH is in flight sends nothing more and is disabled, while another row still goes", "a tick is the server's answer, not the request - a row the server leaves unticked ends unticked", "two cards listing the same first item keep their own ticks" (as the key test), and "eleven added show eight rows and +3 more" (as the `more` count).
  - The rest are UI and go to Task 11.

**Interfaces:**
- Produces:
  ```ts
  // shoppingApi.ts
  export type ShoppingItem = components["schemas"]["ShoppingItemOut"];
  export type ShoppingPatch = components["schemas"]["ShoppingItemPatch"];
  export type Aisle = ShoppingItem["aisle"];
  export interface ShoppingApi {
    list(): Promise<ShoppingItem[]>;                                      // GET .items
    add(items: components["schemas"]["ShoppingItemIn"][]): Promise<components["schemas"]["ShoppingAddResult"]>;
    update(id: string, patch: ShoppingPatch): Promise<ShoppingItem>;     // PATCH
    delete(id: string): Promise<ShoppingItem>;                            // DELETE returns the row
    restore(row: ShoppingItem): Promise<ShoppingItem>;                    // POST /{id}/restore with the whole row
    clearChecked(): Promise<number>;                                      // POST /clear-checked -> removed
  }
  export function createShoppingApi(http: Http): ShoppingApi;
  // shoppingLogic.ts
  export const SHOPPING_ACCENT: Accent = "pink";
  export const SHOPPING_MESSAGES: Record<string, UserMessage>;   // shopping_not_found, shopping_list_full
  export const ITEM_NAME_MAX = 80, ITEM_QUANTITY_MAX = 40, ADD_BATCH = 30;
  export const SHELF_ORDER: readonly Aisle[];  // produce, dairy_eggs, meat_fish, bakery, pantry, frozen, drinks, household, personal_care, other
  export function aisleOf(wire: string): Aisle;                  // unknown -> "other"
  export const aisleLabelKey = (a: Aisle) => `shopping_aisle_${a}`;
  export const aisleIcon: (a: Aisle) => IconName;                // shopping_ic_<…>, from ShoppingAisle.kt
  export function byAisle(items: readonly ShoppingItem[]): { aisle: Aisle; rows: ShoppingItem[] }[];
  export function splitItems(text: string): string[];
  export type ItemDraft = { name: string; quantity: string; aisle: Aisle };
  export const itemDraftOf: (i: ShoppingItem) => ItemDraft;
  export const itemDraftValid: (d: ItemDraft) => boolean;        // trimmed name 1..80, trimmed quantity ≤ 40
  export const itemPatchOf: (d: ItemDraft) => ShoppingPatch;     // trimmed; blank quantity sends null
  export type ShoppingCard = { count: number; rows: { id: string; name: string }[]; cardId: string | null };
  export function shoppingCardOf(card: ChatCard): ShoppingCard | null;
  export const shoppingCardKey: (c: ShoppingCard) => string;   // `shopping-card:${c.cardId ?? `${c.rows[0].id}:added`}` (ShoppingChatCard.kt:132)
  export function shoppingToolLabel(tool: string): string | null;            // add, list, check, remove, clear_checked
  // ShoppingController.ts
  export type ShoppingContent = { items: ShoppingItem[] };
  export const toBuy: (c: ShoppingContent) => { aisle: Aisle; rows: ShoppingItem[] }[];
  export const bought: (c: ShoppingContent) => ShoppingItem[];
  export class ShoppingController extends PluginController<ShoppingContent> {
    refresh(): void;
    add(text: string, onSuccess?: () => void): void;
    setChecked(id: string, checked: boolean): void;
    update(id: string, patch: ShoppingPatch, onSuccess?: () => void): void;
    delete(item: ShoppingItem, onDeleted?: (row: ShoppingItem) => void): void;
    restore(row: ShoppingItem): void;
    clearChecked(): void;
  }
  // ShoppingCardController.ts
  export type ShoppingCardUi = { checked: ReadonlySet<string>; pending: ReadonlySet<string>; error: UserMessage | null };
  export class ShoppingCardController extends Observable<ShoppingCardUi> {
    constructor(api: ShoppingApi);
    toggle(id: string): void;
  }
  ```
- **`writing`** (`"add"`, `"clear-checked"` and item ids) is a private `Set<string>`, as in `ShoppingViewModel.kt`. It is not state, so the screen never greys a row; a second tap is simply dropped.

**Port notes:**
- **`mutate(key, block)`** is single-flight per key. It runs in `guarded`, and in a `finally` it frees the key and calls a write-owned reload (`load({ reload: false })`). That reload supersedes any older GET in flight.
- **`delete`** removes the row at once, calls the API, and passes the returned row to `onDeleted`. On failure, the reload puts the row back.
- **`shoppingCardOf`**:
  - `event === "added"`;
  - `count` is an integer ≥ 0;
  - rows come from `i0` to `i7`, each `^([0-9a-f]{24}):(.+)$`, and the name may hold `:` or `,`;
  - at least one row;
  - any malformed piece gives `null`.

  Port the exact rules from `ShoppingChatCard.kt`. The parse test lists the malformed cases.

- [ ] **Step 1: Write the failing tests.**

`web/src/apps/shopping/ShoppingController.test.ts`:

```ts
import { expect, test } from "vitest";
import { fakeHttp, flush, json } from "@/platform/fakeHttp";
import type { ScreenState } from "@/platform/screenState";
import { createShoppingApi, type ShoppingItem } from "./shoppingApi";
import { bought, ShoppingController, toBuy, type ShoppingContent } from "./ShoppingController";
import { ADD_BATCH } from "./shoppingLogic";

const item = (id: string, name: string, o: Partial<ShoppingItem> = {}): ShoppingItem =>
  ({ id, name, quantity: null, aisle: "other", checked: false, created_at: "2026-10-05T09:00:00Z", ...o });

/** A backend whose list is `listed`, recording every call as "METHOD" with its body. */
async function backend(listed: ShoppingItem[] = []) {
  const calls: { method: string; path: string; body: string }[] = [];
  const { http } = await fakeHttp(async (req) => {
    const path = new URL(req.url).pathname;
    calls.push({ method: req.method, path, body: req.method === "GET" ? "" : await req.text() });
    if (req.method === "GET") return json(200, { items: listed });
    if (path.endsWith("/items")) return json(201, { added: [], already_listed: [], restored: [] });
    return json(200, listed[0]);
  });
  const c = new ShoppingController(createShoppingApi(http));
  c.refresh();
  await flush();
  return { c, calls };
}
const data = (c: ShoppingController): Extract<ScreenState<ShoppingContent>, { kind: "data" }> => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};

test("the list loads, what is left to buy grouped by aisle in shelf order and bought items apart", async () => {
  const { c } = await backend([
    item("i1", "Soap", { aisle: "household" }),
    item("i2", "Apples", { aisle: "produce" }),
    item("i3", "Milk", { aisle: "dairy_eggs", quantity: "2 l" }),
    item("i4", "Pears", { aisle: "produce" }),
    item("i5", "Bread", { aisle: "bakery", checked: true }),
  ]);
  const content = data(c).value;
  expect(toBuy(content).map((g) => [g.aisle, g.rows.map((r) => r.id)])).toEqual([
    ["produce", ["i2", "i4"]], ["dairy_eggs", ["i3"]], ["household", ["i1"]],
  ]);
  expect(bought(content).map((r) => r.id)).toEqual(["i5"]);
  expect(content.items.find((r) => r.id === "i3")?.quantity).toBe("2 l");
});

test("add sends the pieces to aisle other in one request, then reloads, and a double tap adds once", async () => {
  const { c, calls } = await backend();
  let done = 0;
  c.add("eggs, milk", () => done++);
  c.add("eggs, milk", () => done++);
  await flush();
  expect(calls.map((x) => x.method)).toEqual(["GET", "POST", "GET"]);
  expect(JSON.parse(calls[1].body)).toEqual({ items: [{ name: "eggs", aisle: "other" }, { name: "milk", aisle: "other" }] });
  expect(done).toBe(1);
});

test("more than 30 pieces go in batches of 30, and blank text sends nothing", async () => {
  const { c, calls } = await backend();
  c.add(" , \n ");
  await flush();
  c.add(Array.from({ length: 31 }, (_, i) => `thing ${i + 1}`).join(","));
  await flush();
  const posts = calls.filter((x) => x.method === "POST");
  expect(posts.map((p) => JSON.parse(p.body).items.length)).toEqual([ADD_BATCH, 1]);
});
```

Then port the remaining 15 titles of `ShoppingViewModelTest.kt` by title. That includes "every generated aisle maps to itself, and an unknown one falls back to Other", which goes in `shoppingLogic.test.ts`.

`web/src/apps/shopping/shoppingLogic.test.ts`:

```ts
import { expect, test } from "vitest";
import { ITEM_NAME_MAX, splitItems } from "./shoppingLogic";

test("splitItems splits on commas and newlines, trims, drops blanks and cuts a name at 80", () => {
  expect(splitItems(" eggs, milk\nbread ,, \n")).toEqual(["eggs", "milk", "bread"]);
  expect(splitItems("x".repeat(81))).toEqual(["x".repeat(ITEM_NAME_MAX)]);
  expect(splitItems(" , \n ")).toEqual([]);
});
```

Also port, into `shoppingLogic.test.ts`, "params become the card, a colon or comma in a name survives, and anything malformed is not Shopping's", with its 8 malformed cases from the Kotlin body.

Port the card-controller titles named under **Files** into `ShoppingCardController.test.ts`.

- [ ] **Step 2: Run them and see them fail.** Run `npx vitest run src/apps/shopping`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run the tests, then the gates.** Expected: green.
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/shopping/shoppingApi.ts web/src/apps/shopping/shoppingLogic.ts web/src/apps/shopping/shoppingLogic.test.ts web/src/apps/shopping/ShoppingController.ts web/src/apps/shopping/ShoppingController.test.ts web/src/apps/shopping/ShoppingCardController.ts web/src/apps/shopping/ShoppingCardController.test.ts
git commit -m "feat(web): Shopping api, controllers and pure logic, ported from the Android plugin"
```

---

### Task 11: Shopping — screen, editor, chat card, entry and registration

**Files:**
- Create in `web/src/apps/shopping/`: `ShoppingScreen.tsx`, `ShoppingEditorSheet.tsx`, `ShoppingChatCard.tsx`, `ShoppingAppEntry.ts`
- Modify: `web/src/apps/registry.ts`
- Source of truth: `ShoppingScreen.kt`, `ShoppingEditor.kt`, `ShoppingChatCard.kt` and `ShoppingAppEntry.kt`.
- UI tests to check off:
  - `ShoppingScreenTest.kt` (15);
  - the remaining UI titles of `ShoppingChatCardTest.kt`, including "AppEntry ChatCard falls back to DefaultChatCard for params it cannot parse";
  - `ShoppingRouteTest.kt` (2): recreation, which does not port; record the reason.

**Interfaces:**
- Consumes: Task 10; `useResume`; the shared UI; `ConfirmDialog`; `useSnackbar`.
- Produces `shoppingEntry`, registered:
  - `appId "shopping"`, `titleKey "shopping_title"`, `descriptionKey "shopping_store_description"`, `icon "shopping_ic_app"`, `accent SHOPPING_ACCENT`;
  - `abilities ["shopping_ability_add", "shopping_ability_aisles", "shopping_ability_check"]`;
  - `prompts [{ textKey: "shopping_prompt_add", sendNow: true }, { textKey: "shopping_prompt_more", sendNow: false }]`;
  - `dataUse ["shopping_data_items"]`;
  - `toolLabel shoppingToolLabel`, `ChatCard ShoppingChatCard`, `Content ShoppingRoute`.

**Screen (port `ShoppingScreen.kt`):**
- **Pull to refresh.** The Screen's props include `onRefresh(): void; refreshing: boolean`, and its data list sits in `<PullToRefresh refreshing={refreshing} onRefresh={onRefresh}>` (see "The plugin folder"). The Route renders it in `ScreenContent` with `inlineError={false}`.
- **`ShoppingRoute`.** It calls `useResume(() => c.refreshIfUnloaded())`, the port of `LifecycleResumeEffect`. It owns the draft, the editor item, and the clear-confirm flag.
- **`ShoppingScreen`.**
  - **Empty:** `IllustratedState` with `shopping_empty_title` and `shopping_empty_body`.
  - **To buy:** one section per aisle. The header shows the aisle icon, then the label upper-cased for display, with an `aria-label` of the label as written (`SectionHeader` already does display-uppercase). Each section is an `InsetGroup` of rows.
  - **Bought:** a header with `shopping_bought` and a Clear text button (`shopping_clear`, accessible name `shopping_cd_clear`). Clear opens a `ConfirmDialog`:
    - title `plural("shopping_clear_title", n, n)`;
    - body `shopping_clear_body`;
    - confirm `shopping_clear_confirm`, destructive;
    - cancel `shopping_cancel`.
  - **Row:**
    - a checkbox (`role="checkbox"`);
    - the name, struck through when checked;
    - the quantity in `text-label2`;
    - a tap on the row body opens the editor.
  - **Swipe-left delete.**
    - The row content is a `motion.div drag="x" dragConstraints={{ left: -96, right: 0 }} dragElastic={0.1}`.
    - Releasing past −72px deletes. Otherwise it springs back.
    - Under it sits a `bg-red` strip with a white `superin_ic_delete`.
    - Each row also has a `sr-only focus:not-sr-only` delete button labelled `shopping_delete`, the VoiceOver path.
  - **Undo after delete:** `useSnackbar().show({ text: t("shopping_deleted"), action: { label: t("shopping_undo"), onClick: () => c.restore(row) }, long: true })` from `onDeleted`.
  - **The accessory** is an `AccessoryField` with placeholder `shopping_add_hint`. Its leading `CircleButton` is labelled `shopping_add`. Submit calls `c.add(draft, () => setDraft(""))`.
- **`ShoppingEditorSheet`** is an `EditorSheet` titled `shopping_editor_title`, with:
  - `shopping_field_name` (max 80);
  - `shopping_field_quantity` (max 40);
  - a `shopping_field_aisle` label over a wrap of `CapsuleChip single` with aisle icons;
  - `shopping_save`, enabled when `itemDraftValid`. Save calls `update(id, itemPatchOf(draft), close)`.
- **`ShoppingChatCard`.**
  - `null` gives `DefaultChatCard`.
  - Otherwise an `ActionCard`:
    - `event` is `plural("shopping_card_added", count, count)`, or `t("shopping_card_already")` when `count === 0`;
    - a `shopping_list_title` heading;
    - up to 8 checkbox rows driven by `ShoppingCardController` (`useCardController(shoppingCardKey(c), …)`). A row is disabled while it is pending;
    - `plural("shopping_card_more", more, more)` when `count > rows.length`;
    - the error inside `AnimatedRow`;
    - Open.

- [ ] **Step 1: Build, and register `shoppingEntry`.**
- [ ] **Step 2: Run the gates.**
- [ ] **Step 3: Visual check.**
  - Pull to refresh spins and settles.
  - Fixtures cover:
    - empty;
    - 3 aisles plus bought;
    - swipe delete then Undo (with touch emulation);
    - the clear confirm;
    - the editor;
    - the chat card with 11 added.
  - Use 375×812, light and dark. Delete the scratch route.
- [ ] **Step 4: Write the report checklist.**
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/shopping/ShoppingScreen.tsx web/src/apps/shopping/ShoppingEditorSheet.tsx web/src/apps/shopping/ShoppingChatCard.tsx web/src/apps/shopping/ShoppingAppEntry.ts web/src/apps/registry.ts
git commit -m "feat(web): Shopping screen, editor, chat card and entry"
```

---

### Task 12: Habits — Api, controllers and logic

**Files:**
- Create in `web/src/apps/habits/`: `habitsApi.ts`, `habitsLogic.ts`, `habitsLogic.test.ts`, `HabitsController.ts`, `HabitsController.test.ts`, `HabitCardController.ts`, `HabitCardController.test.ts`
- Source of truth: `HabitsApi.kt`, `HabitsViewModel.kt`, `HabitWeek.kt` (`weekDays`), `HabitSheet.kt` (`twelveWeeks`), `HabitEditor.kt` (the name cap), `HabitsChatCard.kt` (`habitCardOf`, `HabitCardViewModel`) and `HabitsAppEntry.kt`.
- Tests to port:
  - `HabitsViewModelTest.kt` (15);
  - `HabitGridTest.kt` (2);
  - from `HabitsChatCardTest.kt`, the parse test and the action tests: "a card six days old still offers Undo", "a card older than the 7-day window offers no action, which the server would refuse", "Undo removes the check-in on the card's day, then the card offers Check in with the new streak", "after an action an older card draws the server's week, shifted to end on the card's day", "a failed Undo keeps the check-in and says why", and "a toggle tapped while the request is in flight sends nothing more and disables the action". Port these as `habitCardActionable` and `HabitCardController` tests.
  - The rest are UI and go to Task 13.

**Interfaces:**
- Produces:
  ```ts
  // habitsApi.ts — every call carries ?today=YYYY-MM-DD
  export type Habit = components["schemas"]["HabitSummary"];
  export type HabitStats = components["schemas"]["HabitStats"];
  export interface HabitsApi {
    list(today: string): Promise<Habit[]>;
    create(name: string, today: string): Promise<Habit>;
    rename(id: string, name: string, today: string): Promise<Habit>;
    delete(id: string): Promise<void>;
    stats(id: string, today: string): Promise<HabitStats>;
    checkIn(id: string, day: string, today: string): Promise<Habit>;       // PUT /checkins/{day}
    undoCheckIn(id: string, day: string, today: string): Promise<Habit>;   // DELETE /checkins/{day}
  }
  export function createHabitsApi(http: Http): HabitsApi;
  // habitsLogic.ts
  export const HABITS_ACCENT: Accent = "orange";
  export const HABITS_MESSAGES: Record<string, UserMessage>;   // habits_not_found, habits_limit_reached, habits_bad_day
  export const HABIT_NAME_MAX = 80;
  export function weekDays(anchor: string): string[];           // the 7 days ending at anchor, oldest first
  export function twelveWeeks(today: string, firstDay: 1 | 7): (string | null)[][];
  export type HabitCard = { habitId: string; name: string; day: string; streak: number; week: boolean[];
    event: "checked_in" | "created"; cardId: string | null };
  export function habitCardOf(card: ChatCard): HabitCard | null;
  export const habitCardActionable: (card: HabitCard, today: string) => boolean;   // card.day >= today - 6
  export const habitCardKey: (c: HabitCard) => string;   // `habits-card:${c.cardId ?? `${c.habitId}:${c.event}`}` (HabitsChatCard.kt:125)
  export function habitsToolLabel(tool: string): string | null;   // list, create, check_in, undo_check_in, delete
  // HabitsController.ts
  export type HabitDetail = { habitId: string; stats: HabitStats | null; error: UserMessage | null };
  export type HabitsContent = { habits: Habit[]; today: string; detail: HabitDetail | null };
  export const doneToday: (c: HabitsContent) => number;
  export class HabitsController extends PluginController<HabitsContent> {
    constructor(api: HabitsApi, today?: () => string);   // default ymdIn(Date.now(), deviceTimeZone())
    refresh(): void;
    refreshIfUnloaded(): void;   // also reloads when today() changed since the load
    create(name: string, onSuccess?: () => void): void;
    rename(id: string, name: string, onSuccess?: () => void): void;
    toggle(id: string, day: string, checked: boolean): void;
    delete(id: string): void;
    openHabit(id: string): void;
    closeHabit(): void;
  }
  // HabitCardController.ts
  export type HabitCardUi = { streak: number; week: boolean[]; checked: boolean; pending: boolean; error: UserMessage | null };
  export class HabitCardController extends Observable<HabitCardUi> {
    constructor(api: HabitsApi, card: HabitCard, today?: () => string);
    toggle(): void;
  }
  ```
  `writing` (`""` for a new habit, else the habit id) is a private `Set<string>`, as in `HabitsViewModel.kt`, so a second write on the same key is dropped.

- [ ] **Step 1: Write the failing tests.**

`web/src/apps/habits/habitsLogic.test.ts`:

```ts
import { expect, test } from "vitest";
import type { components } from "@/generated/api";
import { habitCardActionable, habitCardOf, twelveWeeks, weekDays } from "./habitsLogic";

const wednesday = "2026-10-07";

// HabitGridTest.kt
test("twelve weeks end with the week holding today, and the days after today are blank", () => {
  const weeks = twelveWeeks(wednesday, 1);
  expect(weeks).toHaveLength(12);
  expect(weeks.every((w) => w.length === 7)).toBe(true);
  expect(weeks[0][0]).toBe("2026-07-20");
  expect(weeks[11][0]).toBe("2026-10-05");
  expect(weeks[11].slice(2)).toEqual([wednesday, null, null, null, null]);
});

test("rows start on the locale's first day, and every day is inside the 84 the stats route returns", () => {
  const weeks = twelveWeeks(wednesday, 7);
  expect(weeks[11][0]).toBe("2026-10-04");
  expect(weeks[0][0]).toBe("2026-07-19");
  expect(weeks.flat().filter((d): d is string => d !== null).every((d) => d >= "2026-07-16")).toBe(true);
});

const card = (params: Record<string, string>, id?: string): components["schemas"]["ChatCard"] =>
  ({ app_id: "habits", title: "Đọc sách", params, id });
const params = (o: Record<string, string> = {}) =>
  ({ event: "checked_in", habitId: "h1", day: "2026-10-05", streak: "12", week: "1111111", ...o });

// HabitsChatCardTest.kt
test("params become the card, both events parse, and anything malformed is not Habits' to draw", () => {
  expect(habitCardOf(card(params()))).toEqual({
    habitId: "h1", name: "Đọc sách", day: "2026-10-05", streak: 12, week: Array(7).fill(true), event: "checked_in", cardId: null,
  });
  expect(habitCardOf(card(params({ event: "created" })))?.event).toBe("created");
  expect(habitCardOf(card(params(), "c1"))?.cardId).toBe("c1");
  const { habitId: _omit, ...noHabit } = params();
  for (const bad of [noHabit, params({ event: "renamed" }), params({ week: "111111" }), params({ week: "11111x1" }),
    params({ day: "yesterday" }), params({ streak: "many" })]) {
    expect(habitCardOf(card(bad)), JSON.stringify(bad)).toBeNull();
  }
});

test("a card six days old still offers Undo", () => {
  expect(habitCardActionable(habitCardOf(card(params({ day: "2026-10-01" })))!, "2026-10-07")).toBe(true);
});

test("a card older than the 7-day window offers no action, which the server would refuse", () => {
  expect(habitCardActionable(habitCardOf(card(params({ day: "2026-09-30" })))!, "2026-10-07")).toBe(false);
});

test("weekDays are the seven days ending on the anchor, across a month boundary", () => {
  expect(weekDays("2026-10-01")).toEqual(["2026-09-25", "2026-09-26", "2026-09-27", "2026-09-28", "2026-09-29", "2026-09-30", "2026-10-01"]);
});
```

`web/src/apps/habits/HabitsController.test.ts` starts with:

```ts
import { expect, test } from "vitest";
import { fakeHttp, flush, json } from "@/platform/fakeHttp";
import { createHabitsApi, type Habit } from "./habitsApi";
import { HabitsController } from "./HabitsController";

const habit = (id: string, o: Partial<Habit> = {}): Habit =>
  ({ id, name: `h${id}`, streak: 0, checked_today: false, week: Array(7).fill(false), ...o });

test("the list is read for the injected today", async () => {
  const { http, seen } = await fakeHttp(() => json(200, [habit("1")]));
  const c = new HabitsController(createHabitsApi(http), () => "2026-10-07");
  c.refresh();
  await flush();
  expect(new URL(seen[0].url).searchParams.get("today")).toBe("2026-10-07");
});

test("toggling a day checks it in or out on that day, then reloads", async () => {
  const { http, seen } = await fakeHttp((req) => json(200, req.method === "GET" ? [habit("1")] : habit("1", { checked_today: true })));
  const c = new HabitsController(createHabitsApi(http), () => "2026-10-07");
  c.refresh();
  await flush();
  c.toggle("1", "2026-10-06", true);
  await flush();
  c.toggle("1", "2026-10-06", false);
  await flush();
  expect(seen.map((r) => `${r.method} ${new URL(r.url).pathname}`)).toEqual([
    "GET /v1/apps/habits/habits",
    "PUT /v1/apps/habits/habits/1/checkins/2026-10-06", "GET /v1/apps/habits/habits",
    "DELETE /v1/apps/habits/habits/1/checkins/2026-10-06", "GET /v1/apps/habits/habits",
  ]);
});
```

Then port the other 13 titles of `HabitsViewModelTest.kt` by title. For the card-controller titles named under **Files**, use `HabitCardController.test.ts`.

- [ ] **Step 2: Run them and see them fail.** Run `npx vitest run src/apps/habits`. Expected: FAIL.
- [ ] **Step 3: Implement.**
  - `twelveWeeks`: `thisWeek = addDays(today, -((isoWeekday(today) - firstDay + 7) % 7))`, where `firstDay` 7 means Sunday. Week `back` starts at `addDays(thisWeek, -7 * back)`, with `back` from 11 down to 0. Each day after `today` is `null`.
  - The card controller's week shift: port `HabitCardViewModel` exactly. When an action returns a `Habit` whose `week` ends today, shift it by `daysBetween(card.day, today)` so it ends on the card's day, and fill the days before the window from the card's own week.
- [ ] **Step 4: Run the tests, then the gates.** Expected: green.
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/habits/habitsApi.ts web/src/apps/habits/habitsLogic.ts web/src/apps/habits/habitsLogic.test.ts web/src/apps/habits/HabitsController.ts web/src/apps/habits/HabitsController.test.ts web/src/apps/habits/HabitCardController.ts web/src/apps/habits/HabitCardController.test.ts
git commit -m "feat(web): Habits api, controllers and pure logic, ported from the Android plugin"
```

---

### Task 13: Habits — screen, sheet, editor, chat card, entry and registration

**Files:**
- Create in `web/src/apps/habits/`: `HabitsScreen.tsx`, `HabitWeek.tsx` (`DayDot` and `HabitBody`, shared by the screen and the card), `HabitSheet.tsx`, `HabitEditorSheet.tsx`, `HabitsChatCard.tsx`, `HabitsAppEntry.ts`
- Modify: `web/src/apps/registry.ts`
- Source of truth: `HabitsScreen.kt`, `HabitWeek.kt`, `HabitSheet.kt`, `HabitEditor.kt`, `HabitsChatCard.kt` and `HabitsAppEntry.kt`.
- UI tests to check off:
  - `HabitsScreenTest.kt` (22);
  - the UI titles of `HabitsChatCardTest.kt`, including "the dots end on the card's own day across a week and month boundary";
  - `HabitsRouteTest.kt` (1): recreation, which does not port, but "opened once" is implemented with a ref.

**Interfaces:**
- Consumes: Task 12, `useResume`, `firstDayOfWeek`, `weekdayName`, and the shared UI.
- Produces `habitsEntry`, registered:
  - `appId "habits"`, `titleKey "habits_title"`, `descriptionKey "habits_store_description"`, `icon "habits_ic_app"`, `accent HABITS_ACCENT`;
  - `abilities ["habits_ability_check_in", "habits_ability_streaks", "habits_ability_create"]`;
  - `prompts [{ textKey: "habits_prompt_check_in", sendNow: true }, { textKey: "habits_prompt_start", sendNow: false }]`;
  - `dataUse ["habits_data_habits"]`;
  - `toolLabel habitsToolLabel`, `ChatCard HabitsChatCard`, `Content HabitsRoute`.

**Screen (port `HabitsScreen.kt`):**
- **Pull to refresh.** The Screen's props include `onRefresh(): void; refreshing: boolean`, and its data list sits in `<PullToRefresh refreshing={refreshing} onRefresh={onRefresh}>` (see "The plugin folder"). The Route renders it in `ScreenContent` with `inlineError={false}`.
- **`HabitsRoute`.**
  - It calls `useResume(() => c.refreshIfUnloaded())`, the port of `LifecycleResumeEffect`, which reloads after midnight.
  - `params.habitId` scrolls to that habit and opens its sheet once (ref guard) when it is listed.
- **`HabitsScreen`.**
  - `LargeTitle`, then the subheader `plural("habits_done_today", size, doneToday, size)`. It cross-fades on change, and only the incoming text carries `aria-live`.
  - **Empty:** `IllustratedState` with `habits_empty_title` and `habits_empty_body`.
  - **Rows:** a `RaisedCard` per habit, opening the sheet on tap. Inside is `HabitBody`:
    - the name;
    - `plural("habits_streak", streak, streak)`;
    - 7 `DayDot`s for `weekDays(today)`. Each is a 48px `role="checkbox"` with the narrow weekday above it, toggling its own day. A checked dot is `bg-accent-orange` with a `text-white` `habits_ic_check` (`HabitWeek.kt:163`). The anchor day has a `ring-tint`. Colours use `transition-colors`.
  - **The accessory** is `AccessoryButton label={t("habits_add")}`.
- **`HabitSheet`**, a `Sheet` (not an editor sheet):
  - stats tiles `habits_stat_streak`, `habits_stat_best` and `habits_stat_total`, from `detail.stats`, with the error inline;
  - `SectionHeader` `habits_last_12_weeks`;
  - the grid from `twelveWeeks(today, firstDayOfWeek(locale))`: 12 columns by 7 rows of 10px cells, checked (`stats.days`) in `bg-accent-orange`, unchecked in `bg-gray-fill`, and `null` empty. Its accessible name is `plural("habits_grid_description", shown, shown)`, where `shown` counts the checked days drawn;
  - Rename (`habits_rename`), which opens the editor;
  - Delete (`habits_delete`), which opens a `ConfirmDialog` with `habits_delete_title`, `habits_delete_body`, `habits_delete_confirm` (destructive) and `habits_cancel`.
- **`HabitEditorSheet`** is an `EditorSheet` titled `habits_editor_new` or `habits_editor_rename`, with field `habits_field_name` (max 80) and `habits_save`.
- **`HabitsChatCard`.**
  - `null` gives `DefaultChatCard`.
  - Otherwise an `ActionCard`:
    - `event` is `habits_card_checked_in` or `habits_card_created`;
    - a read-only `HabitBody` anchored on `card.day`;
    - when `habitCardActionable`, one `CardAction`: `habits_undo` when checked, `habits_check_in` otherwise, disabled while pending;
    - the error inside `AnimatedRow`;
    - Open.

- [ ] **Step 1: Build, and register `habitsEntry`.**
- [ ] **Step 2: Run the gates.**
- [ ] **Step 3: Visual check.**
  - Pull to refresh spins and settles.
  - Fixtures cover:
    - empty;
    - 3 habits, with one done today;
    - the sheet with stats and the grid in `vi` (Monday first) and in `en` (Sunday first);
    - the delete confirm;
    - the editor;
    - chat cards: checked-in, created, and 8 days old.
  - Use 375×812, light and dark. Delete the scratch route.
- [ ] **Step 4: Write the report checklist.**
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/habits/HabitsScreen.tsx web/src/apps/habits/HabitWeek.tsx web/src/apps/habits/HabitSheet.tsx web/src/apps/habits/HabitEditorSheet.tsx web/src/apps/habits/HabitsChatCard.tsx web/src/apps/habits/HabitsAppEntry.ts web/src/apps/registry.ts
git commit -m "feat(web): Habits screen, detail sheet, editor, chat card and entry"
```

---

### Task 14: Expenses — Api, controllers and logic

**Files:**
- Create in `web/src/apps/expenses/`: `expensesApi.ts`, `expensesLogic.ts`, `expensesLogic.test.ts`, `ExpensesController.ts`, `ExpensesController.test.ts`, `ExpenseCardController.ts`, `ExpenseCardController.test.ts`
- Source of truth: `ExpensesApi.kt`, `ExpenseCategory.kt`, `ExpenseFormat.kt`, `ExpenseEditor.kt` (`ExpenseDraft`, `defaultCurrency`), `ExpensesViewModel.kt`, `ExpensesChatCard.kt` (`expenseCardOf`, `ExpenseCardViewModel`) and `ExpensesAppEntry.kt`.
- Tests to port:
  - `ExpensesViewModelTest.kt` (14);
  - `ExpenseFormatTest.kt` (6). Its "relative day" test is already `dates.test.ts`; re-assert it here through the import, so the title exists in the plugin;
  - `ExpenseEditorTest.kt` (5);
  - from `ExpensesChatCardTest.kt`, the parse test plus the controller tests: "Undo POSTs restore with the row DELETE returned, not the card's snapshot", "a double tap on Delete or Undo sends one request", "a failed delete shows the plugin's message inline and keeps the actions", and "an Undo past the 30-day window says so inline and the card stays deleted".
  - The rest are UI and go to Task 15.

**Interfaces:**
- Produces:
  ```ts
  // expensesApi.ts
  export type Expense = components["schemas"]["ExpenseOut"];
  export type ExpenseIn = components["schemas"]["ExpenseIn"];
  export type ExpenseUpdate = components["schemas"]["ExpenseUpdate"];
  export type ExpenseMonth = components["schemas"]["ExpenseMonth"];
  export type CurrencyTotal = components["schemas"]["CurrencyTotal"];
  export interface ExpensesApi {
    month(month: string): Promise<ExpenseMonth>;                 // GET ?month=YYYY-MM
    create(input: ExpenseIn): Promise<Expense>;
    update(id: string, input: ExpenseUpdate): Promise<Expense>;  // PATCH
    delete(id: string): Promise<Expense>;                        // DELETE returns the row
    restore(id: string, input: ExpenseIn): Promise<Expense>;     // POST /{id}/restore
  }
  export function createExpensesApi(http: Http): ExpensesApi;
  // expensesLogic.ts
  export const EXPENSES_ACCENT: Accent = "sky";
  export const EXPENSES_MESSAGES: Record<string, UserMessage>;   // expenses_not_found
  export type Category = Expense["category"];
  export const CATEGORIES: readonly Category[];                  // food, transport, shopping, bills, entertainment, health, other
  export function categoryOf(wire: string): Category;            // unknown -> "other"
  export const categoryLabelKey = (c: Category) => `expenses_category_${c}`;
  export const categoryIcon: (c: Category) => IconName;          // expenses_ic_<…>, from ExpenseCategory.kt
  export function formatMoney(amount: string, currency: string, locale: string): string;
  export { relativeDay } from "@/platform/dates";
  export type ExpenseDraft = { amount: string; currency: string; title: string; category: Category; day: string };
  export const draftValid: (d: ExpenseDraft) => boolean;
  export const draftToInput: (d: ExpenseDraft) => ExpenseIn;        // only when valid
  export const draftToUpdate: (d: ExpenseDraft) => ExpenseUpdate;   // every field
  export const draftToInputOrNull: (d: ExpenseDraft) => ExpenseIn | null;
  export const draftOf: (e: Expense) => ExpenseDraft;
  export function defaultCurrency(recent: readonly string[], locale: Locale): string;
  export const expenseToInput: (e: Expense) => ExpenseIn;           // the full row, for Undo
  export type ExpenseCard = { expenseId: string; title: string; amount: string; currency: string; category: Category;
    spentOn: string; monthTotal: string; event: "logged" | "updated"; cardId: string | null };
  export function expenseCardOf(card: ChatCard): ExpenseCard | null;
  export const expenseCardKey: (c: ExpenseCard) => string;   // `expenses-card:${c.cardId ?? `${c.expenseId}:${c.event}`}` (ExpensesChatCard.kt:124)
  export function expensesToolLabel(tool: string): string | null;   // log, list, summary, update, delete
  // ExpensesController.ts
  export type ExpensesContent = { month: string; currentMonth: string; items: Expense[]; totals: CurrencyTotal[];
    previousTotals: CurrencyTotal[]; selectedCurrency: string | null };
  export const currencies: (c: ExpensesContent) => string[];
  export const selectedTotal: (c: ExpensesContent) => CurrencyTotal | null;
  export const previousTotal: (c: ExpensesContent) => CurrencyTotal | null;
  export const canGoNext: (c: ExpensesContent) => boolean;
  export class ExpensesController extends PluginController<ExpensesContent> {
    constructor(api: ExpensesApi, today?: () => string);
    refresh(): void;
    showMonth(month: string): void; previousMonth(): void; nextMonth(): void;
    selectCurrency(code: string): void;
    create(input: ExpenseIn, onSuccess?: () => void): void;
    update(id: string, input: ExpenseUpdate, onSuccess?: () => void): void;
    delete(e: Expense, onDeleted?: (row: Expense) => void): void;
    restore(row: Expense): void;
  }
  // ExpenseCardController.ts
  export type ExpenseCardUi = { deleted: boolean; pending: boolean; error: UserMessage | null };
  export class ExpenseCardController extends Observable<ExpenseCardUi> {
    constructor(api: ExpensesApi, expenseId: string);
    delete(): void; undo(): void;
  }
  ```

**Port notes:**
- **`formatMoney`.**
  - `Intl.supportedValuesOf("currency").includes(code)` decides between the two branches.
  - A known code uses `new Intl.NumberFormat(locale, { style: "currency", currency }).format(amount as Intl.StringNumericLiteral)`. A decimal string keeps exactness, and `"1E+2"` is accepted. The currency's own fraction digits are Intl's default.
  - An unknown code gives `${Number(amount).toFixed(2)} ${code}`.
  - Tests compare with `\s` normalised, because Intl may emit U+00A0.
- **`draftValid`.**
  - Amount: `amount.trim().replace(",", ".")` must match `/^\d{1,10}(\.\d{1,2})?$/` and be greater than 0.
  - Title: trimmed length 1 to 120.
  - Currency: `/^[A-Z]{3}$/`.
  - **Ruling:** a regex instead of `BigDecimal`. It refuses `.5`, `+5` and exponent input in the field, which the keypad cannot type anyway. `draftToInput.amount` is the normalised string.
- **`defaultCurrency(recent, locale)`** is `recent[0] ?? (locale === "vi" ? "VND" : "USD")` (the deviation in Global Constraints). The Kotlin test's `Locale.US` and `Locale.ENGLISH` cases both expect `USD`, which holds for `"en"`.
- **The controller is `ExpensesViewModel` line for line.**
  - `today` is injected, and the current month is clamped.
  - `load` supersedes the previous one. On failure it puts `month` back to the month shown.
  - `mutate` is single-flight, then `load({ reload: false })`, and a month switch never cancels it.
  - `selectedCurrency` is the chosen one if the month still has it, else the most frequent currency among the items, else `null`.
  - Showing a month keeps a standing error.
- **`ExpenseCardController`** ports `ExpenseCardViewModel`.
  - `delete` keeps the returned row, then `deleted: true`.
  - `undo` restores with `expenseToInput(row)`.
  - Both are single-flight on `pending`.
  - An `expenses_not_found` on Undo says so inline and stays deleted.

- [ ] **Step 1: Write the failing tests.**

`web/src/apps/expenses/expensesLogic.test.ts`:

```ts
import { expect, test } from "vitest";
import {
  categoryOf, defaultCurrency, draftToInput, draftToInputOrNull, draftToUpdate, draftValid, formatMoney, relativeDay,
  type ExpenseDraft,
} from "./expensesLogic";

const sp = (s: string) => s.replace(/\s/g, " ");
const day = "2026-10-05";
const ok: ExpenseDraft = { amount: "14.5", currency: "USD", title: "Lunch", category: "food", day };

// ExpenseFormatTest.kt
test("USD shows two decimals", () => {
  expect(formatMoney("14", "USD", "en-US")).toBe("$14.00");
  expect(formatMoney("326.5", "USD", "en-US")).toBe("$326.50");
});
test("VND and JPY show no decimals", () => {
  const vnd = sp(formatMoney("50000", "VND", "en-US"));
  expect(vnd.includes("50,000") && !vnd.includes(".")).toBe(true);
  const jpy = sp(formatMoney("1200", "JPY", "en-US"));
  expect(jpy.includes("1,200") && !jpy.includes(".")).toBe(true);
});
test("an exponent-form decimal still formats", () => {
  expect(formatMoney("1E+2", "USD", "en-US")).toBe("$100.00");
});
test("an unknown currency code falls back to the plain number and code", () => {
  expect(formatMoney("14", "XYZ", "en-US")).toBe("14.00 XYZ");
});
test("relative day", () => {
  expect(relativeDay("2026-10-05", "2026-10-05")).toBe("today");
  expect(relativeDay("2026-10-04", "2026-10-05")).toBe("yesterday");
  expect(relativeDay("2026-10-01", "2026-10-05")).toBe("other");
});
test("every server category maps to its own entry, and an unknown one to Other", () => {
  for (const c of ["food", "transport", "shopping", "bills", "entertainment", "health", "other"]) expect(categoryOf(c)).toBe(c);
  expect(categoryOf("rent")).toBe("other");
});

// ExpenseEditorTest.kt
test("a blank amount, a zero, three decimals or a missing title cannot be saved", () => {
  expect(draftValid(ok)).toBe(true);
  for (const bad of [{ amount: "" }, { amount: "0" }, { amount: "1.234" }, { amount: "abc" }, { title: "  " }, { title: "x".repeat(121) }]) {
    expect(draftValid({ ...ok, ...bad }), JSON.stringify(bad)).toBe(false);
  }
});
test("a comma decimal separator is accepted", () => {
  const d: ExpenseDraft = { amount: "14,50", currency: "EUR", title: "Café", category: "food", day };
  expect(draftToInput(d).amount).toBe("14.50");
  expect(draftToUpdate(d).amount).toBe("14.50");
});
test("the draft becomes the wire body with a trimmed title and an ISO date", () => {
  const input = draftToInput({ amount: "14", currency: "USD", title: " Lunch ", category: "food", day });
  expect(input).toEqual({ amount: "14", currency: "USD", title: "Lunch", category: "food", spent_on: "2026-10-05" });
});
test("the default currency is the newest expense's, else the locale's, else USD", () => {
  expect(defaultCurrency(["VND", "USD"], "en")).toBe("VND");
  expect(defaultCurrency([], "en")).toBe("USD");
  expect(defaultCurrency([], "vi")).toBe("VND");
});
test("an unparseable amount yields no input", () => {
  expect(draftToInputOrNull({ ...ok, amount: "", title: "x" })).toBeNull();
});
```

Also in `expensesLogic.test.ts`, port the `ExpensesChatCardTest.kt` title "params parse into the card, and a card missing a key or with a bad date falls back to null". Copy each param case from its Kotlin body.

`web/src/apps/expenses/ExpensesController.test.ts` starts with:

```ts
import { expect, test } from "vitest";
import { fakeHttp, flush, json } from "@/platform/fakeHttp";
import type { ScreenState } from "@/platform/screenState";
import { createExpensesApi, type Expense } from "./expensesApi";
import { ExpensesController, type ExpensesContent } from "./ExpensesController";

const expense = (id: string, currency = "USD", o: Partial<Expense> = {}): Expense => ({
  id, amount: "10", currency, title: id, category: "food", spent_on: "2026-10-05", created_at: "2026-10-05T09:00:00Z", ...o,
});
const month = (items: Expense[]) => json(200, {
  items,
  totals: [...new Set(items.map((e) => e.currency))].map((currency) => ({ currency, total: "10", by_category: [] })),
  previous_totals: [],
});
const data = (c: ExpensesController): Extract<ScreenState<ExpensesContent>, { kind: "data" }> => {
  const s = c.getState();
  if (s.kind !== "data") throw new Error(`expected data, was ${JSON.stringify(s)}`);
  return s;
};

test("first load reads the current month from the injected clock", async () => {
  const { http, seen } = await fakeHttp(() => month([]));
  const c = new ExpensesController(createExpensesApi(http), () => "2026-10-05");
  c.refresh();
  await flush();
  expect(new URL(seen[0].url).searchParams.get("month")).toBe("2026-10");
  expect(data(c).value.month).toBe("2026-10");
});

test("the selected currency defaults to the one with the most expenses", async () => {
  const { http } = await fakeHttp(() => month([expense("1", "USD"), expense("2", "VND"), expense("3", "VND")]));
  const c = new ExpensesController(createExpensesApi(http), () => "2026-10-05");
  c.refresh();
  await flush();
  expect(data(c).value.selectedCurrency).toBe("VND");
});
```

Then port the other 12 titles of `ExpensesViewModelTest.kt`, and the card-controller titles named under **Files** into `ExpenseCardController.test.ts`.

- [ ] **Step 2: Run them and see them fail.** Run `npx vitest run src/apps/expenses`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run the tests, then the gates.** Expected: green.
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/expenses/expensesApi.ts web/src/apps/expenses/expensesLogic.ts web/src/apps/expenses/expensesLogic.test.ts web/src/apps/expenses/ExpensesController.ts web/src/apps/expenses/ExpensesController.test.ts web/src/apps/expenses/ExpenseCardController.ts web/src/apps/expenses/ExpenseCardController.test.ts
git commit -m "feat(web): Expenses api, controllers, money format and drafts, ported from the Android plugin"
```

---

### Task 15: Expenses — screen, editor, chat card, entry and registration

**Files:**
- Create in `web/src/apps/expenses/`: `ExpensesScreen.tsx`, `ExpenseEditorSheet.tsx`, `ExpensesChatCard.tsx`, `ExpensesAppEntry.ts`
- Modify: `web/src/apps/registry.ts`
- Source of truth: `ExpensesScreen.kt`, `ExpenseEditor.kt`, `ExpensesChatCard.kt` and `ExpensesAppEntry.kt`.
- UI tests to check off:
  - `ExpensesScreenTest.kt` (16);
  - the UI titles of `ExpensesChatCardTest.kt`, including "AppEntry ChatCard falls back to DefaultChatCard for params it cannot parse";
  - `ExpensesRouteTest.kt` (1): recreation, which does not port. "Applied once" is a ref.

**Interfaces:**
- Consumes: Task 14, `MonthSwitcher`, `CapsuleChip`, `RaisedCard`, `DateRow`, `InsetTextField`, `EditorSheet`, `useSnackbar`, and the shared UI.
- Produces `expensesEntry`, registered:
  - `appId "expenses"`, `titleKey "expenses_title"`, `descriptionKey "expenses_store_description"`, `icon "expenses_ic_app"`, `accent EXPENSES_ACCENT`;
  - `abilities ["expenses_ability_log", "expenses_ability_month", "expenses_ability_edit"]`;
  - `prompts [{ textKey: "expenses_prompt_log", sendNow: false }, { textKey: "expenses_prompt_food", sendNow: true }]`;
  - `dataUse ["expenses_data_expenses"]`;
  - `toolLabel expensesToolLabel`, `ChatCard ExpensesChatCard`, `Content ExpensesRoute`.

**Screen (port `ExpensesScreen.kt`):**
- **Pull to refresh.** The Screen's props include `onRefresh(): void; refreshing: boolean`, and its data list sits in `<PullToRefresh refreshing={refreshing} onRefresh={onRefresh}>` (see "The plugin folder"). The Route renders it in `ScreenContent` with `inlineError={false}`.
- **`ExpensesRoute`.**
  - `params.spentOn` shows that month once (`showMonth(monthOf(spentOn))`, ref-guarded).
  - `params.expenseId` opens that expense's editor once it is in the loaded month.
- **`ExpensesScreen`.**
  - `LargeTitle`, then `MonthSwitcher` (`canGoNext`).
  - **Empty:** `IllustratedState` with `expenses_empty_title` and `expenses_empty_body`.
  - **Summary:**
    - a `CapsuleChip single` row of currencies when there are 2 or more;
    - the total of the selected currency in `text-display-small`, cross-faded on change;
    - the comparison line `expenses_vs_previous_up` or `expenses_vs_previous_down`, with the difference and `monthName(addMonths(month, -1), locale)`. Port the args from Kotlin.
  - **`RaisedCard` `expenses_by_category`:** one bar per category, largest first. Each bar is a `bg-accent-sky` fill on a `bg-gray-fill` track, with `width` animated, plus the category label and the amount.
  - **Days:** the items grouped by `spent_on`, with the header `expenses_today`, `expenses_yesterday` or `formatDate`. With 2 or more currencies, only the selected currency's items show.
  - **Rows:** a 36px category tile (the category icon on `bg-accent-sky`, glyph `text-white`), the title, the category label, and the amount on the right. Tap opens the editor.
  - **The accessory** is `AccessoryButton label={t("expenses_add")}`.
- **`ExpenseEditorSheet`** is an `EditorSheet` titled `expenses_editor_new` or `expenses_editor_edit`. Its fields:
  - `expenses_field_amount`: `inputMode="decimal"`;
  - `expenses_field_currency`: a native `<select>` over the month's currencies plus the locale default and the draft's own;
  - `expenses_field_title`: max 120;
  - `expenses_field_category`: `CapsuleChip single` with icons;
  - `expenses_field_date`: `DateRow` with `max={today}`;
  - `expenses_save`, enabled by `draftValid`.

  Delete (`expenses_delete`) runs `delete(e, (row) => snackbar({ text: t("expenses_deleted"), action: { label: t("expenses_undo"), onClick: () => c.restore(row) }, long: true }))`.
- **`ExpensesChatCard`.**
  - `null` gives `DefaultChatCard`.
  - Otherwise an `ActionCard`:
    - `event` is `expenses_card_logged` or `expenses_card_updated`;
    - the amount in `text-headline-small`;
    - the title;
    - pills for the category and the day (relative);
    - the month line: `expenses_card_this_month(total)` when `spentOn` is in the current month, else `expenses_card_month(monthName, category label lowercased, total)`. Port the args from Kotlin;
    - actions: Edit (`expenses_card_edit`, which calls `onOpen`) and Delete (`expenses_delete`, destructive). When deleted, only Undo (`expenses_undo`) shows, and the card ignores taps;
    - the error inside `AnimatedRow`.

- [ ] **Step 1: Build, and register `expensesEntry`.**
- [ ] **Step 2: Run the gates.**
- [ ] **Step 3: Visual check.**
  - Pull to refresh spins and settles.
  - Fixtures cover:
    - empty;
    - one currency;
    - two currencies;
    - the month switch;
    - the editor (decimal keypad);
    - delete then Undo;
    - cards: logged, updated, earlier month, deleted.
  - Use 375×812, light and dark. Delete the scratch route.
- [ ] **Step 4: Write the report checklist.**
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/expenses/ExpensesScreen.tsx web/src/apps/expenses/ExpenseEditorSheet.tsx web/src/apps/expenses/ExpensesChatCard.tsx web/src/apps/expenses/ExpensesAppEntry.ts web/src/apps/registry.ts
git commit -m "feat(web): Expenses screen, editor, chat card and entry"
```

---

### Task 16: Journal — Api, controller and logic

**Files:**
- Create in `web/src/apps/journal/`: `journalApi.ts`, `journalLogic.ts`, `journalLogic.test.ts`, `JournalController.ts`, `JournalController.test.ts`
- Source of truth: `JournalApi.kt`, `Mood.kt`, `JournalFormat.kt`, `EntryEditor.kt` (`EntryDraft`, `notAfter`), `JournalViewModel.kt`, `JournalChatCard.kt` (`entryCardOf`; Journal's card has no controller) and `JournalAppEntry.kt`.
- Tests to port:
  - `JournalViewModelTest.kt` (16);
  - `JournalFormatTest.kt` (9);
  - `EntryEditorTest.kt` (4). "The picker offers today and earlier, never a later day or year" becomes a test of `clampDay` from `@/platform/dates` (Task 1b), the clamp `DateRow` applies;
  - from `JournalChatCardTest.kt`, the parse test.

**Interfaces:**
- Produces:
  ```ts
  // journalApi.ts
  export type Entry = components["schemas"]["EntryOut"];
  export interface JournalApi {
    month(month: string): Promise<components["schemas"]["EntryMonth"]>;
    create(input: components["schemas"]["EntryIn"]): Promise<Entry>;
    update(id: string, input: components["schemas"]["EntryUpdate"]): Promise<Entry>;
    delete(id: string): Promise<Entry>;
    restore(id: string, input: components["schemas"]["EntryRestore"]): Promise<Entry>;
  }
  export function createJournalApi(http: Http): JournalApi;
  // journalLogic.ts
  export const JOURNAL_ACCENT: Accent = "indigo";
  export const JOURNAL_MESSAGES: Record<string, UserMessage>;   // journal_not_found
  export type Mood = Entry["mood"];
  export const MOODS: readonly Mood[];                           // great, good, okay, low, bad (editor order)
  export const moodScore: (m: Mood) => number;                   // great 5 … bad 1
  export function moodOf(wire: string): Mood | null;
  export const moodLabelKey = (m: Mood) => `journal_mood_${m}`;
  export const moodHeadingKey = (m: Mood) => `journal_heading_${m}`;
  export const moodIcon = (m: Mood): IconName => `journal_ic_${m}` as IconName;
  export const moodTileClass: (m: Mood) => string;   // great bg-accent-green, good bg-accent-sky, okay bg-gray-fill text-label, low bg-accent-orange, bad bg-red text-grouped
  export function trendPoints(entries: readonly Entry[]): [number, number][];   // [dayOfMonth, avg score], by day
  export function dominantMood(entries: readonly Entry[]): Mood | null;
  export function shownTime(e: Entry, timeZone: string): string | null;         // "HH:mm" or null
  export { relativeDay } from "@/platform/dates";
  export const toRestore: (e: Entry) => components["schemas"]["EntryRestore"];
  export type EntryDraft = { text: string; mood: Mood; day: string };
  export const blankDraft: (today: string) => EntryDraft;                       // "", okay, today
  export const draftOf: (e: Entry) => EntryDraft;
  export const draftValid: (d: EntryDraft) => boolean;                          // 1..5000 code points after trim
  export const draftToInput: (d: EntryDraft) => components["schemas"]["EntryIn"];
  export const draftToUpdate: (d: EntryDraft) => components["schemas"]["EntryUpdate"];
  export type EntryCard = { entryId: string; mood: Mood; day: string; excerpt: string; event: "saved" | "updated"; title: string; cardId: string | null };
  export function entryCardOf(card: ChatCard): EntryCard | null;
  export function journalToolLabel(tool: string): string | null;              // write, list, update, delete
  // JournalController.ts
  export type JournalContent = { month: string; currentMonth: string; entries: Entry[] };
  export const canGoNext: (c: JournalContent) => boolean;
  export class JournalController extends PluginController<JournalContent> {
    constructor(api: JournalApi, today?: () => string);
    refresh(): void; showMonth(month: string): void; previousMonth(): void; nextMonth(): void;
    create(input: components["schemas"]["EntryIn"], onSuccess?: () => void): void;
    update(id: string, input: components["schemas"]["EntryUpdate"], onSuccess?: () => void): void;
    delete(e: Entry, onDeleted?: (row: Entry) => void): void;
    restore(row: Entry): void;
  }
  ```

**Port notes:**
- `moodTileClass` returns fill and glyph together. "okay" is `bg-gray-fill text-label`; "bad" is `bg-red text-grouped` (Android pairs `scheme.error` with `onError`, and `text-white` on dark `--c-red` is ~2.3:1); the rest are their accent fill with `text-white`. There is no `--color-accent-red`.
- **`draftValid` counts code points:** `[...text.trim()].length` between 1 and 5000, as Python counts them.
- **`shownTime`** reads `created_at` with `Date.parse`, which accepts the `+00:00` form. It returns `hmIn(ms, zone)` only when `ymdIn(ms, zone) === e.day`.
- **The controller is `JournalViewModel` line for line,** the same month pattern as Expenses:
  - `today` is injected, and the current month is clamped;
  - `showMonth` of the month on screen does not reload;
  - `load` supersedes;
  - a failed switch puts the month back;
  - `mutate` is single-flight, then `load({ reload: false })`;
  - a write's reload supersedes an older GET of the same month;
  - an error a write raised survives a later month load.

- [ ] **Step 1: Write the failing tests.**

`web/src/apps/journal/journalLogic.test.ts`:

```ts
import { expect, test } from "vitest";
import type { Entry } from "./journalApi";
import { blankDraft, dominantMood, draftOf, draftToInput, draftToUpdate, draftValid, shownTime, toRestore, trendPoints } from "./journalLogic";

const entry = (day: string, mood: Entry["mood"], created_at = `${day}T09:00:00Z`): Entry =>
  ({ id: `${day}-${mood}`, text: "x", mood, day, created_at, updated_at: created_at });
const day = "2026-10-05";

// JournalFormatTest.kt
test("trendPoints averages one day's entries and skips days with none, in day order", () => {
  const entries = [entry("2026-10-09", "bad"), entry("2026-10-05", "great"), entry("2026-10-05", "low"), entry("2026-10-01", "okay")];
  expect(trendPoints(entries)).toEqual([[1, 3], [5, 3.5], [9, 1]]);
});
test("trendPoints plots by the entry's day, not the UTC date it was written", () => {
  expect(trendPoints([entry("2026-10-01", "great", "2026-09-30T17:30:00Z")])).toEqual([[1, 5]]);
});
test("a month with no entries has no points", () => {
  expect(trendPoints([])).toEqual([]);
});
test("dominantMood is the most frequent mood, a tie goes to the better one, and none without entries", () => {
  expect(dominantMood([entry("2026-10-01", "low"), entry("2026-10-02", "low"), entry("2026-10-03", "great")])).toBe("low");
  expect(dominantMood([entry("2026-10-01", "low"), entry("2026-10-02", "good")])).toBe("good");
  expect(dominantMood([])).toBeNull();
});
test("shownTime is the local time only when the entry was written on its own day", () => {
  const lateNight = entry("2026-10-06", "okay", "2026-10-05T17:30:00Z");
  expect(shownTime(lateNight, "Asia/Ho_Chi_Minh")).toBe("00:30");
  expect(shownTime(lateNight, "UTC")).toBeNull();
  expect(shownTime(entry("2026-10-02", "okay", "2026-10-05T08:00:00Z"), "Asia/Ho_Chi_Minh")).toBeNull();
});
test("shownTime reads the +00 00 offset form that Instant parse refuses on API 26", () => {
  expect(shownTime(entry("2026-10-05", "good", "2026-10-05T09:40:00+00:00"), "UTC")).toBe("09:40");
});
test("toRestore carries the whole row, its times included", () => {
  const row: Entry = { id: "e1", text: "Hôm nay 🌤️\nrất ổn", mood: "low", day: "2026-10-04",
    created_at: "2026-10-04T21:00:00Z", updated_at: "2026-10-05T08:00:00Z" };
  expect(toRestore(row)).toEqual({ text: row.text, mood: "low", day: "2026-10-04",
    created_at: "2026-10-04T21:00:00Z", updated_at: "2026-10-05T08:00:00Z" });
});

// EntryEditorTest.kt
test("blank text cannot be saved, and the 5000 limit counts characters as the server does", () => {
  const d = (text: string) => ({ text, mood: "okay" as const, day });
  expect(draftValid(d(""))).toBe(false);
  expect(draftValid(d(" \n "))).toBe(false);
  expect(draftValid(d("x".repeat(5000)))).toBe(true);
  expect(draftValid(d("x".repeat(5001)))).toBe(false);
  expect(draftValid(d("😀".repeat(5000)))).toBe(true);
  expect(draftValid(d("😀".repeat(5001)))).toBe(false);
});
test("the draft becomes the wire bodies with only outer whitespace trimmed", () => {
  const draft = { text: "  Hôm nay 🌤️\nrất ổn  \n", mood: "great" as const, day };
  expect(draftToInput(draft)).toEqual({ text: "Hôm nay 🌤️\nrất ổn", mood: "great", day: "2026-10-05" });
  expect(draftToUpdate(draft)).toEqual({ text: "Hôm nay 🌤️\nrất ổn", mood: "great", day: "2026-10-05" });
});
test("a blank draft is today and Okay, and an entry reads back into its draft", () => {
  expect(blankDraft(day)).toEqual({ text: "", mood: "okay", day });
  expect(draftOf({ id: "e1", text: "Ran 5k", mood: "low", day: "2026-10-02",
    created_at: "2026-10-05T08:00:00Z", updated_at: "2026-10-05T08:00:00Z" })).toEqual({ text: "Ran 5k", mood: "low", day: "2026-10-02" });
});
```

Then port into the same file:
- "relative day";
- "every server mood maps to its own entry, scored bad 1 to great 5, and an unknown code to null";
- the `JournalChatCardTest.kt` parse test, "params parse into the card, and a missing key, a bad day, an unknown mood or an unknown event give null";
- "the picker offers today and earlier, never a later day or year":
  ```ts
  test("the picker offers today and earlier, never a later day or year", () => {
    expect(clampDay("2026-10-05", "2026-10-05")).toBe("2026-10-05");
    expect(clampDay("2026-10-04", "2026-10-05")).toBe("2026-10-04");
    expect(clampDay("2026-10-06", "2026-10-05")).toBe("2026-10-05");
    expect(clampDay("2027-01-01", "2026-10-05")).toBe("2026-10-05");
  });
  ```
  Import `clampDay` from `@/platform/dates`.

`JournalController.test.ts` ports the 16 titles of `JournalViewModelTest.kt`. It starts with the harness from "The plugin folder", `entry(...)` above, and `const month = (entries: Entry[]) => json(200, { items: entries })`.

- [ ] **Step 2: Run them and see them fail.** Run `npx vitest run src/apps/journal`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run the tests, then the gates.** Expected: green.
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/journal/journalApi.ts web/src/apps/journal/journalLogic.ts web/src/apps/journal/journalLogic.test.ts web/src/apps/journal/JournalController.ts web/src/apps/journal/JournalController.test.ts
git commit -m "feat(web): Journal api, controller, moods and trend, ported from the Android plugin"
```


---

### Task 17: Journal — screen, trend chart, editor, chat card, entry and registration

**Files:**
- Create in `web/src/apps/journal/`: `JournalScreen.tsx`, `MoodTrendCard.tsx`, `EntryEditorSheet.tsx`, `JournalChatCard.tsx`, `JournalAppEntry.ts`
- Modify: `web/src/apps/registry.ts`
- Source of truth: `JournalScreen.kt`, `EntryEditor.kt`, `JournalChatCard.kt` and `JournalAppEntry.kt`.
- UI tests to check off:
  - `JournalScreenTest.kt` (16);
  - `EntryEditorSheetTest.kt` (6);
  - the UI titles of `JournalChatCardTest.kt`;
  - `JournalRouteTest.kt` (2): recreation, which does not port. "Once" is a ref.

**Interfaces:**
- Consumes: Task 16, `MonthSwitcher`, `CapsuleSegmentedControl` (`role="radio"`), `DateRow`, `InsetTextField`, `EditorSheet`, `useSnackbar`, and the shared UI.
- Produces `journalEntry`, registered:
  - `appId "journal"`, `titleKey "journal_title"`, `descriptionKey "journal_store_description"`, `icon "journal_ic_app"`, `accent JOURNAL_ACCENT`;
  - `abilities ["journal_ability_write", "journal_ability_trend", "journal_ability_edit"]`;
  - `prompts [{ textKey: "journal_prompt_write", sendNow: false }, { textKey: "journal_prompt_month", sendNow: true }]`;
  - `dataUse ["journal_data_entries"]`;
  - `toolLabel journalToolLabel`, `ChatCard JournalChatCard`, `Content JournalRoute`.

**Screen (port `JournalScreen.kt`):**
- **Pull to refresh.** The Screen's props include `onRefresh(): void; refreshing: boolean`, and its data list sits in `<PullToRefresh refreshing={refreshing} onRefresh={onRefresh}>` (see "The plugin folder"). The Route renders it in `ScreenContent` with `inlineError={false}`.
- **`JournalRoute`.**
  - `params.day` shows that month once.
  - `params.entryId` scrolls to that entry once it is loaded (ref guard).
- **`JournalScreen`.**
  - `LargeTitle`, then `MonthSwitcher`.
  - **Empty:** `IllustratedState` with `journal_empty_title` and `journal_empty_body`.
  - **`MoodTrendCard`** is a `RaisedCard` with the heading `journal_mood_trend`, holding an inline SVG line chart.
    - It is `viewBox="0 0 300 120"` and `preserveAspectRatio="none"`, with a `stroke="var(--color-accent-indigo)"` polyline and 4px dots. x is the day of the month over `daysInMonth`, and y is the score from 1 to 5.
    - It has `role="img"` and an `aria-label` of `plural("journal_trend_summary", points.length, points.length, t(moodLabelKey(dominant)).toLowerCase())`. Port the args from Kotlin.
    - The path draws in with `motion.polyline` `pathLength` 0 → 1.
  - **Rows:**
    - a 36px mood tile (`moodTileClass`, with the glyph);
    - the heading `t(moodHeadingKey(mood))`;
    - the day line `journal_day_time`, with the relative day (`journal_today`, `journal_yesterday` or `formatDate`) and the `shownTime` when set. Port the format from Kotlin;
    - the text clamped to 4 lines.

    Tap opens the editor.
  - **The accessory** is `AccessoryButton label={t("journal_add")}`.
- **`EntryEditorSheet`** is an `EditorSheet` titled `journal_editor_new` or `journal_editor_edit`. Its fields:
  - `journal_field_text`: multiline, 6 rows;
  - `journal_field_mood`: a `CapsuleSegmentedControl role="radio"` with the five `journal_mood_*` labels;
  - `journal_field_date`: `DateRow` with `max={today}`;
  - `journal_save`, enabled by `draftValid`.

  Delete (`journal_delete`) calls `delete(e, (row) => snackbar({ text: t("journal_deleted"), action: { label: t("journal_undo"), onClick: () => c.restore(row) }, long: true }))`.
- **`JournalChatCard`** has no controller.
  - `null` gives `DefaultChatCard`.
  - Otherwise an `ActionCard`:
    - `event` is `journal_card_saved` or `journal_card_updated`;
    - the mood tile and heading;
    - the `journal_mood_subline` line with the mood label;
    - the excerpt clamped to 3 lines;
    - a day pill (`journal_today`, `journal_yesterday` or `formatDate`);
    - Open only when `onOpen` is set.

- [ ] **Step 1: Build, and register `journalEntry`.**
- [ ] **Step 2: Run the gates.**
- [ ] **Step 3: Visual check.**
  - Pull to refresh spins and settles.
  - Fixtures cover:
    - empty;
    - a month with 6 entries across 4 days;
    - the trend line, in light and dark;
    - the editor with the 5-mood control in `vi`;
    - delete then Undo;
    - cards: saved, updated, earlier day, and without Open.
  - Use 375×812. Delete the scratch route.
- [ ] **Step 4: Write the report checklist.**
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/journal/JournalScreen.tsx web/src/apps/journal/MoodTrendCard.tsx web/src/apps/journal/EntryEditorSheet.tsx web/src/apps/journal/JournalChatCard.tsx web/src/apps/journal/JournalAppEntry.ts web/src/apps/registry.ts
git commit -m "feat(web): Journal screen, mood trend, editor, chat card and entry"
```

---

### Task 18: Reminders — Api, controllers, draft and summary logic

**Files:**
- Create in `web/src/apps/reminders/`: `remindersApi.ts`, `remindersLogic.ts`, `remindersLogic.test.ts`, `reminderDraft.ts`, `reminderDraft.test.ts`, `RemindersController.ts`, `RemindersController.test.ts`, `ReminderCardController.ts`, `ReminderCardController.test.ts`
- Source of truth: `RemindersApi.kt`, `ReminderDraft.kt`, `ReminderSummary.kt`, `RemindersViewModel.kt`, `RemindersChatCard.kt` (`reminderCardOf`, `ReminderCardViewModel`) and `RemindersAppEntry.kt`.
- Tests to port:
  - `ReminderDraftTest.kt` (19);
  - `ReminderSummaryTest.kt` (8);
  - `RemindersAppEntryTest.kt` (3);
  - `RemindersViewModelTest.kt` (10);
  - from `RemindersChatCardTest.kt`, "params become the card, a repeat included" and the 5 controller tests: "delete keeps the reminder so Undo can put it back exactly, under its own id", "deleting a reminder that is already gone says so without an Undo", "a failed delete leaves the card live with an error", "a failed undo stays deleted and can be tried again", and "a deleted card offers Undo and nothing else" (as `canUndo`).

**Interfaces:**
- Produces:
  ```ts
  // remindersApi.ts
  export type Reminder = components["schemas"]["ReminderOut"];
  export type ReminderIn = components["schemas"]["ReminderIn"];
  export type Repeat = components["schemas"]["Repeat"];
  export interface RemindersApi {
    list(): Promise<Reminder[]>;                               // GET .items
    create(input: ReminderIn): Promise<Reminder>;
    update(id: string, input: ReminderIn): Promise<Reminder>;  // PUT
    restore(id: string, input: ReminderIn): Promise<Reminder>; // POST /{id}/restore
    delete(id: string): Promise<void>;
  }
  export function createRemindersApi(http: Http): RemindersApi;
  // reminderDraft.ts — ReminderDraft.kt; weekdays are 0 = Monday … 6 = Sunday
  export type RepeatKind = "once" | "day" | "week" | "month";
  export type ReminderDraft = { text: string; kind: RepeatKind; interval: number; weekdays: number[];
    monthDay: number; date: string; time: string };
  export type DraftProblem = "empty_text" | "text_too_long" | "in_past" | "no_weekdays";
  export const TEXT_MAX = 200, INTERVAL_MAX = 99;
  export function newDraft(nowMs: number, timeZone: string): ReminderDraft;
  export function draftProblem(d: ReminderDraft, nowMs: number, timeZone: string): DraftProblem | null;
  export function draftToInput(d: ReminderDraft, timeZone: string): ReminderIn;
  export function draftFrom(r: Reminder, timeZone: string): ReminderDraft;
  // remindersLogic.ts
  export const REMINDERS_ACCENT: Accent = "teal";
  export const REMINDERS_MESSAGES: Record<string, UserMessage>;   // reminders_not_found
  export function repeatSummary(t: Translator, every: Repeat["every"], interval: number, weekdays: readonly number[],
    monthDay: number | null | undefined, time: string): string;
  export function reminderSummary(r: Reminder, t: Translator, timeZone: string): string;
  export function nextFireText(r: Reminder, locale: Locale, timeZone: string): string;
  export const soonestFirst: (rs: readonly Reminder[]) => Reminder[];   // by next_fire_at
  export type ReminderCard = { reminderId: string; text: string; nextFireAt: number;
    repeat: { every: Repeat["every"]; interval: number; weekdays: number[]; monthDay: number | null; time: string } | null;
    cardId: string | null };
  export function reminderCardOf(card: ChatCard): ReminderCard | null;
  export const reminderCardKey: (c: ReminderCard) => string;   // `reminders-card:${c.cardId ?? c.reminderId}` (RemindersChatCard.kt:131)
  export function remindersToolLabel(tool: string): string | null;   // add, list, delete
  export function remindersNotification(data: Readonly<Record<string, string>>): AppNotification | null;
  // RemindersController.ts
  export type RemindersContent = { items: Reminder[] };
  export class RemindersController extends PluginController<RemindersContent> {
    refresh(): void;
    create(input: ReminderIn, onSuccess?: () => void): void;
    update(id: string, input: ReminderIn, onSuccess?: () => void): void;
    restore(id: string, input: ReminderIn): void;
    delete(id: string, onSuccess?: () => void): void;
  }
  // ReminderCardController.ts
  export type ReminderCardUi = { id: string; deleted: boolean; canUndo: boolean; pending: boolean; error: UserMessage | null };
  export class ReminderCardController extends Observable<ReminderCardUi> {
    constructor(api: RemindersApi, reminderId: string);
    delete(): void; undo(): void;
  }
  ```

**Port notes:**
- **`newDraft(now, zone)`**:
  - the wall time of `now` in `zone`, rounded **up** to the next whole hour (an exact hour still moves on);
  - at 23:xx it rolls to tomorrow at 00:00;
  - `kind` is `"day"` and `interval` is 1;
  - `weekdays` is `[isoWeekday(date) - 1]`;
  - `monthDay` is the day of the month.
- **`draftProblem`** checks in this order:
  - empty trimmed text;
  - more than 200 trimmed characters (UTF-16 length, as Kotlin's `String.length`);
  - a one-shot whose `instantOf(date, time, zone) <= now`;
  - a weekly repeat with no weekdays.
- **`draftToInput`.**
  - `"once"` gives `{ text: trimmed, at: new Date(instantOf(…)).toISOString() }`.
  - Otherwise `{ text, repeat: { every, interval, weekdays (week only, sorted), month_day (month only), time, start: date, tz: zone } }`. The keys that do not apply are **absent**, not `null`; check the Kotlin test, which asserts null on the decoded body.
- **`draftFrom`** reads a missing interval as 1 and missing weekdays as `[isoWeekday(start) - 1]`.
- **`remindersNotification`** returns `null` unless `type === "reminder"` and `text` is set. Otherwise it returns `{ titleKey: "reminders_push_title", bodyKey: "reminders_push_body", bodyArgs: [text], params: {} }`.
- **`RemindersController`** ports `RemindersViewModel`: items sorted with `soonestFirst`, and the `mutationRevision` guard against a stale refresh.
- **`ReminderCardController`** ports `ReminderCardViewModel`.
  - `delete` lists, finds the reminder, and deletes it if present, keeping the removed row. That gives `canUndo: true`. If it is already gone, it says `reminders_not_found` with no Undo.
  - `undo` restores with `{ text, at, repeat }` from the kept row.
  - Both are single-flight on `pending`.

- [ ] **Step 1: Write the failing tests.**

`web/src/apps/reminders/reminderDraft.test.ts`:

```ts
import { expect, test } from "vitest";
import { instantOf } from "@/platform/dates";
import { draftFrom, draftProblem, draftToInput, newDraft, type ReminderDraft } from "./reminderDraft";
import type { Reminder } from "./remindersApi";

const zone = "Asia/Ho_Chi_Minh";
const at = (day: string, hm: string) => instantOf(day, hm, zone);
const now = at("2026-09-24", "14:15");
const validOnce = (): ReminderDraft => ({ ...newDraft(now, zone), text: "Take pills", kind: "once", date: "2026-09-25", time: "09:00" });
const validWeek = (): ReminderDraft => ({ ...newDraft(now, zone), text: "Gym", kind: "week", weekdays: [0] });

test("new defaults to a daily repeat starting now, rounded up to the next hour", () => {
  const d = newDraft(now, zone);
  expect(d.kind).toBe("day");
  expect(d.interval).toBe(1);
  expect(d.weekdays).toEqual([3]); // 2026-09-24 is a Thursday
  expect(d.monthDay).toBe(24);
  expect(d.date).toBe("2026-09-24");
  expect(d.time).toBe("15:00");
});

test("new rounds an exact hour up to the next one rather than keeping it", () => {
  expect(newDraft(at("2026-09-24", "14:00"), zone).time).toBe("15:00");
});

test("new at 23h30 rolls the date to tomorrow instead of pairing today's date with midnight", () => {
  const lateNow = at("2026-09-24", "23:30");
  const d = { ...newDraft(lateNow, zone), text: "Take pills", kind: "once" as const };
  expect(d.date).toBe("2026-09-25");
  expect(d.time).toBe("00:00");
  expect(draftProblem(d, lateNow, zone)).toBeNull();
});

test("a one-shot at or before now is in the past", () => {
  expect(draftProblem({ ...validOnce(), date: "2026-09-24", time: "14:15" }, now, zone)).toBe("in_past");
  expect(draftProblem({ ...validOnce(), date: "2026-09-23", time: "14:15" }, now, zone)).toBe("in_past");
});

test("toInput for a daily repeat sends every, time, start and tz but no weekdays or month_day", () => {
  const d: ReminderDraft = { text: "  Stretch  ", kind: "day", interval: 3, weekdays: [3], monthDay: 24, date: "2026-09-24", time: "07:05" };
  const input = draftToInput(d, zone);
  expect(input.text).toBe("Stretch");
  expect(input.repeat).toEqual({ every: "day", interval: 3, time: "07:05", start: "2026-09-24", tz: "Asia/Ho_Chi_Minh" });
});

test("toInput for a weekly repeat sends sorted weekdays and no month_day", () => {
  const repeat = draftToInput({ ...validWeek(), weekdays: [3, 1] }, zone).repeat!;
  expect(repeat.every).toBe("week");
  expect(repeat.weekdays).toEqual([1, 3]);
  expect(repeat.month_day ?? null).toBeNull();
});

test("from defaults a missing interval and weekdays to the server's own defaults", () => {
  // An older row may lack interval; the generated type says it is required, hence the cast.
  const r = { id: "r1", text: "Gym", at: null, next_fire_at: "2026-09-28T00:00:00Z",
    repeat: { every: "week", time: "07:00", start: "2026-09-21", tz: zone, weekdays: null } } as unknown as Reminder;
  const d = draftFrom(r, zone);
  expect(d.interval).toBe(1);
  expect(d.weekdays).toEqual([0]);
});
```

Then port the other 12 titles of `ReminderDraftTest.kt` by title.

`web/src/apps/reminders/remindersLogic.test.ts`:

```ts
import { expect, test } from "vitest";
import { makeTranslator } from "@/platform/i18n";
import type { Reminder } from "./remindersApi";
import { reminderSummary, remindersNotification } from "./remindersLogic";

const zone = "Asia/Ho_Chi_Minh";
const en = makeTranslator("en");
const vi = makeTranslator("vi");
const reminder = (repeat: Reminder["repeat"], at: string | null = null): Reminder =>
  ({ id: "r1", text: "Gym", at, repeat, next_fire_at: "2026-09-25T00:00:00Z" });

// ReminderSummaryTest.kt
test("a weekly reminder names its weekdays by their short display name", () => {
  const s = reminderSummary(reminder({ every: "week", interval: 1, time: "07:00", start: "2026-09-24", tz: zone, weekdays: [0, 2] }), en, zone);
  expect(s).toContain("Mon");
  expect(s).toContain("Wed");
});
test("a one-shot reminder starts with Once", () => {
  expect(reminderSummary(reminder(null, "2026-09-25T00:00:00Z"), en, zone).startsWith("Once · ")).toBe(true);
});
test("a daily reminder in Vietnamese starts with the Vietnamese phrase", () => {
  expect(reminderSummary(reminder({ every: "day", interval: 1, time: "07:00", start: "2026-09-24", tz: zone }), vi, zone)
    .startsWith("Hàng ngày lúc")).toBe(true);
});

// RemindersAppEntryTest.kt
test("a reminder push resolves to the reminder title and the user's own text", () => {
  expect(remindersNotification({ type: "reminder", text: "Đi tắm" })).toEqual({
    titleKey: "reminders_push_title", bodyKey: "reminders_push_body", bodyArgs: ["Đi tắm"], params: {},
  });
});
test("a push of another type is not this plugin's", () => {
  expect(remindersNotification({ type: "todo_due", text: "Đi tắm" })).toBeNull();
});
test("a reminder push with no text is dropped rather than shown blank", () => {
  expect(remindersNotification({ type: "reminder" })).toBeNull();
});
```

Then port into the same file:
- the other 5 titles of `ReminderSummaryTest.kt`;
- the `RemindersChatCardTest.kt` parse test, "params become the card, a repeat included".

`RemindersController.test.ts` ports the 10 titles of `RemindersViewModelTest.kt`. `ReminderCardController.test.ts` ports the card titles named under **Files**. Both use the harness from "The plugin folder".

- [ ] **Step 2: Run them and see them fail.** Run `npx vitest run src/apps/reminders`. Expected: FAIL.
- [ ] **Step 3: Implement.** In `repeatSummary`:
  - the time is `formatTime(time, t.locale)`;
  - weekday names are `weekdayName(d + 1, t.locale, "short")` joined with `", "`;
  - the strings are `reminders_every_day`, `reminders_every_n_days`, `reminders_every_week`, `reminders_every_n_weeks`, `reminders_every_month` and `reminders_every_n_months`, with Kotlin's args.

  `nextFireText` is `formatDateTime(Date.parse(next_fire_at), locale, zone)`.
- [ ] **Step 4: Run the tests, then the gates.** Expected: green.
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/reminders/remindersApi.ts web/src/apps/reminders/remindersLogic.ts web/src/apps/reminders/remindersLogic.test.ts web/src/apps/reminders/reminderDraft.ts web/src/apps/reminders/reminderDraft.test.ts web/src/apps/reminders/RemindersController.ts web/src/apps/reminders/RemindersController.test.ts web/src/apps/reminders/ReminderCardController.ts web/src/apps/reminders/ReminderCardController.test.ts
git commit -m "feat(web): Reminders api, controllers, draft rules and summaries, ported from the Android plugin"
```

---

### Task 19: Reminders — screen, editor, chat card, entry and registration

**Files:**
- Create in `web/src/apps/reminders/`: `RemindersScreen.tsx`, `ReminderEditorSheet.tsx`, `RemindersChatCard.tsx`, `RemindersAppEntry.ts`
- Modify: `web/src/apps/registry.ts`
- Source of truth: `RemindersScreen.kt`, `ReminderEditor.kt`, `RemindersChatCard.kt` and `RemindersAppEntry.kt`.
- UI tests to check off:
  - `RemindersScreenTest.kt` (26);
  - `ReminderEditorTest.kt` (12). "The typed text and the chosen repeat kind survive a recreation" does not port; record the reason;
  - the UI titles of `RemindersChatCardTest.kt`.

**Interfaces:**
- Consumes: Task 18, `CapsuleSegmentedControl` (`role="radio"`), `CapsuleChip`, `DateRow`, `TimeRow`, `InsetTextField`, `EditorSheet`, `useSnackbar`, `relativeTimeOf`, `formatDate`, and the shared UI.
- Produces `remindersEntry`, registered:
  - `appId "reminders"`, `titleKey "reminders_title"`, `descriptionKey "reminders_store_description"`, `icon "reminders_ic_app"`, `accent REMINDERS_ACCENT`;
  - `abilities ["reminders_ability_once", "reminders_ability_repeat", "reminders_ability_manage"]`;
  - `prompts [{ textKey: "reminders_prompt_once", sendNow: false }, { textKey: "reminders_prompt_repeat", sendNow: false }, { textKey: "reminders_prompt_list", sendNow: true }]`;
  - `dataUse ["reminders_data_items", "reminders_data_push"]`;
  - `toolLabel remindersToolLabel`, `notification remindersNotification`, `ChatCard RemindersChatCard`, `Content RemindersRoute`.

**Screen (port `RemindersScreen.kt`):**
- **Pull to refresh.** The Screen's props include `onRefresh(): void; refreshing: boolean`, and its data list sits in `<PullToRefresh refreshing={refreshing} onRefresh={onRefresh}>` (see "The plugin folder"). The Route renders it in `ScreenContent` with `inlineError={false}`.
- **`RemindersRoute`.** `params.reminderId` opens that reminder's editor once it is loaded (ref guard).
- **`RemindersScreen`.**
  - `LargeTitle`.
  - **Empty:** `IllustratedState` with `reminders_empty` and `reminders_empty_body`.
  - **Groups:** by the device-zone day of `next_fire_at`, with the header `reminders_today`, `reminders_tomorrow` or `formatDate`.
  - **Rows:**
    - the text;
    - the summary (`reminderSummary`);
    - `t("reminders_next", nextFireText)` for repeating reminders only;
    - a trailing delete icon (`reminders_cd_delete`).

    Tap opens the editor.
  - **Delete success** shows a long snackbar `reminders_deleted` with Undo (`reminders_undo`), which calls `restore(id, input-from-the-row)`.
  - **The accessory** is `AccessoryButton label={t("reminders_add")}`.
- **`ReminderEditorSheet`** is an `EditorSheet`. Its draft is `newDraft(Date.now(), zone)`, or `draftFrom(r, zone)` for an existing reminder.
  - **Header:** Cancel (`reminders_cancel`), the title (`reminders_add` or `reminders_edit`), and Save (`reminders_save`, enabled when `draftProblem` is null).
  - **Error line** in `AnimatedRow`: `reminders_error_text`, `reminders_error_past` or `reminders_error_weekdays`. It never shows for `empty_text`, so a pristine form shows no error.
  - **Fields:**
    - `reminders_field_text`;
    - a `CapsuleSegmentedControl role="radio"` with `reminders_repeat_once`, `reminders_repeat_day`, `reminders_repeat_week` and `reminders_repeat_month`;
    - an interval stepper (`reminders_interval_days`, `reminders_interval_weeks` or `reminders_interval_months`). Its − and + are plain icon buttons, as Android's `IconButton`s (`ReminderEditor.kt:375,382`), not the frosted `CircleButton`: `<button className="grid size-12 place-items-center text-tint transition-opacity duration-200 disabled:opacity-40">` with the icon, `aria-label` `reminders_decrease` and `reminders_increase`, clamped to 1 and 99, and disabled at the bounds. The value cross-fades;
    - weekday `CapsuleChip`s for a weekly repeat, starting on `firstDayOfWeek(locale)`;
    - a month-day stepper (`reminders_field_month_day`, 1 to 31) for a monthly repeat;
    - a `DateRow` labelled `reminders_field_date` for a one-shot, or `reminders_field_start` otherwise;
    - a `TimeRow` labelled `reminders_field_time`.

    Rows that come and go use `AnimatedRow`.
  - Save calls `create`, or `update(id, draftToInput(d, zone), close)`.
- **`RemindersChatCard`.**
  - `null` gives `DefaultChatCard`.
  - Otherwise an `ActionCard`:
    - `event` is `reminders_card_set`;
    - the text;
    - the when line, `t("reminders_card_when", whenText, repeatText)`. `whenText` is `formatDate` when `nextFireAt` is past, else `relativeTimeOf(nextFireAt, Date.now(), locale, zone)`. `repeatText` is `repeatSummary(…)` or the once summary;
    - actions: Edit (`reminders_card_edit`, which calls `onOpen`) and Delete (`reminders_card_delete`, destructive). When deleted and `canUndo`, only Undo (`reminders_undo`) shows;
    - the error inside `AnimatedRow`.

    `reminders_card_when` exists only in `en.json` (translatable="false"), and `t` falls back to it.

- [ ] **Step 1: Build, and register `remindersEntry`.**
- [ ] **Step 2: Run the gates.**
- [ ] **Step 3: Visual check.**
  - Pull to refresh spins and settles.
  - Fixtures cover:
    - empty;
    - today, tomorrow and later groups;
    - the editor in each repeat kind, with steppers at both bounds and each error line;
    - delete then Undo;
    - cards: live, past, deleted with Undo, and gone.
  - Use 375×812, light and dark, with the iOS keyboard on the text field. Delete the scratch route.
- [ ] **Step 4: Write the report checklist.**
- [ ] **Step 5: Commit.**

```bash
git add web/src/apps/reminders/RemindersScreen.tsx web/src/apps/reminders/ReminderEditorSheet.tsx web/src/apps/reminders/RemindersChatCard.tsx web/src/apps/reminders/RemindersAppEntry.ts web/src/apps/registry.ts
git commit -m "feat(web): Reminders screen, editor, chat card and entry"
```

---

### Task 20: Re-checks with every plugin bundled

Plan 2 parked these until `BUNDLED` held real plugins. It is a check-and-fix task: fix in the smallest place, and commit only if something changed.

**Files:**
- Modify only what a failed check needs, most likely among `web/src/shell/Shell.tsx`, `web/src/shell/store/*.tsx`, `web/src/shell/chat/*.tsx` and `web/src/shell/activity/ActivityScreen.tsx`.

**Checks.** Never attempt a Google sign-in. If the Browser pane already holds a signed-in session on `https://superin-web.vercel.app`, run the checks there at 375×812, light and dark. Otherwise run each check against the scratch route (`web/src/app/scratch/page.tsx`) with fixtures and a fake `platform` from `fakeHttp`; a check that only prod can show (1, 2, 4, 6 and the install half of 5) is logged as *needs device* and appended to Task 21's iPhone checklist. Save screenshots as `.superpowers/screens/web-pwa/p3-t20-*.png`.
1. **Install banner.** Plan 2 Task 15 queued this. Install a plugin from the Store: the banner names it, and its Open goes to the plugin route.
2. **App suggestions in replies.** Ask for something a bundled but uninstalled app does: the suggestion card offers it, and installing from the card works.
3. **Quota chips.** The chat apps sheet shows each bundled app's fill chips. Filling a chip raises the iOS keyboard (Plan 2 Task 14's iPhone item stays on the owner's list).
4. **First-apps gate.**
   - A fresh account with no installs sees the first-apps gate listing bundled apps.
   - Start installs them and leaves.
   - Skip works while the catalogue is still loading (Plan 2 final review, Minor #9).
   - A double tap on Start installs once.
5. **The detail sheet's bundled states.**
   - Open shows for an installed bundled app.
   - Ask Superin with a prompt fills the composer (`requestPrompt`).
   - The prompts list shows each entry's `prompts`, and abilities and data use show.
6. **Ask Superin on a plugin route.** It lands on Chat with the composer focused. This is the first caller of Plan 2 Task 6's Ask Superin.
7. **Activity rows.** A plugin tool row opens its plugin with that card's params (`routeForCard`), and step labels read each plugin's `toolLabel`.
8. **A chat card for each plugin** renders its own card, and a malformed one renders `DefaultChatCard`.
9. **Snackbars above the accessory:** a plugin with an accessory and a snackbar showing, with the keyboard open and closed.

- [ ] **Step 1: Run checks 1 to 9.** Log each as pass, or fix-and-pass, in the report.
- [ ] **Step 2: If anything changed, run the gates and commit** with the explicit paths changed:

```bash
git add <each changed path>
git commit -m "fix(web): <what the re-check found>"
```

---

### Task 21: Full gate, merge, deploy and the iPhone checklist

- [ ] **Step 1: Run the full local gate** from AGENTS.md, plus web, on `feat/web-pwa-plan3`:

```bash
docker run -d --rm --name superin-gate-mongo -p 27019:27017 mongo:7
SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest -v
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
docker stop superin-gate-mongo
cd web && npm ci && npm run typecheck && npm run lint && npm test && npm run build
```

  Expected: everything green. Check that the vitest count grew by the ported tests. For each plugin, the report lists Kotlin logic titles against ported titles, and the numbers must match.
- [ ] **Step 2: Merge into master and push.** This follows the owner's standing authorization for this effort.

```bash
git checkout master && git pull --ff-only
git merge --no-ff feat/web-pwa-plan3 -m "Merge feat/web-pwa-plan3: the 7 plugins on the web"
git push origin master
```

- [ ] **Step 3: Verify CI and the deploy.**
  - Run `gh run list --branch master --limit 1` with gh account `linhgrr` (`gh auth switch -u linhgrr` if needed). The `backend`, `android` and `web` jobs should be green. If one is red, fix forward on master.
  - The Vercel deployment should be Ready.
  - `https://superin-web.vercel.app` should serve the new build: open a plugin route there.
- [ ] **Step 4: Write the owner's iPhone checklist.** Put it in the report, and write it to `.superpowers/sdd/<this plan's folder>/iphone-checklist.md`. It lists only what the device can confirm, per plugin:
  - **Todo:** add from the accessory with the keyboard up, then toggle; set a deadline with the iOS wheel and clear it; open a todo card from Chat.
  - **Notes:** search with Telex (no submit mid-composition); tag chips; the editor's discard question on a scrim tap; tags typed with the comma key.
  - **Shopping:** add "trứng, sữa"; swipe a row to delete, then Undo; clear bought; tick on a chat card.
  - **Habits:** tick today's dot; open the sheet (grid starts Monday in Vietnamese); rename; delete; return after midnight and check it reloads.
  - **Expenses:** add with the decimal keypad (comma); switch the currency chips; month switch; delete then Undo; Edit from a chat card.
  - **Journal:** write with emoji; the mood segmented control; the trend line after 3 entries; back-date with the wheel, where a future day is refused.
  - **Reminders:** create once, daily, weekly and monthly; check the steppers' bounds; read the "in the past" error; Undo a delete; Delete and Undo on a chat card.
  - **Every plugin:** Back and Ask Superin circles; the snackbar above the accessory with the keyboard open; dark mode.
  - **Still open from Plan 2:** the keyboard after an apps-sheet fill chip.

  Note that push text (`todo_due`, `reminder`) is built and unit-tested, but the service worker that shows it is Plan 4.
