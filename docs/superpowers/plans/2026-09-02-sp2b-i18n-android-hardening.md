# Sub-project 2b — i18n + Android Structural Hardening Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the Android shell safe to build a second plugin and a chat screen on top of — collision-proof navigation, correct tab state, a real release build — and move every user-visible string into resources with a working language switch.

**Architecture:** Two halves that share the same files, so they ship as one plan. The structural half narrows the `AppEntry` contract so a plugin *cannot* claim a navigation route (the platform owns route registration outright), fixes tab state with Navigation Compose's own `saveState`/`restoreState`, and splits debug-only concessions out of the release build. The i18n half replaces every literal with a string resource, turns `toUserMessage()` into a resource reference, and uses AGP's `generateLocaleConfig` plus AppCompat's per-app locale API rather than a hand-rolled locale store.

**Tech Stack:** Kotlin 2.1.0, AGP 8.7.3, Jetpack Compose (BOM 2024.12.01), Navigation Compose 2.8.5, AndroidX AppCompat, Android lint, R8. Python 3.12 for the repo lint gate.

**Spec:** `docs/superpowers/specs/2026-09-02-superin-platform-design.md` — section 4b (i18n), section 10 item 2b, and four entries from section 11: route namespacing, tab state, release-build concerns, and (indirectly) the `AppEntry` contract they touch.

**Predecessors:** sub-project 1 (`docs/superpowers/decisions/2026-09-02-sub-project-1-rulings.md`, rulings R59 and R47 in particular) and sub-project 2a, whose error envelope this plan localizes.

## Global Constraints

- Kotlin 2.1.0 / AGP 8.7.3 / Gradle 8.10.2, `minSdk = 26`, `compileSdk = 35`, `targetSdk = 35`, `jvmTarget = "17"` on JDK 21. Do not bump any of these.
- All dependency versions come from `gradle/libs.versions.toml`. Never write a version literal in a `build.gradle.kts`.
- `apps/*/ui` may declare **no** `project(":` dependency (enforced by `tools/lint/check_isolation.py`); it gets `:platform-sdk` from the `superin.plugin-ui` convention plugin.
- Anything common to every plugin ui module belongs in `build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts`, not copied into each plugin.
- Code under any `generated/` directory is never hand-edited.
- **`values/` is English, `values-vi/` is Vietnamese.** Android falls back to `values/` for any unmatched locale, so the default must be the widest-understood language (spec section 4b rule 3). This is a reversible decision if the app ever targets Vietnam only.
- The backend never sends prose; the client maps an error `code` to a resource (spec section 4b rule 1, delivered by 2a).
- **Kotlin work goes through this repo's `kta-*` tooling** (in `.claude/`), but each tool has a scope:
  - **`kta-compose-developer`** is a Jetpack Compose specialist and **refuses non-UI work**, so dispatch it only for tasks that actually write `@Composable` code — here that is Task 5 (shell screens) and Task 7 (the Settings screen). Tasks 1, 2, 3 and 8 are SDK contracts, ViewModel logic, Gradle configuration and a Python script; those go to a general implementer.
  - **`kta-unit-test`** for Kotlin tests; **`kta-code-review`** on every Kotlin diff, in addition to the task review — it is framework-agnostic, so it applies to UI and non-UI Kotlin alike.
  - `kta-compose-optimizer` needs exactly one `@Composable` and blocks on `AskUserQuestion`, so it does not fit autonomous execution; `kta-module` applies only if a new Gradle module appears, which none does here.
- Conventional commits (`feat:`, `fix:`, `test:`, `chore:`, `refactor:`, `docs:`).
- Prefer an established library or framework feature over hand-rolling. Name which one you used.

## Correction to the spec, made before writing this plan

Spec section 4b rule 7 says to enforce "no hardcoded strings" by setting Android lint's **`HardcodedText`** to error. That will not work, and the lint jar settles it: `HardcodedValuesDetector` registers `HardcodedText` at severity `WARNING` and it inspects `android:text` in **layout XML**. This app has no layouts — every string is a Kotlin literal in a `@Composable` — so raising it to error would produce a green build and zero protection, which is worse than no gate because it looks like one. Task 8 replaces it with a small repo check and does not configure `HardcodedText` at all: configuring a check that can never fire is noise.

**Two other rules need no code, which is the more useful half of this finding.** `ResourcePrefixDetector` (`ResourceName`) and `TranslationDetector` (`MissingTranslation`) are both **`FATAL`** by default. So "a plugin string without its prefix" and "a string in `values/` with no `values-vi/`" are already build failures the moment `resourcePrefix` is set and lint runs — no Python rule, no XML parsing, no extra dependency. An earlier draft of this plan wrote a `check_isolation.py` rule for the prefix case; it was redundant and is gone.

## File Structure

```
platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/
├── AppEntry.kt          # MODIFY  — contract narrows: appId + @Composable Content, no NavGraphBuilder
├── AppRegistry.kt       # MODIFY  — throw on duplicate appId; own the route naming
├── ErrorMessages.kt     # MODIFY  — return UserMessage (@StringRes + args), not String
platform/android/sdk/src/main/res/
├── values/strings.xml   # NEW     — platform error strings, English
└── values-vi/strings.xml# NEW     — Vietnamese

app/
├── build.gradle.kts     # MODIFY  — buildTypes, minify, appcompat, lint, generateLocaleConfig
├── proguard-rules.pro   # NEW     — ServiceLoader keep rules for AppEntry
├── src/main/AndroidManifest.xml    # MODIFY — no cleartext, AppCompat theme, locale service
├── src/debug/AndroidManifest.xml   # NEW    — usesCleartextTraffic, debug only
└── src/main/
    ├── res/values/strings.xml      # NEW  — shell strings, English
    ├── res/values-vi/strings.xml   # NEW  — Vietnamese
    ├── res/values/themes.xml       # NEW  — AppCompat theme (required by AppCompatActivity)
    ├── res/resources.properties    # NEW  — unqualifiedResLocale=en (generateLocaleConfig input)
    └── kotlin/com/superin/app/
        ├── MainActivity.kt  # MODIFY — AppCompatActivity, namespaced routes, tab state, one VM
        ├── StoreViewModel.kt# MODIFY — UserMessage state + in-flight guard
        └── ui/
            ├── StoreScreen.kt    # MODIFY — stringResource
            ├── AppsScreen.kt     # MODIFY — stringResource
            ├── ChatPlaceholderScreen.kt # MODIFY — stringResource
            └── SettingsScreen.kt # NEW    — language picker

apps/todo/ui/
├── src/main/kotlin/TodoAppEntry.kt  # MODIFY — new AppEntry contract
├── src/main/kotlin/TodoScreen.kt    # MODIFY — stringResource
├── src/main/kotlin/TodoViewModel.kt # MODIFY — UserMessage state
└── src/main/res/values{,-vi}/strings.xml  # NEW — prefixed todo_*

build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts  # MODIFY — resourcePrefix, lint
gradle/libs.versions.toml                                  # MODIFY — appcompat
tools/lint/check_composable_strings.py                     # NEW    — the one i18n rule AGP doesn't gate
AGENTS.md                                                  # NEW    — project rules (repo has none today)
CLAUDE.md                                                  # NEW    — one-line pointer to AGENTS.md
.github/workflows/ci.yml                                   # MODIFY — lint + release build
```

**`tools/lint/check_isolation.py` is deliberately absent from that list.** Everything this plan needs from the resource side is already fatal in AGP lint; the only i18n rule with no standard enforcement is a literal in `Text(`, and that is one fifteen-line script rather than a rule bolted onto the isolation checker.

**Task order is not arbitrary.** Tasks 1-3 are structural and touch `AppEntry`, navigation, and the build; Tasks 4-7 move strings through those same files. Doing strings first would mean re-editing every file when the contract changes. Task 8's gate lands last because it cannot pass until Tasks 4-6 have emptied the literals out.

---

### Task 1: Make route collisions impossible (discharges ruling R59)

**Files:**
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/AppEntry.kt`
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/AppRegistry.kt`
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt`
- Modify: `apps/todo/ui/src/main/kotlin/TodoAppEntry.kt`
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/AppRegistryTest.kt`

**Interfaces:**
- Produces: `AppEntry { val appId: String; @Composable fun Content(platform: PlatformContext) }`; `AppRegistry.load(): List<AppEntry>` throwing `IllegalStateException` on a duplicate `appId`; `AppRegistry.routeOf(appId: String): String` returning `"apps/$appId"`. Task 2 navigates with `routeOf`; sub-project 2c deep-links into it from a chat card.
- Consumes: `PlatformContext` (unchanged).

