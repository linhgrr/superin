# Feedback Placement Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Show every message where its cause says it belongs (spec §9 *Feedback*):
- action outcomes and failed reloads become a snackbar;
- modal, card and chat-turn errors stay inline, with an icon instead of an "Error:" prefix;
- "nothing to restore" stops reading as an error.

**Architecture:**
- **SDK.** `:platform-sdk` gains:
  - a `reloadFailed` flag on `ScreenState.Data`;
  - an `errorShown()` transition;
  - one `SuperinMessageSnackbar` effect.
  This follows Google's UI-events guidance: the message lives in state, the UI shows it, then tells the ViewModel it was shown.
- **Screens.** Each screen hosts its own `SnackbarHost`, as Reminders already does. That keeps plugins isolated and lets a screen with a FAB or a composer lift the snackbar above it.
- **Inline errors.** The surfaces that keep inline errors get the new look for free through `SuperinInlineError`.

**Tech Stack:** Kotlin 2.4, Jetpack Compose (BOM 2026.08.00, material3 1.4.0), Robolectric SDK 36, Ktor MockEngine, Python `tools/new_app.py`.

**Spec:** `docs/superpowers/specs/2026-10-03-agent-superapp-redesign-design.md`, §9 *Feedback* (binding) and §9 *Accessibility*.

## Global Constraints

- **Placement (spec §9 Feedback):**
  - action outcome → snackbar, never a *Retry* (the tapped control is still there);
  - failed reload over standing content → snackbar with *Retry*;
  - first load with nothing → full-screen error (`ScreenContent`, unchanged);
  - inside a sheet, dialog or editor, on a chat card, or for a failed chat turn → inline;
  - validation → with its field.
- **Copy:** no message starts with "Error:"/"Lỗi:". An outcome that is not a failure is worded neutrally.
- **Strings:** every user-visible string is a resource in en (`values`) and vi (`values-vi`). Vocabulary: the agent is *Superin*, never "the assistant" / "trợ lý"; never "mini-app".
- **No hardcoded design values:**
  - no raw `Color(0x…)`;
  - no bare gap dp; use `Spacing.*` or a named constant;
  - `LocalContext.current.getString` is banned in composables (lint).
- **Plugin isolation:** `apps/*/ui` depends on `:platform-sdk` only, never `:app`.
- **Accessibility:**
  - snackbars are read by TalkBack through M3's own semantics, so add no extra live region;
  - inline errors keep their polite live region, and the error icon carries the "Error"/"Lỗi" description, so the meaning is never colour-only;
  - targets stay at least 48 dp.
- **Snackbar behaviour:**
  - replace, never queue (`currentSnackbarData?.dismiss()` first);
  - `SnackbarDuration.Long`, explicitly, because M3 defaults an action snackbar to Indefinite;
  - `onShown` runs after the snackbar leaves (dismissed, timed out or acted on);
  - the ViewModel then clears the message.
- **Gates (on this machine):**
  - Set `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"`.
  - Run only the modules you touched, then `./gradlew --stop`.
  - Never run adb, emulator or connected tests.

---

### Task 1: SDK feedback primitives

**Files:**
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenState.kt`
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenChrome.kt` (`SuperinInlineError`, new `SuperinMessageSnackbar`)
- Modify: `platform/android/sdk/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/` (extend the existing ScreenState and ScreenChrome tests; create files only if none exist)

**Interfaces:**
- Produces (Tasks 2 and 3 rely on these exact names):
  - `ScreenState.Data(value, error, refreshing, reloadFailed: Boolean = false)`;
  - `fun <T> ScreenState<T>.failing(message: UserMessage, reload: Boolean = false): ScreenState<T>`;
  - `fun <T> ScreenState<T>.errorShown(): ScreenState<T>`;
  - `@Composable fun SuperinMessageSnackbar(message: UserMessage?, hostState: SnackbarHostState, onShown: () -> Unit, onRetry: (() -> Unit)? = null)`.

