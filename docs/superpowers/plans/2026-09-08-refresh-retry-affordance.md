# Retry Affordance for a Failed Refresh Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** a user whose refresh fails while content is already on screen gets a way to try again — a button that meets WCAG 2.5.1, plus pull-to-refresh where a list can carry it, with the gesture itself proven on a device.

**Architecture:** `ScreenState.Data` gains a defaulted `refreshing` flag and a `refreshing()` transition beside the existing `failing()`, so the two writes that matter — start a reload, fail a reload — stay in one place. `SuperinInlineError` gains an optional `onRetry`, which is the accessible single-pointer recovery. `PullToRefreshBox` wraps the list on Store, Apps and Todo. Two latent concurrency bugs that pull-to-refresh would make reachable are closed *before* the gesture that reaches them is added. Finally the repo gains its first instrumented source set, because a gesture that no test has ever performed is not a tested gesture.

**Tech Stack:** Kotlin 2.4.10, Compose BOM 2026.08.00 (material3 1.4.0), Robolectric 4.16.1, JUnit4, coroutines-test, Ktor `MockEngine`. One new test-only dependency at most (task 7), and only if it is not already on the resolved androidTest classpath.

**Spec:** `docs/superpowers/specs/2026-09-08-refresh-retry-affordance-design.md` — binding, and revised in `464b57b` after an adversarial review overturned three of its first version's decisions. Read it: this plan sequences it and does not re-argue it. Task 7 is not in the spec — it was added on the user's instruction after the spec was approved, and it closes the spec's own risk 5.

## Global Constraints

- Branch is `feat/refresh-retry-affordance`, already created with the spec committed on it. **Never merge or push without the user's explicit consent.**
- Kotlin work routes through the `kta-*` skills (AGENTS.md): `kta-compose-developer` for `@Composable` code, `kta-unit-test` for Kotlin tests, `kta-code-review` for any Kotlin diff.
- No compatibility shims, no aliases, no dead code. A deletion lands in the same commit as its replacement.
- Every test is mutation-verified with a byte-exact restore. Each task names the mutation its test must be killed by; a test that survives its mutation is not done. Cite the JUnit XML path under `<module>/build/test-results/testDebugUnitTest/`, not a reconstructed line number.
- Comments explain why, never what. No literal strings in `Text(`. ktlint `max_line_length = 120`. SDK resources prefixed `superin_`, plugin resources `<app_id>_`.
- Conventional commits, one concern per commit.
- `CancellationException` is always rethrown before the generic `catch`, never turned into either error position.
- `PullToRefreshBox` is **not** `@ExperimentalMaterial3Api` in material3 1.4.0 — do not add an `@OptIn` for it. Both `StoreScreen.kt` and `AppsScreen.kt` already carry an `@OptIn(ExperimentalMaterial3Api::class)` for `TopAppBar`; that one stays.
- **The JVM gate, green per commit:** `./gradlew ktlintCheck :app:assembleDebug testDebugUnitTest lintDebug :app:assembleRelease`, `uv run pytest`, `uv run ruff check` and `ruff format --check`, `uv run python tools/lint/check_isolation.py`, `uv run python tools/lint/check_composable_strings.py`, and codegen drift (`uv run python tools/codegen/generate.py` then `git status --porcelain`).
- **The emulator gate, from task 7 onward:** `./gradlew :app:connectedDebugAndroidTest` green on a booted emulator. This is a **local** gate, not a CI one — see task 7's ruling. Neither `adb` nor `emulator` is on `PATH` in this environment; both live under `C:\Users\Tuan Linh\AppData\Local\Android\Sdk\` (`platform-tools\adb.exe`, `emulator\emulator.exe`). One AVD already exists: `Pixel_4`, target `android-37.1`.

**One correction to the spec's wording, made here rather than silently:** decision 5 says the empty branch "on all three surfaces" gets `verticalScroll`. **Store has no empty branch** — `StoreData` always renders the `LazyColumn` at `StoreScreen.kt:134`, verified. So the `verticalScroll` change applies to **Apps and Todo only**, and no Store empty state is to be invented. Everything else in decision 5 stands.

## File Structure

**Modified**

| File | What changes |
|---|---|
| `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenState.kt` | `Data.refreshing`; `failing()` clears it; new `refreshing()` |
| `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenChrome.kt` | `SuperinInlineError` gains `onRetry` |
| `platform/android/sdk/src/test/kotlin/.../ui/ScreenStateTest.kt` | the transitions, JVM |
| `platform/android/sdk/src/test/kotlin/.../ui/ScreenChromeTest.kt` | the action's presence, absence and click |
| `app/src/main/kotlin/com/superin/app/StoreViewModel.kt` | `loadCatalog`'s epoch guard, `refreshing()` in `refresh()` |
| `app/src/main/kotlin/com/superin/app/ui/StoreScreen.kt` | `onRetry` on the inline error; `PullToRefreshBox` around the `LazyColumn` |
| `app/src/main/kotlin/com/superin/app/ui/AppsScreen.kt` | same, plus one `PullToRefreshBox` per branch and `verticalScroll` on the empty one |
| `app/src/main/kotlin/com/superin/app/ui/ChatScreen.kt` | one call site's positional `Modifier` becomes named; no behaviour change |
| `app/src/test/kotlin/com/superin/app/StoreViewModelTest.kt` | the load-job orderings |
| `app/src/test/kotlin/com/superin/app/ui/{StoreScreenTest,AppsScreenTest}.kt` | the indicator, the failed-refresh case |
| `app/build.gradle.kts` | task 7: `testInstrumentationRunner`, the `sharedTest` srcDir, `androidTestImplementation` |
| `gradle/libs.versions.toml` | task 7, **only if** the runner is not already on the resolved androidTest classpath |
| `apps/todo/ui/src/main/kotlin/TodoViewModel.kt` | the cursor-chain guard; `refreshing()` in `refresh()` |
| `apps/todo/ui/src/main/kotlin/TodoScreen.kt` | `onRetry`; `PullToRefreshBox` + inner `Column`; `verticalScroll` on the empty branch |
| `apps/todo/ui/src/test/kotlin/{TodoViewModelTest,TodoScreenTest}.kt` | the guard, the indicator |
| `tools/new_app.py` | the template inherits the screen shape and the cursor guard |

**Moved (task 7)**

| From | To |
|---|---|
| `app/src/test/kotlin/com/superin/app/TestPlatformHttp.kt` | `app/src/sharedTest/kotlin/com/superin/app/TestPlatformHttp.kt` |

One file, compiled into both the `test` and `androidTest` source sets by an explicit `srcDir` in each — not copied. Kotlin `internal` is per-compilation, and `androidTest` is not a friend of `test`, so a shared directory is the only way an instrumented test reaches `platformHttp(...)` without a second copy of it.

**Created (task 7)**

| File | Responsibility |
|---|---|
| `app/src/androidTest/kotlin/com/superin/app/PullToRefreshGestureTest.kt` | the platform fact: which children dispatch the pull and which swallow it |
| `app/src/androidTest/kotlin/com/superin/app/ui/RefreshGestureTest.kt` | the three real screens, swiped, asserted at the network boundary |

Task order is a dependency order. Tasks 3 and 5 deliberately land their concurrency fixes *before* tasks 4 and 6 add the gesture that makes those races reachable — so a reviewer can reject the fix without having shipped the trigger.

---

### Task 1: The flag and the two transitions

**The defect.** Nothing in `ScreenState` can say "a reload is in flight over content that still stands". A screen therefore cannot draw a refresh indicator without inventing its own parallel flow, which is the shape the readiness sub-project collapsed.

**Why this shape.** Spec decisions 1-3. The flag is a defaulted parameter on `Data`, so every existing construction compiles unchanged; a fourth `Refreshing<T>` branch would silently stop matching every `is Data` / `as? Data` site in the repo. `failing()` clears the flag because a `copy` that preserved it would leave the indicator spinning for the rest of the session — the worst bug this work can introduce. `refreshing()` also clears `error`, matching what `StoreViewModel.mutate` already does for its own spinner (`StoreViewModel.kt:155-158`): a stale failure under a live indicator reads as though the retry had already failed again.

**Files:**
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenState.kt`
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScreenStateTest.kt`