**The defect.** `AppEntry.rootRoute` is registered straight into the shell's single global `NavGraph`, and `NavGraphBuilder.addDestination` resolves a duplicate route by **replacement**. A plugin declaring `rootRoute = "store"` silently takes over the shell's Store screen — no build error, no crash, just the wrong screen. With one plugin it is theoretical; sub-project 4 adds Notes and Expense, and sub-project 2c adds a `chat` route worth colliding with.

**Why narrow the contract instead of prefixing the string.** Handing the plugin a namespaced route to register still leaves it holding a `NavGraphBuilder` — it can call `composable("store")` anyway, and nothing checks. Taking `NavGraphBuilder` away entirely makes the collision unrepresentable: the plugin supplies a composable, the platform owns every route string. A plugin that later needs internal navigation nests its own `NavHost` inside its `Content`, which keeps its back stack its own business.

- [ ] **Step 1: Write the failing test**

`platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/AppRegistryTest.kt`:

```kotlin
package com.superin.platform.sdk

import androidx.compose.runtime.Composable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private class FakeEntry(override val appId: String) : AppEntry {
    @Composable
    override fun Content(platform: PlatformContext) = Unit
}

class AppRegistryTest {
    @Test
    fun `route is namespaced under the app id`() {
        assertEquals("apps/todo", AppRegistry.routeOf("todo"))
    }

    @Test
    fun `a namespaced route cannot equal a shell route`() {
        // The concrete defect: a plugin used to be able to declare "store".
        // Every shell route is a bare word, so an "apps/" prefix can never
        // collide with one.
        listOf("chat", "store", "apps", "settings").forEach { shellRoute ->
            assertTrue(AppRegistry.routeOf(shellRoute) != shellRoute)
        }
    }

    @Test
    fun `duplicate app ids fail loudly instead of one silently winning`() {
        val error = assertFailsWith<IllegalStateException> {
            AppRegistry.validate(listOf(FakeEntry("todo"), FakeEntry("todo")))
        }
        assertTrue(error.message!!.contains("todo"))
    }

    @Test
    fun `distinct app ids validate and come back sorted`() {
        val entries = AppRegistry.validate(listOf(FakeEntry("todo"), FakeEntry("expense")))
        assertEquals(listOf("expense", "todo"), entries.map { it.appId })
    }

    @Test
    fun `a blank app id is rejected`() {
        // A blank id would produce the route "apps/", which collides with
        // any other blank-id plugin and reads as a shell route.
        assertFailsWith<IllegalStateException> {
            AppRegistry.validate(listOf(FakeEntry(" ")))
        }
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew :platform-sdk:testDebugUnitTest --rerun-tasks`
Expected: FAIL — `AppRegistry.routeOf` and `AppRegistry.validate` do not exist, and `AppEntry` still requires `rootRoute` and `register`.

- [ ] **Step 3: Narrow the `AppEntry` contract**

`AppEntry.kt`:

```kotlin
package com.superin.platform.sdk

import androidx.compose.runtime.Composable

class PlatformContext(val http: PlatformHttp)

/**
 * A plugin's UI entry point.
 *
 * Deliberately does NOT receive a NavGraphBuilder. Route strings in
 * Navigation Compose are global, and `NavGraphBuilder.addDestination`
 * resolves a duplicate by replacement — so a plugin that could register its
 * own destination could silently replace a shell screen (a plugin declaring
 * the route "store" used to take over the Store tab). The platform owns
 * every route string; a plugin supplies only a composable.
 *
 * A plugin needing internal navigation nests its own NavHost inside
 * [Content], which keeps its back stack local to the plugin.
 */
interface AppEntry {
    /** Must match the `id` in this plugin's `app.toml`. */
    val appId: String

    @Composable
    fun Content(platform: PlatformContext)
}
```

`AppRegistry.kt`:

```kotlin
package com.superin.platform.sdk

import java.util.ServiceLoader

object AppRegistry {
    /** The single place a plugin's navigation route is named. */
    fun routeOf(appId: String): String = "apps/$appId"

    fun load(): List<AppEntry> =
        validate(ServiceLoader.load(AppEntry::class.java, AppEntry::class.java.classLoader).toList())

    /**
     * Rejects a plugin set that cannot be registered unambiguously, and
     * returns it sorted by app id so the Apps list has a stable order.
     *
     * Separate from [load] so it is testable without a ServiceLoader.
     */
    fun validate(entries: List<AppEntry>): List<AppEntry> {
        entries.forEach { entry ->
            check(entry.appId.isNotBlank()) {
                "AppEntry ${entry::class.java.name} has a blank appId"
            }
        }
        val duplicates = entries.groupBy { it.appId }.filterValues { it.size > 1 }
        check(duplicates.isEmpty()) {
            "duplicate appId(s) ${duplicates.keys.sorted()} — each plugin must have a unique " +
                "id; two plugins claiming one id would resolve to one route and one would " +
                "silently win"
        }
        return entries.sortedBy { it.appId }
    }
}
```

- [ ] **Step 4: Run to verify it passes**

Run: `./gradlew :platform-sdk:testDebugUnitTest --rerun-tasks`
Expected: PASS (5 tests)

- [ ] **Step 5: Move the Todo plugin onto the new contract**

`apps/todo/ui/src/main/kotlin/TodoAppEntry.kt` in full:

```kotlin
package com.superin.apps.todo

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext

class TodoAppEntry : AppEntry {
    override val appId = "todo"

    @Composable
    override fun Content(platform: PlatformContext) {
        TodoScreen(viewModel { TodoViewModel(TodoApiImpl(platform.http)) })
    }
}
```

- [ ] **Step 6: Register plugin destinations from the shell**

In `MainActivity.kt`, replace the `entries.forEach { entry -> entry.register(this, app.platformContext) }` block inside the `NavHost` with platform-owned registration:

```kotlin
                entries.forEach { entry ->
                    composable(AppRegistry.routeOf(entry.appId)) {
                        entry.Content(app.platformContext)
                    }
                }
```

and change the Apps-tab navigation to use the same function, which removes the `rootRoute` lookup entirely:

```kotlin
                composable("apps") {
                    AppsScreen(storeViewModel) { appId ->
                        navController.navigate(AppRegistry.routeOf(appId))
                    }
                }
```

Note the `entries.firstOrNull { it.appId == appId }` guard disappears: the route is derived from the id, so there is nothing to look up and nothing to silently do nothing about. If an id has no registered entry, `navigate` throws — a loud failure, which is the point.

(`storeViewModel` is hoisted in Task 2; until then keep the existing `viewModel { StoreViewModel(app.storeApi) }` call here.)

- [ ] **Step 7: Build everything and commit**

```bash
./gradlew :platform-sdk:testDebugUnitTest :app:assembleDebug :app:testDebugUnitTest :apps-todo-ui:assembleDebug :apps-todo-ui:testDebugUnitTest --rerun-tasks
uv run python tools/lint/check_isolation.py
```

Expected: BUILD SUCCESSFUL, lint exit 0.

```bash
git add platform/android/sdk apps/todo/ui app/src/main
git commit -m "feat(sdk): platform owns plugin routes so collisions cannot happen"
```

- [ ] **Step 8: Update the spec, since this closes a documented gap**

In `docs/superpowers/specs/2026-09-02-superin-platform-design.md`: update section 3's "Phía Android" bullet to describe `AppEntry` as `appId` + a composable with the platform owning routes, and remove the "Route namespacing" entry from section 11.

```bash
git add docs/superpowers/specs/2026-09-02-superin-platform-design.md
git commit -m "docs: spec describes platform-owned plugin routes"
```

---