- [ ] **Step 1: Write failing tests.**
  - **ScreenState:**
    - `Data.failing(m, reload = true)` keeps the value, sets `error = m`, `refreshing = false` and `reloadFailed = true`;
    - `failing(m)` sets `reloadFailed = false`;
    - `Loading.failing(m, reload = true)` is `Error(m)`;
    - `refreshing()` clears `error` and `reloadFailed`;
    - `errorShown()` on Data clears `error` and `reloadFailed` and keeps `value` and `refreshing`;
    - `errorShown()` on Loading or Error returns the same instance.
  - **`SuperinMessageSnackbar`**, in a `Box` with a `SnackbarHost`:
    - a message shows its text;
    - with `onRetry`, the *Retry* action is shown, and tapping it calls `onRetry` and then `onShown`;
    - without `onRetry`, no action node exists;
    - `onShown` is called once the snackbar is dismissed;
    - a second message replaces the first instead of queueing (the first text no longer exists once the second shows).
  - **`SuperinInlineError`:**
    - renders the message text exactly, with no "Error: " prefix;
    - has a node with content description `superin_cd_error`.
- [ ] **Step 2: Run them and see them fail.**
  `./gradlew :platform-sdk:testDebugUnitTest --tests '*ScreenState*' --tests '*ScreenChrome*'`
- [ ] **Step 3: Implement ScreenState.**
  - Add `reloadFailed` with KDoc: "the error is a failed reload of this content, so *Retry* reloads; false for a failed action, whose own control is still on screen".
  - `failing(message, reload)`: `if (this is Data) copy(error = message, refreshing = false, reloadFailed = reload) else ScreenState.Error(message)`.
  - `refreshing()`: also `reloadFailed = false`.
  - `errorShown()`: `if (this is Data) copy(error = null, reloadFailed = false) else this`. Its KDoc says it is what a screen calls after its snackbar has shown the message.
- [ ] **Step 4: Implement the composables.**

```kotlin
/**
 * Shows [message] once in [hostState]'s snackbar (spec §9 Feedback), then reports it shown.
 * Replace, never queue. Long, explicitly: M3 defaults an action snackbar to Indefinite.
 * [onRetry] non-null only for a failed reload; a failed action keeps its own control.
 */
@Composable
fun SuperinMessageSnackbar(
    message: UserMessage?,
    hostState: SnackbarHostState,
    onShown: () -> Unit,
    onRetry: (() -> Unit)? = null,
) {
    val text = message?.resolve()
    val retryLabel = stringResource(R.string.superin_action_retry)
    val latestOnShown by rememberUpdatedState(onShown)
    val latestOnRetry by rememberUpdatedState(onRetry)
    LaunchedEffect(message) {
        if (text == null) return@LaunchedEffect
        hostState.currentSnackbarData?.dismiss()
        val retry = latestOnRetry
        val result = hostState.showSnackbar(
            message = text,
            actionLabel = retryLabel.takeIf { retry != null },
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) retry?.invoke()
        latestOnShown()
    }
}
```

  `SuperinInlineError` becomes:
  - a `Row` with `semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }`;
  - inside it, `Icon(painterResource(R.drawable.superin_ic_error), contentDescription = stringResource(R.string.superin_cd_error), tint = MaterialTheme.colorScheme.error)`;
  - then a `Spacing.sm` gap;
  - then `Text(message.resolve(), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))`;
  - then the existing optional *Retry* `TextButton`, kept for now; Task 3 removes it once nothing passes it.

  Update its KDoc: it is for the inline surfaces of spec §9 Feedback (sheet, dialog, editor, chat card, failed chat turn), and the icon is the non-colour cue.
- [ ] **Step 5: Add strings.** `superin_cd_error`: en `Error`, vi `Lỗi`. Leave `superin_error_prefix` in place for now; Task 3 deletes it once unused.
- [ ] **Step 6: Run the SDK tests and ktlint.** `./gradlew :platform-sdk:testDebugUnitTest :platform-sdk:ktlintCheck` must be green, and the existing tests still pass.
- [ ] **Step 7: Commit.** `feat(sdk): a message can be shown once as a snackbar and reported shown; inline errors carry the error icon, not an "Error:" prefix`