**Interfaces:**
- Consumes: nothing.
- Produces: `ScreenState.Data<T>(value: T, error: UserMessage? = null, refreshing: Boolean = false)`; `fun <T> ScreenState<T>.failing(message: UserMessage): ScreenState<T>` (unchanged signature, changed body); `fun <T> ScreenState<T>.refreshing(): ScreenState<T>`.

- [ ] **Step 1: Write the failing tests**

Append to `ScreenStateTest.kt`. It is a plain JVM test class — no Robolectric, no `runTest` — so a failure reports its real line.

```kotlin
    @Test
    fun `a reload over standing content marks it refreshing and drops the old failure`() {
        // Both halves in one emission: a stale "Error: ..." sitting under a live indicator
        // reads as though the retry had already failed again.
        val standing = ScreenState.Data("xin chào", error = network)

        val refreshing = standing.refreshing() as ScreenState.Data

        assertTrue(refreshing.refreshing)
        assertNull(refreshing.error)
        assertEquals("xin chào", refreshing.value)
    }

    @Test
    fun `a reload with nothing on screen yet is not marked refreshing`() {
        // Loading already draws a full-screen spinner; a second indicator over it is noise.
        assertEquals(ScreenState.Loading, ScreenState.Loading.refreshing())
        assertEquals(ScreenState.Error(network), ScreenState.Error(network).refreshing())
    }

    @Test
    fun `a failure ends the refresh it was refreshing for`() {
        // Without this the indicator spins for the rest of the session and the screen
        // lies about being busy -- worse than the missing affordance this work adds.
        val inFlight = ScreenState.Data("xin chào").refreshing()

        val failed = inFlight.failing(network) as ScreenState.Data

        assertFalse(failed.refreshing)
        assertEquals(network, failed.error)
        assertEquals("xin chào", failed.value)
    }
```

`network` already exists in that file. Add `assertFalse`, `assertNull` and `assertTrue` from `org.junit.Assert` as individual imports, as all 29 test files in the repo do.

- [ ] **Step 2: Run them to verify they fail**

Run: `./gradlew :platform-sdk:testDebugUnitTest --tests "com.superin.platform.sdk.ui.ScreenStateTest"`
Expected: FAIL to compile — `refreshing` is not a member of `Data` and `refreshing()` does not exist.

- [ ] **Step 3: Add the flag and the transitions**

In `ScreenState.kt`, `Data` becomes:

```kotlin
    /**
     * @param error an action that failed while this content stands -- a failed install
     *   over a catalogue, a failed toggle over a list. Carried *with* the payload
     *   rather than replacing it, because one failed action must not blank something
     *   the user is still reading. [Error] is for a first load that produced nothing.
     * @param refreshing a reload in flight over this same content. Not screen-specific --
     *   every screen that loads anything can be reloading -- which is why it is here and
     *   not in `T` alongside `hasMore` and `nextCursor`.
     */
    data class Data<T>(
        val value: T,
        val error: UserMessage? = null,
        val refreshing: Boolean = false,
    ) : ScreenState<T>
```

`failing()` gains one argument:

```kotlin
fun <T> ScreenState<T>.failing(message: UserMessage): ScreenState<T> =
    if (this is ScreenState.Data) copy(error = message, refreshing = false) else ScreenState.Error(message)
```

and the new transition goes directly below it:

```kotlin
/**
 * A reload starting over content that still stands.
 *
 * Clears [ScreenState.Data.error] in the same emission that sets the flag, matching what
 * `StoreViewModel.mutate` and `ChatViewModel.send` already do for their own spinners.
 *
 * A no-op on [ScreenState.Loading], which already draws a full-screen spinner, and on
 * [ScreenState.Error], which has no content to keep. That condition is the reason this
 * exists at all rather than being a `copy` at each call site -- the same reason [failing]
 * exists.
 */
fun <T> ScreenState<T>.refreshing(): ScreenState<T> =
    if (this is ScreenState.Data) copy(error = null, refreshing = true) else this
```

Extend `failing()`'s existing KDoc with one sentence saying it ends a refresh as well as recording the failure — the KDoc currently describes only the two error positions.

- [ ] **Step 4: Run them to verify they pass**

Run: `./gradlew :platform-sdk:testDebugUnitTest --tests "com.superin.platform.sdk.ui.ScreenStateTest"`
Expected: PASS, 6 tests (3 existing + 3 new).

- [ ] **Step 5: Mutation-verify**

| Mutation | Must kill |
|---|---|
| Drop `refreshing = false` from `failing()`'s `copy` | `a failure ends the refresh it was refreshing for` |
| Drop `error = null` from `refreshing()`'s `copy` | `a reload over standing content marks it refreshing and drops the old failure` |
| `refreshing()` returns `this` unchanged | the same test, on the `refreshing` assertion |
| Drop `refreshing()`'s `is Data` guard (always `copy`) | `a reload with nothing on screen yet is not marked refreshing` — expect a compile failure against `Loading`, which is the guard's whole point; if your edit compiles, you widened the receiver and the mutation is not the one described |

Restore byte-exactly after each and say so. Cite the XML path.

- [ ] **Step 6: Run the SDK's whole suite and ktlint, then commit**

```bash
./gradlew ktlintCheck :platform-sdk:testDebugUnitTest
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenState.kt \
        platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScreenStateTest.kt
git commit -m "feat(sdk): let ScreenState say a reload is in flight over standing content"
```

---

### Task 2: The accessible retry, on every surface that lacks one

**The defect.** `SuperinInlineError` is a `Text` and nothing else (`ScreenChrome.kt:60`), so a failed *load* over standing content offers no recovery. A failed *action* is fine — the control the user pressed is still there — which is why this lands on exactly three surfaces. See the spec's table.

**Why now, before pull-to-refresh.** The button is the WCAG 2.5.1 Level A single-pointer equivalent for the gesture task 4 adds. Landing it first means the branch never contains a commit where the gesture exists without its accessible alternative.

**Files:**
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenChrome.kt`
- Modify (call sites): `app/src/main/kotlin/com/superin/app/ui/{StoreScreen,AppsScreen,ChatScreen}.kt`, `apps/todo/ui/src/main/kotlin/TodoScreen.kt`
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScreenChromeTest.kt`

**Interfaces:**
- Consumes: nothing from task 1.
- Produces: `SuperinInlineError(message: UserMessage, onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier)`.

**The eight call sites, and what each passes.** Three pass `modifier` positionally today, so they stop compiling the moment a parameter goes before it — loudly, since `Modifier` is not a function type. All are visited in this commit and the positional ones become named.

| Call site | State it reads | Passes |
|---|---|---|
| `StoreScreen.kt:90` | `Data.error` | `onRetry = vm::refresh`, `modifier = Modifier.padding(horizontal = Spacing.screenMargin)` |
| `AppsScreen.kt:98` | `Data.error` | same |
| `TodoScreen.kt:107` | `Data.error` | `onRetry = vm::refresh`, no modifier |
| `ChatScreen.kt:401` | `Data.error`, history sheet | unchanged — the sheet's failures already have buttons (spec decision 6) |
| `ChatScreen.kt:178` | `ChatUiState.error`, a failed chat turn | `modifier = ...`, positional → named |
| `ProfileScreen.kt:194` | `deleteError` | unchanged, passes no modifier |
| `ScreenChromeTest.kt:50` | — | unchanged, passes no modifier |
| `tools/new_app.py:510` | `Data.error` | unchanged **here**; becomes `onRetry = vm::refresh` in task 8 |

- [ ] **Step 1: Write the failing tests**

Append to `ScreenChromeTest.kt`, reusing its existing `@get:Rule val compose = createComposeRule()` and its `string(id, vararg args)` helper:

```kotlin
    @Test
    fun `an inline failure offers no action when the caller has no load to repeat`() {
        // Default-null, not a required parameter: a failed install or a failed row tap
        // already has its own control on screen, and a second "Try again" beside it
        // would be an ambiguous affordance.
        compose.setContent { SuperinTheme { SuperinInlineError(network) } }

        compose.onNodeWithText(string(R.string.superin_action_retry)).assertDoesNotExist()
    }

    @Test
    fun `an inline failure over a load offers a retry that calls back`() {
        var retries = 0
        compose.setContent { SuperinTheme { SuperinInlineError(network, onRetry = { retries++ }) } }

        compose.onNodeWithText(string(R.string.superin_action_retry)).performClick()

        assertEquals(1, retries)
    }
```