### Task 2: Tab state and in-flight guards

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt`
- Modify: `app/src/main/kotlin/com/superin/app/StoreViewModel.kt`
- Test: `app/src/test/kotlin/com/superin/app/StoreViewModelTest.kt`

**Interfaces:**
- Produces: `StoreViewModel` with `pending: StateFlow<Set<String>>` (app ids with an install/uninstall in flight) and a refresh that does not stack.
- Consumes: `AppRegistry.routeOf` from Task 1.

**Three defects, one task** (they are the same two files, and fixing one exposes the next):

1. **No `saveState`/`restoreState`.** Switching tabs destroys the destination, so the ViewModel is recreated and refires its `LaunchedEffect(Unit)` network call. Every tab switch is a round trip.
2. **Two `StoreViewModel` instances.** `MainActivity` calls `viewModel { StoreViewModel(app.storeApi) }` inside both the `store` and `apps` destinations. Those are different `NavBackStackEntry` ViewModel stores, so Store and Apps each hold their own copy and each fetch independently — installing in one tab does not update the other.
3. **No in-flight guard.** A double-tapped Install fires two requests whose responses can land out of order, so the list can end up showing the pre-install state.

- [ ] **Step 1: Write the failing test**

Add to `app/src/test/kotlin/com/superin/app/StoreViewModelTest.kt`, matching the file's existing MockEngine + `StandardTestDispatcher` setup:

```kotlin
    @Test
    fun `a second install of the same app while one is in flight is ignored`() = runTest {
        var installCalls = 0
        val vm = storeViewModel { request ->
            when {
                request.url.encodedPath.endsWith("/install") -> {
                    installCalls++
                    respondJson("{}")
                }
                else -> respondJson("""[{"id":"todo","name":"Todo","description":"d","icon":"x","premium":false,"installed":false}]""")
            }
        }

        vm.refresh()
        advanceUntilIdle()

        vm.install("todo")
        vm.install("todo")
        advanceUntilIdle()

        // Two taps, one request: otherwise the two responses race and the
        // list can settle on the pre-install state.
        assertEquals(1, installCalls)
    }

    @Test
    fun `installing one app does not block installing another`() = runTest {
        // The guard must be per app id, not a global lock, or the UI feels broken.
        var installs = mutableListOf<String>()
        val vm = storeViewModel { request ->
            if (request.url.encodedPath.endsWith("/install")) {
                installs += request.url.encodedPath
                respondJson("{}")
            } else {
                respondJson("""[{"id":"todo","name":"Todo","description":"d","icon":"x","premium":false,"installed":false},{"id":"notes","name":"Notes","description":"d","icon":"x","premium":false,"installed":false}]""")
            }
        }
        vm.refresh()
        advanceUntilIdle()

        vm.install("todo")
        vm.install("notes")
        advanceUntilIdle()

        assertEquals(2, installs.size)
    }

    @Test
    fun `pending exposes the app id while its install is in flight`() = runTest {
        val vm = storeViewModel { respondJson("""[]""") }
        vm.install("todo")
        // Before the coroutine completes, the UI needs to know to disable the button.
        assertTrue("todo" in vm.pending.value)
        advanceUntilIdle()
        assertTrue(vm.pending.value.isEmpty())
    }

    @Test
    fun `overlapping refreshes do not stack`() = runTest {
        var listCalls = 0
        val vm = storeViewModel { listCalls++; respondJson("""[]""") }
        vm.refresh()
        vm.refresh()
        vm.refresh()
        advanceUntilIdle()
        // The newest refresh wins; the earlier ones are cancelled rather
        // than all three landing in an arbitrary order.
        assertEquals(1, listCalls)
    }
```

If the existing file has no `storeViewModel { ... }` / `respondJson(...)` helper, write these against its existing construction pattern rather than introducing new helpers.

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --rerun-tasks`
Expected: FAIL — `pending` does not exist; both installs fire.

- [ ] **Step 3: Implement the guards**

`StoreViewModel.kt`, rewritten:

```kotlin
package com.superin.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface StoreState {
    data object Loading : StoreState
    data class Data(val apps: List<StoreAppOut>) : StoreState
    data class Error(val message: UserMessage) : StoreState
}

class StoreViewModel(private val api: StoreApi) : ViewModel() {
    private val _state = MutableStateFlow<StoreState>(StoreState.Loading)
    val state: StateFlow<StoreState> = _state

    /** App ids with an install/uninstall in flight, so the UI can disable those buttons. */
    private val _pending = MutableStateFlow<Set<String>>(emptySet())
    val pending: StateFlow<Set<String>> = _pending

    private var refreshJob: Job? = null

    fun refresh() {
        // Cancel rather than skip: the caller asking again means the caller
        // wants current data, and a stale in-flight response landing after a
        // newer one would show older state.
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch { loadInto(_state) }
    }

    fun install(appId: String) = mutate(appId) { api.install(appId) }

    fun uninstall(appId: String) = mutate(appId) { api.uninstall(appId) }

    private inline fun mutate(appId: String, crossinline block: suspend () -> Unit) {
        // Per-app-id guard, not a global lock: installing Todo must not block
        // installing Notes. A repeated tap on the same app is dropped, which
        // is what stops two responses racing to set the list.
        if (appId in _pending.value) return
        _pending.value = _pending.value + appId
        viewModelScope.launch {
            try {
                block()
                loadInto(_state)
            } finally {
                // finally, not after the try: a cancelled ViewModel scope must
                // not leave the id stuck in `pending` forever.
                _pending.value = _pending.value - appId
            }
        }
    }

    private suspend fun loadInto(target: MutableStateFlow<StoreState>) {
        target.value = try {
            StoreState.Data(api.listApps())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            StoreState.Error(e.toUserMessage())
        }
    }
}
```

`UserMessage` arrives in Task 4; until then keep `StoreState.Error(val message: String)` and `e.toUserMessage()` returning `String`.

- [ ] **Step 4: Run to verify it passes**

Run: `./gradlew :app:testDebugUnitTest --rerun-tasks`
Expected: PASS (4 new tests plus the existing ones)

- [ ] **Step 5: Hoist the ViewModel and preserve tab state**

In `MainActivity.kt`'s `Shell`, create the ViewModel once — `Shell` runs inside `setContent`, so `viewModel {}` here scopes to the Activity and both tabs share one instance:

```kotlin
    val storeViewModel: StoreViewModel = viewModel { StoreViewModel(app.storeApi) }
```

Pass `storeViewModel` into both `StoreScreen(...)` and `AppsScreen(...)` in place of the two separate `viewModel { }` calls. Then make tab switching preserve state:

```kotlin
                    onClick = {
                        navController.navigate(tab.route) {
                            // saveState/restoreState keep each tab's back stack and
                            // ViewModel alive across switches, so returning to a tab
                            // does not recreate its screen and refire its network call.
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
```

Add `import androidx.navigation.NavGraph.Companion.findStartDestination`. The previous `popUpTo("chat")` had no `saveState`, which is why nothing was preserved.

Because `StoreScreen` and `AppsScreen` both call `LaunchedEffect(Unit) { vm.refresh() }` and now share one ViewModel, entering the Apps tab after the Store tab triggers a second fetch. Move the initial load out of the screens: delete both `LaunchedEffect(Unit) { vm.refresh() }` lines and add one in `Shell`:

```kotlin
    LaunchedEffect(Unit) { storeViewModel.refresh() }
```

- [ ] **Step 6: Verify and commit**

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest --rerun-tasks
```

Then run the app on an emulator and confirm by hand: switch Chat → Store → Apps → Store and check the Store list does not flash its loading spinner on the second visit. Report what you observed.

```bash
git add app/src
git commit -m "fix(app): preserve tab state, share one store view model, guard in-flight writes"
```

---

### Task 3: A release build that actually works

**Files:**
- Modify: `app/build.gradle.kts`
- Create: `app/proguard-rules.pro`
- Modify: `app/src/main/AndroidManifest.xml`
- Create: `app/src/debug/AndroidManifest.xml`
- Modify: `.github/workflows/ci.yml`

**Interfaces:**
- Produces: a `release` build type with R8 enabled and HTTPS-only; `BuildConfig.SERVER_BASE_URL` per build type.

**Two defects.** `android:usesCleartextTraffic="true"` and the emulator base URL `http://10.0.2.2:8000` sit in `defaultConfig` and the main manifest, so a release build ships both — plaintext traffic allowed, pointing at a loopback address. And nothing has ever run R8 on this app: plugin discovery goes through `ServiceLoader`, which has no call site R8 can see, so minification will strip the `AppEntry` implementations and the Apps list will be silently empty in release.

- [ ] **Step 1: Split the build types**

In `app/build.gradle.kts`, remove `buildConfigField(...)` from `defaultConfig` and add:

```kotlin
    buildTypes {
        debug {
            // Emulator loopback; paired with the cleartext permission in
            // src/debug/AndroidManifest.xml so neither reaches release.
            buildConfigField("String", "SERVER_BASE_URL", "\"http://10.0.2.2:8000\"")
        }
        release {
            buildConfigField("String", "SERVER_BASE_URL", "\"https://api.superin.app\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
```

The release URL is a placeholder for a domain that does not exist yet; it is still the right shape, because the alternative — leaving the emulator address — is a release build that talks to the user's own device.

- [ ] **Step 2: Move the cleartext permission into the debug manifest**

