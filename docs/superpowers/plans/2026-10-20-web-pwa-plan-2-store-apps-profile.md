# Web PWA — Plan 2: Store, My apps, Activity, Profile, Billing status

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** the web client gets the rest of the Android shell: the Store and My apps tabs, the app detail sheet, Activity, the full Profile, a status-only Billing screen, the first-apps gate, and the parts of Chat that need the catalogue. The catalogue-dependent pieces are the suggestion cards, the apps sheet and the plan rows. The plan also adds the `check_isolation.py` rule for `web/src/apps/`. This is the spec's phase 3.

**Architecture:**
- **Ported controllers.** Each Android ViewModel is ported to a framework-free controller class, the same way Plan 1 ported `ChatViewModel` to `ChatController`. A controller has `getState()` and `subscribe()`, and a `use…State` hook built on `useSyncExternalStore`. `services.ts` builds every controller once, wires the cross-controller signals that `MainActivity` wires on Android, and resets them all at the one session-end edge.
- **Screens.** Each screen has a Route, which reads a controller and wires callbacks, and a pure Screen, which is a function of its props.
- **Logic tests.** Behaviour that Android tests through Compose is moved into pure functions with vitest tests. vitest runs in node, and only `.test.ts` files run.
- **`BUNDLED` stays empty.** Plugins arrive in Plan 3, so in this plan every catalogue app is "not on this build". Android has exact rules for that case: inert row, no button, "Update Superin to use this app", no detail sheet. They are what the owner sees until Plan 3.
- **Visual checks.** Bundled states are checked through scratch routes with literal props and fixture entries. Every scratch route is deleted before its commit.

**Tech Stack:**
- Next.js 16 static export, React 19, TypeScript, Tailwind v4.
- `motion` and `vaul`.
- `openapi-fetch` through `Http` from Plan 1.
- vitest.
- The Python isolation lint: `tools/lint/check_isolation.py`, pytest.

**Spec:** `docs/superpowers/specs/2026-10-19-web-pwa-design.md`

**Later plans:**
- Plan 3: the 7 plugins.
- Plan 4: push, plus the server `webpush` headers.
- Plan 5: offline read-only and polish.

## Global Constraints

Everything in Plan 1's Global Constraints still binds. The relevant lines are copied here:

- **Location and tooling.**
  - Everything web lives in `web/`, and the package manager is **npm**.
  - It is a static export only: no route handlers, server actions, middleware or `next/image` optimisation.
- **Generated files.** `web/src/generated/**` is written only by codegen and never hand-edited.
  - Every user-visible string comes from `src/generated/strings/{en,vi}.json` through `t()` or `plural()`.
  - Components contain no literal user-facing text.
  - New strings are not invented. The keys are Android's, and all the keys this plan needs already exist (listed per task).
- **Theme.**
  - Colours come only from the theme tokens in `src/app/globals.css`. That includes the `--color-accent-*` hues.
  - Gaps use only Tailwind steps 1, 2, 3, 4, 5, 6 and 8.
  - No raw hex.
- **Motion.** Every UI state change animates (owner rule), and `prefers-reduced-motion` disables animation through the root `MotionConfig reducedMotion="user"`.
  - List rows use `rowMotion`.
  - An element that resizes while its content streams or grows uses `layout="position"`, never full `layout`, because full `layout` scale-stretches.
  - A spinner must not sit under `AnimatePresence initial={false}`.
- **iOS.**
  - Inputs use a font size of at least 16px, and the layout respects `env(safe-area-inset-*)`.
  - A scroll container that sits under the floating tab bar pads its bottom by `calc(62px+16px+max(8px,calc(env(safe-area-inset-bottom)-16px)))`.
- **Route/Screen split** (AGENTS.md).
  - A `…Screen` component is a pure function of its props.
  - Only a `…Route` touches a controller, `services`, `navigate` or browser storage.
- **Commits and gates.**
  - Commits are conventional and end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
  - Stage explicit paths only. Never stage `app-marketing-context.md`, `.claude/` or `.superpowers/`.
  - Gates run from `web/` before every commit that touches it: `npm run typecheck && npm run lint && npm test && npm run build`. Python changes also run `uv run pytest tools -v`.
- **Ports are line for line.** Where a task names a Kotlin source, every rule in its KDoc applies. Its tests are ported **by name**: the same test titles, as vitest `test("…")`, for every test whose subject is logic rather than Compose layout.

**Deliberate deviations from the spec, each narrower:**
- **No TanStack Query.** The spec names TanStack Query for GETs. The shell instead ports each ViewModel as a controller, as Plan 1 already did for chat, so Android's guards carry over verbatim: pending sets, plan staleness, and session-end resets. Plan 5's offline cache persists controller snapshots instead.
- **Billing is status only.** The `billing` route renders Android's paywall with no products:
  - The Active view when `premium_active`, with "Manage subscription" opening Play's subscription page.
  - Otherwise Android's Unavailable view (`billing_unavailable` plus Try again), where Try again re-reads the plan.

  The web never sells anything (spec decision 1), and no new strings are needed.
- **Dialogs and menus.**
  - Confirm and choice dialogs use the native `<dialog>` element (`showModal`, iOS 15.4+), with no dialog library.
  - The My apps "…" menu is a bottom sheet (`Sheet`), the iOS action-sheet idiom, instead of a positioned dropdown.
- **Fresh sign-in.** The first-apps gate is offered when boot consumed a Google redirect and signed in on this page load. A redirect sign-in reloads the page, so Android's in-process false→true edge does not exist on the web.
- **Deferred to Plan 4.** Notification permission prompts and the Profile "notifications off" row.
  - In this plan, "OS notifications allowed" reads `Notification.permission === "granted"` where the API exists, otherwise `false`.
  - The per-app proactive switches already send their preference to the server.

- **Branch:** work on `feat/web-pwa-plan2`, cut from master before Task 1. Implementers commit there and never push. The controller merges at Task 17.

---

## File structure (this plan)

```
web/src/platform/
  screenState.ts         (modify) + refreshing(), errorShown()
  serverTime.ts          (modify) + serverTimeOrNull()
  AppEntry.ts            (modify) richer AppEntry, Bundled type; BUNDLED moves out
  appIdentity.ts         appIconOf, accentOf, appNameOf (AppIdentity.kt)
  appIdentity.test.ts
  ui/LargeTitle.tsx, SectionHeader.tsx, InsetGroup.tsx, StatusPill.tsx, IllustratedState.tsx, AppTile.tsx
  ui/ScreenContent.tsx   (modify) + title, + inlineError
  ui/Snackbar.tsx, Dialog.tsx, Switch.tsx, PullToRefresh.tsx, pull.ts, pull.test.ts

web/src/shell/
  bundled.ts             BUNDLED, BUNDLED_BY_ID (moved from platform)
  navigation.ts          screenOf(route), litTab(screen, lastTab)  + navigation.test.ts
  DetailChrome.tsx
  Shell.tsx              (modify) four tabs, details, snackbar host, first-apps gate
  CapsuleTabBar.tsx      (modify) four tabs
  services.ts            (modify) every controller + signals + session edges
  store/storeApi.ts, storeLogic.ts, StoreController.ts, NotificationsController.ts (+ tests)
  store/StoreScreen.tsx, StoreAppRow.tsx, StoreFeatured.tsx, StoreActionButton.tsx, search.ts, storeView.ts (+ tests)
  store/AppDetailSheet.tsx, UninstallConfirm.tsx
  store/AppsScreen.tsx, appsLayout.ts (+ test)
  store/FirstAppsScreen.tsx, firstApps.ts (+ test)
  activity/activityApi.ts, ActivityController.ts, activityPresentation.ts (+ tests), ActivityScreen.tsx, ActivityRow.tsx
  billing/billingApi.ts, EntitlementController.ts (+ test), BillingScreen.tsx, plan.ts (+ test)
  profile/ProfileScreen.tsx (rewrite), ProfileController.ts (+ test), language.ts (+ test)
  chat/presentation.ts   (modify) + suggestions, installedEntries, installableEntries, shownSuggestions, retryTexts
  chat/ChatEmptyState.tsx, ChatAppsSheet.tsx, ChatSuggestionCard.tsx, ChatScreen.tsx, ChatBubble.tsx, ChatToolTrace.tsx (modify/create)

tools/lint/check_isolation.py, test_check_isolation.py   (modify) web/src/apps rule
```

---

### Task 1: Platform logic — ScreenState helpers, tolerant time, richer AppEntry, app identity

**Files:**
- Modify: `web/src/platform/screenState.ts`, `web/src/platform/serverTime.ts`, `web/src/platform/AppEntry.ts`
- Create: `web/src/shell/bundled.ts`, `web/src/platform/appIdentity.ts`
- Test: `web/src/platform/screenState.test.ts` (create or extend), `web/src/platform/serverTime.test.ts` (extend), `web/src/platform/appIdentity.test.ts`
- Modify every importer of `BUNDLED` / `BUNDLED_BY_ID` from `@/platform/AppEntry`. Find them with `rg -n "BUNDLED" web/src`. They should import from `@/shell/bundled` instead.

**Interfaces:**
- Consumes: `ScreenState` and `failing` (Plan 1), `IconName` from `@/generated/icons`.
- Produces:
  - `refreshing<T>(s: ScreenState<T>): ScreenState<T>`. Over data it gives `{...s, error: undefined, reloadFailed: false, refreshing: true}`. Otherwise it returns `s`.
  - `errorShown<T>(s: ScreenState<T>): ScreenState<T>`. Over data it gives `{...s, error: undefined, reloadFailed: false}`. Otherwise it returns `s`.
  - `serverTimeOrNull(iso: string | null | undefined): number | null`. It gives `null` for null, empty or unparseable input, and never throws.
  - In `AppEntry.ts`:
    ```ts
    export type AppPrompt = { textKey: string; sendNow: boolean };
    export interface AppEntry {
      appId: string;
      titleKey: string;
      descriptionKey: string;
      icon: IconName;
      accent: Accent;
      abilities: readonly string[];   // string keys, ≥ 2 for a real plugin
      prompts: readonly AppPrompt[];  // ≥ 2 for a real plugin
      dataUse: readonly string[];     // string keys, ≥ 1
      toolLabel?(tool: string): string | null;
      notification?(data: Record<string, string>): { titleKey: string; bodyKey: string; bodyArgs: string[]; route: string } | null;
      ChatCard?: ComponentType<ChatCardProps>;
      Content: ComponentType<{ params: Record<string, string> }>;
    }
    export type Bundled = Readonly<Record<string, AppEntry>>;
    ```
    The `BUNDLED` and `BUNDLED_BY_ID` exports are removed from this file.
  - `web/src/shell/bundled.ts`: `export const BUNDLED: readonly AppEntry[] = []` and `export const BUNDLED_BY_ID: Bundled = Object.fromEntries(BUNDLED.map((e) => [e.appId, e]))`. It lives in the shell because the list will import `@/apps/*`, and `platform/` must never import a plugin (Task 16 enforces this).
  - In `appIdentity.ts`, ported from `platform/android/sdk/.../ui/AppIdentity.kt`:
    ```ts
    export type AppIcon = { kind: "glyph"; name: IconName } | { kind: "emoji"; text: string };
    export function appIconOf(appId: string, bundled: Bundled, emoji?: string | null): AppIcon;
    export function accentOf(appId: string, bundled: Bundled): Accent;
    export function appNameOf(appId: string, bundled: Bundled, fallback: string, t: (key: string) => string): string;
    ```
    The rules are Android's:
    - **Icon:** the bundled plugin's own `icon`. Otherwise the catalogue emoji when it is non-blank after trim. Otherwise the generic `superin_ic_extension` glyph.
    - **Accent:** the plugin's accent, otherwise `"iris"`.
    - **Name:** `t(entry.titleKey)` when bundled, otherwise `fallback`.