`R.string.superin_action_retry` already exists (`platform/android/sdk/src/main/res/values/strings.xml:29`) — `SuperinErrorRetry` uses it, so the button's copy is shared and no new string is added. Add `assertDoesNotExist` to the imports if absent.

- [ ] **Step 2: Run them to verify they fail**

Run: `./gradlew :platform-sdk:testDebugUnitTest --tests "com.superin.platform.sdk.ui.ScreenChromeTest"`
Expected: FAIL to compile — `SuperinInlineError` has no `onRetry` parameter.

- [ ] **Step 3: Add the parameter**

```kotlin
/**
 * A failure over content that still stands, so it is a line and not a screen.
 *
 * A live region because nothing else changes when it appears -- the content the user
 * is reading is still there, so silence would read as the action having worked.
 * Polite rather than Assertive: whatever is being read matters more than this row.
 *
 * @param onRetry non-null only where the failure was a *load* that no visible control
 *   repeats. A failed action leaves its own control on screen, so passing this there
 *   would offer a second, ambiguous affordance. Where a screen also has pull-to-refresh
 *   this button is the WCAG 2.5.1 single-pointer equivalent of that gesture, not a
 *   duplicate of it.
 */
@Composable
fun SuperinInlineError(message: UserMessage, onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.superin_error_prefix, message.resolve()),
            color = MaterialTheme.colorScheme.error,
            // weight, so a long message wraps instead of pushing the button off-screen.
            modifier = Modifier
                .weight(1f)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (onRetry != null) {
            TextButton(onClick = onRetry) { Text(stringResource(R.string.superin_action_retry)) }
        }
    }
}
```

Keep the live region on the `Text` and **not** on the `Row`: a `TextButton` is clickable and therefore already its own merging semantics node, so hoisting the region would change nothing a user perceives while making the announcement's scope harder to reason about. `ScreenChromeTest`'s existing live-region test is the check on this — it must pass unchanged.

`Alignment`, `Text`, `TextButton`, `fillMaxWidth` and `padding` are already imported in this file; `androidx.compose.foundation.layout.Row` is **not** — add it. `weight` is a member of `RowScope`, so the `Row` receiver supplies it and it needs no import of its own.

- [ ] **Step 4: Update the call sites**

Named arguments wherever a second argument is passed. Store and Apps:

```kotlin
        error?.let {
            SuperinInlineError(
                it,
                onRetry = vm::refresh,
                modifier = Modifier.padding(horizontal = Spacing.screenMargin),
            )
        }
```

Todo (`TodoScreen.kt:107`): `error?.let { SuperinInlineError(it, onRetry = vm::refresh) }`.

`ChatScreen.kt:178`: `SuperinInlineError(message, modifier = Modifier.padding(horizontal = Spacing.screenMargin))`.

`ChatScreen.kt:401`, `ProfileScreen.kt:194`, `ScreenChromeTest.kt:50`, `tools/new_app.py:510`: unchanged.

Keep each of those three surfaces' existing "inline and above the list, not instead of it" comments — they explain a different decision and are still true.

- [ ] **Step 5: Run the tests and the affected modules**

Run: `./gradlew ktlintCheck :platform-sdk:testDebugUnitTest :app:testDebugUnitTest :apps-todo-ui:testDebugUnitTest`
Expected: PASS. If the existing live-region test fails, the region moved and step 3 was not followed.

- [ ] **Step 6: Mutation-verify**

| Mutation | Must kill |
|---|---|
| Draw the `TextButton` unconditionally | `an inline failure offers no action when the caller has no load to repeat` |
| Replace `onClick = onRetry` with `onClick = {}` | `an inline failure over a load offers a retry that calls back` |
| Drop the `Text`'s `weight(1f)` | nothing — this is a layout choice with no assertion, deliberately. Do not add one; a Compose "is it laid out right" test tests Compose |

The third row exists to be *read*, not run: it records that the weight is unasserted on purpose, so a later reviewer does not mistake the gap for an oversight.

- [ ] **Step 7: Commit**

```bash
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenChrome.kt \
        platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScreenChromeTest.kt \
        app/src/main/kotlin/com/superin/app/ui/ apps/todo/ui/src/main/kotlin/TodoScreen.kt
git commit -m "feat(sdk): give an inline load failure a retry button"
```

---

### Task 3: `StoreViewModel` drops a catalogue response a newer load superseded

> **Revised after the first attempt.** The version of this task that shipped with the plan
> followed the spec's decision 7 — a shared `loadJob`, a `join()`, and a trailing `while`
> loop. It deterministically regressed a pre-existing test, and the regression is structural
> rather than a coding slip. Ruling R11 in this plan's ledger records the overturn in full;
> the short version is below, because an implementer needs to know *why* the obvious code is
> forbidden or they will write it again.

**The defect.** `refresh()`'s own comment (`StoreViewModel.kt:127-140`) predicted it: *"That leaves an install's reload able to interleave with a refresh, last write wins."* Pull-to-refresh is the trigger that makes it reachable. The losing ordering: the user taps Install → the POST is in flight → the user pulls → the refresh's `listApps` is issued against pre-install server state → the POST completes → `mutate` issues its own reload → the reload's post-install catalogue lands → **then** the pull's older, pre-install response lands on top of it. The app the user just installed reads as not installed until something else refreshes.

**Why an epoch guard and not the spec's shared job.** The spec's decision 7 prescribed a shared `loadJob` with `reload.join()` and a trailing `while (loadJob?.isActive == true) loadJob?.join()`. Do not write that. `Job.join()` always resumes its waiter through a real dispatch — even when the child has already completed — so putting the reload in its own coroutine opens a scheduler turn between the reload's `catalog.value = …` and `mutate`'s `finally { inFlight.update { it - appId } }`. `state` is `combine(catalog, inFlight)` and its KDoc says exactly what that costs:

> *"`StoreViewModelTest`'s coherence test now pins that adjacency — it fails the moment a suspension point opens between those writes."*

It does. The collector observes `Data(installed = true, pending = [todo])` — a row that is finished and still spinning — and `StoreViewModelTest.kt:416` fails. Any design in which the reload is a separately joinable `Job` reintroduces it, so the shared slot is not available at any price this task can pay.

The epoch guard closes the same race with no cross-coroutine wait, and it is this repo's own idiom for the shape: task 5 of this plan adds the identical guard to `TodoViewModel.loadMore`, one layer down.

**What is given up, deliberately.** Decision 7's second property — `pending` not clearing until a load that started after the write has landed — is not delivered. It cannot be: it *is* a wait on another coroutine. Its stated harm was "a second tap re-POSTs the install", and `server/store.py:57-59` answers that in a comment written for this exact reason — *"Install is idempotent: the unique (user_id, app_id) index is what makes a double tap or a retried request a no-op rather than a second row."* Uninstall is a filtered `delete()`, equally idempotent. So the window costs one redundant no-op request and a briefly-wrong button, and the invariant it would have broken is enforced, documented and tested. Record the window in the comment; do not write a test that pins it.

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/StoreViewModel.kt`
- Test: `app/src/test/kotlin/com/superin/app/StoreViewModelTest.kt`

**Interfaces:**
- Consumes: `refreshing()` from task 1.
- Produces: no signature change, no renamed member. `refresh()`, `install()`, `uninstall()` and `StoreContent.pending` all keep their meaning. `refreshJob` keeps its name — it really is only a refresh's again.

- [ ] **Step 1: Write the failing tests**

`StoreViewModelTest` already drives a `StandardTestDispatcher` with `Dispatchers.setMain`/`resetMain` and a Ktor `MockEngine` through `platformHttp(dispatcher) { … }`. Reuse that shape. The interleaving is *chosen*, not raced — place `dispatcher.scheduler.advanceUntilIdle()` and `runCurrent()` so the ordering each name describes is the one that happens.

```kotlin
    @Test
    fun `a catalogue response a newer load superseded is dropped`() {
        // The ordering refresh()'s own comment predicted: a pull issued while an install's
        // POST is still in flight asks the server a question whose answer is already out of
        // date, and without the guard that answer lands last and the installed app reads as
        // not installed.
    }

    @Test
    fun `a superseded load's failure does not stamp an error over the newer catalogue`() {
        // The catch needs the same guard as the success path. An older request failing says
        // nothing about the newer one that replaced it, and `failing()` keeps the payload --
        // so an unguarded catch adds an error line over a catalogue that loaded fine.
    }