Delete `android:usesCleartextTraffic="true"` from `app/src/main/AndroidManifest.xml`, and create `app/src/debug/AndroidManifest.xml`:

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <!-- Debug only: the emulator reaches the dev backend over plain HTTP at
         10.0.2.2. Release builds must not allow cleartext, which is the
         default for targetSdk 28+ once this attribute is absent. -->
    <application android:usesCleartextTraffic="true" />
</manifest>
```

- [ ] **Step 3: Write the keep rules**

`app/proguard-rules.pro`:

```proguard
# Plugin discovery goes through java.util.ServiceLoader, reading
# META-INF/services/com.superin.platform.sdk.AppEntry. R8 sees no call site
# for these classes or their constructors, so without these rules it strips
# them and the Apps list is silently empty in a release build.
#
# Deliberately a plain -keep (no allowobfuscation): the service file lists
# fully-qualified names, and not renaming them removes any dependence on R8
# rewriting that resource correctly.
-keep class * implements com.superin.platform.sdk.AppEntry {
    public <init>();
}

# kotlinx.serialization generates a synthetic serializer per @Serializable
# class, reached reflectively via Companion.serializer(). Ktor's
# ContentNegotiation resolves those at runtime.
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class **$$serializer { *; }
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    *** serializer(...);
}
-keepclasseswithmembers class ** {
    kotlinx.serialization.KSerializer serializer(...);
}
```

- [ ] **Step 4: Verify the release build and that the service file survived**

```bash
./gradlew :app:assembleRelease --rerun-tasks
unzip -p app/build/outputs/apk/release/app-release-unsigned.apk \
  META-INF/services/com.superin.platform.sdk.AppEntry
```

Expected: BUILD SUCCESSFUL, and the second command prints exactly `com.superin.apps.todo.TodoAppEntry`. An empty or renamed value means the keep rules are wrong — that is the failure this step exists to catch, and it is invisible in a debug build.

Also confirm the release manifest has no cleartext flag:

```bash
grep -c usesCleartextTraffic app/build/intermediates/merged_manifest/release/AndroidManifest.xml || echo "absent (correct)"
```

(The exact intermediates path varies by AGP version; if it differs, find the merged release manifest under `app/build/intermediates/` and check that one. Report the path you used.)

- [ ] **Step 5: Add the release build to CI**

In `.github/workflows/ci.yml`'s android job, add `:app:assembleRelease` to the Gradle invocation, and add the service-file assertion as a shell step so a broken keep rule fails the PR rather than a store submission.

- [ ] **Step 6: Commit**

```bash
git add app/build.gradle.kts app/proguard-rules.pro app/src/main/AndroidManifest.xml app/src/debug .github/workflows/ci.yml
git commit -m "fix(app): release build is https-only and survives R8"
```

---

### Task 4: `toUserMessage` returns a resource, not prose (discharges ruling R47)

**Files:**
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ErrorMessages.kt`
- Create: `platform/android/sdk/src/main/res/values/strings.xml`
- Create: `platform/android/sdk/src/main/res/values-vi/strings.xml`
- Modify: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ErrorMessagesTest.kt`

**Interfaces:**
- Produces: `data class UserMessage(@StringRes val res: Int, val args: List<Any> = emptyList())` and `Throwable.toUserMessage(): UserMessage`; `@Composable fun UserMessage.resolve(): String`. Tasks 5 and 6 consume these from the shell and from Todo.
- Consumes: `ApiException` / `ApiError` from sub-project 2a.

**Why a data class and not a bare `@StringRes Int`.** One message is parameterized — the fallback `"Lỗi máy chủ (418)."` carries the HTTP status. A bare resource id cannot express that, so the choice would be either to drop the status (losing the only diagnostic the fallback has) or to keep a parallel `String` path (which is the thing being removed). Spec section 4b rule 2 permits a resource id *or* a sealed `UserError`; `UserMessage` is the smallest type that covers both cases.

- [ ] **Step 1: Write the failing test**

Rewrite `ErrorMessagesTest.kt`:

```kotlin
package com.superin.platform.sdk