- [ ] **Step 1: Write the failing tests.**

`web/src/platform/screenState.test.ts`. Add these if the file exists; otherwise create it with the imports.

```ts
import { expect, test } from "vitest";
import { errorShown, failing, refreshing, type ScreenState } from "./screenState";

const msg = { key: "superin_error_network" };
const data: ScreenState<number[]> = { kind: "data", value: [1], error: msg, reloadFailed: true };

test("refreshing over data clears the error and flags the pull", () => {
  expect(refreshing(data)).toEqual({ kind: "data", value: [1], error: undefined, reloadFailed: false, refreshing: true });
});

test("refreshing leaves loading and error untouched", () => {
  const loading: ScreenState<number[]> = { kind: "loading" };
  const error: ScreenState<number[]> = { kind: "error", message: msg };
  expect(refreshing(loading)).toBe(loading);
  expect(refreshing(error)).toBe(error);
});

test("errorShown clears the error and the reload flag, keeping the rows", () => {
  expect(errorShown(data)).toEqual({ kind: "data", value: [1], error: undefined, reloadFailed: false });
  const loading: ScreenState<number[]> = { kind: "loading" };
  expect(errorShown(loading)).toBe(loading);
});

test("a failed reload over data keeps the rows and stops the pull", () => {
  const s = failing(refreshing(data), msg, true);
  expect(s).toMatchObject({ kind: "data", value: [1], error: msg, refreshing: false, reloadFailed: true });
});
```

Add to `web/src/platform/serverTime.test.ts`:

```ts
import { serverTimeOrNull } from "./serverTime";

test("serverTimeOrNull parses a stamp and is null for anything else", () => {
  expect(serverTimeOrNull("2026-10-19T10:00:00+00:00")).toBe(Date.UTC(2026, 9, 19, 10));
  expect(serverTimeOrNull(null)).toBeNull();
  expect(serverTimeOrNull(undefined)).toBeNull();
  expect(serverTimeOrNull("")).toBeNull();
  expect(serverTimeOrNull("not a date")).toBeNull();
});
```

`web/src/platform/appIdentity.test.ts`:

```ts
import { expect, test } from "vitest";
import type { AppEntry, Bundled } from "./AppEntry";
import { accentOf, appIconOf, appNameOf } from "./appIdentity";

const todo = {
  appId: "todo", titleKey: "todo_title", descriptionKey: "todo_description", icon: "superin_ic_add_task",
  accent: "teal", abilities: [], prompts: [], dataUse: [], Content: () => null,
} as unknown as AppEntry;
const bundled: Bundled = { todo };
const t = (k: string) => `T(${k})`;

test("a bundled app draws its own glyph, whatever the catalogue emoji", () => {
  expect(appIconOf("todo", bundled, "📝")).toEqual({ kind: "glyph", name: "superin_ic_add_task" });
});

test("an app this build does not bundle draws the catalogue emoji, else the generic glyph", () => {
  expect(appIconOf("notes", bundled, "🗒️")).toEqual({ kind: "emoji", text: "🗒️" });
  expect(appIconOf("notes", bundled, "  ")).toEqual({ kind: "glyph", name: "superin_ic_extension" });
  expect(appIconOf("notes", bundled, null)).toEqual({ kind: "glyph", name: "superin_ic_extension" });
});

test("accent is the plugin's, else iris", () => {
  expect(accentOf("todo", bundled)).toBe("teal");
  expect(accentOf("notes", bundled)).toBe("iris");
});

test("a bundled app is named in the app language, others by the catalogue", () => {
  expect(appNameOf("todo", bundled, "Todo list", t)).toBe("T(todo_title)");
  expect(appNameOf("notes", bundled, "Notes", t)).toBe("Notes");
});
```

- [ ] **Step 2: Run them and see them fail.** Run `cd web && npx vitest run src/platform`. Expected: FAIL, because the imports are missing.

- [ ] **Step 3: Implement.**
  - Add `refreshing` and `errorShown` to `screenState.ts`, next to `failing`, with one-line doc comments naming `ScreenState.kt`.
  - Add `serverTimeOrNull` to `serverTime.ts`, implemented as a `try` around `serverTimeMillis`.
  - Reshape `AppEntry.ts` as described in Interfaces.
  - Create `shell/bundled.ts`.
  - Create `appIdentity.ts`.
  - Repoint every `BUNDLED` / `BUNDLED_BY_ID` import to `@/shell/bundled`.

- [ ] **Step 4: Run the gates.** Run `cd web && npm run typecheck && npm run lint && npm test && npm run build`. Expected: all pass.

- [ ] **Step 5: Commit.**

```bash
git add web/src/platform/screenState.ts web/src/platform/screenState.test.ts web/src/platform/serverTime.ts web/src/platform/serverTime.test.ts web/src/platform/AppEntry.ts web/src/platform/appIdentity.ts web/src/platform/appIdentity.test.ts web/src/shell/bundled.ts <each repointed importer>
git commit -m "feat(web): screen-state helpers, tolerant server time, richer AppEntry and app identity"
```

---

### Task 2: Static UI primitives

**Files:**
- Create in `web/src/platform/ui/`: `LargeTitle.tsx`, `SectionHeader.tsx`, `InsetGroup.tsx`, `StatusPill.tsx`, `IllustratedState.tsx`, `AppTile.tsx`
- Modify: `web/src/platform/ui/ScreenContent.tsx`

**Interfaces:**
- Consumes: the theme tokens, `Icon`, `Mascot`, `AppIcon` (Task 1), `Accent`, and `rowMotion`/`fast`.
- Produces:
  - `LargeTitle({ children })`. It is an `<h1>` in `text-display-small` (34/41/700), with a 16px horizontal margin and 8px top/bottom. It is the first item of every tab and detail screen, as Android's `LargeTitle` is.
  - `SectionHeader({ children })`. It is an `<h2>` heading in `text-title-medium`, with 20px horizontal margin, 20px top and 8px bottom. This is Android's `StoreSectionTitle` and `SectionHeader` geometry.
  - `InsetGroup({ children, className? })` is a rounded `bg-card` group with 16px horizontal margin and `overflow-hidden`. Its children are `InsetRow`s, separated by hairlines that are indented to the row text. Separators are drawn by `InsetRow` itself through a `separator` prop.
  - `InsetRow(props)`:
    ```ts
    {
      title: ReactNode;
      subtitle?: ReactNode;
      leading?: ReactNode;
      trailing?: ReactNode;
      chevron?: boolean;
      tone?: "default" | "red" | "tint";
      onClick?: () => void;
      label?: string;
      separator?: boolean;
      indent?: number;
      disabled?: boolean;
    }
    ```
    - It is at least 48px tall.
    - With `onClick` it is a `<button>`; without it, a `<div>`.
    - `separator` draws a hairline at the top, starting `indent` px from the left (default 16).
  - `StatusPill({ text, tone })`, where `tone` is `"neutral" | "positive" | "attention"`:
    - `neutral` is `bg-gray-fill text-label`.
    - `positive` is `bg-tint-soft text-tint`.
    - `attention` is `bg-red-soft text-red`.
    - Use the token names that exist in `globals.css`. Check them with `rg -n "tint-soft|red-soft|gray" web/src/app/globals.css`.
    - It uses `text-label-small`, a single line with `whitespace-nowrap` and an ellipsis.
  - `PremiumPill()` is `StatusPill({ text: t("store_badge_premium"), tone: "positive" })`.
  - `IllustratedState({ pose, title, body?, action? })`, where `action` is `{ label: string; onClick: () => void }`. It shows a centred `Mascot` (size 120), the title in `text-title-large` as a heading, the body in `text-body-medium text-label2`, and a filled pill button.
  - `AppTile({ icon, accent, size })`. It is a squircle (`rounded-[22%]`) filled with `var(--color-accent-<accent>)`.
    - A glyph is drawn white at 60% of the tile.
    - An emoji is drawn at `size*0.5` as text.
    - It is decorative (`aria-hidden`).
  - `ScreenContent` gains `title?: string` and `inlineError?: boolean` (default `true`).
    - With `title`, the Loading and Error states render `LargeTitle` above the skeleton or the Oops block, as Android's titled `ScreenContent` does. Data does not render it, because the screen draws its own title as its first list item.
    - With `inlineError={false}`, Data never renders the inline error row. Screens that show `data.error` as a snackbar pass this.

**Source of truth:**
- `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/` for each component of the same name.
- `app/.../PremiumPill.kt`.

- [ ] **Step 1: Build the components.** Match the geometry listed above. Use only theme tokens and the allowed gap steps.
- [ ] **Step 2: Visual check.**
  - Add a scratch route `web/src/app/scratch/page.tsx` that renders:
    - every primitive;
    - an `InsetGroup` of three rows with a chevron, a red row and a tint row;
    - all three pill tones;
    - an `IllustratedState`;
    - `AppTile`s for a glyph and an emoji in two accents;
    - a titled `ScreenContent` in loading and error.
  - Check it in the Browser pane at 375×812, light and dark.
  - Save screenshots to `.superpowers/screens/web-pwa/p2-t2-*.png`.
  - **Delete the scratch route.**
- [ ] **Step 3: Run the gates and commit.**

```bash
git add web/src/platform/ui/LargeTitle.tsx web/src/platform/ui/SectionHeader.tsx web/src/platform/ui/InsetGroup.tsx web/src/platform/ui/StatusPill.tsx web/src/platform/ui/IllustratedState.tsx web/src/platform/ui/AppTile.tsx web/src/platform/ui/ScreenContent.tsx
git commit -m "feat(web): large title, inset groups, pills, illustrated state, app tile; titled ScreenContent"
```

---

### Task 3: Interaction primitives — snackbar, dialogs, switch, pull to refresh

**Files:**
- Create in `web/src/platform/ui/`: `Snackbar.tsx`, `Dialog.tsx`, `Switch.tsx`, `PullToRefresh.tsx`, `pull.ts`
- Test: `web/src/platform/ui/pull.test.ts`