```

First test: serve `listApps` with a pre-install catalogue and then a post-install one, and hold the install `POST` on a `CompletableDeferred` so the refresh can be issued while it is in flight. Assert `(vm.state.value as ScreenState.Data).value.apps` shows the app installed once everything has drained.

Second test: let one load's `listApps` fail and a later one succeed, with the failure's response arriving last. Assert the final state is `Data` with `error == null` and the newer catalogue's contents.

**Do not assert on a `Job`** — `isActive` is not observable state, and a test that reads it asserts the test's own wiring. Assert on `vm.state.value`.

- [ ] **Step 2: Run them to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests "com.superin.app.StoreViewModelTest"`
Expected: FAIL — both, on the stale response winning.

- [ ] **Step 3: Add the epoch and the two guards**

Beside `refreshJob`:

```kotlin
    /**
     * Bumped by [loadCatalog] as each load starts, so a response can tell whether a newer
     * load has begun since its own request went out.
     *
     * A plain `var` with no synchronisation: every read and write happens on
     * `viewModelScope`'s main-confined dispatcher, so there is no concurrent
     * read-modify-write to lose.
     */
    private var loadEpoch = 0
```

`refresh()` keeps everything it has and gains one line:

```kotlin
    fun refresh() {
        // Cancel rather than skip: the caller asking again means the caller
        // wants current data, and a stale in-flight response landing after a
        // newer one would show older state.
        refreshJob?.cancel()
        // Only refresh sets the flag, not mutate: an install's row already shows its own
        // spinner through inFlight -> pending, and two indicators for one action is noise.
        catalog.update { it.refreshing() }
        refreshJob = viewModelScope.launch(work) { loadCatalog() }
    }
```

Rewrite the `ponytail:` paragraph in that comment — do not merely delete it. It prescribed "a shared job with the await kept", and that prescription is now known to be unavailable; a reader who finds only silence there will write it again. Replace it with what actually holds:

```kotlin
        // [mutate]'s post-write reload stays inline and untracked here on purpose. Routing
        // it through a shared job needs `join()`, and `join()` always resumes its waiter
        // through a dispatch -- which opens a suspension point between that reload's
        // catalogue write and [mutate]'s `inFlight` clear, and [state]'s KDoc explains why
        // that is not available: `StoreViewModelTest`'s coherence test pins the adjacency.
        // The interleaving is closed one layer down instead, by [loadCatalog]'s epoch guard.
        //
        // One window stays open: a pull issued *after* an install's reload supersedes it, so
        // the reload's response is dropped and `pending` clears while the pre-install
        // catalogue is still on screen until the pull's response lands. Accepted -- install
        // and uninstall are both idempotent server-side (`server/store.py`), so the cost is
        // one redundant no-op request and a briefly stale button. Closing it means moving
        // `pending` inside the catalogue state, or applying the mutation locally instead of
        // reloading at all.
```

and `loadCatalog()` gains the epoch and two guards, keeping both of its existing comments:

```kotlin
    private suspend fun loadCatalog() {
        val epoch = ++loadEpoch
        try {
            val apps = api.listApps()
            // A newer load started while this request was in flight, so this answer is
            // already out of date -- assigning it would put a pre-install catalogue over a
            // post-install one. Same guard shape as TodoViewModel.loadMore's cursor check.
            if (epoch != loadEpoch) return
            // Assigned, not merged: a fresh catalogue replaces whatever stood before it,
            // so there is nothing here to preserve.
            catalog.value = ScreenState.Data(StoreContent(apps))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Guarded too: an older request failing says nothing about the newer one that
            // replaced it, and `failing()` keeps the payload -- so without this an error
            // line appears over a catalogue that loaded fine.
            if (epoch != loadEpoch) return
            // Outside the request, and with a pure lambda: `update` is a compare-and-set
            // loop that may re-invoke what it is given, which a network call must never be.
            val message = e.toUserMessage()
            catalog.update { it.failing(message) }
        }
    }
```

`mutate` is not touched at all. In particular its `catalog.update { if (it is ScreenState.Data) it.copy(error = null) else it }` stays hand-rolled: it looks like half of `refreshing()`, but `refreshing()` also *sets* the flag, and the spec forbids a mutation setting it.

- [ ] **Step 4: Run them to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests "com.superin.app.StoreViewModelTest"`
Expected: PASS — both new tests, **and every pre-existing test in the class**. `no snapshot reports an app installed while its own install is still pending` is the one that matters: nothing structural changed, so it must still pass untouched. If it fails, you put the reload in its own coroutine after all.

- [ ] **Step 5: Mutation-verify**

| Mutation | Must kill |
|---|---|
| Drop `if (epoch != loadEpoch) return` from the success path | `a catalogue response a newer load superseded is dropped` |
| Drop `if (epoch != loadEpoch) return` from the `catch` | `a superseded load's failure does not stamp an error over the newer catalogue` |
| Read the epoch as `loadEpoch` rather than the captured `epoch` (`if (loadEpoch != loadEpoch)`) | either test — it must fail, proving the comparison is against the *captured* value and not a tautology |
| Drop `catalog.update { it.refreshing() }` from `refresh()` | nothing yet — no screen reads the flag until task 4. Record it as deferred; task 4's table runs it |

- [ ] **Step 6: Commit**

```bash
git add app/src/main/kotlin/com/superin/app/StoreViewModel.kt \
        app/src/test/kotlin/com/superin/app/StoreViewModelTest.kt
git commit -m "fix(app): drop a catalogue response a newer load superseded"
```

---

### Task 4: Pull-to-refresh on Store and Apps

**The defect.** With task 2 done there is a button, but no gesture — and pull-to-refresh is what a user reaches for on a list. Nothing draws `Data.refreshing` yet either, so task 3's flag write is currently unobservable.

**Why the box wraps the list and not the screen.** `PullToRefreshBox`'s content is a `BoxScope`, and putting the whole column inside would drag the `TopAppBar` and the inline error with it, with the indicator appearing over the app bar. And **the box receives its gesture only through nested scroll** — `PullToRefreshModifierNode implements NestedScrollConnection` and exposes no pointer input at all, verified in the material3 1.4.0 bytecode — so a non-scrollable child dispatches nothing and the pull does nothing, silently. That is why Apps' empty branch, a plain `Column` (`AppsScreen.kt:101`), needs `verticalScroll`. Store has no empty branch to fix: `StoreData` always renders the `LazyColumn` at `StoreScreen.kt:134`.

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/ui/StoreScreen.kt`, `app/src/main/kotlin/com/superin/app/ui/AppsScreen.kt`
- Test: `app/src/test/kotlin/com/superin/app/ui/StoreScreenTest.kt`, `app/src/test/kotlin/com/superin/app/ui/AppsScreenTest.kt`

**Interfaces:**
- Consumes: `ScreenState.Data.refreshing` (task 1), `refresh()` setting it (task 3), `SuperinInlineError`'s `onRetry` (task 2, already wired at both call sites).
- Produces: `StoreData(content, error, refreshing, vm, bundled, onOpenApp, modifier)` and `AppsData(content, error, refreshing, vm, bundled, onOpenApp, onBrowseStore, modifier)` — the flag at position three, beside the other state parameters, with `modifier` still last as it is in every other composable in this repo.

- [ ] **Step 1: Write the failing tests**

Two per screen. `StoreScreenTest` and `AppsScreenTest` already build a `StoreViewModel` over a `MockEngine` and already hang a response with a `CompletableDeferred` for their loading tests — reuse that handler shape rather than inventing a second one.

```kotlin
    @Test
    fun `a refresh over a standing catalogue shows the pull indicator`() {
        // The flag StoreViewModel.refresh() sets has to reach the screen, or the gesture
        // gives no feedback and the user pulls again on top of the load already running.
    }

    @Test
    fun `a failed refresh leaves no indicator spinning`() {
        // The one bug this design is most likely to ship: a `copy` that preserved
        // `refreshing` through failing() leaves the screen claiming to be busy for the
        // rest of the session. Asserted here, at the screen, and not only on the
        // transition function -- that is what makes it a regression net.
    }