import kotlinx.serialization.SerializationException
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ErrorMessagesTest {
    @Test
    fun `a known code maps to its own resource`() {
        assertEquals(
            R.string.superin_error_app_not_installed,
            ApiException(ApiError("app_not_installed"), 403).toUserMessage().res,
        )
    }

    @Test
    fun `distinct codes on the same status map to distinct resources`() {
        // The whole reason 2a made the client parse the body.
        val notInstalled = ApiException(ApiError("app_not_installed"), 403).toUserMessage()
        val forbidden = ApiException(ApiError("forbidden"), 403).toUserMessage()
        assertTrue(notInstalled.res != forbidden.res)
    }

    @Test
    fun `an unmapped code falls back and carries the status as an argument`() {
        val message = ApiException(ApiError("some_future_code"), 418).toUserMessage()
        assertEquals(R.string.superin_error_server, message.res)
        assertEquals(listOf<Any>(418), message.args)
    }

    @Test
    fun `a serialization failure keeps its own bucket`() {
        assertEquals(
            R.string.superin_error_parse,
            SerializationException("bad").toUserMessage().res,
        )
    }

    @Test
    fun `anything else is a connection error`() {
        assertEquals(R.string.superin_error_network, IOException().toUserMessage().res)
    }

    @Test
    fun `no message carries prose from the SDK`() {
        // Guards the R47 reversal: a String return type is how Vietnamese
        // prose got into the SDK in the first place.
        val message = ApiException(ApiError("rate_limited"), 429).toUserMessage()
        assertTrue(message.res != 0)
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew :platform-sdk:testDebugUnitTest --rerun-tasks`
Expected: FAIL — `R.string.superin_error_*` unresolved and `toUserMessage()` returns `String`.

- [ ] **Step 3: Add the platform strings**

`platform/android/sdk/src/main/res/values/strings.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<!-- Platform SDK error messages. Prefixed superin_ so they cannot collide
     with a plugin's or the shell's resources when AGP merges them. -->
<resources>
    <string name="superin_error_device">Could not identify this device.</string>
    <string name="superin_error_app_not_installed">This app is not installed.</string>
    <string name="superin_error_forbidden">You do not have access to this.</string>
    <string name="superin_error_unknown_app">App not found.</string>
    <string name="superin_error_not_found">Not found.</string>
    <string name="superin_error_rate_limited">You have used up your quota. Try again later.</string>
    <string name="superin_error_invalid_cursor">The list changed — please reload.</string>
    <string name="superin_error_invalid_input">Invalid input.</string>
    <string name="superin_error_server_down">The server is having trouble.</string>
    <string name="superin_error_server">Server error (%1$d).</string>
    <string name="superin_error_parse">Could not read the server\'s response.</string>
    <string name="superin_error_network">Connection error.</string>
</resources>
```

`platform/android/sdk/src/main/res/values-vi/strings.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="superin_error_device">Chưa xác định được thiết bị.</string>
    <string name="superin_error_app_not_installed">Ứng dụng chưa được cài đặt.</string>
    <string name="superin_error_forbidden">Không có quyền truy cập.</string>
    <string name="superin_error_unknown_app">Không tìm thấy ứng dụng.</string>
    <string name="superin_error_not_found">Không tìm thấy.</string>
    <string name="superin_error_rate_limited">Bạn đã dùng hết lượt, thử lại sau.</string>
    <string name="superin_error_invalid_cursor">Danh sách đã thay đổi, hãy tải lại.</string>
    <string name="superin_error_invalid_input">Dữ liệu không hợp lệ.</string>
    <string name="superin_error_server_down">Máy chủ đang gặp sự cố.</string>
    <string name="superin_error_server">Lỗi máy chủ (%1$d).</string>
    <string name="superin_error_parse">Lỗi xử lý dữ liệu từ máy chủ.</string>
    <string name="superin_error_network">Lỗi kết nối.</string>
</resources>
```

- [ ] **Step 4: Implement**

`ErrorMessages.kt` in full:

```kotlin
package com.superin.platform.sdk

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import kotlinx.serialization.SerializationException

/**
 * A user-facing message as a string resource plus its format arguments.
 *
 * Not a `String`: the SDK has no business holding prose in one language
 * (this reverses sub-project 1's ruling R47, which was right for a
 * single-language app and wrong once i18n exists). Not a bare
 * `@StringRes Int` either, because the fallback message carries the HTTP
 * status and a resource id alone cannot express an argument.
 */
data class UserMessage(
    @StringRes val res: Int,
    val args: List<Any> = emptyList(),
)

@Composable
fun UserMessage.resolve(): String = stringResource(res, *args.toTypedArray())

/**
 * Maps a Throwable caught around a PlatformHttp call to a [UserMessage].
 *
 * Branching is on the backend's error `code`, not the HTTP status: one status
 * covers several distinct failures (403 is both "app not installed" and a
 * genuine permission denial; 429 is a rate limit or an exhausted quota), so a
 * status-based mapping is guaranteed to show a wrong message eventually.
 *
 * A SerializationException (Ktor's JsonConvertException extends it) keeps its
 * own branch: in a Pydantic -> OpenAPI -> Kotlin pipeline, a response that
 * does not match the generated DTO is a distinct and likely failure, not a
 * dropped connection.
 */
fun Throwable.toUserMessage(): UserMessage = when (this) {
    is ApiException -> when (error.code) {
        "missing_device_id", "unauthorized" -> UserMessage(R.string.superin_error_device)
        "app_not_installed" -> UserMessage(R.string.superin_error_app_not_installed)
        "forbidden" -> UserMessage(R.string.superin_error_forbidden)
        "unknown_app" -> UserMessage(R.string.superin_error_unknown_app)
        "task_not_found", "not_found" -> UserMessage(R.string.superin_error_not_found)
        "rate_limited" -> UserMessage(R.string.superin_error_rate_limited)
        "invalid_cursor" -> UserMessage(R.string.superin_error_invalid_cursor)
        "validation_error", "bad_request" -> UserMessage(R.string.superin_error_invalid_input)
        "internal_error", "not_ready" -> UserMessage(R.string.superin_error_server_down)
        else -> UserMessage(R.string.superin_error_server, listOf(httpStatus))
    }
    is SerializationException -> UserMessage(R.string.superin_error_parse)
    else -> UserMessage(R.string.superin_error_network)
}
```

Add `implementation(libs.androidx.annotation)` to `platform/android/sdk/build.gradle.kts` — `@StringRes` comes from `androidx.annotation`, which is currently only a transitive dependency and must be declared to be used directly. Add to `gradle/libs.versions.toml`:

```toml
androidx-annotation = { module = "androidx.annotation:annotation", version = "1.9.1" }
```

- [ ] **Step 5: Run to verify it passes**

Run: `./gradlew :platform-sdk:testDebugUnitTest --rerun-tasks`
Expected: PASS (6 tests). Unit tests can reference `R.string.*` because AGP generates `R` for the library's own `debugUnitTest` compilation; the *values* are meaningless in a plain JVM test, which is why every assertion compares ids, never rendered text.

- [ ] **Step 6: Commit**

```bash
git add platform/android/sdk gradle/libs.versions.toml
git commit -m "feat(sdk): toUserMessage returns a string resource instead of prose"
```

---

### Task 5: Shell strings

**Files:**
- Create: `app/src/main/res/values/strings.xml`, `app/src/main/res/values-vi/strings.xml`
- Modify: `app/src/main/AndroidManifest.xml`
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt`
- Modify: `app/src/main/kotlin/com/superin/app/StoreViewModel.kt`
- Modify: `app/src/main/kotlin/com/superin/app/ui/StoreScreen.kt`, `AppsScreen.kt`, `ChatPlaceholderScreen.kt`
- Modify: `app/src/test/kotlin/com/superin/app/StoreViewModelTest.kt`

**Interfaces:**
- Consumes: `UserMessage` and `resolve()` from Task 4.

- [ ] **Step 1: Write the shell strings**

`app/src/main/res/values/strings.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">Superin</string>
    <string name="tab_chat">Chat</string>
    <string name="tab_store">Store</string>
    <string name="tab_apps">Apps</string>
    <string name="tab_settings">Settings</string>
    <string name="action_retry">Try again</string>
    <string name="action_install">Install</string>
    <string name="action_uninstall">Remove</string>
    <string name="error_prefix">Error: %1$s</string>
    <string name="apps_empty">No apps yet — open the Store to install one</string>
    <string name="chat_placeholder">Chat with the AI assistant is coming in 2c</string>
</resources>
```

`app/src/main/res/values-vi/strings.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="tab_chat">Chat</string>
    <string name="tab_store">Store</string>
    <string name="tab_apps">Ứng dụng</string>
    <string name="tab_settings">Cài đặt</string>
    <string name="action_retry">Thử lại</string>
    <string name="action_install">Cài đặt</string>
    <string name="action_uninstall">Gỡ</string>
    <string name="error_prefix">Lỗi: %1$s</string>
    <string name="apps_empty">Chưa có app nào — vào Store để install</string>
    <string name="chat_placeholder">Chat AI sẽ có ở 2c</string>
</resources>
```

`app_name` is intentionally absent from `values-vi/`: a product name is not translated, and Android falls back to `values/`.

- [ ] **Step 2: Use them**

In `AndroidManifest.xml`, change `android:label="Superin"` to `android:label="@string/app_name"`.

In `MainActivity.kt`, replace the `Tab` label with a resource id:

```kotlin
private data class Tab(val route: String, @StringRes val label: Int, val icon: String)

private val TABS = listOf(
    Tab("chat", R.string.tab_chat, "💬"),
    Tab("store", R.string.tab_store, "🛍️"),
    Tab("apps", R.string.tab_apps, "📱"),
)
```

and the label lambda becomes `label = { Text(stringResource(tab.label)) }`. The `icon` stays a literal emoji: an emoji is not language-specific, and Task 8's gate is scoped to `Text(` calls with a literal, so pass it as `Text(tab.icon)` where `tab.icon` is a property, not an inline literal.

In `StoreScreen.kt` and `AppsScreen.kt`, replace each literal:

```kotlin
            Text(stringResource(R.string.error_prefix, state.message.resolve()))
            Button(onClick = { vm.refresh() }) { Text(stringResource(R.string.action_retry)) }
```

```kotlin
                            OutlinedButton(onClick = { vm.uninstall(app.id) }) {
                                Text(stringResource(R.string.action_uninstall))
                            }
                        } else {
                            Button(onClick = { vm.install(app.id) }) {
                                Text(stringResource(R.string.action_install))
                            }
```

```kotlin
                    Text(stringResource(R.string.apps_empty))
```

In `ChatPlaceholderScreen.kt`: `Text(stringResource(R.string.chat_placeholder))`.

Also wire Task 2's `pending` into the buttons, which is what it was added for:

```kotlin
                        val busy = app.id in vm.pending.collectAsState().value
                        if (app.installed) {
                            OutlinedButton(onClick = { vm.uninstall(app.id) }, enabled = !busy) {
```

- [ ] **Step 3: Fix the tests, build, and commit**

`StoreViewModelTest.kt` assertions on `StoreState.Error` now compare `message.res` against a resource id rather than a rendered string.

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest --rerun-tasks
```

```bash
git add app/src
git commit -m "feat(app): move shell strings into resources"
```

---

### Task 6: Plugin strings under `resourcePrefix`

**Files:**
- Modify: `build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts`
- Create: `apps/todo/ui/src/main/res/values/strings.xml`, `apps/todo/ui/src/main/res/values-vi/strings.xml`
- Modify: `apps/todo/ui/src/main/kotlin/TodoScreen.kt`, `TodoViewModel.kt`
- Modify: `app/build.gradle.kts`, `.github/workflows/ci.yml`
- Modify: `apps/todo/ui/src/test/kotlin/TodoViewModelTest.kt`

**Interfaces:**
- Produces: `resourcePrefix` set per plugin by the convention plugin.

**The risk this addresses.** AGP merges library resources into the app. Two plugins each defining `<string name="empty">` collide, and one silently wins — the same class of silent failure as a duplicated `META-INF/services` entry.

**And the mechanism is entirely AGP's.** `resourcePrefix` plus running lint is the whole gate: `ResourcePrefixDetector` declares its `ResourceName` issue at severity **`FATAL`**, so a violation fails the build with no configuration. There is nothing to write. Step 4 verifies that by watching it fail on purpose, which is the only honest way to claim a gate exists.

- [ ] **Step 1: Set the prefix in the convention plugin**

In `superin.plugin-ui.gradle.kts`, inside the `extensions.configure<LibraryExtension>` block:

```kotlin
    // Module path is apps/<id>/ui, so the plugin's id is the parent directory.
    // Derived rather than declared: a plugin author cannot forget it, and it
    // cannot disagree with the module's location.
    resourcePrefix = "${project.projectDir.parentFile.name}_"
```

- [ ] **Step 2: Add the Todo strings**

`apps/todo/ui/src/main/res/values/strings.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="todo_title">Todo</string>
    <string name="todo_input_placeholder">Something to do…</string>
    <string name="todo_action_add">Add</string>
    <string name="todo_action_delete">Delete</string>
    <string name="todo_action_load_more">Load more</string>
    <string name="todo_error_prefix">Error: %1$s</string>
</resources>
```

`apps/todo/ui/src/main/res/values-vi/strings.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="todo_title">Việc cần làm</string>
    <string name="todo_input_placeholder">Việc cần làm...</string>
    <string name="todo_action_add">Thêm</string>
    <string name="todo_action_delete">Xóa</string>
    <string name="todo_action_load_more">Tải thêm</string>
    <string name="todo_error_prefix">Lỗi: %1$s</string>
</resources>
```

- [ ] **Step 3: Use them**

In `TodoViewModel.kt`, `_error` becomes `MutableStateFlow<UserMessage?>(null)` (importing `com.superin.platform.sdk.UserMessage`). In `TodoScreen.kt`, replace `Text("✅ Todo", ...)` with `Text(stringResource(R.string.todo_title), ...)` (keeping the emoji out of the translated string), `Text("Thêm")` with `Text(stringResource(R.string.todo_action_add))`, `Text("Xóa")` with the delete resource, the placeholder with `Text(stringResource(R.string.todo_input_placeholder))`, the "Tải thêm" button added in 2a Task 9 with `stringResource(R.string.todo_action_load_more)`, and the error line with:

```kotlin
        error?.let {
            Text(
                stringResource(R.string.todo_error_prefix, it.resolve()),
                color = MaterialTheme.colorScheme.error,
            )
        }
```

Import `com.superin.apps.todo.R` — the plugin's own `R`, generated from its `namespace`.

- [ ] **Step 4: Prove AGP's own check enforces the prefix — do not write a second one**

An earlier draft of this plan added a `resourcePrefix` rule to `tools/lint/check_isolation.py`. That was **redundant**, and the check that settles it is in the lint jar: `ResourcePrefixDetector` declares the `ResourceName` issue at severity **`FATAL`**, and its message is *"Resource named '%1$s' does not start with the project's resource prefix"*. Setting `resourcePrefix` in Step 1 therefore already fails the build. A parallel Python rule would be forty lines, four tests and a `defusedxml` dependency buying nothing.

So verify the existing gate rather than duplicating it. Add a deliberately wrong string:

```bash
printf '<resources><string name="oops">x</string></resources>\n' \
  > apps/todo/ui/src/main/res/values/wrong.xml
./gradlew :apps-todo-ui:lintDebug
```

Expected: **FAIL**, naming `ResourceName` and `oops`. If it passes, `resourcePrefix` did not take effect and Step 1 is wrong — that is the whole point of this step.

Then remove the probe:

```bash
rm apps/todo/ui/src/main/res/values/wrong.xml
```

Record the lint output in the task report. A gate nobody has watched fail is a gate nobody knows works.

- [ ] **Step 5: Turn on the translation check too, then run everything and commit**

`MissingTranslation` is already `FATAL` in lint (`TranslationDetector`), so "added a string to `values/` and forgot `values-vi/`" is gated for free — but only if lint actually runs. Add `lintDebug` to CI's android job alongside the builds, and add to the convention plugin's `LibraryExtension` block and `app/build.gradle.kts`:

```kotlin
    lint {
        abortOnError = true
    }
```

That is the entire configuration needed: both `ResourceName` and `MissingTranslation` are fatal by default, so there is nothing to raise.

```bash
uv run python tools/lint/check_isolation.py
./gradlew :apps-todo-ui:assembleDebug :apps-todo-ui:testDebugUnitTest :apps-todo-ui:lintDebug :app:assembleDebug :app:lintDebug --rerun-tasks
```

Expected: all green. If lint reports a missing translation, a string was added to `values/` without a `values-vi/` counterpart — add the translation, do not suppress the check.

```bash
git add build-logic apps/todo/ui app/build.gradle.kts .github/workflows/ci.yml
git commit -m "feat(i18n): plugin string resources under AGP's prefix and translation checks"
```

---

### Task 7: Language switching

**Files:**
- Modify: `gradle/libs.versions.toml`, `app/build.gradle.kts`
- Modify: `app/src/main/AndroidManifest.xml`
- Create: `app/src/main/res/values/themes.xml`, `app/src/main/res/resources.properties`
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt`
- Create: `app/src/main/kotlin/com/superin/app/ui/SettingsScreen.kt`

**Interfaces:**
- Produces: a Settings tab with a language picker driving `AppCompatDelegate.setApplicationLocales`.

**Use the platform mechanism, not a locale store.** Android 13+ has per-app language preferences; AndroidX AppCompat backports both the API and the persistence down to our `minSdk = 26`. Spec section 4b rule 5 forbids writing our own.

Three facts verified against the AGP 8.7.3 and Ktor sources in the local Gradle cache before writing this task, because each one would otherwise be a guess:

- AGP 8.7.3 **does** support `androidResources { generateLocaleConfig = true }` (`ApplicationAndroidResourcesImpl` defaults it to `false`; `GenerateLocaleConfigTask` exists). So `locales_config.xml` is generated from the resources actually present — no hand-maintained list to drift.
- That task requires the default locale, read from a **`res/resources.properties`** file (`ExtractSupportedLocalesTask` fails with "No resources.properties file found" / "No locale is set for unqualified res" without it).
- On API < 33 the persistence needs AppCompat's `AppLocalesMetadataHolderService` declared with `autoStoreLocales`, and `AppCompatDelegate` requires the Activity to be an `AppCompatActivity` under a `Theme.AppCompat` theme — which the current `Theme.Material.Light.NoActionBar` is not, so a theme has to come with it.

- [ ] **Step 1: Add the dependency**

`gradle/libs.versions.toml`:

```toml
appcompat = "1.7.0"
```

```toml
androidx-appcompat = { module = "androidx.appcompat:appcompat", version.ref = "appcompat" }
```

`app/build.gradle.kts`: `implementation(libs.androidx.appcompat)`, and inside `android { }`:

```kotlin
    androidResources {
        // AGP generates res/xml/_generated_res_locale_config.xml from the
        // locales actually present in resources and points
        // android:localeConfig at it, so the system language picker lists
        // exactly what the app ships. Requires res/resources.properties.
        generateLocaleConfig = true
    }
```

- [ ] **Step 2: Declare the default locale**

`app/src/main/res/resources.properties`:

```properties
# The locale that unqualified res/values/ is written in. AGP needs this to
# generate the locale config; without it the build fails with
# "No locale is set for unqualified res".
unqualifiedResLocale=en
```

- [ ] **Step 3: Add an AppCompat theme and the locale service**

`app/src/main/res/values/themes.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<!-- The UI is entirely Compose, so this theme exists only because
     AppCompatActivity requires a Theme.AppCompat descendant — and
     AppCompatActivity is what makes AppCompatDelegate.setApplicationLocales
     work below API 33. -->
<resources>
    <style name="Theme.Superin" parent="Theme.AppCompat.DayNight.NoActionBar" />
</resources>
```

In `AndroidManifest.xml`, set `android:theme="@style/Theme.Superin"` on `<application>` and add inside it:

```xml
        <!-- AppCompat persists the per-app locale itself on API < 33 when this
             service is declared with autoStoreLocales. Disabled as a component;
             AppCompat only reads its metadata. -->
        <service
            android:name="androidx.appcompat.app.AppLocalesMetadataHolderService"
            android:enabled="false"
            android:exported="false">
            <meta-data
                android:name="autoStoreLocales"
                android:value="true" />
        </service>
```

- [ ] **Step 4: Make `MainActivity` an `AppCompatActivity`**

Change `class MainActivity : ComponentActivity()` to `class MainActivity : AppCompatActivity()`, importing `androidx.appcompat.app.AppCompatActivity`. `setContent` still works — `AppCompatActivity` is a `ComponentActivity`.

- [ ] **Step 5: Add the Settings screen**

`app/src/main/kotlin/com/superin/app/ui/SettingsScreen.kt`:

```kotlin
package com.superin.app.ui

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.superin.app.R

/**
 * `tag` is empty for "follow the system language" — an empty LocaleListCompat
 * is how AppCompat is told to clear an app-specific override, not null.
 */
private data class LanguageOption(val tag: String, val labelRes: Int)

private val LANGUAGES = listOf(
    LanguageOption("", R.string.settings_language_system),
    LanguageOption("en", R.string.settings_language_en),
    LanguageOption("vi", R.string.settings_language_vi),
)

@Composable
fun SettingsScreen() {
    // Read once on entry: setApplicationLocales recreates the activity, so
    // this composable is rebuilt with the new value anyway.
    var selected by remember {
        mutableStateOf(AppCompatDelegate.getApplicationLocales().toLanguageTags())
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            stringResource(R.string.settings_language),
            style = MaterialTheme.typography.titleMedium,
        )
        LANGUAGES.forEach { option ->
            Row(option, selected) {
                selected = option.tag
                AppCompatDelegate.setApplicationLocales(
                    LocaleListCompat.forLanguageTags(option.tag)
                )
            }
        }
    }
}

@Composable
private fun Row(option: LanguageOption, selected: String, onSelect: () -> Unit) {
    androidx.compose.foundation.layout.Row(
        Modifier.selectable(selected = selected == option.tag, onClick = onSelect)
            .padding(vertical = 8.dp),
    ) {
        RadioButton(selected = selected == option.tag, onClick = onSelect)
        Text(stringResource(option.labelRes), Modifier.padding(start = 8.dp))
    }
}
```

Add to `app/src/main/res/values/strings.xml`:

```xml
    <string name="settings_language">Language</string>
    <string name="settings_language_system">System default</string>
    <string name="settings_language_en">English</string>
    <string name="settings_language_vi">Tiếng Việt</string>
```

and to `values-vi/strings.xml`:

```xml
    <string name="settings_language">Ngôn ngữ</string>
    <string name="settings_language_system">Theo hệ thống</string>
```

`settings_language_en` and `settings_language_vi` are deliberately not translated — a language's own name is how a user recognizes it in a picker, whatever the current UI language.

- [ ] **Step 6: Add the tab**

In `MainActivity.kt`, add `Tab("settings", R.string.tab_settings, "⚙️")` to `TABS` and `composable("settings") { SettingsScreen() }` to the `NavHost`.

- [ ] **Step 7: Verify by hand — this one cannot be unit tested**

```bash
./gradlew :app:assembleDebug --rerun-tasks
```

Then on an emulator: open Settings, pick Tiếng Việt, and confirm the tab labels, Store buttons and Todo screen all switch. Pick English and confirm they switch back. Kill and relaunch the app and confirm the choice persisted (that is the `autoStoreLocales` service doing its job). Then check Android's own Settings → Apps → Superin → Language lists English and Tiếng Việt and nothing else (that is `generateLocaleConfig`). **Report each of these four observations explicitly** — a locale switch that silently does nothing is the normal failure here, and no automated check in this plan would catch it.

- [ ] **Step 8: Commit**

```bash
git add gradle/libs.versions.toml app/build.gradle.kts app/src/main
git commit -m "feat(i18n): per-app language switching via AppCompat and generateLocaleConfig"
```

---

### Task 8: Project rules, and the one check worth writing

**Files:**
- Create: `AGENTS.md`, `CLAUDE.md` (a symlink or one-line pointer to it)
- Create: `tools/lint/check_composable_strings.py`, `tools/lint/test_check_composable_strings.py`
- Modify: `app/build.gradle.kts`, `build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts`
- Modify: `.github/workflows/ci.yml`, `README.md`

**Interfaces:**
- Produces: `check_composable_strings(repo_root: Path) -> list[str]` and a CLI exiting non-zero on any violation; a committed rules file every agent and contributor reads.

**How much checking is warranted here, decided explicitly.** A mechanical gate earns its place when a violation is **both invisible and expensive**. Measured against that, the i18n rules split three ways:

| Rule | Enforcement | Why |
|---|---|---|
| Plugin string missing its prefix | AGP lint `ResourceName` (**already `FATAL`**) | Nothing to write — Task 6 |
| String in `values/` with no `values-vi/` | AGP lint `MissingTranslation` (**already `FATAL`**) | Nothing to write — Task 6 |
| String literal typed straight into `Text(` | this task's script | No standard check exists for Compose; lint's `HardcodedText` reads layout XML only |
| Everything else (naming, layout, style) | `AGENTS.md` | Low stakes, or judgment |

**Two things this task deliberately does not do.** It does not add a `resourcePrefix` rule to `check_isolation.py` — AGP already fails the build. And it does not use pygments to strip comments before matching, the way `check_isolation.py` does. That machinery exists there because a false negative means an undetected architecture violation; here a false negative means one untranslated string, and a false positive means someone rewords a comment. A plain regex is proportionate to those stakes, and the script stays fifteen lines instead of seventy.

**And the honest limit on this one:** it is a judgment call, not a necessity. The harm from a hardcoded string is bounded — one label in the wrong language, found by the first person who switches — and the reason to gate it anyway is that `Text("Thêm")` is the single most likely regression in a Compose codebase written largely by agents, and a rule in a document is followed probabilistically. If that trade ever stops feeling worth fifteen lines, delete the script and keep the `AGENTS.md` rule; nothing else in this plan depends on it.

- [ ] **Step 1: Write the rules file the repo does not have**

`git ls-files` currently returns no `CLAUDE.md` or `AGENTS.md` — `.claude/` exists but is untracked, so a fresh clone and a human contributor see no project rules at all. Several of this plan's Global Constraints are permanent facts about the repo rather than facts about this plan, and they belong somewhere committed.

Create `AGENTS.md` at the repo root covering, one short line each:

- Versions are fixed: Kotlin 2.1.0, AGP 8.7.3, Gradle 8.10.2, `minSdk 26`, `compileSdk`/`targetSdk 35`, `jvmTarget 17` on JDK 21. Do not bump them incidentally.
- Dependency versions live in `gradle/libs.versions.toml`. Never a version literal in a `build.gradle.kts`.
- Anything common to every plugin ui module goes in `build-logic/.../superin.plugin-ui.gradle.kts`, not copied per plugin.
- `apps/*/service` may import only stdlib, third-party, and `server.sdk`. `apps/*/ui` may declare no `project(":` dependency. No plugin references another plugin.
- Plugin data access goes through `ctx.repo(Model)`, never `Model.find(...)` — a forgotten `user_id` filter is a cross-user leak.
- Never hand-edit anything under a `generated/` directory. Run `uv run python tools/codegen/generate.py`.
- User-visible strings are resources: `values/` is English, `values-vi/` is Vietnamese, and a plugin's names start with `<app_id>_`. No literal in `Text(`.
- Errors: raise `AppError`, never `HTTPException`. The response envelope is `{"error": {"code", "params", "request_id"}}`. The backend never returns prose.
- Kotlin work goes through the `kta-*` skills: `kta-compose-developer` for `@Composable` code (it refuses non-UI work), `kta-unit-test` for Kotlin tests, `kta-code-review` for any Kotlin diff.
- Conventional commits.
- The four commands that gate a PR, so a contributor can run them before pushing.

Then `CLAUDE.md` pointing at it, so both tools find the same rules:

```markdown
See [AGENTS.md](AGENTS.md) — one set of project rules for every agent and contributor.
```

A symlink would be tidier but does not survive a Windows checkout without `core.symlinks`, and this repo is developed on Windows.

- [ ] **Step 2: Write the failing test**

`tools/lint/test_check_composable_strings.py`:

```python
from pathlib import Path

from tools.lint.check_composable_strings import check_composable_strings


def _write(root: Path, rel: str, body: str) -> None:
    path = root / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(body, encoding="utf-8")


def test_literal_in_text_is_caught(tmp_path):
    _write(tmp_path, "app/src/main/kotlin/S.kt", 'fun a() { Text("Thêm") }\n')
    violations = check_composable_strings(tmp_path)
    assert len(violations) == 1
    assert "Thêm" in violations[0]


def test_string_resource_passes(tmp_path):
    _write(
        tmp_path,
        "app/src/main/kotlin/S.kt",
        "fun a() { Text(stringResource(R.string.action_add)) }\n",
    )
    assert check_composable_strings(tmp_path) == []


def test_a_property_or_variable_passes(tmp_path):
    # Emoji icons and server-provided text arrive as values, not literals.
    _write(tmp_path, "app/src/main/kotlin/S.kt", "fun a() { Text(tab.icon) }\n")
    assert check_composable_strings(tmp_path) == []


def test_raw_string_literal_in_text_is_caught(tmp_path):
    _write(tmp_path, "app/src/main/kotlin/S.kt", 'fun a() { Text("""Xin chào""") }\n')
    assert len(check_composable_strings(tmp_path)) == 1


def test_test_sources_are_out_of_scope(tmp_path):
    # Tests legitimately assert on literal text.
    _write(tmp_path, "app/src/test/kotlin/S.kt", 'fun a() { Text("literal") }\n')
    assert check_composable_strings(tmp_path) == []


def test_generated_sources_are_out_of_scope(tmp_path):
    _write(
        tmp_path,
        "apps/todo/ui/src/main/kotlin/generated/S.kt",
        'fun a() { Text("literal") }\n',
    )
    assert check_composable_strings(tmp_path) == []


def test_a_commented_out_example_is_a_known_false_positive(tmp_path):
    # Documented, not fixed: stripping comments properly needs the lexer
    # machinery check_isolation.py carries, and the cost of this false
    # positive is rewording a comment. The escape hatch is the marker below.
    _write(tmp_path, "app/src/main/kotlin/S.kt", '// Text("example")  # noqa: i18n\n')
    assert check_composable_strings(tmp_path) == []
```

- [ ] **Step 3: Run to verify it fails**

Run: `uv run pytest tools/lint/test_check_composable_strings.py -v`
Expected: FAIL — module does not exist.

- [ ] **Step 4: Implement**

`tools/lint/check_composable_strings.py`:

```python
"""Fail the build on a user-facing string literal written inline in Compose.

Android lint's HardcodedText does NOT cover this: it inspects `android:text`
in layout XML, and this app has no layouts. No standard Kotlin or Compose
linter has an equivalent rule, so this is the one i18n rule the project has
to check itself — the prefix and missing-translation rules are already
`FATAL` in AGP lint and need no code (see AGENTS.md).

Scope is deliberately one pattern: a string literal as the first argument to
`Text(`. In Compose essentially all visible text passes through `Text(`,
including the labels and placeholders that wrap it, so this covers the
realistic regression — someone typing a message inline — without drowning in
route names, map keys and test tags.

Also deliberately a plain regex, not the pygments lexer that
check_isolation.py uses to strip comments first. There the stakes justify it:
a false negative is an undetected architecture violation. Here a false
negative is one untranslated string and a false positive is a reworded
comment, so a commented-out `Text("…")` is a known, documented false
positive with `# noqa: i18n` as the escape hatch.
"""

import re
import sys
from pathlib import Path

# Text( followed by a string literal — plain or raw.
_TEXT_LITERAL = re.compile(r'\bText\(\s*("""|")')
_ALLOW = "noqa: i18n"
_SKIP_PARTS = ("/build/", "/src/test/", "/src/androidTest/", "/generated/")


def check_composable_strings(repo_root: Path) -> list[str]:
    violations: list[str] = []
    for kt in sorted(repo_root.rglob("*.kt")):
        if any(part in kt.as_posix() for part in _SKIP_PARTS):
            continue
        for lineno, line in enumerate(
            kt.read_text(encoding="utf-8").splitlines(), start=1
        ):
            if _ALLOW in line or not _TEXT_LITERAL.search(line):
                continue
            violations.append(
                f"{kt.relative_to(repo_root)}:{lineno}: Text() nhận chuỗi cứng "
                f"— dùng stringResource(R.string.…): {line.strip()}"
            )
    return violations


def main() -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    repo_root = Path(__file__).resolve().parents[2]
    violations = check_composable_strings(repo_root)
    for violation in violations:
        print(violation)
    if violations:
        print(f"\n{len(violations)} chuỗi cứng trong Compose")
        return 1
    print("check_composable_strings: OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
```

Line-based rather than whole-file: it gives a line number in the message, which is the difference between a useful failure and a scavenger hunt.

- [ ] **Step 5: Run to verify it passes, then run it on the real repo**

```bash
uv run pytest tools/lint/test_check_composable_strings.py -v
uv run python tools/lint/check_composable_strings.py
```

Expected: tests pass, and the real repo exits 0 — which is only true if Tasks 5-7 actually emptied every literal. If it reports a violation, fix the string, not the checker.

- [ ] **Step 6: Wire into CI and document**

Add `uv run python tools/lint/check_composable_strings.py` to `.github/workflows/ci.yml` where `check_isolation.py` already runs. Lint (`ResourceName`, `MissingTranslation`) was wired in Task 6.

In `README.md`, point at `AGENTS.md` for the rules and list the gate commands.

- [ ] **Step 7: Full verification and commit**

```bash
uv run pytest -v
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
./gradlew :platform-sdk:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest :app:lintDebug :apps-todo-ui:assembleDebug :apps-todo-ui:testDebugUnitTest :apps-todo-ui:lintDebug --rerun-tasks
uv run python tools/codegen/generate.py && git status --porcelain
```

Expected: everything green, codegen leaves the tree clean.

```bash
git add AGENTS.md CLAUDE.md tools/lint .github/workflows/ci.yml README.md
git commit -m "feat(i18n): project rules file and a Compose hardcoded-string check"
```

- [ ] **Step 8: Correct the spec**

Section 4b rule 7 was already corrected when this plan was written (the spec names `check_composable_strings.py` and records why `HardcodedText` cannot serve as the gate) — verify that text matches what Task 8 built, and note there that the prefix and missing-translation rules need no code because AGP lint already treats both as fatal. Then remove the "Tab state" and "Mối lo cho release build" entries from section 11, discharged by Tasks 2 and 3.

```bash
git add docs/superpowers/specs/2026-09-02-superin-platform-design.md
git commit -m "docs: spec records which i18n rules AGP already gates"
```

---

## Self-Review

**Spec coverage (section 4b and section 10 item 2b).** Rule 1 (backend codes, no prose) — delivered by 2a, consumed here in Task 4. Rule 2 (`toUserMessage` stops returning `String`) — Task 4. Rule 3 (`values/` English, `values-vi/`) — Tasks 4, 5, 6, and a Global Constraint. Rule 4 (per-plugin resources, `resourcePrefix`) — Task 6, using AGP's own fatal `ResourceName` check rather than the repo lint rule the spec suggested. Rule 5 (per-app language via the platform mechanism) — Task 7. Rule 6 (backend locale from `Accept-Language`) — **not in this plan**: it exists only to serve email (sub-project 3) and push (sub-project 6), and there is no user document to store a preference on until sub-project 3 replaces `X-Device-Id`. Rule 7 (gate) — Task 8, with the spec corrected. Section 11 items: route namespacing — Task 1; tab state — Task 2; release build — Task 3.

**Placeholder scan.** No "TBD"/"TODO"/"handle errors" steps; every code step carries real code. Two steps describe rather than quote, both because a plan should not invent what it has not read: Task 2 Step 1 and Task 6 Step 6 say to match the existing test files' construction helpers. Task 3 Step 4's merged-manifest path is version-dependent and says so, with an instruction to report the path actually used.

**Type consistency.** `AppEntry { appId; @Composable Content(PlatformContext) }` (Task 1) is what `TodoAppEntry` implements (Task 1 Step 5) and what `MainActivity` registers via `AppRegistry.routeOf` (Tasks 1, 2). `UserMessage(res, args)` + `resolve()` (Task 4) is the type of `StoreState.Error.message` (Task 2 Step 3, adopted in Task 5) and of `TodoViewModel._error` (Task 6). `StoreViewModel.pending: StateFlow<Set<String>>` (Task 2) is read by `StoreScreen` (Task 5). Every `R.string.*` id referenced in Kotlin is defined in a `values/strings.xml` in the same task or an earlier one.

**Two forward-compatibility notes for 2c, stated here so 2c does not have to rediscover them.** `AppRegistry.routeOf(appId)` is the deep-link target a chat card navigates to. And the `chat` route is a shell route, so under Task 1's scheme no plugin can shadow it — which is exactly why Task 1 comes before 2c rather than after.

**How much of this plan is mechanical enforcement, and why that shrank.** Four of the five i18n rules need no code: `ResourceName` and `MissingTranslation` are already `FATAL` in AGP lint (Task 6), `HardcodedText` is irrelevant and is not configured at all, and the naming and style rules go in `AGENTS.md` because their stakes are low. Exactly one gets a check — a literal in `Text(` — because no standard tool covers Compose and it is the likeliest regression in an agent-written UI. Task 8 states the criterion applied (*a gate earns its place when a violation is both invisible and expensive*) and states plainly that this last one is a judgment call that can be deleted without affecting anything else.

**One thing this plan cannot verify automatically, called out rather than glossed.** Task 7 Step 7 is manual emulator verification of the language switch, its persistence, and the system language list. A locale switch that silently does nothing is the normal failure mode, and nothing else in this plan would catch it.