**Interfaces:**
- Produces:
  - **`Snackbar.tsx`**: `SnackbarProvider({ children })`, `SnackbarHost({ className? })` and `useSnackbar()`.
    - `useSnackbar()` returns `{ show(s: { text: string; action?: { label: string; onClick: () => void }; long?: boolean }): void; dismiss(): void }`.
    - Port of `SuperinMessageSnackbar`:
      - **One at a time.** A new `show` replaces the current one.
      - **Durations.** 4 s, or 10 s when `long` (Material's Long) or when there is an action.
      - **Live region.** The text is a polite live region.
      - **Animation.** In and out with a fade plus an 8px rise (`fast`).
      - **Shape.** The host is a frosted pill (`bg-frosted backdrop-blur-xl`, `rounded-full`).
    - `SnackbarHost` renders the current snackbar. The shell positions it above the tab bar.
  - **`Dialog.tsx`**: two components built on the native `<dialog>`, using `showModal()` and `close()` from an effect on `open`.
    - `ConfirmDialog(props)`:
      ```ts
      {
        open: boolean;
        title: string;
        body?: string;
        confirmLabel: string;
        cancelLabel: string;
        destructive?: boolean;
        busy?: boolean;
        onConfirm(): void;
        onCancel(): void;
      }
      ```
      - While `busy`, both buttons are disabled, the confirm button shows a 16px spinner beside its label, and Escape and backdrop clicks are ignored.
      - Otherwise Escape and a backdrop click call `onCancel`.
      - `destructive` colours the confirm button `text-red`.
    - `ChoiceDialog<T extends string>(props)`:
      ```ts
      {
        open: boolean;
        title: string;
        options: { value: T; label: string }[];
        selected: T;
        cancelLabel: string;
        onSelect(v: T): void;
        onCancel(): void;
      }
      ```
      - The options form a `role="radiogroup"` of radio rows.
      - Tapping an option calls `onSelect`. The caller closes the dialog, then applies the choice only if it differs from the current one.
    - Both fade and scale in from 0.96 with `motion` inside the dialog, and style the `::backdrop` with a translucent scrim.
  - **`Switch.tsx`**: `Switch({ checked, onChange, label, disabled? })`. It is a `role="switch"` button with `aria-checked`, a 51×31 iOS-style track, and a thumb that slides with the `medium` spring.
  - **`pull.ts`**, the pure pull math:
    ```ts
    export const PULL_THRESHOLD = 72;
    export function pullOffset(deltaY: number): number;  // rubber-band: 0 for deltaY ≤ 0, else min(deltaY * 0.5, 120)
    export function pullTriggers(deltaY: number): boolean;  // pullOffset(deltaY) >= PULL_THRESHOLD
    ```
  - **`PullToRefresh.tsx`**: `PullToRefresh({ refreshing, onRefresh, children, className? })`. It wraps a scroll container.
    - When the container is scrolled to the top and the touch moves down, the content is translated by `pullOffset`.
    - Releasing past the threshold calls `onRefresh`.
    - A spinner shows while `refreshing`.
    - The content springs back (`medium`).
    - Mouse and desktop do nothing. Android's `SuperinRefreshBox` is the reference.

- [ ] **Step 1: Write the failing test** `web/src/platform/ui/pull.test.ts`:

```ts
import { expect, test } from "vitest";
import { PULL_THRESHOLD, pullOffset, pullTriggers } from "./pull";

test("a pull up or at rest moves nothing", () => {
  expect(pullOffset(0)).toBe(0);
  expect(pullOffset(-30)).toBe(0);
});

test("the pull is rubber-banded and capped", () => {
  expect(pullOffset(100)).toBe(50);
  expect(pullOffset(1000)).toBe(120);
});

test("only a pull past the threshold refreshes", () => {
  expect(pullTriggers(PULL_THRESHOLD * 2 - 2)).toBe(false);
  expect(pullTriggers(PULL_THRESHOLD * 2)).toBe(true);
});
```

- [ ] **Step 2: Run it and see it fail, then implement `pull.ts` and the components.** Run `cd web && npx vitest run src/platform/ui/pull.test.ts`. It should fail, then pass.
- [ ] **Step 3: Visual check.**
  - Use a scratch route to show:
    - a snackbar with and without an action, replacing one with another;
    - a confirm dialog, busy and idle;
    - a choice dialog;
    - a switch toggling;
    - a pull-to-refresh list (use touch emulation in the pane at 375×812).
  - Check light and dark.
  - Save screenshots to `p2-t3-*.png`.
  - Delete the scratch route.
- [ ] **Step 4: Run the gates and commit.**

```bash
git add web/src/platform/ui/Snackbar.tsx web/src/platform/ui/Dialog.tsx web/src/platform/ui/Switch.tsx web/src/platform/ui/PullToRefresh.tsx web/src/platform/ui/pull.ts web/src/platform/ui/pull.test.ts
git commit -m "feat(web): snackbar, native dialogs, switch and pull to refresh"
```

---

### Task 4: Store and notification-preference controllers (`StoreViewModel.kt`, `NotificationsViewModel.kt` ports)

**Files:**
- Create in `web/src/shell/store/`: `storeApi.ts`, `storeLogic.ts`, `StoreController.ts`, `NotificationsController.ts`
- Test: `storeLogic.test.ts`, `StoreController.test.ts` and `NotificationsController.test.ts`, all in `web/src/shell/store/`

**Interfaces:**
- Consumes: `Http` and `must` (Plan 1), `ApiError` and `toUserMessage`, `ScreenState`, `failing`, `refreshing` and `errorShown` (Task 1).
- Produces, in `storeApi.ts`:
  - `type StoreAppOut = components["schemas"]["StoreAppOut"]`
  - `interface StoreApi { listApps(): Promise<StoreAppOut[]>; install(appId: string): Promise<void>; uninstall(appId: string): Promise<void> }`
  - `createStoreApi(http): StoreApi`. The endpoints are:
    - `GET /v1/store/apps`
    - `POST /v1/store/apps/{app_id}/install`
    - `DELETE /v1/store/apps/{app_id}/install`
    Use the path parameter names from `api.d.ts`.
  - `interface NotificationApi { prefs(): Promise<NotificationPrefsOut>; setPref(appId: string, enabled: boolean): Promise<void> }`
  - `createNotificationApi(http)`. The endpoints are `GET /v1/notifications/prefs` and `PUT /v1/notifications/prefs/{app_id}` with body `{ enabled }`.
- Produces, in `storeLogic.ts`:
  - `type StoreContent = { apps: StoreAppOut[]; pending: ReadonlySet<string> }`
  - `installedApps(c)`: every installed row, locked ones included.
  - `entitledApps(state: ScreenState<StoreContent>): StoreAppOut[] | null`: the installed rows with `entitled`, and null off data.
  - `catalogueApps(state): StoreAppOut[]`: every row, and `[]` off data.
  - `pendingOf(state): ReadonlySet<string>`: empty off data.
  - `type StoreAction = "install" | "open" | "upgrade"`
  - `storeAction(app, bundled: boolean): StoreAction | null`:
    - not bundled gives `null`;
    - installed and entitled gives `"open"`;
    - installed otherwise gives `"upgrade"`;
    - else `"install"`.
  - `type AppStatus = "active" | "notificationsOff" | "premiumEnded"`
  - `appStatus(app, notificationsEnabled: boolean | undefined, osAllowed: boolean): AppStatus`, which follows `AppStatus.kt` in order.
- Produces, in `StoreController.ts`:
  - `class StoreController { constructor(api: StoreApi, entitlementRejected: (fn: () => void) => () => void) }`. Pass `http.onEntitlementRejected`.
  - Methods:
    - `getState(): ScreenState<StoreContent>`, which returns the *published* snapshot with `pending` merged and premium rows following the plan.
    - `subscribe(fn)`
    - `entitledAppIds(): ReadonlySet<string> | null`
    - `refresh()`
    - `refreshIfUnloaded()`
    - `premiumChanged(active: boolean | null)`
    - `install(appId)`
    - `uninstall(appId)`
    - `errorShown()`
    - `signOut()`
  - One-shot events, each returning an unsubscribe: `onOpenBilling(fn: (appId: string) => void)`, `onInstalled(fn: (appId: string) => void)` and `onPlanStale(fn: () => void)`.
  - `useStoreState(c): ScreenState<StoreContent>`, through `useSyncExternalStore`. `getState` must return a stable object between writes.
- Produces, in `NotificationsController.ts`:
  - `class NotificationsController { constructor(api: NotificationApi) }`
  - Methods: `getState(): Readonly<Record<string, boolean>>`, `subscribe`, `refreshIfUnloaded()`, `refresh()`, `setEnabled(appId, enabled)` and `signOut()`.
  - `useNotificationPrefs(c)`.

**Source of truth:**
- `app/src/main/kotlin/com/superin/app/store/StoreViewModel.kt`. Port it **line for line**, including the `Snapshot` holder.
  - `published()` merges `pending`. When `premium` is known, it sets `entitled = premium` on every row that is both premium and installed.
  - `refresh()` supersedes any load in flight. The web has no cancellation, so each load carries a load id, and only the newest may write.
  - `refresh()` also fires plan-stale.
  - `refreshIfUnloaded()` reads the holder, and loads unless it holds data.
  - Each app has its own pending guard.
  - A success applies the flip without re-reading. If a refresh is in flight, `refresh()` is called again. An install emits `installed` and plan-stale.
  - `premium_required` clears pending and emits open-billing, with no error.
  - Any other failure gives `failing(message)`.
  - `signOut()` aborts all work, like `ChatController`'s single `AbortController` scope: every write after an `await` checks the scope. It then resets to loading.
  - An entitlement rejection calls `refresh()`, and the subscription survives `signOut`.
- `app/src/main/kotlin/com/superin/app/store/NotificationsViewModel.kt`, also line for line.
  - The update is optimistic, with a per-app guard.
  - A failure reverts to the previous value, or deletes the key.
  - A load failure is silent.
  - It loads once.
- `app/.../StoreAction.kt` and `store/AppStatus.kt` for the pure functions.

- [ ] **Step 1: Write the failing tests.**
  - `storeLogic.test.ts` ports, by name:
    - every test in `app/src/test/kotlin/com/superin/app/StoreActionTest.kt` (4 tests);
    - every test in `store/AppStatusTest.kt` (6 tests);
    - every test in `store/InstalledAppsTest.kt` (5 tests).
  - `StoreController.test.ts` ports every test in `app/src/test/kotlin/com/superin/app/store/StoreViewModelTest.kt` by name. There are 38, from "refresh loads catalog from real json response" to "an install asks for the plan to be re-read". Ignore the stale copy under `.claude/worktrees/`.
    - Drive them with a fake `StoreApi` whose calls return deferred promises the test resolves, as `ChatController.test.ts` does.
    - The tests about Kotlin dispatchers or `stateIn` coherence collapse to "no published snapshot ever pairs a catalogue with a stale pending set". Assert on every snapshot recorded through `subscribe`.
  - `NotificationsController.test.ts` ports the 4 tests in `store/NotificationsViewModelTest.kt`.
- [ ] **Step 2: Run them and see them fail.** Run `cd web && npx vitest run src/shell/store`. Expected: FAIL.
- [ ] **Step 3: Implement** `storeApi.ts`, `storeLogic.ts`, `StoreController.ts` and `NotificationsController.ts`.
- [ ] **Step 4: Run the tests, then the gates.** Everything must be green.
- [ ] **Step 5: Commit.**

```bash
git add web/src/shell/store/storeApi.ts web/src/shell/store/storeLogic.ts web/src/shell/store/storeLogic.test.ts web/src/shell/store/StoreController.ts web/src/shell/store/StoreController.test.ts web/src/shell/store/NotificationsController.ts web/src/shell/store/NotificationsController.test.ts
git commit -m "feat(web): store and notification-preference controllers ported from their ViewModels"
```

---

### Task 5: Activity and entitlement controllers, services wiring

**Files:**
- Create: `web/src/shell/activity/activityApi.ts`, `ActivityController.ts` and `activityPresentation.ts`, all in `web/src/shell/activity/`
- Create: `web/src/shell/billing/billingApi.ts` and `EntitlementController.ts`, in `web/src/shell/billing/`
- Modify: `web/src/shell/services.ts`
- Test: `web/src/shell/activity/ActivityController.test.ts`, `web/src/shell/activity/activityPresentation.test.ts`, `web/src/shell/billing/EntitlementController.test.ts`, `web/src/shell/services.test.ts` (extend)

**Interfaces:**
- Consumes: `Http`, `ScreenState` helpers, `routeForCard` (`shell/cardRouting.ts`), `serverTimeMillis`, `StoreController` and `NotificationsController` (Task 4), and `ChatController` (Plan 1).
- Produces, in `activityApi.ts`:
  - `type ActivityOut = components["schemas"]["ActivityOut"]`
  - `interface ActivityApi { activity(cursor?: string | null): Promise<ActivityPage> }`, calling `GET /v1/activity`.
- Produces, in `ActivityController.ts`:
  - `type ActivityContent = { items: ActivityOut[]; nextCursor: string | null }`
  - `latestActivity(state): ActivityOut | null`
  - `class ActivityController { constructor(api: ActivityApi) }`, with `getState`, `subscribe`, `refresh()`, `loadMore()`, `errorShown()` and `signOut()`.
  - `useActivityState(c)`
- Produces, in `activityPresentation.ts`:
  - `type ActivityTarget = { kind: "route"; route: string } | { kind: "conversation"; id: string }`
  - `activityTarget(row, entitledAppIds: ReadonlySet<string> | null, bundledAppIds: ReadonlySet<string>): ActivityTarget`
  - `activityDays(rows, timeZone: string): { day: number; rows: ActivityOut[] }[]`, where `day` is `dayNumber(serverTimeMillis(created_at), timeZone)`. **Export** the existing module-private `dayNumber(ms, timeZone)` from `chat/presentation.ts` and reuse it. Do not write a second helper.
- Also in `activityApi.ts`: `type ActivityPage = components["schemas"]["ActivityPage"]`.
- Produces, in `billingApi.ts`: `interface BillingApi { entitlement(): Promise<EntitlementOut> }`, calling `GET /v1/billing/entitlement`.
- Produces, in `EntitlementController.ts`:
  - `class EntitlementController { constructor(api: BillingApi) }`, with `getState(): EntitlementOut | null`, `subscribe`, `refresh()`, `signIn()` and `signOut()`.
  - `useEntitlement(c)`
- Produces, in `services.ts`:
  - `Services` gains `storeApps: StoreController`, `notifications: NotificationsController`, `activity: ActivityController` and `entitlement: EntitlementController`.
  - `onSessionStart(store, fn)` is the false→true twin of `onSessionEnd`. It also fires once at wiring time if the store is already signed in.
  - The wiring, all inside `getServices()`, mirrors `MainActivity`:
    1. `onSessionStart` calls `entitlement.signIn()`.
    2. `onSessionEnd` calls `chat.signOut()`, `storeApps.signOut()`, `notifications.signOut()`, `activity.signOut()` and `entitlement.signOut()`, then `clearIdentity()`.
    3. `storeApps.onPlanStale` calls `entitlement.refresh()`.
    4. On entitlement change, `storeApps.premiumChanged(e?.premium_active ?? null)`, only when the value differs from the last one pushed.
    5. On chat state change, `entitlement.refresh()` when a turn settles (`streaming` true→false) or is refused (`quotaExhausted` false→true), comparing each state with the previous one.
  - The wiring is extracted as `wireServices(parts): () => void` so tests can call it with real controllers over fake APIs.

**Source of truth:**
- `app/.../activity/ActivityViewModel.kt`, line for line:
  - `refresh` supersedes a refresh or load-more in flight, keeps the standing rows (`refreshing`), and on failure calls `failing(reload=true)`.
  - `loadMore` runs only with a cursor and none in flight. It appends, de-duplicated by id, and on failure calls `failing(reload=false)`.
  - `signOut` aborts and resets to loading.
- `app/.../activity/ActivityPresentation.kt`. The only routing input is the card; a missing card, an unbundled app or an unentitled app falls back to the conversation.
- `app/.../billing/BillingViewModel.kt`, only `refreshEntitlement`, `signIn` and `signOut`:
  - one read at a time, and the newest wins;
  - a failed read keeps the last plan, silently;
  - a read in flight at sign-out never lands;
  - a read while signed out does nothing.
- `app/.../MainActivity.kt` lines 150–330 for the wiring.

- [ ] **Step 1: Write the failing tests.**
  - `ActivityController.test.ts` ports the 8 tests in `app/src/test/kotlin/com/superin/app/activity/ActivityViewModelTest.kt` by name.
  - `activityPresentation.test.ts` ports the 3 tests in `ActivityPresentationTest.kt`. Use a zone such as `"Asia/Ho_Chi_Minh"` for the calendar-day test.
  - `EntitlementController.test.ts` ports these tests from `billing/BillingViewModelTest.kt`, by name:
    - "a signed-out account never re-reads the plan"
    - "signing in loads the plan the server reports"
    - "signing out forgets the plan"
    - "a plan read still in flight at sign-out never lands"
    - "a failed plan read keeps the last known plan and shows no error"

    Add "a newer plan read wins over an older one still in flight".
  - In `services.test.ts`, add:
    - `test("every controller resets when the session ends without logout")`
    - `test("the Store asking the server re-reads the plan")`
    - `test("the plan reaching the store moves an installed premium row")`
    - `test("a settled chat turn re-reads the plan once")`
    - `test("a quota refusal re-reads the plan")`
    - `test("signing in loads the plan; a token refresh does not")`

    Build real controllers over fake APIs through `wireServices`.
- [ ] **Step 2: Run them and see them fail.** Run `cd web && npx vitest run src/shell/activity src/shell/billing src/shell/services.test.ts`.
- [ ] **Step 3: Implement**, including `wireServices` and `onSessionStart`. The existing session-end test must stay green.
- [ ] **Step 4: Run the gates, then commit.**

```bash
git add web/src/shell/activity/activityApi.ts web/src/shell/activity/ActivityController.ts web/src/shell/activity/ActivityController.test.ts web/src/shell/activity/activityPresentation.ts web/src/shell/activity/activityPresentation.test.ts web/src/shell/billing/billingApi.ts web/src/shell/billing/EntitlementController.ts web/src/shell/billing/EntitlementController.test.ts web/src/shell/services.ts web/src/shell/services.test.ts
git commit -m "feat(web): activity and entitlement controllers, wired like MainActivity"
```

---

### Task 6: Shell — four tabs, detail routes, detail chrome, snackbar host

**Files:**
- Create: `web/src/shell/navigation.ts`, `web/src/shell/navigation.test.ts`, `web/src/shell/DetailChrome.tsx`
- Modify: `web/src/shell/CapsuleTabBar.tsx`, `web/src/shell/Shell.tsx`

**Interfaces:**
- Consumes: `useRoute`, `navigate` and `back` (`router.ts`), `appIdOfRoute` and `decodeParams` (`routes.ts`), `BUNDLED_BY_ID`, the Task 3 snackbar, the Task 5 services, and `useVisualViewport`.
- Produces, in `navigation.ts`:
  ```ts
  export type Screen =
    | { kind: "tab"; tab: TabRoute }
    | { kind: "detail"; name: "activity" | "billing" }
    | { kind: "plugin"; appId: string; params: Record<string, string> };
  export function screenOf(route: string): Screen;   // unknown route → { kind: "tab", tab: "chat" }
  export const DETAIL_TABS: Readonly<Record<"activity" | "billing", TabRoute | null>>;  // { activity: "apps", billing: null }
  export function litTab(screen: Screen, lastTab: TabRoute): TabRoute;
  ```
  `litTab` works like this:
  - A tab lights itself.
  - A detail lights `DETAIL_TABS[name] ?? lastTab`.
  - A plugin lights `lastTab`. This mirrors `MainActivity`'s back-stack rule: the tab you came from stays lit, and Activity keeps My apps lit.
- Produces, in `CapsuleTabBar.tsx`: `TABS` in this order: chat, store, apps, profile. Store uses `tab_store` with `superin_ic_storefront` and `superin_ic_storefront_filled`. My apps uses `tab_apps` with `superin_ic_apps` and `superin_ic_apps_filled`.
- Produces, in `DetailChrome.tsx`: `DetailChrome({ onBack, onAskSuperin, closeIcon?, children })`. It is a port of `PluginDestinations.kt`'s `DetailChrome`:
  - A 44px frosted Back circle (`superin_ic_chevron_left`, label `superin_cd_back`) sits at the top left, below the top safe area. With `closeIcon` it is `superin_ic_close` with label `billing_cd_close`.
  - An Ask Superin circle (`AgentAvatar` 32, label `cd_ask_superin`) sits at the top right only when `onAskSuperin` is set.
  - The content scrolls under them, padded by the safe area plus 62px.
  - The circles come first in DOM order, so VoiceOver reads them first.
  - A second Back tap during the exit fade is ignored. Use a `leaving` ref.
- In `Shell.tsx`, `SignedIn` is updated as follows:
  - `screen = screenOf(route)`.
  - `lastTab` is kept in state and updated whenever `screen.kind === "tab"`.
  - The tab bar's `selected` is `litTab(screen, lastTab)`.
  - Tab taps call `navigate(tab, { replace: true })`. Details push.
  - The rendered view is a switch on the screen:
    - `chat` renders `ChatRoute`.
    - `profile` renders `ProfileScreen`.
    - `store`, `apps`, `activity` and `billing` render a titled `ScreenContent` placeholder in the loading state (`title = t("store_title" | "apps_title" | "activity_title")`, and for billing, no title). Tasks 7–12 replace each placeholder.
    - A `plugin` screen calls `navigate("store", { replace: true })` from an effect when `screen.appId` is not in `BUNDLED_BY_ID`. That is `MainActivity`'s deep-link rule. Plan 3 renders bundled plugins.
  - The screens cross-fade, keyed on the screen kind plus its name.
  - `SnackbarProvider` wraps `SignedIn`. `SnackbarHost` sits above the tab bar: absolute, `bottom = 62px + 8px + the tab bar's bottom offset`, with a 16px margin.
  - `storeApps.onOpenBilling` calls `navigate("billing")`.
  - On `visibilitychange` to visible, `entitlement.refresh()` is called. This is Android's `reconcile()` on `ON_START`.
  - On mount, `storeApps.refreshIfUnloaded()` is called. This is Android's `LaunchedEffect(Unit)`.

- [ ] **Step 1: Write the failing test** `navigation.test.ts`:

```ts
import { expect, test } from "vitest";
import { litTab, screenOf } from "./navigation";

test("tab routes, details and plugin routes are told apart; anything else is chat", () => {
  expect(screenOf("store")).toEqual({ kind: "tab", tab: "store" });
  expect(screenOf("activity")).toEqual({ kind: "detail", name: "activity" });
  expect(screenOf("billing")).toEqual({ kind: "detail", name: "billing" });
  expect(screenOf("apps/todo")).toEqual({ kind: "plugin", appId: "todo", params: {} });
  expect(screenOf("nowhere")).toEqual({ kind: "tab", tab: "chat" });
});

test("Activity keeps the My apps tab selected", () => {
  expect(litTab({ kind: "detail", name: "activity" }, "chat")).toBe("apps");
});

test("billing and a plugin keep the tab they were opened from", () => {
  expect(litTab({ kind: "detail", name: "billing" }, "profile")).toBe("profile");
  expect(litTab({ kind: "plugin", appId: "todo", params: {} }, "store")).toBe("store");
});

test("a tab lights itself", () => {
  expect(litTab({ kind: "tab", tab: "profile" }, "chat")).toBe("profile");
});
```

  Also add one case with params: `screenOf("apps/todo?params=" + encodeParams({ id: "t1" }))` gives `params` equal to `{ id: "t1" }`.
- [ ] **Step 2: Run it and see it fail, then implement** `navigation.ts`, `DetailChrome.tsx`, the tab list and the `Shell.tsx` changes.
- [ ] **Step 3: Check in the Browser pane** at 375×812:
  - four tabs, with the pill sliding between them;
  - `#/activity` shows the placeholder with a Back circle, My apps lit, and Back returning;
  - `#/billing` shows the Close circle;
  - `#/apps/todo` lands on Store.
  
  The signed-in shell needs a session, so mount `SignedIn`'s pieces on a scratch route with fake services if signing in is not possible. Delete the scratch route afterwards.
- [ ] **Step 4: Run the gates and commit.**

```bash
git add web/src/shell/navigation.ts web/src/shell/navigation.test.ts web/src/shell/DetailChrome.tsx web/src/shell/CapsuleTabBar.tsx web/src/shell/Shell.tsx
git commit -m "feat(web): four tabs, detail routes with their chrome, shell snackbar"
```

---

### Shell wiring for Tasks 7–15 (stated once)

`Shell.tsx` (`SignedIn`) passes these to every Route that takes them:
- `onOpenApp(id)` → `navigate(routeOf(id))`
- `onPrompt(text, sendNow)` → `navigate("chat", { replace: true }); services.chat.requestPrompt(text, sendNow)`
- `onSheetShown(id | null)` → `setSheetFor(id)`. This is Shell state, which Task 15's install banner reads.
- `onOpenActivity` → `navigate("activity")`
- `onBrowseStore` → `navigate("store", { replace: true })`
- `StoreRoute` props: `{ store: services.storeApps, notifications: services.notifications, onOpenApp, onPrompt, onSheetShown }`
- `AppsRoute` props: `{ store: services.storeApps, notifications: services.notifications, activity: services.activity, onOpenApp, onOpenActivity, onBrowseStore, onPrompt, onSheetShown }`

---

### Task 7: Store tab

**Files:**
- Create in `web/src/shell/store/`: `StoreScreen.tsx`, `StoreAppRow.tsx`, `StoreFeatured.tsx`, `StoreActionButton.tsx`, `search.ts`, `storeView.ts`
- Test: `web/src/shell/store/search.test.ts`, `web/src/shell/store/storeView.test.ts`
- Modify: `web/src/shell/Shell.tsx`. The store placeholder becomes `StoreRoute`.

**Interfaces:**
- Consumes: Task 4 (`StoreController`, `storeAction`, `StoreContent`), Task 1 (`appIconOf`, `accentOf`, `appNameOf`), and Tasks 2–3 (primitives, snackbar, pull to refresh).
- Produces:
  - `search.ts`:
    - `foldForSearch(text)`: lowercase, then NFD, strip combining marks, and map `đ` to `d`.
    - `matchesQuery(query, ...fields: (string | null | undefined)[])`: the query is trimmed and folded. A blank query matches everything. Otherwise a field matches when it is non-null and its folded form contains the query.
  - `storeView.ts`, holding the Store tab's pure decisions:
    - `featuredApp(apps, bundled)`: the first app that is `!installed` and bundled.
    - `visibleStoreApps(apps, segment: "all" | "installed", query, bundled, t)`:
      1. The segment filter runs first.
      2. Then the query matches the name (`appNameOf`), plus the description only when the app is bundled.
    - `storeEmptyText(segment, query, visibleCount, totalCount): string | null`. It returns a key or null:
      - `store_search_empty` when the query is non-blank and nothing matched;
      - `store_installed_empty` on Installed when nothing is installed and the query is blank;
      - else null.
  - `StoreRoute({ store, notifications, onOpenApp, onPrompt, onSheetShown })` and the pure `StoreScreen(props)`.
  - `StoreActionButton({ action, busy, onAction, variant: "gray" | "tint" | "featured" })`.

**Source of truth:**
- `app/.../store/StoreScreen.kt`, `StoreAppRow.kt`, `StoreFeatured.kt` and `app/.../StoreAction.kt`. They are summarised here; every rule applies.
- **Layout:**
  - Floating search circle at the top right, outside `ScreenContent`.
  - `LargeTitle` "Store" (`store_title`).
  - While searching, a capsule search field (`store_search` placeholder, 16px text) with a polite live count from `plural("store_search_results", n)`. The count shows only when the query is non-blank and something matches.
  - A two-segment control: `store_filter_all` and `store_filter_installed`.
  - The Featured card, only when:
    - the segment is All;
    - search is closed;
    - `featuredApp` is not null.
  - `SectionHeader` `store_all_apps`, on All with search closed.
  - The empty text.
  - The rows, as one inset group.
- **Row:**
  - A 52px `AppTile`.
  - The name, plus `PremiumPill` when the app is premium. The pill wraps under the name when they do not fit.
  - A description of at most 2 lines: `t(entry.descriptionKey)`, or `store_needs_update` when the app is not bundled.
  - A gray capsule `StoreActionButton` only when `storeAction` is non-null.
  - A bundled row is a button labelled `apps_action_details` that opens the detail sheet (Task 8). A not-bundled row is inert, with no button.
- **Featured:**
  - An Iris card with white text.
  - The eyebrow `store_featured`, shown uppercased but read in its original case.
  - The name, the description, and a 78px white squircle holding the glyph in Iris.
  - The first prompt as a chip, formatted as `t("store_prompt_quoted", t(prompt.textKey))` on white at 12% (a token or `bg-white/12`).
  - A featured capsule: white with Iris text, keeping those colours while busy.
  - The card's tap opens details. The capsule installs.
- **Actions:**
  - `open` calls `onOpenApp(id)`. Every other action calls `store.install(id)`, so Upgrade is an install too and `premium_required` opens billing.
- **Search:**
  - The open state, query and segment are Screen state, not controller state.
  - Opening search focuses the field once, and only when data is present.
  - Closing it, with its own close circle, clears the query. The iOS PWA has no back button, so Android's "system back closes search" is not ported. Do not push history entries for search.
- **Errors and refresh:**
  - Pull to refresh calls `store.refresh()`.
  - A data error is a snackbar, with `superin_action_retry` only when `reloadFailed`. Then `store.errorShown()` is called. The snackbar is suppressed while a detail sheet is open (Task 8).
  - `ScreenContent` is called with `title={t("store_title")}` and `inlineError={false}`.
- **The install pop (`InstallMoment.kt`) moves to Plan 3.** Nothing is installable while `BUNDLED` is empty, so it could never fire here. Tiles are plain `AppTile`s.
- **Mount:** `notifications.refreshIfUnloaded()`.

- [ ] **Step 1: Write the failing tests.**
  - `search.test.ts` ports `store/StoreSearchTest.kt`, 2 tests by name.
  - `storeView.test.ts` ports these tests as pure-function tests. Keep the full Kotlin titles, even where the tail names a Compose detail that the pure test does not assert.
    - From `FeaturedCardTest.kt`:
      - "the first catalogue app this build bundles and the user has not installed is featured"
      - "nothing left to install features nothing"
    - From `StoreScreenTest.kt`:
      - "Featured skips an installed app"
      - "the segmented control filters to installed apps, and each segment is a Tab"
      - "typing filters by name ignoring case, and the count is announced"
      - "a word from the description matches too"
      - "no match says so, inside the current segment"
      - "Installed with nothing installed says so, politely"
      - "an app this build does not bundle cannot be installed" (that is, `storeAction` returns null)
- [ ] **Step 2: Run them and see them fail, then implement** the pure files and then the components.
- [ ] **Step 3: Visual check.**
  - Use a scratch route with a fixture catalogue, plus a fixture `Bundled` holding two entries with prompts, descriptions, abilities and data use.
  - Check, at 375×812 in light and dark:
    - All and Installed;
    - Featured;
    - search open, both with and without results;
    - a busy row;
    - a premium row with a long name;
    - an unbundled row.
  - Also check the real `StoreRoute` against the live server, with every row unbundled, if a session is available.
  - Save screenshots as `p2-t7-*.png`, then delete the scratch route.
- [ ] **Step 4: Run the gates and commit.**

```bash
git add web/src/shell/store/StoreScreen.tsx web/src/shell/store/StoreAppRow.tsx web/src/shell/store/StoreFeatured.tsx web/src/shell/store/StoreActionButton.tsx web/src/shell/store/search.ts web/src/shell/store/search.test.ts web/src/shell/store/storeView.ts web/src/shell/store/storeView.test.ts web/src/shell/Shell.tsx
git commit -m "feat(web): Store tab with search and the featured app"
```

---

### Task 8: App detail sheet and uninstall confirm

**Files:**
- Create: `web/src/shell/store/AppDetailSheet.tsx`, `web/src/shell/store/UninstallConfirm.tsx`, `web/src/shell/store/detail.ts`, `web/src/shell/store/detail.test.ts`, `web/src/platform/notificationPermission.ts`
- Modify: `web/src/shell/store/StoreScreen.tsx`. It opens the sheet, keeps the sheet's error inline, and suppresses the snackbar while the sheet is open.

**Interfaces:**
- Produces:
  - `shownDetail(detailsFor: string | null, apps, bundled): string | null`. It returns the id only when the id is both in the catalogue and bundled.
  - `notificationSwitchOn(pref: boolean | undefined, osAllowed: boolean): boolean`, which is `(pref ?? true) && osAllowed`.
  - `AppDetailSheetHost(props)` and `AppDetailSheet(props)`, the ports of `AppDetailSheet.kt` and `AppDetailSheetHost.kt`.
  - `UninstallConfirm({ open, appName, onConfirm, onCancel })`, built on `ConfirmDialog`:
    - title `t("apps_uninstall_title", appName)`;
    - body `apps_uninstall_body`;
    - confirm `action_uninstall`, destructive;
    - cancel `action_cancel`.
- `osNotificationsAllowed()` lives in `web/src/platform/notificationPermission.ts`. It returns `typeof Notification !== "undefined" && Notification.permission === "granted"`. Plan 4 extends this file.

**Source of truth:** `app/.../store/AppDetailSheet.kt`, `AppDetailSheetHost.kt` and `UninstallConfirmDialog.kt`.
- **Hero:**
  - A 72px `AppTile`.
  - The name in `text-headline-medium`, plus `PremiumPill`.
  - The description.
  - A primary `StoreActionButton` using the tint variant.
- **Inline error.** It shows when the host passes the error, with no retry.
- **Sections:**
  - `store_detail_abilities`: an inset group with a check icon on every row.
  - `store_detail_prompts`: a wrapping flow of tonal pill buttons. These are **all** prompts, quoted with `store_prompt_quoted`, and each one calls `onPrompt(text, sendNow)`.
  - `store_detail_data`: an inset group of rows.
- **Installed only:**
  - The notification row (`apps_proactive_notifications` plus a `Switch` showing `notificationSwitchOn`). It shows only when the prefs map has the app. A tap calls `onToggleNotifications(!on)`.
  - The Remove row (`action_uninstall`, red), which opens `UninstallConfirm`.
- **Leaving the sheet:**
  - Open, a prompt, and a confirmed Remove close the sheet through `SheetClose`. The effect runs in `onClosed`, after the slide.
  - A `leaving` ref makes a second tap a no-op.
  - Install and Upgrade do not close the sheet.
- **Host:**
  - `onSheetShown(id | null)`.
  - Closing calls `store.errorShown()`, unless the app is pending or the error is a failed reload.
  - The screen's snackbar is suppressed while the sheet is open.
  - The error goes to the sheet only when `!reloadFailed`.

- [ ] **Step 1: Write the failing test** `detail.test.ts`:
  - `shownDetail` returns null when the id is unknown, missing from the catalogue, or not bundled, and returns the id otherwise.
  - `notificationSwitchOn` covers these cases:
    - "notifications on but OS permission denied reads off, and one tap asks to enable"
    - an unknown pref with the OS on reads on
    - an off pref reads off
- [ ] **Step 2: Implement.** Then port the behaviour of every test in `AppDetailSheetTest.kt` (10 tests) and the three sheet tests in `StoreScreenTest.kt`. Do this as a checklist in the report, each item showing where the code handles it. They are DOM behaviours, so there are no vitest tests for them.
- [ ] **Step 3: Visual check.** Use a scratch route at 375×812, light and dark. Cover an uninstalled app, an installed app with the switch, an error shown inline, the confirm dialog, and a prompt tap closing the sheet. Delete the scratch route afterwards.
- [ ] **Step 4: Run the gates and commit.**

```bash
git add web/src/shell/store/AppDetailSheet.tsx web/src/shell/store/UninstallConfirm.tsx web/src/shell/store/detail.ts web/src/shell/store/detail.test.ts web/src/shell/store/StoreScreen.tsx web/src/platform/notificationPermission.ts
git commit -m "feat(web): app detail sheet with abilities, prompts, data use, notifications and remove"
```

---

### Task 9: Activity screen

**Files:**
- Create: `web/src/shell/activity/ActivityScreen.tsx`, `web/src/shell/activity/ActivityRow.tsx`
- Modify: `web/src/shell/chat/presentation.ts`. Add `doneStepText(tool, bundled, apps, t)`, a port of `AppViews.kt`'s `doneStepText` over the existing `stepLabel`, with the catalogue ids and names joined.
- Modify: `web/src/shell/chat/presentation.test.ts`. Add one test: "a step reads its plugin's label, then the app's name, then the raw tool". This uses catalogue names.
- Modify: `web/src/shell/Shell.tsx`. The activity placeholder becomes `ActivityRoute` inside `DetailChrome` without Ask. Its `onOpen` handles both targets:
  - `route` calls `navigate(route)`.
  - `conversation` calls `navigate("chat", { replace: true })` then `services.chat.loadConversation(id)`.

**Source of truth:** `app/.../activity/ActivityScreen.kt` and `ActivityRow.kt`.
- `ActivityRoute` calls `activity.refresh()` on every visit. `timeZone` and `today` are read once per visit.
- **Screen:** `ScreenContent` with `title={t("activity_title")}` and `inlineError={false}`, inside `PullToRefresh`. In data, in order:
  1. `LargeTitle`.
  2. When the log is empty, `IllustratedState` with pose `rest`, `activity_empty_title` and `activity_empty_body`.
  3. For each day:
     - A `SectionHeader`. It reads `chat_history_today` when `day === dayNumber(now, timeZone)`, `chat_history_yesterday` when `day` is one less, otherwise a weekday with the date (`Intl.DateTimeFormat(locale, { weekday: "long", day: "numeric", month: "long" })`).
     - One `InsetGroup` of rows.
  4. When `nextCursor` is set, a "Load more" row (`superin_action_load_more`).
- **Row:**
  - A 40px `AppTile`.
  - The headline is `doneStepText`.
  - The supporting line is `card.title`, when there is a card.
  - The trailing time of day is `Intl.DateTimeFormat(locale, { timeStyle: "short" })`.
  - The whole row is a button.
- **Errors:** a snackbar, with Retry only when `reloadFailed`, then `activity.errorShown()`.
- Rows and headers use `rowMotion`.

- [ ] **Step 1: Write the failing `doneStepText` test, then implement it.**
- [ ] **Step 2: Build the screen.** Port the behaviour of the 14 `ActivityScreenTest.kt` tests and the Activity tests in `ShellNavigationTest.kt` as a checklist in the report.
- [ ] **Step 3: Visual check.** Use a scratch route with fixture rows across two days, the empty log, and load-more, in light and dark. Delete the scratch route afterwards.
- [ ] **Step 4: Run the gates and commit.**

```bash
git add web/src/shell/activity/ActivityScreen.tsx web/src/shell/activity/ActivityRow.tsx web/src/shell/chat/presentation.ts web/src/shell/chat/presentation.test.ts web/src/shell/Shell.tsx
git commit -m "feat(web): Activity, a day-grouped log that opens the app or the conversation"
```

---

### Task 10: My apps tab

**Files:**
- Create: `web/src/shell/store/AppsScreen.tsx`, `web/src/shell/store/appsLayout.ts`, `web/src/shell/store/appsLayout.test.ts`
- Modify: `web/src/shell/Shell.tsx`. The apps placeholder becomes `AppsRoute`.

**Interfaces:**
- Produces:
  - `tileColumns(widthPx: number): number`, which is `max(2, floor((width - 32 + 12) / (148 + 12)))`.
  - `gridRows<T>(items: T[], columns: number): (T | "add")[][]`. It chunks `items` followed by one trailing `"add"` cell into rows of `columns`.
  - `installedCardTap(app, bundled: boolean): "open" | "upgrade" | null`:
    - `null` when the app is not bundled;
    - `"open"` when the app is entitled;
    - otherwise `"upgrade"`.
  - `suggestedApps(apps, bundled)`: the rows that are `!installed` and bundled, in catalogue order.
  - `AppsRoute(props)`, a pure `AppsScreen(props)`, and `AppMenuSheet`.

**Source of truth:** `app/.../store/AppsScreen.kt`.
- **Header:**
  - A floating "+" circle (`apps_action_browse_store`) opens the Store tab.
  - `LargeTitle` `apps_title`.
- **Empty:** `IllustratedState` with pose `present`, `apps_empty_title`, `apps_empty_body`, and a button "Browse the Store". It shows no strip and no Add-more tile. It still sits in a scroll container, so the pull works.
- **With apps:**
  1. The recent-activity row, when `latestActivity` is set. It is a 32px tile, `apps_recent_activity` over the card title or `doneStepText`, and a chevron. It opens `activity`.
  2. The grid, from `gridRows(installedApps(content), tileColumns(width))`:
     - Measure the width with a `ResizeObserver`.
     - Use a 12px gap and equal-height rows.
     - An incomplete last row keeps its tile widths.
  3. `SectionHeader` `apps_suggested` and `StoreAppRow`s for `suggestedApps`. This section is hidden when there are none.
- **Card:**
  - A raised card, at least 148px tall, with 16px padding.
  - A 48px `AppTile`.
  - A 30px gray "…" circle in a 48px target, labelled `t("cd_app_options", name)`. It opens `AppMenuSheet` and never the app.
  - The name, at most 2 lines.
  - The status line, only when the app is bundled:
    - `premiumEnded` is an attention pill, `apps_status_premium_ended`.
    - `active` is an 8px green dot plus `apps_status_active`.
    - `notificationsOff` is a `superin_ic_notifications_off` 14px icon plus `apps_status_notifications_off`.
  - An unbundled app shows `store_needs_update` instead.
  - The tap follows `installedCardTap`. A `null` tap makes the card inert. `"open"` calls `onOpenApp(id)`. `"upgrade"` calls `store.install(id)`. The card is disabled while busy, and its `aria-label` is `action_open` or `action_upgrade`.
- **Add-more tile:**
  - A dashed outline (1.5px, the `outline` token, large radius).
  - A 40px `tint-soft` circle with `superin_ic_add`.
  - The label `apps_add_more`.
  - One button, at least 48px tall. It opens the Store.
- **Menu (`AppMenuSheet`, a `Sheet`):**
  - "Details" (`apps_action_details`), only when bundled. It opens the detail sheet from Task 8.
  - "Proactive notifications" with a `Switch`, only when the prefs have the app. It shows `notificationSwitchOn` and toggles to `!on`.
  - "Remove" (`action_uninstall`), in red with `superin_ic_delete`. It opens `UninstallConfirm`, and confirming calls `store.uninstall(id)` once.
- **Route:**
  - Calls `notifications.refreshIfUnloaded()` once.
  - Calls `activity.refresh()` on every entry.
  - Pull to refresh calls both `store.refresh()` and `activity.refresh()`.
  - Snackbar errors: Retry only when the reload failed. A failed uninstall gets no retry, and the grid stays.

- [ ] **Step 1: Write the failing tests** in `appsLayout.test.ts`:
  - Port the `tileColumns` test as "two tile columns on any phone, more when wide". Use widths 360 → 2, 600 → 3, 1000 → 6.
  - `gridRows` with 3 items and 2 columns gives `[[a,b],[c,"add"]]`. With 0 items it gives `[["add"]]`, but the screen never renders the grid when empty.
  - `installedCardTap`: "tapping a bundled app opens it", "tapping a lapsed premium card goes to the paywall and never opens the app", "an installed app this build does not bundle is inert and says so".
  - `suggestedApps`: "an app not yet installed is suggested, and its Install installs it", "nothing to suggest shows no Suggested group".
- [ ] **Step 2: Implement.** Port the behaviour of every `AppsScreenTest.kt` test as a checklist in the report.
- [ ] **Step 3: Visual check.** Use a scratch route at 375×812, light and dark. Cover:
  - the empty state;
  - 3 apps with the add tile;
  - the activity strip;
  - every status;
  - the menu sheet with the switch;
  - the confirm dialog;
  - suggested rows;
  - unbundled cards.

  Delete the scratch route afterwards.
- [ ] **Step 4: Run the gates and commit.**

```bash
git add web/src/shell/store/AppsScreen.tsx web/src/shell/store/appsLayout.ts web/src/shell/store/appsLayout.test.ts web/src/shell/Shell.tsx
git commit -m "feat(web): My apps grid with status, options sheet, suggestions and recent activity"
```

---

### Task 11: Profile — plan, allowance, settings, legal, delete account

**Files:**
- Create: `web/src/shell/profile/ProfileController.ts` and `ProfileController.test.ts`, `web/src/shell/profile/language.ts` and `language.test.ts`, `web/src/shell/billing/plan.ts` and `plan.test.ts`
- Rewrite: `web/src/shell/profile/ProfileScreen.tsx`. It becomes `ProfileRoute` plus a pure `ProfileScreen`.
- Modify: `web/src/shell/Shell.tsx`. The root `Shell()` translator reads the stored language, `ProfileRoute` is mounted, and `onUpgrade` and `onManage` are wired.
- Modify: `web/next.config.ts`. Add `env: { NEXT_PUBLIC_APP_VERSION: <package.json version> }`, read with `import pkg from "./package.json"` or `readFileSync`.
- Modify: `web/src/shell/services.ts`. Add `profile: ProfileController` and reset it on session end.

**Interfaces:**
- **`language.ts`:**
  - `type Language = "" | "en" | "vi"`, where `""` follows the system.
  - `loadLanguage(): Language` and `saveLanguage(l)`, stored in localStorage under `superin.language` and wrapped in try/catch.
  - `localesFor(l: Language, system: readonly string[]): readonly string[]`, which returns `l ? [l] : system`.
  - The root `Shell()` builds the translator from `pickLocale(localesFor(language, navigator.languages))`, keeps `language` in state, and passes a setter down. A change re-renders in place, with no reload.
- **`plan.ts`**, the port of `app/.../Plan.kt`:
  - `activeUntilText(premiumUntil, t, locale): string | null`. It returns `t("billing_active_until", formatted)` with `Intl.DateTimeFormat(locale, { dateStyle: "medium", timeStyle: "short" })`, or null when the stamp does not parse.
  - `countText(n, locale)` uses `Intl.NumberFormat(locale)`.
  - `allowanceFraction(used, limit)` is `clamp(used / max(limit, 1), 0, 1)`.
  - `resetLine(resetAt, t, locale): string | null`. It returns `t("profile_messages_reset", time, date)`, where time is `timeStyle: "short"` and date is `{ day: "numeric", month: "short" }`. The arguments go in that order: `%1$s` is the time and `%2$s` the date. It returns null when the stamp does not parse.
  - `MANAGE_SUBSCRIPTION_URL = "https://play.google.com/store/account/subscriptions?sku=premium_monthly&package=com.superin.app"`
  - `legalUrl(page: "privacy" | "terms", t): string` is `` `${process.env.NEXT_PUBLIC_API_BASE_URL}/legal/${page}#${t("legal_lang")}` ``.
- **`ProfileController`**, the port of `ProfileViewModel.kt` without identity, since identity stays a prop from `loadIdentity`:
  - `constructor(deleteAccount: () => Promise<void>)`, which takes `services.auth.deleteAccount`.
  - State is `{ deleting: boolean; deleteError: UserMessage | null }`.
  - Methods: `deleteAccount()`, `clearDeleteError()`, `signOut()`, `getState`, `subscribe`, plus a `useProfileState` hook.
  - Rules:
    - `deleteAccount` is a no-op while already deleting.
    - It sets `deleting: true` and clears the error.
    - On failure it sets `deleting: false` and `deleteError: toUserMessage(e)`.
    - On success `deleting` stays true, and the session-end edge takes over.

**Source of truth:** `app/.../ProfileScreen.kt` and `ProfileViewModel.kt`. The render order is:
1. `LargeTitle` `profile_title`.
2. The identity block:
   - With a name or email: a 48px `tint-soft` circle holding the initials (the first letter of up to two words of the name, else the email's first letter). It is decorative.
   - Then the name, or the email when there is no name.
   - Then the email as a second line, when it differs from the name.
   - With neither: `superin_ic_account_circle` plus `profile_signed_in`.
3. `SectionHeader` `profile_plan_title`, then an inset group:
   - The plan line cross-fades when the plan arrives:
     - free is `profile_plan_free`;
     - premium is `t("profile_plan_detail", t("store_badge_premium"), activeUntilText)`, or just the badge when the date is null.
   - When the entitlement is known, it animates in with:
     - `profile_messages_used(countText(used), countText(limit))`;
     - a bar whose width is the fraction, animated;
     - the reset line, or no line when it is null.
   - A separator, then one tint chevron row:
     - `billing_manage`, which opens `MANAGE_SUBSCRIPTION_URL` in a new tab, when premium;
     - otherwise `profile_upgrade`, which calls `navigate("billing")`.
4. `SectionHeader` `profile_section_settings`, then two chevron rows that show the current value:
   - `settings_appearance` opens a `ChoiceDialog` with System, Light and Dark.
   - `settings_language` opens a `ChoiceDialog` with `settings_language_system`, `_en` and `_vi`.
   - Close first, then apply only a changed choice.
   - The "notifications off" row comes in Plan 4.
5. `SectionHeader` `profile_section_privacy`, then `settings_privacy` and `settings_terms`, opening `legalUrl` in a new tab.
6. A red group with a top gap of 24px:
   - `settings_sign_out` signs out directly, with no confirmation.
   - `settings_delete_account` opens a `ConfirmDialog`: title `settings_delete_account`, body `settings_delete_account_warning`, confirm `settings_delete_account_confirm` (destructive, with `busy` set to `deleting`), cancel `action_cancel`.
   - The dialog stays open while deleting.
   - Confirming calls `clearDeleteError()` then `deleteAccount()`.
   - When `deleteError` arrives, the dialog closes and a snackbar shows the error. When that snackbar goes, `clearDeleteError()` is called.
7. The footer `t("profile_version", NEXT_PUBLIC_APP_VERSION)`, centred.

- [ ] **Step 1: Write the failing tests.**
  - `language.test.ts`: `localesFor("", ["vi-VN"])` gives `["vi-VN"]`, `localesFor("en", ["vi-VN"])` gives `["en"]`, and an unknown stored value loads as `""`.
  - `plan.test.ts`:
    - "a reset stamp that does not parse drops only its own line": `resetLine("bad")` is null, and `activeUntilText(null)` is null.
    - "the numbers are grouped the app language's way": `countText(2000, "en")` is `"2,000"` and `countText(2000, "vi")` is `"2.000"`.
    - "the Vietnamese reset line says lúc once": use the vi translator from `makeTranslator("vi")` and check that the result contains `lúc` exactly once.
    - `allowanceFraction(3000, 2000)` is 1, and `allowanceFraction(5, 0)` is 1.
  - `ProfileController.test.ts`:
    - "a delete in flight cannot be tapped again"
    - "a failed delete is reported"
    - "the delete error is cleared once its snackbar goes"
    - "a failed delete can be tried again"
    - "signing out resets"
- [ ] **Step 2: Implement.** Port the behaviour of every `ProfileScreenTest.kt` test as a checklist in the report. Two exceptions, each noted with a reason:
  - The notifications-off rows, which move to Plan 4.
  - "an open language dialog survives recreation". The web has no recreation.
- [ ] **Step 3: Visual check.** Use a scratch route with free and premium entitlements, the unknown plan, both dialogs, the delete dialog busy, and Vietnamese. Delete the scratch route afterwards.
- [ ] **Step 4: Run the gates and commit.**

```bash
git add web/src/shell/profile/ProfileScreen.tsx web/src/shell/profile/ProfileController.ts web/src/shell/profile/ProfileController.test.ts web/src/shell/profile/language.ts web/src/shell/profile/language.test.ts web/src/shell/billing/plan.ts web/src/shell/billing/plan.test.ts web/src/shell/Shell.tsx web/src/shell/services.ts web/next.config.ts
git commit -m "feat(web): full Profile with plan, allowance, language, legal and account deletion"
```

---

### Task 12: Billing status screen

**Files:**
- Create: `web/src/shell/billing/BillingScreen.tsx`
- Modify: `web/src/shell/Shell.tsx`. The billing placeholder becomes `BillingRoute` inside `DetailChrome` with `closeIcon` and no Ask.

**Source of truth:** `app/.../billing/BillingScreen.kt`, the `Active` and `Unavailable` views only (see the Global Constraints deviation).
- `BillingRoute` reads `useEntitlement(services.entitlement)` and calls `entitlement.refresh()` on mount.
- **`premium_active`, the Active view:**
  - `Mascot` with pose `happy`, size 96.
  - `PremiumPill`.
  - `billing_active_title`.
  - `activeUntilText`, when it is not null.
  - An outlined pill button, `billing_manage`, which opens `MANAGE_SUBSCRIPTION_URL` in a new tab.
- **Otherwise, including an unknown plan, the Unavailable view:**
  - The Oops mascot.
  - `billing_unavailable`.
  - "Try again" (`superin_action_retry`), which calls `entitlement.refresh()`.
- The two views cross-fade (`AnimatePresence mode="wait"`, `fast`) and are centred.

- [ ] **Step 1: Implement**, then check both views on a scratch route in light and dark. Delete the scratch route afterwards.
- [ ] **Step 2: Run the gates and commit.**

```bash
git add web/src/shell/billing/BillingScreen.tsx web/src/shell/Shell.tsx
git commit -m "feat(web): status-only billing screen"
```

---

### Task 13: First-apps gate

**Files:**
- Create: `web/src/shell/store/firstApps.ts` and `firstApps.test.ts`, `web/src/shell/store/FirstAppsScreen.tsx`
- Modify: `web/src/shell/Shell.tsx`. `boot()` reports `freshSignIn: true` when it consumed a Google redirect and signed in. `Gates` keeps `offerFirstApps` in state, initialised from it, and shows the gate before `SignedIn` while that is true.

**Interfaces:**
- `firstAppsDefaults(apps, bundledIds: ReadonlySet<string>): Set<string>`. It returns the ids that are bundled, in `{"todo","reminders"}`, and `selectable`.
- `selectable(app)`, which is `!app.premium || app.entitled`.
- `firstAppsHandOver(state: ScreenState<StoreContent>, offerCount: number, started: boolean): boolean`. It returns true when not started and any of these holds:
  - the state is error;
  - something is already installed;
  - the offer is empty.
- `FirstAppsGate({ store, onDone })` and a pure `FirstAppsScreen(props)`.

**Source of truth:** `app/.../store/FirstAppsScreen.kt` and `MainActivity.kt` lines 218–247.
- The gate calls `store.refreshIfUnloaded()`.
- The offer is the catalogue rows that are bundled.
- The selection is `picked ?? defaults`.
- A spinner shows while there is no content or while the gate is handing over.
- **Start:** set `started`, install each picked id, then call `onDone()`. The notification ask is Plan 4.
- **Skip:** call `onDone()`.
- **Screen:**
  - A 96px `present` mascot.
  - `first_apps_title` as a heading.
  - `first_apps_body`.
  - One inset group of checkbox rows, each at least 72px tall with `role="checkbox"`:
    - a 48px tile, the name with `PremiumPill`, the description, and a 24px check slot that fades and scales the check in;
    - a locked row is dimmed to 38%, except for its pill.
  - A full-width "Start" button, disabled when nothing is selected.
  - A text "Skip" button.
  - All of this in a centred column of at most 600px, inside the safe area.
- With an empty `BUNDLED`, `firstAppsHandOver` is true at once, so the gate passes straight through until Plan 3. That is the intended behaviour.

- [ ] **Step 1: Write the failing tests.** Port them from `app/src/test/kotlin/com/superin/app/store/FirstAppsScreenTest.kt`, which holds both the logic tests and the screen tests:
  - These logic tests:
    - "todo and reminders are preselected, a premium notes is not"
    - "an app the build does not bundle is not preselected"
    - "a premium todo is excluded"
    - "a premium app is selectable only when entitled"
  - "only a false-to-true edge is a fresh sign-in" does not port. On the web a fresh sign-in means boot consumed a redirect. Say so in the report.
  - These hand-over tests, as `firstAppsHandOver` cases:
    - "an account with something installed goes straight on"
    - "a failed catalogue goes straight on"
    - "a catalogue listing nothing the build bundles goes straight on"
- [ ] **Step 2: Implement.** Check the screen on a scratch route with a fixture bundled set, then delete the scratch route.
- [ ] **Step 3: Run the gates and commit.**

```bash
git add web/src/shell/store/firstApps.ts web/src/shell/store/firstApps.test.ts web/src/shell/store/FirstAppsScreen.tsx web/src/shell/Shell.tsx
git commit -m "feat(web): first-apps gate after a fresh sign-in"
```

---

### Task 14: Chat with the catalogue, part 1 — logic, empty state, apps sheet, status names

**Files:**
- Modify: `web/src/shell/chat/presentation.ts` and `presentation.test.ts`
- Create: `web/src/shell/chat/ChatAppsSheet.tsx`
- Modify: `web/src/shell/chat/ChatEmptyState.tsx`, `ChatScreen.tsx`, `ChatToolTrace.tsx`
- Modify: `web/src/shell/Shell.tsx`. Pass the catalogue props to `ChatRoute`.

**Interfaces:**
- `presentation.ts` gains, as ports of `ChatPresentation.kt`:
  - `type Suggestion = { appId: string | null; textKey: string; sendNow: boolean }`.
  - `CROSS_APP_PROMPTS: AppPrompt[]`, which is `[{ textKey: "chat_prompt_plan_day", sendNow: true }, { textKey: "chat_prompt_week", sendNow: true }]`.
  - `suggestions(installed: AppEntry[], dayOfYear: number, crossApp = CROSS_APP_PROMPTS): Suggestion[]`.
  - `installedEntries(entitledAppIds: ReadonlySet<string> | null, bundled: Bundled, apps: StoreAppOut[]): AppEntry[] | null`.
  - `installableEntries(bundled, apps): StoreAppOut[]`, at most 2.
  - `dayOfYear(now: number, timeZone: string): number`.
  - The existing `stepLabel`, `usingText` and `nameOf` callers now receive the catalogue: ids from `apps` and names from `StoreAppOut.name`.
- `ChatRoute` gains these props:
  ```ts
  {
    storeState: ScreenState<StoreContent>;
    entitledAppIds: ReadonlySet<string> | null;
    entitlement: EntitlementOut | null;
    onInstall(appId: string): void;
    onBrowseStore(): void;
    onUpgrade(): void;
  }
  ```
  They are passed through to `ChatScreen` as `apps`, `pendingInstalls`, `installed` (from `installedEntries`), `entitlement`, `onInstall`, `onBrowseStore` and `onUpgrade`. `Shell` wires:
  - `onInstall` to `storeApps.install`;
  - `onBrowseStore` to `navigate("store", { replace: true })`;
  - `onUpgrade` to `navigate("billing")`.
- `ChatAppsSheet({ open, installed, bundled, apps, streaming, onPrompt, onBrowseStore, onClose })`.

**Source of truth:** `app/.../chat/ChatPresentation.kt`, `ChatEmptyState.kt`, `ChatAppsSheet.kt`, and the apps parts of `ChatChrome.kt` and `ChatScreen.kt`.
- **Empty state:**
  - The mascot is `present` when `installed` is a real empty list, otherwise `listen`.
  - Below it, the greeting and the prompt line.
  - When `installed !== null`:
    - Suggestion cards in rows of two at equal height, each at least 88px tall. A card shows a 28px `AgentAvatar` for a cross-app prompt or a 28px `AppTile`, plus the text clamped to 3 lines. A tap calls `onPrompt`.
    - The `chat_can_also` section with up to two installable rows. Each row has a 40px tile, the name with its pill, the description, and an "Install" tonal button, or a 24px spinner labelled `cd_installing` while pending.
- **`onPrompt` (Screen):**
  - `sendNow` sends unless a turn is streaming.
  - Otherwise it fills the draft only when the draft is blank, and focuses the composer.
- **Status pill:**
  - Enabled only when `installed !== null`. A tap opens the apps sheet. Its label is `cd_open_apps`.
  - `usingText` names catalogue apps.
- **Composer:** a floating "+" circle (`cd_open_apps`, `superin_ic_add`) left of the field. It is enabled only when not streaming and `installed !== null`, and it opens the apps sheet.
- **Apps sheet:**
  - When `installed` is empty, an `IllustratedState` with `present`, `chat_apps_empty_title`, `chat_apps_empty_body` and a `chat_browse_store` button.
  - Otherwise:
    - The title `chat_apps_sheet_title`.
    - One inset group with, per app, a 40px tile, its name, and the first two prompts as unquoted tonal chips. A chip is disabled when `streaming && sendNow`.
    - A "Browse Store" row with `superin_ic_storefront`.
  - Every action closes the sheet first, then acts in `onClosed`.
- **Tool trace:** `APP_IDS` and the names come from the bundled set plus the catalogue.

- [ ] **Step 1: Write the failing tests.** Port the 4 remaining `ChatPresentationTest.kt` tests:
  - "one installed app gets no cross-app prompt"
  - "two installed apps lead with a cross-app prompt, rotated by day"
  - "each app's prompt rotates by day, and the list never passes four"
  - "installed entries are the entitled bundled apps in catalogue order, unknown while the catalogue is"
  - "installable apps are bundled, not installed, catalogue order, at most two"

  Use fixture `AppEntry`s.
- [ ] **Step 2: Implement.** Port the behaviour of the matching `ChatScreenTest.kt` tests as a report checklist:
  - the greeting tests;
  - the prompt fill and send tests;
  - "Superin can also…";
  - "an unanswered catalogue is not read as no apps";
  - every apps-sheet test;
  - the pill tests.
- [ ] **Step 3: Visual check.** Use a scratch route with a fixture bundled set and catalogue, covering:
  - the empty state with 0, 1 and 3 installed apps;
  - an unknown catalogue;
  - the apps sheet, empty and full;
  - streaming with disabled chips.

  Check in light and dark, then delete the scratch route.
- [ ] **Step 4: Run the gates and commit.**

```bash
git add web/src/shell/chat/presentation.ts web/src/shell/chat/presentation.test.ts web/src/shell/chat/ChatAppsSheet.tsx web/src/shell/chat/ChatEmptyState.tsx web/src/shell/chat/ChatScreen.tsx web/src/shell/chat/ChatToolTrace.tsx web/src/shell/Shell.tsx
git commit -m "feat(web): chat suggestions, installable apps and the apps sheet"
```

---

### Task 15: Chat with the catalogue, part 2 — suggestion cards, plan rows, card routing, install banner

**Files:**
- Create: `web/src/shell/chat/ChatSuggestionCard.tsx`
- Modify: `web/src/shell/chat/presentation.ts` and its test file, adding `shownSuggestions` and `retryTexts`
- Modify: `web/src/shell/chat/ChatBubble.tsx`, `ChatScreen.tsx`
- Modify: `web/src/shell/Shell.tsx`, for the install banner

**Interfaces:**
- `shownSuggestions(message: ChatMessage, bundled, apps, dismissed: ReadonlySet<string>): StoreAppOut[]`. It keeps a suggested id only when it is in the catalogue, bundled, and not dismissed.
- `retryTexts(messages: ChatMessage[]): Record<string, string>`. For each assistant message with suggestions, keyed by its `displayKey`, it holds the last user message before it.
- `AppSuggestionCard({ app, entry, installing, onInstall, onNotNow, onTryAgain })`.

**Source of truth:** `app/.../chat/ChatSuggestionCard.kt`, the suggestion and quota parts of `ChatBubble.kt`, `ChatScreen.kt` and `ChatChrome.kt`, and `MainActivity.kt`'s install banner.
- **Suggestion card:** the header shows the app tile and name. The body depends on whether the app is ready:
  - `storeAction(app, true) === "open"`, the ready state: `chat_suggest_installed`, plus `chat_suggest_try_again` (tonal) when there is something to retry.
  - Otherwise: `chat_suggest_question`, plus `PremiumPill` when the app is premium and not entitled, the description, and the buttons `chat_suggest_not_now` (text) and `action_install` (filled, at least 88px wide, with a spinner while installing).
- **Transcript filter:** a message counts when it has text, cards, steps, or at least one shown suggestion.
- **Card routing:** `routeForCard(card, entitledAppIds, bundledIds)` now receives the real `entitledAppIds`.
- **Quota card:** when the plan is exhausted it shows `chat_quota_apps_still_work` and chips for the installed apps. Each chip opens `routeOf(appId)`. It also shows an end-aligned `action_upgrade` text button unless the user is premium; the button calls `onUpgrade`.
- **Low-allowance row:** `chat_quota_low` (plural). It uses the same rule as `ChatScreen.kt`'s `remainingIfLow`; port it.
- **Install banner:** `Shell` subscribes to `storeApps.onInstalled`.
  - It skips when the app is not bundled, when the app has no prompt, when the Chat tab is lit, or when that app's detail sheet is open.
  - Otherwise it shows a long snackbar: `t("store_installed_banner", name, t(prompt.textKey))` with the action `store_installed_try`.
  - The action calls `navigate("chat", { replace: true })` then `chat.requestPrompt(text, sendNow)`.
  - Switching to Chat dismisses a showing banner.

- [ ] **Step 1: Write the failing tests** for `shownSuggestions` and `retryTexts`, ported from these `ChatScreenTest.kt` tests:
  - "a suggestion-only turn for an app this build does not bundle draws no row at all"
  - "waving off a suggestion-only turn removes its whole row"
  - "once the suggested app is installed, try again re-sends the message before it"

  Also port the `remainingIfLow` rule tests, if `ChatScreenTest.kt` or `ChatPresentationTest.kt` has them.
- [ ] **Step 2: Implement.** Port the behaviour of the 5 `ChatSuggestionCardTest.kt` tests, the quota tests ("an exhausted plan keeps the installed apps one tap away", "an exhausted plan with no installed apps shows no apps line"), and the banner rules, as a report checklist.
- [ ] **Step 3: Visual check** with a scratch route: a suggestion asking, installing and installed; an exhausted plan with apps; the low-allowance row; the banner. Delete the scratch route afterwards.
- [ ] **Step 4: Run the gates and commit.**

```bash
git add web/src/shell/chat/ChatSuggestionCard.tsx web/src/shell/chat/presentation.ts web/src/shell/chat/presentation.test.ts web/src/shell/chat/ChatBubble.tsx web/src/shell/chat/ChatScreen.tsx web/src/shell/Shell.tsx
git commit -m "feat(web): app suggestions in replies, plan rows, entitled card routing, install banner"
```

---

### Task 16: Isolation lint for `web/src/apps/`

**Files:**
- Modify: `tools/lint/check_isolation.py`, `tools/lint/test_check_isolation.py`

**Interfaces:**
- `check_web_sources(web_src: Path) -> list[str]`, called from `main()` as `check_web_sources(Path("web/src"))`.
- **Rules**, applied to `*.ts` and `*.tsx` files with comments blanked. Specifiers are extracted by regex from `import … from "x"`, `import "x"`, `export … from "x"`, `import("x")` and `require("x")`.
  1. A file under `web/src/apps/<id>/` may import:
     - `@/platform/**`;
     - `@/generated/**`;
     - its own folder, as `@/apps/<id>/**` or a relative path that resolves inside `apps/<id>/`;
     - bare package names.
  2. That same file may not import `@/shell/**`, `@/app/**`, another plugin, or a relative path that resolves outside its own folder and outside `platform`/`generated`.
  3. A file under `web/src/platform/` may not import `@/shell/**` or `@/apps/**`, and may not import a relative path that resolves into either.
- Compare on path-component boundaries, so `apps/todo` never matches `apps/todo2`.
- A missing `web/src/apps` or `web/src/platform` is clean.
- Messages are in Vietnamese, in the style of the file's existing messages.
- Extend the module docstring's accepted-gaps list with dynamic specifiers and tsconfig path tricks.

- [ ] **Step 1: Write the failing tests** in `tools/lint/test_check_isolation.py`. Use `_write(tmp_path, "web/src/apps/todo/x.ts", …)`:
  - `test_web_plugin_importing_platform_generated_and_packages_passes`
  - `test_web_plugin_importing_shell_is_caught`
  - `test_web_plugin_relative_escape_into_shell_is_caught`
  - `test_web_plugin_importing_another_plugin_is_caught`
  - `test_web_plugin_prefix_collision_is_cross_app` (`todo` importing `@/apps/todo2/x`)
  - `test_web_plugin_own_folder_relative_import_passes`
  - `test_web_import_mention_in_comment_is_not_a_violation`
  - `test_web_dynamic_import_and_reexport_are_checked`
  - `test_web_platform_importing_shell_or_apps_is_caught`
  - `test_web_missing_dirs_are_clean`
- [ ] **Step 2: Run them and see them fail.** Run `uv run pytest tools/lint/test_check_isolation.py -v`. Expected: the new tests fail.
- [ ] **Step 3: Implement** `check_web_sources` and call it from `main()`.
- [ ] **Step 4: Check the real tree.** Run `uv run pytest tools -v && uv run python tools/lint/check_isolation.py`. Expected: all pass, and the real tree is clean. Platform no longer imports `BUNDLED` (Task 1).
- [ ] **Step 5: Commit.**

```bash
git add tools/lint/check_isolation.py tools/lint/test_check_isolation.py
git commit -m "lint: isolate web plugins from the shell and each other, and platform from both"
```

---

### Task 17: Full gate, deploy, iPhone checklist

- [ ] **Step 1: Run the full local gate** from AGENTS.md, plus web:

```bash
uv run pytest -v && uv run python tools/lint/check_isolation.py && uv run python tools/lint/check_composable_strings.py
cd web && npm ci && npm run typecheck && npm run lint && npm test && npm run build
```

  pytest needs a private MongoDB. See the memory note on the local gate environment.

- [ ] **Step 2: Merge the feature branch into master and push.** This follows the owner's standing authorization for this effort. Vercel then deploys.
- [ ] **Step 3: Verify CI and the deploy.**
  - Run `gh run list --branch master --limit 1` with account `linhgrr`. The `backend`, `android` and `web` jobs should all be green.
  - The Vercel deployment should be Ready.
  - Confirm that `https://superin-web.vercel.app` serves the new build.
- [ ] **Step 4: Write the iPhone checklist for the owner.** These are the items only the device can confirm:
  - the four tabs and the tab pill;
  - Store search with the Vietnamese keyboard;
  - pull to refresh on Store, My apps and Activity;
  - the My apps options sheet and the remove dialog;
  - the Profile dialogs and language switch;
  - account deletion, which the owner should **not** run on the real account;
  - Activity rows opening a conversation;
  - the billing status screen;
  - the snackbars above the tab bar.

  Every unbundled-app state is expected until Plan 3. Warn the owner that **Remove** in the My apps menu is live for every app, as on Android. It uninstalls the real install; the data is kept.