```

The first: load a catalogue, start a refresh whose response never arrives, then `compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()`.

The second: load a catalogue, then refresh against a handler that fails, then assert that same node `assertDoesNotExist()` **and** that the inline error's text is displayed. The absence alone also passes for a blank screen — assert the positive too.

Give `AppsScreenTest` the same pair, the first named for its own surface (`a refresh over a standing list shows the pull indicator`).

**Do not** write a test that invokes `PullToRefreshBox`'s `onRefresh` lambda directly: that asserts the test's own wiring and nothing about the screen (spec risk 5). The gesture itself is task 7's job — do not spend time fighting `performTouchInput` under Robolectric here.

- [ ] **Step 2: Run them to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests "com.superin.app.ui.StoreScreenTest" --tests "com.superin.app.ui.AppsScreenTest"`
Expected: FAIL — no indeterminate progress indicator exists while `Data` stands. The second test of each pair passes vacuously at this point, since nothing draws an indicator at all; that is expected, and step 6's table is what gives it teeth.

- [ ] **Step 3: Store — wrap the list**

`StoreData` takes the flag at position three — beside the other two state parameters, not after the collaborators — and `StoreScreen`'s slot reads it off the state it already has. Name every argument at the call site: mixing a named `refreshing =` in among positional ones compiles only while the named argument sits in its declared position, which is a trap for whoever next reorders the parameter list.

```kotlin
    ScreenContent(
        state,
        onRetry = vm::refresh,
        modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.screenMargin),
    ) { content, error ->
        StoreData(
            content = content,
            error = error,
            // The slot hands down `value` and `error` only, so the flag is read from the
            // state here. Widening the slot to pass the whole ScreenState would give every
            // screen back the branch matching that ScreenContent exists to remove.
            refreshing = (state as? ScreenState.Data)?.refreshing == true,
            vm = vm,
            bundled = bundled,
            onOpenApp = onOpenApp,
            modifier = Modifier.fillMaxSize(),
        )
    }
```

and the `LazyColumn` at `StoreScreen.kt:134` — the last child of `Column(modifier)` at `:84`, below the intro row and the filter chips — goes inside the box:

```kotlin
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = vm::refresh,
            modifier = Modifier.weight(1f),
        ) {
            LazyColumn(
                contentPadding = PaddingValues(Spacing.screenMargin),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                // every item block unchanged
            }
        }
```

`weight(1f)` and not `fillMaxSize()`: the `LazyColumn` is today the unweighted last child of a `fillMaxSize()` Column, so it already takes exactly what the header left. The box has to take that same space, and `weight(1f)` is how a Column child claims the remainder.

- [ ] **Step 4: Apps — one box per branch**

Apps' list branch is a header `Row` **then** a `LazyColumn` (`AppsScreen.kt:117-133`); its empty branch is a centred `Column` (`:101`). So each branch gets its own box, inside the existing `if/else`:

```kotlin
        if (installed.isEmpty()) {
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = vm::refresh,
                modifier = Modifier.weight(1f),
            ) {
                Column(
                    // PullToRefreshBox only ever sees nested-scroll events, so a
                    // non-scrollable empty state swallows the gesture and the pull does
                    // nothing, silently. An empty Apps tab is exactly where a user pulls
                    // to check whether an install landed.
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(Spacing.screenMargin),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // unchanged: the Icon, SuperinEmpty, and the browse-Store Button
                }
            }
        } else {
            // unchanged: the header Row, OUTSIDE the box
            Row(...) { ... }

            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = vm::refresh,
                modifier = Modifier.weight(1f),
            ) {
                LazyColumn(
                    // unchanged
                ) { ... }
            }
        }
```

Two calls rather than one box around the whole `if/else`, and the reason is where the indicator lands: `PullToRefreshBox` draws it at the top of its own bounds, so a single box would put the "Đang hoạt động" section header inside the pull region and draw the spinner over that label instead of over the list. The spec names the pull region for Store and Apps as the `LazyColumn` plus the empty branch made scrollable, and gives not dragging the header as the reason — this is that, exactly. It also keeps the inner-`Column`-inside-the-box trick on Todo, the one surface the spec mandates it for, instead of spreading it to a screen whose layout does not need restructuring.

The duplication is a four-line call with three identical arguments and no logic in it; do not extract a helper for two call sites in one file.

`AppsData` gains the same `refreshing: Boolean` parameter at position three, and `AppsScreen`'s slot passes it with every argument named, exactly as Store's does.

One consequence to accept knowingly and to say back in your report: Store and Apps share one `StoreViewModel` (`MainActivity` passes the same instance to both), so a pull on one sets the flag the other reads. The two are separate bottom-nav destinations and are never composed at once, so nothing is visible — but the coupling is real, and breaking it is not this task's job.

New imports: `androidx.compose.material3.pulltorefresh.PullToRefreshBox` in both files, plus `androidx.compose.foundation.rememberScrollState` and `androidx.compose.foundation.verticalScroll` in **Apps only** — Store has no empty branch, and an unused import fails ktlint's `no-unused-imports`. No `@OptIn` for `PullToRefreshBox`; both files' existing `@OptIn(ExperimentalMaterial3Api::class)` for `TopAppBar` stays.

- [ ] **Step 5: Run the tests to verify they pass**

Run: `./gradlew ktlintCheck :app:testDebugUnitTest`
Expected: PASS, both screen classes whole. Every pre-existing test in them is the regression net for this layout change; if one breaks, the layout moved further than this task asked for.

- [ ] **Step 6: Mutation-verify**

| Mutation | Must kill |
|---|---|
| Pass `isRefreshing = false` to `PullToRefreshBox` | `a refresh over a standing catalogue shows the pull indicator`, and Apps' equivalent |
| Drop `catalog.update { it.refreshing() }` from task 3's `refresh()` | the same two tests — task 3's deferred row, so run it here and record it against task 3's change |
| Restore `refreshing` in `failing()`'s `copy` (task 1's mutation, re-run at screen level) | `a failed refresh leaves no indicator spinning`, on both screens |
| Drop `verticalScroll` from Apps' empty `Column` | nothing here — the gesture is not drivable in this suite. Task 7 kills this one; record it as deferred rather than claiming coverage |
| Wrap only Apps' list branch, leaving the empty branch outside a box | nothing in this suite either, and task 7's Apps-empty swipe is what catches it. Record it as deferred |
| Move Apps' header `Row` inside its box | nothing to run — indicator placement has no assertion, deliberately. The comment in step 4 is the record |

- [ ] **Step 7: Commit**

```bash
git add app/src/main/kotlin/com/superin/app/ui/StoreScreen.kt app/src/main/kotlin/com/superin/app/ui/AppsScreen.kt \
        app/src/test/kotlin/com/superin/app/ui/StoreScreenTest.kt app/src/test/kotlin/com/superin/app/ui/AppsScreenTest.kt
git commit -m "feat(app): pull to refresh the Store and Apps lists"
```

---

### Task 5: Todo drops a page response whose cursor chain a refresh replaced

**The defect, reachable for the first time in task 6.** Today `TodoViewModel.refresh()` fires only from `LaunchedEffect(Unit)` (`TodoScreen.kt:89`) and the `Error` retry, neither of which can coexist with a load-more. Pull-to-refresh makes them concurrent, and one ordering loses a page: pages 1-2 loaded with the cursor at page 3 → tap Load more → pull → `reload()` lands first (list = page 1, cursor at page 2) → `loadMore` lands with its page-3 response (list = page 1 + page 3, cursor at page 4). **Page 2 is gone for the session** and the next Load more skips it.

The existing dedupe makes this produce no duplicate rows, which is all that `tools/new_app.py:423-428`'s comment means by calling the clobber "harmless" — harmless as in no duplicates, not as in no gaps.

**Files:**
- Modify: `apps/todo/ui/src/main/kotlin/TodoViewModel.kt`
- Test: `apps/todo/ui/src/test/kotlin/TodoViewModelTest.kt`