### Task 2: Shell screens move action and reload feedback to snackbars

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/store/StoreViewModel.kt`, `StoreScreen.kt`, `AppsScreen.kt`, plus the Route composables that wire them (find them from the screens' callers)
- Modify: `app/src/main/kotlin/com/superin/app/activity/ActivityViewModel.kt`, `ActivityScreen.kt`
- Modify: `app/src/main/kotlin/com/superin/app/billing/BillingViewModel.kt`, `BillingScreen.kt`
- Modify: `app/src/main/kotlin/com/superin/app/ProfileScreen.kt` (`ProfileViewModel.clearDeleteError` already exists)
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: the existing `StoreScreenTest`, `AppsScreenTest`, `ActivityScreenTest`, `BillingScreenTest`, `ProfileScreenTest` and the matching ViewModel tests

**Interfaces:**
- Consumes: Task 1's `failing(message, reload)`, `errorShown()`, `Data.reloadFailed` and `SuperinMessageSnackbar`.
- Produces: `StoreViewModel.errorShown()`, `ActivityViewModel.errorShown()`, `BillingViewModel.errorShown()`.

- [ ] **Step 1: Write failing tests**, one behaviour each.
  - **Store:**
    - a failed install shows its message as a snackbar with no *Retry*, and the catalogue stays;
    - a failed catalogue reload over standing content shows a snackbar with *Retry*, which calls refresh;
    - after the snackbar goes, `StoreViewModel.errorShown()` leaves `Data.error == null`, checked in the ViewModel test.
  - **My apps:** a failed uninstall shows a snackbar with no *Retry*.
  - **Activity:**
    - a failed refresh over rows shows a snackbar with *Retry*;
    - a failed load-more shows a snackbar with no *Retry*.
  - **Billing:**
    - restore with nothing found shows `billing_nothing_to_restore` as a snackbar;
    - no "Error"/"Lỗi" text exists anywhere on screen;
    - a failed purchase shows `billing_purchase_failed` as a snackbar;
    - `errorShown()` clears it.
  - **Profile:** a failed delete shows `deleteError` as a snackbar, and `clearDeleteError` is called once it goes.
  - **Throughout:** update any existing assertion that looked for the inline "Error: …" row.
- [ ] **Step 2: Run them and see them fail.**
- [ ] **Step 3: Change the ViewModels.**
  - **`StoreViewModel`:**
    - the catalogue reload's catch uses `failing(message, reload = true)`;
    - a mutation's catch keeps `failing(message)`;
    - add `fun errorShown() { store.update { it.copy(screen = it.screen.errorShown()) } }`.
  - **`ActivityViewModel`:**
    - `refresh()`'s catch uses `failing(..., reload = true)`;
    - `loadMore()`'s catch keeps `failing(...)`;
    - add `errorShown()`.
  - **`BillingViewModel`:** add `fun errorShown() { _uiState.update { it.copy(error = null) } }`.
- [ ] **Step 4: Change the screens.**
  - Each screen keeps `val snackbar = remember { SnackbarHostState() }` and wraps its root in a `Box`, with `SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))` as the Box's last child.
  - It calls `SuperinMessageSnackbar(error, snackbar, onShown = onErrorShown, onRetry = onRefresh.takeIf { reloadFailed })`. Billing and Profile pass no `onRetry`.
  - Thread `onErrorShown` (and `reloadFailed` where needed) through each screen's parameters and its Route.
  - Delete the inline `SuperinInlineError` calls in these five screens, plus the comments that justified their placement.
  - Profile drops its `AnimatedVisibility` delete-error row.
- [ ] **Step 5: Copy.** `billing_nothing_to_restore` becomes en `No purchases found for this Google account.` and vi `Không tìm thấy gói nào đã mua trên tài khoản Google này.` Read the other strings these screens show as snackbars (`billing_unavailable`, `billing_purchase_failed`, the store install/uninstall failures) and reword any that start with "Error" or don't say what to do next. Keep en and vi paired.
- [ ] **Step 6: Run the gates.** `./gradlew :app:testDebugUnitTest :app:ktlintCheck :app:lintDebug` must be green.
- [ ] **Step 7: Commit.** `fix(shell): Store, My apps, Activity, the paywall and Profile report an action's outcome in a snackbar; only a failed reload offers Retry`