**Interfaces:**
- Consumes: `refreshing()` from task 1.
- Produces: no signature change.

- [ ] **Step 1: Write the failing test**

```kotlin
    @Test
    fun `a page response whose cursor chain a refresh replaced is dropped`() {
        // Not merged: the refreshed first page is what the user is looking at, and
        // appending a page from the superseded chain leaves a hole -- page two missing
        // for the session, and the next Load more skipping it.
    }
```

Body: serve page 1 with `next_cursor` `"c2"` and page 2 with `next_cursor` `"c3"`; load both so the cursor sits at `"c3"`; then call `vm.loadMore()` and `vm.refresh()` and advance so the refresh's first page lands first and the load-more's response lands second. Assert the list is exactly the refreshed first page — not first-page-plus-page-3 — and that `hasMore` reflects the refreshed chain.

`TodoViewModelTest` already has a two-page responder in three of its tests; reuse that shape rather than inventing a fourth.

- [ ] **Step 2: Run it to verify it fails**

Run: `./gradlew :apps-todo-ui:testDebugUnitTest --tests "com.superin.apps.todo.TodoViewModelTest"`
Expected: FAIL — the list contains the stale page.

- [ ] **Step 3: Guard the cursor chain, and set the flag**

`loadMore()` already reads `requestCursor` before launching. After the await:

```kotlin
    fun loadMore() {
        val requestCursor = cursor ?: return
        launchGuarded {
            val page = api.list(cursor = requestCursor)
            // A refresh landed while this page was in flight and reset the cursor chain,
            // so this response belongs to a pagination sequence that no longer exists.
            // Dropping it is not a lost page: the refreshed first page is what the user
            // is looking at, and appending page three to it would leave page two missing
            // for the session.
            if (cursor != requestCursor) return@launchGuarded
            // ... the existing read-fresh / dedupe / assign body, unchanged
        }
    }
```

and `refresh()` gains the flag:

```kotlin
    fun refresh() = launchGuarded {
        // Only refresh, not the mutations: each of those applies a result it already has
        // and shows no indicator of its own.
        _state.update { it.refreshing() }
        reload()
    }
```

Keep `loadMore`'s existing "Read fresh, after the await" comment — it explains a different hazard and is still true.

- [ ] **Step 4: Run it to verify it passes**

Run: `./gradlew :apps-todo-ui:testDebugUnitTest --tests "com.superin.apps.todo.TodoViewModelTest"`
Expected: PASS, whole class.

- [ ] **Step 5: Mutation-verify**

| Mutation | Must kill |
|---|---|
| Drop `if (cursor != requestCursor) return@launchGuarded` | `a page response whose cursor chain a refresh replaced is dropped` |
| Compare against the response instead (`requestCursor != page.nextCursor`) | the same test — it must still fail, proving the comparison is against the *current* cursor and not the response's |
| Drop `_state.update { it.refreshing() }` from `refresh()` | nothing yet; task 6 adds the test that kills it |

- [ ] **Step 6: Commit**

```bash
git add apps/todo/ui/src/main/kotlin/TodoViewModel.kt apps/todo/ui/src/test/kotlin/TodoViewModelTest.kt
git commit -m "fix(todo): drop a page whose cursor chain a refresh already replaced"
```

---

### Task 6: Pull-to-refresh on Todo

**The defect.** Task 4's, on the one surface that is a plugin — which makes it the shape task 8 stamps into every future plugin.

**Why the box needs a `Column` inside it.** `BoxScope` and `ColumnScope` both carry `@LayoutScopeMarker`, a `@DslMarker`, so the enclosing Column's receiver is hidden inside the box — and **both** branches of Todo's empty-or-list check depend on it: `SuperinEmpty(…, Modifier.weight(1f))` at `TodoScreen.kt:110`, and `TodoListSection`, which is declared `private fun ColumnScope.TodoListSection(...)` (`TodoScreen.kt:143`) and handed `listModifier = Modifier.weight(1f)` (`TodoScreen.kt:121`). Re-introducing a `Column` inside the box restores both receivers and leaves the existing `if/else` untouched.

Accept knowingly, and say it in your report: Todo's pull region then includes the progress card and the filter chips, because they live inside `TodoListSection`. The inline error at `:107` stays above the box.

**Files:**
- Modify: `apps/todo/ui/src/main/kotlin/TodoScreen.kt`
- Test: `apps/todo/ui/src/test/kotlin/TodoScreenTest.kt`

**Interfaces:**
- Consumes: `Data.refreshing` (task 1), `onRetry` (task 2), `refresh()` setting the flag (task 5).

- [ ] **Step 1: Write the failing tests**

```kotlin
    @Test
    fun `a refresh over a standing list shows the pull indicator`() {
        // Same contract as Store's, on the surface the generator copies.
    }

    @Test
    fun `an empty list is scrollable, so the pull can reach it`() {
        // PullToRefreshBox only sees nested-scroll events, so a non-scrollable empty
        // state swallows the gesture -- and an empty Todo list is the one place where
        // pulling to check for tasks added on another device is all a user can do.
    }
```

The first asserts `hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)` while a refresh hangs over a loaded list, using the `CompletableDeferred` handler this class already has.

The second asserts the structural precondition rather than the gesture: the empty branch's node has a vertical-scroll semantics action. Say in your report that this is a proxy for the gesture, and that task 7 is what performs it.

- [ ] **Step 2: Run them to verify they fail**

Run: `./gradlew :apps-todo-ui:testDebugUnitTest --tests "com.superin.apps.todo.TodoScreenTest"`
Expected: FAIL — no indicator, and the empty branch has no scroll action.

- [ ] **Step 3: Wrap the branches**

Inside the `ScreenContent` slot at `TodoScreen.kt:106`, after the inline error:

```kotlin
                PullToRefreshBox(
                    isRefreshing = (state as? ScreenState.Data)?.refreshing == true,
                    onRefresh = vm::refresh,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    // A Column inside the box, not the if/else directly: BoxScope and
                    // ColumnScope both carry @LayoutScopeMarker, so the outer Column's
                    // receiver is hidden here -- and both branches below need it, the
                    // empty state for its weight and TodoListSection for being declared
                    // on ColumnScope.
                    Column(Modifier.fillMaxSize()) {
                        if (content.tasks.isEmpty()) {
                            SuperinEmpty(
                                stringResource(R.string.todo_empty),
                                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                            )
                        } else {
                            TodoListSection(
                                // every argument unchanged
                            )
                        }
                    }
                }
```

New imports: `androidx.compose.material3.pulltorefresh.PullToRefreshBox`, `androidx.compose.foundation.rememberScrollState`, `androidx.compose.foundation.verticalScroll`. `Column`, `fillMaxSize` and `fillMaxWidth` are already imported.

- [ ] **Step 4: Run them to verify they pass**

Run: `./gradlew ktlintCheck :apps-todo-ui:testDebugUnitTest`
Expected: PASS, whole class. The behaviour-table tests from the readiness sub-project must still pass unchanged — they are the regression net for this layout change.

- [ ] **Step 5: Mutation-verify**

| Mutation | Must kill |
|---|---|
| Pass `isRefreshing = false` | `a refresh over a standing list shows the pull indicator` |
| Drop `_state.update { it.refreshing() }` from task 5's `refresh()` | the same test — task 5's deferred row |
| Drop `verticalScroll` from the empty branch | `an empty list is scrollable, so the pull can reach it` |
| Remove the inner `Column`, leaving the `if/else` in the box | nothing to run — it does not compile, which is precisely what the comment records |

- [ ] **Step 6: Commit**

```bash
git add apps/todo/ui/src/main/kotlin/TodoScreen.kt apps/todo/ui/src/test/kotlin/TodoScreenTest.kt
git commit -m "feat(todo): pull to refresh the task list"
```

---

### Task 7: The gesture, performed on a device

**The defect.** Every test in this repo runs on the JVM — 29 Kotlin test files, Robolectric for the Compose ones, no `androidTest` source set anywhere and no `testInstrumentationRunner` in any build file. Tasks 4 and 6 ship a feature whose entire interaction is a finger drag, and nothing in the branch has ever performed one. Two claims the design rests on are, at that point, still arguments:

1. that a downward drag on a scrollable child drives `PullToRefreshBox` at all;
2. that `verticalScroll` on a non-scrollable child is what makes the pull reach it — the reason Apps' and Todo's empty branches were touched.

The second matters most: tasks 4 and 6 assert it *structurally* (a scroll action exists) and never functionally (the pull actually fires). Spec risk 5 records the gesture as unverified and deliberately builds the JVM suite so as not to depend on it. This task removes the "unverified".

**Why it is one task and not two steps inside tasks 4 and 6.** The infrastructure — a source set, a runner, a shared test helper — is a single deliverable a reviewer accepts or rejects as one thing, and the platform fact it proves is one fact, not three. Splitting it would put half an instrumented suite in a commit with no instrumented test in it.

**Ruling on CI, recorded here rather than left to the executor.** CI stays JVM-only. An emulator job on GitHub Actions needs KVM, boots an AVD, and roughly triples the wall-clock of a workflow that already builds a release APK; what this suite proves is one platform fact that does not vary commit to commit. It is a **local** gate, run before the close-out and whenever the box's wiring changes. Say this back to the user in the close-out — adding the CI job is their call, not this plan's.

**Files:**
- Modify: `app/build.gradle.kts`
- Modify (only if needed, see step 2): `gradle/libs.versions.toml`
- Move: `app/src/test/kotlin/com/superin/app/TestPlatformHttp.kt` → `app/src/sharedTest/kotlin/com/superin/app/TestPlatformHttp.kt`
- Create: `app/src/androidTest/kotlin/com/superin/app/PullToRefreshGestureTest.kt`
- Create: `app/src/androidTest/kotlin/com/superin/app/ui/RefreshGestureTest.kt`

**Interfaces:**
- Consumes: `StoreScreen(vm, bundled, onOpenApp)`, `AppsScreen(vm, bundled, onOpenApp, onBrowseStore)`, `TodoScreen(vm, highlightedTaskId = null)` — all public, and all three on `:app`'s classpath already (`app/build.gradle.kts:105` adds `implementation(project(":apps-$id-ui"))` for every bundled plugin). Plus `platformHttp(dispatcher, handler)` from the moved helper.
- Produces: nothing any later task consumes.

**Why all three screens' tests live in `:app` and not in the plugin module.** `:app` already depends on `:apps-todo-ui`, so `TodoScreen` and `TodoApi` compose from here. One source set, one runner, one helper — against two of each if Todo got its own instrumented suite, plus a change to `superin.plugin-ui.gradle.kts` and a new case for `check_isolation.py`. The trade-off, stated so a reviewer can reject it: the plugin module gains no instrumented suite of its own, and a future plugin's screen is not covered by this one.

- [ ] **Step 1: Boot the emulator and confirm the toolchain**

```bash
SDK="/c/Users/Tuan Linh/AppData/Local/Android/Sdk"
"$SDK/emulator/emulator" -avd Pixel_4 -no-snapshot-save -no-boot-anim &
"$SDK/platform-tools/adb" wait-for-device
"$SDK/platform-tools/adb" shell getprop sys.boot_completed   # re-check until it prints 1
```

`Pixel_4` already exists (`~/.android/avd/Pixel_4.ini`, target `android-37.1`, a `google_apis_playstore` image). Neither binary is on `PATH` — use the full paths. If the AVD refuses to boot, report that and stop this task rather than creating a second AVD: a device that will not start is the user's environment, not this plan's scope.

Also turn the animations off, or `performTouchInput` races the transition:

```bash
for k in window_animation_scale transition_animation_scale animator_duration_scale; do
  "$SDK/platform-tools/adb" shell settings put global $k 0
done
```

- [ ] **Step 2: Find out what the androidTest classpath already resolves**

```bash
./gradlew :app:dependencies --configuration debugAndroidTestRuntimeClasspath | grep -E "androidx.test|ui-test"
```

`compose-ui-test-junit4` is already in the catalog (`gradle/libs.versions.toml:63`, BOM-versioned) and `compose-ui-test-manifest` is already a `debugImplementation` in `build-logic/src/main/kotlin/superin.compose-test.gradle.kts` — which is exactly what an instrumented Compose test needs for its host Activity, so that line needs no change.

What you are looking for is `androidx.test:runner` (supplies `androidx.test.runner.AndroidJUnitRunner`) and `androidx.test.ext:junit` (supplies `androidx.test.ext.junit.runners.AndroidJUnit4`). Add a catalog entry **only** for whichever is genuinely absent — this repo pins every version, so resolve the current stable version and write it out; never a `+` range, and never a version you guessed. Report which you added and which was already transitively present.

- [ ] **Step 3: Wire the source sets**

In `app/build.gradle.kts`:

```kotlin
    defaultConfig {
        // ...
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    sourceSets {
        // One copy of TestPlatformHttp.kt, compiled into both test source sets.
        // Kotlin `internal` is per-compilation and androidTest is not a friend of
        // test, so a shared directory is the only way the instrumented suite reaches
        // platformHttp() without a second copy of it drifting from the first.
        getByName("test") { kotlin.srcDir("src/sharedTest/kotlin") }
        getByName("androidTest") { kotlin.srcDir("src/sharedTest/kotlin") }
    }
```

and in `dependencies`, mirroring the entries the helper and the screens need:

```kotlin
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.ktor.client.mock)
    androidTestImplementation(libs.ktor.client.content.negotiation)
    androidTestImplementation(libs.ktor.serialization.json)
```

plus whichever runner entry step 2 found missing. `androidTestImplementation` extends `implementation`, so `:platform-sdk` and `:apps-todo-ui` should already be on the compile classpath — confirm that in step 5's compile rather than assuming it, and if the plugin module turns out not to be visible, add `androidTestImplementation(project(":apps-todo-ui"))` and say so in your report.

Then move the helper, preserving history:

```bash
mkdir -p app/src/sharedTest/kotlin/com/superin/app
git mv app/src/test/kotlin/com/superin/app/TestPlatformHttp.kt \
       app/src/sharedTest/kotlin/com/superin/app/TestPlatformHttp.kt
```

Its content does not change. `platformHttp(dispatcher: CoroutineDispatcher, handler)` already takes any dispatcher, so an instrumented test passes a real one and only the JVM tests pass a `TestDispatcher`. Add one sentence to its KDoc saying it is now shared by both suites and why the directory is what it is.

Verify the move broke nothing before writing a single instrumented test:

Run: `./gradlew :app:testDebugUnitTest`
Expected: PASS, unchanged — the JVM suite still sees the helper through its own `srcDir`.

- [ ] **Step 4: Write the platform-fact test**

`app/src/androidTest/kotlin/com/superin/app/PullToRefreshGestureTest.kt`. Three cases, no app code involved — this is a test of the material3 contract the design depends on:

```kotlin
@RunWith(AndroidJUnit4::class)
class PullToRefreshGestureTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a drag down a scrollable child fires the refresh`() {
        // The base case. If this fails, nothing else in this file means anything and
        // pull-to-refresh is not usable on this material3 version at all.
    }

    @Test
    fun `a drag down a non-scrollable child fires nothing`() {
        // The negative control, and the reason Apps' and Todo's empty branches were
        // touched at all: PullToRefreshModifierNode implements NestedScrollConnection
        // and exposes no pointer input, so a child that dispatches no scroll events
        // swallows the pull silently. Read from bytecode during design; executed here.
    }

    @Test
    fun `a drag down a verticalScroll child with nothing to scroll still fires the refresh`() {
        // The fix the previous case justifies -- and the case easiest to get wrong,
        // because a verticalScroll with zero scroll range still has to dispatch its
        // pre-scroll to the parent connection before discovering it has nowhere to go.
    }
}
```

Each body: `compose.setContent { SuperinTheme { PullToRefreshBox(isRefreshing = false, onRefresh = { fired++ }) { <the child> } } }`, then `compose.onNodeWithTag("child").performTouchInput { swipeDown() }`, then `compose.waitForIdle()` and assert `fired`. Use `Modifier.testTag("child")` rather than text matching — the children here carry no copy worth asserting.

Note the API difference from the JVM suite: **plain `androidx.compose.ui.test.junit4.createComposeRule()`, not the `.v2` overload, and no dispatcher argument.** On a device there is no virtual clock to share; `waitForIdle()` and `waitUntil { … }` replace `advanceUntilIdle()`.

If a case fails, that is a finding about the design, not a test to bend until it passes. Report it with the output and stop — spec decision 5 rests on the second and third cases.

- [ ] **Step 5: Run it**

Run: `./gradlew :app:connectedDebugAndroidTest --tests "com.superin.app.PullToRefreshGestureTest"`
Expected: PASS, 3 tests. This is also the compile check for step 3's wiring.

- [ ] **Step 6: Write the real-screen swipe tests**

`app/src/androidTest/kotlin/com/superin/app/ui/RefreshGestureTest.kt`. Four tests, asserted at the network boundary — a swipe must produce a second `GET`, which is the whole chain from finger to request:

```kotlin
    @Test
    fun `swiping down the Store catalogue reloads it`() {
        // Asserted on the request count and not on an indicator: the indicator is
        // already covered on the JVM, and what has never been executed is the path
        // from a real drag to a real reload.
    }

    @Test
    fun `swiping down the empty Apps tab reloads it`() {
        // The case task 4's verticalScroll exists for, on the branch that has no list
        // to scroll. Serve a catalogue with nothing installed so the empty branch renders.
    }

    @Test
    fun `swiping down the Todo list reloads it`() {
        // The plugin surface, and the shape tools/new_app.py stamps.
    }

    @Test
    fun `swiping down an empty Todo list reloads it`() {
        // Todo's own empty branch, so task 6's verticalScroll gets the same functional
        // check Apps' does rather than only the structural one.
    }
```

Each body: build the ViewModel over `platformHttp(Dispatchers.IO) { … }` with a handler that counts the list requests; `compose.setContent { SuperinTheme { <Screen>(vm, …) } }`; `compose.waitUntil { … }` for the first load; swipe down on the list; `compose.waitUntil { requests == 2 }`. Pass `bundled = emptyMap()` and no-op lambdas where a screen wants them.

`TodoScreen` calls `vm.refresh()` from its own `LaunchedEffect(Unit)` (`TodoScreen.kt:89`), so its first load needs no priming — count from there.

- [ ] **Step 7: Run the whole instrumented suite**

Run: `./gradlew :app:connectedDebugAndroidTest`
Expected: PASS, 7 tests. Report the device the run used (`adb shell getprop ro.build.version.sdk`).

- [ ] **Step 8: Mutation-verify — this is where tasks 4 and 6 get their deferred rows**

| Mutation | Must kill |
|---|---|
| Drop `verticalScroll` from Apps' empty `Column` (task 4's deferred row) | `swiping down the empty Apps tab reloads it` |
| Drop `verticalScroll` from Todo's empty branch (task 6's row, functionally this time) | `swiping down an empty Todo list reloads it` |
| Point `onRefresh` at `{}` on Store | `swiping down the Store catalogue reloads it` |
| Remove `PullToRefreshBox` from Todo, leaving the `Column` | `swiping down the Todo list reloads it` |

Restore byte-exactly after each. Cite the XML under `app/build/outputs/androidTest-results/connected/`, not a reconstructed line number.

- [ ] **Step 9: Run both gates, then commit**

```bash
./gradlew ktlintCheck :app:assembleDebug testDebugUnitTest lintDebug
./gradlew :app:connectedDebugAndroidTest
git add app/build.gradle.kts gradle/libs.versions.toml app/src/sharedTest app/src/androidTest \
        app/src/test/kotlin/com/superin/app/TestPlatformHttp.kt
git commit -m "test(app): perform the pull-to-refresh gesture on a device"
```

The `git add` of the old helper path is what stages the `git mv`'s deletion side. Confirm with `git status --porcelain` that the move shows as `R` and not as an add plus an untracked leftover.

---

### Task 8: The generator stamps all of it

**The defect.** `tools/new_app.py` writes the template every future plugin starts from. Left alone, plugin four begins without the retry button, without pull-to-refresh, and without task 5's cursor guard — and its author has no reason to suspect any of the three are missing.

**Why the template is last.** It has to be written against the finished shape. Todo is the worked example, and task 6 is where that shape settles.

**Files:**
- Modify: `tools/new_app.py`
- Test: `tools/test_new_app.py` (existing tests must keep passing; the ≤120-column test is the one that bites)

**Interfaces:**
- Consumes: the finished Todo shape from tasks 5 and 6.

- [ ] **Step 1: Run the existing generator tests to establish the baseline**

Run: `uv run pytest tools/test_new_app.py -v`
Expected: PASS. Note the count — the same tests must pass at the end, unchanged.

- [ ] **Step 2: Update the template constants**

- `_VIEW_MODEL`: `refresh()` gains `_state.update { it.refreshing() }` with Todo's comment; `loadMore()` gains `if (cursor != requestCursor) return@launchGuarded` with Todo's comment. Copy both from the finished `TodoViewModel` rather than rewording them — the template's whole value is that it is the finished shape. The existing three-mutation-rules comment block stays as it is.
- `_SCREEN`: the `PullToRefreshBox` + inner `Column` + `verticalScroll` structure from task 6, and `SuperinInlineError(it, onRetry = vm::refresh)` at `tools/new_app.py:510`.
- Also correct `tools/new_app.py:423-428`'s comment, which calls a load-more clobber "harmless". Task 5 showed it is harmless only in the no-duplicates sense and still leaves a gap; the guard the template now carries is what makes it actually harmless, and the comment should say so.

The template stamps **no** instrumented test. Task 7's suite proves a platform fact that does not vary per plugin, and a per-plugin emulator suite would multiply every plugin's test cost for no new information. Put that in one line of the template's comment so the next author knows it was decided rather than forgotten.

- [ ] **Step 3: Run the generator tests**

Run: `uv run pytest tools/test_new_app.py -v`
Expected: PASS, same count as step 1. The ≤120-column test is the likely failure — the `PullToRefreshBox` call with a long app id is about the longest line the template can produce. If it fails, break the arguments across lines; do not shorten the comment.

- [ ] **Step 4: Generate into the real tree and run the whole gate**

```bash
uv run python tools/new_app.py --app-id scratch --name Scratch --icon 🧪
./gradlew ktlintCheck :app:assembleDebug testDebugUnitTest lintDebug
uv run pytest
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
```

This is the only check that the template still compiles. Then revert it completely:

```bash
git clean -fdx apps/scratch
```

`git clean -fd` alone leaves the gitignored `ui/build` and `__pycache__` behind, so the directory survives; the path-scoped `-x` is bounded by the pathspec and cannot reach `.superpowers/`. **Never run `git clean -fdx` without a path** — that destroys this plan's own ledger. Confirm `git status --porcelain` is clean and `ls apps/` shows only `todo` before committing.

- [ ] **Step 5: Commit**

```bash
git add tools/new_app.py
git commit -m "feat(tools): stamp the retry affordance and the cursor guard into new plugins"
```

---

## Whole-branch close-out

- [ ] JVM gate green at HEAD: `./gradlew ktlintCheck :app:assembleDebug testDebugUnitTest lintDebug :app:assembleRelease`, `uv run pytest`, `uv run ruff check`, `uv run ruff format --check`, both custom lints, codegen drift.
- [ ] Emulator gate green at HEAD: `./gradlew :app:connectedDebugAndroidTest` on a booted `Pixel_4`.
- [ ] `kta-code-review` over the whole Kotlin diff (`git diff master...HEAD`).
- [ ] Report to the user, plainly:
  - every mutation and its evidence path — and, for each row this plan marks "nothing yet", where it was actually run;
  - whether all three of task 7's platform-fact cases passed, since spec decision 5 rests on two of them;
  - the CI ruling from task 7 — the emulator suite is local-only, and adding a CI job is the user's call;
  - the two consequences the spec records as accepted: a concurrent load-more clearing a refresh's flag early, and Store/Apps sharing one `StoreViewModel` so a pull on one sets the flag the other reads;
  - the one this plan adds: `:app` now owns the instrumented tests for a plugin's screen, so the plugin module has no instrumented suite of its own.
- [ ] **Do not merge or push.** Consent is per-batch and this batch has none.