### Task 3: Plugins and the new-app template, then retire the inline Retry

**Files:**
- Modify: `apps/todo/ui/src/main/kotlin/TodoViewModel.kt`, `TodoScreen.kt`
- Modify: `apps/reminders/ui/src/main/kotlin/RemindersViewModel.kt`, `RemindersScreen.kt`
- Modify: `apps/notes/ui/src/main/kotlin/NotesViewModel.kt`, `NotesScreen.kt`
- Modify: the plugins' `AppEntry`/Route wiring that passes ViewModel callbacks to these screens
- Modify: `tools/new_app.py` (the screen and ViewModel it stamps), plus its test if one exists under `tools/`
- Modify: `platform/android/sdk/.../ui/ScreenChrome.kt` (remove `SuperinInlineError`'s `onRetry` if no caller remains) and the SDK strings (`superin_error_prefix` removed if unused)
- Test: each plugin's existing Screen and ViewModel tests

**Interfaces:**
- Consumes: everything Task 1 produces.

- [ ] **Step 1: Write failing tests**, per plugin.
  - a failed `refresh()` over standing content shows a snackbar with *Retry*, which calls refresh;
  - a failed action shows a snackbar with no *Retry*: Todo `toggle`, Reminders `delete`, Notes a save from the list (or that plugin's nearest list action);
  - `errorShown()` clears `Data.error`;
  - **Reminders:** the Undo snackbar still works, and an error replaces a showing Undo rather than queueing behind it.
- [ ] **Step 2: Run them and see them fail.**
- [ ] **Step 3: Change the ViewModels.**
  - Each plugin's `launchGuarded` gains `reload: Boolean = false` and passes it to `failing(message, reload)`.
  - `refresh()` passes `reload = true`; every other caller keeps the default.
  - Add `fun errorShown() { _state.update { it.errorShown() } }`.
- [ ] **Step 4: Change the screens.**
  - Replace `SuperinInlineError(it, onRetry = onRefresh)` with `SuperinMessageSnackbar(error, snackbar, onShown = onErrorShown, onRetry = onRefresh.takeIf { reloadFailed })`.
  - **Reminders** reuses its existing `snackbar` host, which already sits above the FAB.
  - **Todo and Notes** each add a host positioned above their bottom composer or FAB, so the snackbar never covers the input. Use a named clearance constant, as Reminders does.
  - Thread `onErrorShown` through each `AppEntry`/Route.
  - Remove the "Error row first" comments that no longer apply.
- [ ] **Step 5: Template.** `tools/new_app.py` stamps the same pattern: `launchGuarded(reload)`, `errorShown()`, and a screen with a `SnackbarHost` plus `SuperinMessageSnackbar`. Run `uv run pytest -q tools` if tools tests exist. Otherwise generate a throwaway app into a temp dir and compile-read it, then delete it.
- [ ] **Step 6: Retire the old APIs.**
  - Grep for `SuperinInlineError(` callers passing `onRetry`. If none remain, remove the parameter and its `TextButton`, and update the KDoc.
  - Spec §9 names `IllustratedState` for the full-screen error, and the copy rule bans an "Error:" lead-in everywhere. So `SuperinErrorRetry` (the full-screen first-load error that `ScreenContent` draws) becomes `IllustratedState(MascotPose.Oops, title = message.resolve(), action = { Button(onClick = onRetry) { Text(stringResource(R.string.superin_action_retry)) } })`, vertically centred in the space it is given, the same way the R7 empty states centre. Update its SDK tests.
  - `superin_error_prefix` is then unused: delete it in en and vi, and fix any test that still expects the prefix.
- [ ] **Step 7: Run the gates.**
  - `./gradlew :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest :app:testDebugUnitTest ktlintCheck lintDebug` must be green.
  - Also run `uv run python tools/lint/check_isolation.py` and `uv run python tools/lint/check_composable_strings.py`.
- [ ] **Step 8: Commit.** `fix(apps): Todo, Reminders and Notes report actions and failed refreshes in a snackbar, and new apps are stamped that way`
