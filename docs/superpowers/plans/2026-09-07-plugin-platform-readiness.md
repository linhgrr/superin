# Plugin Platform Readiness — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the SDK a screen-state contract that makes a missing loading or error state unrepresentable, so sub-project 4's two plugins are a test of the architecture rather than of what their author remembered.

**Architecture:** One `ScreenState<T>` in `:platform-sdk` replaces the three sealed copies that exist today (`StoreUiState`, `ChatHistory`, and Todo's four loose flows). A `ScreenContent` composable renders `Loading` and `Error` itself and hands over the content slot only for `Data`. A `failing()` transition helper is the single place that chooses between the two error positions. The Robolectric/Compose test wiring that only `:app` has is extracted so `:platform-sdk` and every plugin can test a composable at all.

**Tech Stack:** Kotlin 2.4.10, Compose BOM 2026.08.00, Gradle 9.7.1, AGP 9.4.0, JVM 17 on JDK 21, Robolectric 4.16.1, JUnit4, FastAPI + Beanie, uv, ruff 0.16.6.

**Spec:** `docs/superpowers/specs/2026-09-07-plugin-platform-readiness-design.md` — read it first; every task below argues from it.

## Global Constraints

- Branch is `feat/plugin-platform-readiness`, already created with the spec committed on it. **Never merge or push without the user's explicit consent.**
- Kotlin work routes through the `kta-*` skills (AGENTS.md): `kta-compose-developer` for `@Composable` code, `kta-unit-test` for Kotlin tests, `kta-code-review` for any Kotlin diff.
- No compatibility shims, no aliases, no dead code. A deletion lands in the same commit as its replacement.
- Every test is mutation-verified with a byte-exact restore. Each task names the mutation its test must be killed by; a test that survives its mutation is not done.
- Comments explain why, never what. No literal strings in `Text(`. ktlint `max_line_length = 120`. SDK resources prefixed `superin_`, plugin resources `<app_id>_`.
- Conventional commits, one concern per commit.
- The gate, green per commit: `./gradlew ktlintCheck :app:assembleDebug testDebugUnitTest lintDebug :app:assembleRelease`, `uv run pytest`, `uv run ruff check` and `ruff format --check`, `uv run python tools/lint/check_isolation.py`, `uv run python tools/lint/check_composable_strings.py`, and codegen drift (`uv run python tools/codegen/generate.py` then `git diff --exit-code` on the generated tree).
- `CancellationException` is always rethrown before the generic `catch`, never turned into either error position.

## File Structure

**Created**

| File | Responsibility |
|---|---|
| `build-logic/src/main/kotlin/superin.compose-test.gradle.kts` | The Robolectric-offline + Compose-test dependency wiring, shared by three consumers (the staging task it consumes lives in the root `build.gradle.kts`) |
| `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenState.kt` | The sealed contract and `failing()` |
| `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenContent.kt` | Renders the contract; owns the "slot only for `Data`" rule |
| `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenChrome.kt` | The five leaf composables |
| `platform/android/sdk/src/test/kotlin/.../ui/ScreenStateTest.kt` | `failing()`, JVM |
| `platform/android/sdk/src/test/kotlin/.../ui/ScreenContentTest.kt` | The SDK's first Robolectric Compose test |
| `app/src/test/kotlin/com/superin/app/AppEntryConformanceTest.kt` | Every bundled plugin is discovered and names its own resources |
| `apps/todo/ui/src/test/kotlin/TodoScreenTest.kt` | The first Compose screen test for a plugin |
| `apps/todo/ui/src/test/resources/robolectric.properties` | Pins `sdk=36`; every module running a Robolectric test needs its own |
| `tools/new_app.py` | Stamps `apps/<id>/` from the finished contract |
| `tools/test_new_app.py` | Generates into `tmp_path` and lints the output |

**Deleted**

| File / symbol | Why |
|---|---|
| `StoreUiState` (in `StoreViewModel.kt:22-42`) | Replaced by `ScreenState<StoreContent>` |
| `ChatHistory` (in `ChatViewModel.kt:178-189`) | Replaced by `ScreenState<ChatHistoryContent>` |
| `apps/todo/ui/src/test/kotlin/TodoEntryDiscoveryTest.kt` | Its three tests are subsumed by `AppEntryConformanceTest`, which covers every plugin instead of one |
| `app/src/test/kotlin/com/superin/app/StoreUiStateTest.kt` | Renamed to `InstalledAppsTest.kt`; the function it tests outlives the type it was named for |

**Modified** — `build.gradle.kts` (root), `app/build.gradle.kts`, `platform/android/sdk/build.gradle.kts`, `build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts`, `StoreViewModel.kt`, `ChatViewModel.kt`, `ui/StoreScreen.kt`, `ui/AppsScreen.kt`, `ui/ChatScreen.kt`, `CardRouting.kt`, `MainActivity.kt`, `PluginDestinations.kt`, `apps/todo/ui/src/main/kotlin/{TodoViewModel,TodoScreen}.kt`, `server/loader.py`, `README.md`, and the six affected test files.

Task order is a dependency order for tasks 1–7. Tasks 8 and 9 touch nothing tasks 1–7 touch and may be pulled forward if a shorter first commit is wanted.

---

### Task 1: Three modules need the same Compose-test wiring and only one has it

**The defect.** `:platform-sdk` cannot test a composable. Its whole test source set is JVM-only — `ui/theme/ColorSchemeContrastTest.kt` asserts on the palette, not on rendering — and `platform/android/sdk/build.gradle.kts:39-41` has only `junit`, `kotlinx-coroutines-test` and `ktor-client-mock`. Neither can any plugin: `superin.plugin-ui` gives a plugin `junit`, `kotlinx-coroutines-test` and the ktor mock trio. So `ScreenContent` (Task 3) would have nowhere to be tested, and `TodoScreen` (Task 6) likewise.

`:app` has all of it, in six pieces: `robolectric`, `platform(compose-bom)` and `compose-ui-test-junit4` on `testImplementation`, `compose-ui-test-manifest` on `debugImplementation` (`app/build.gradle.kts:142-145`), `testOptions.unitTests.isIncludeAndroidResources = true` (`:52`), and the offline-Robolectric wiring at `:98-114` whose comments record that Robolectric 4.16.1 percent-encodes a working-copy path containing a space and then fails to load.

**Why extract rather than copy.** Three consumers, and the block needed a comment to explain itself. Copying it twice is how that comment stops being true in one of the copies.

**What the convention does and does not carry.** It carries the dependencies and the `Test`-task wiring, which are plain Gradle. It does **not** carry `isIncludeAndroidResources`, because that lives inside `android {}` and the shared script would have to reach a `CommonExtension` across both `com.android.application` and `com.android.library`; that is a cast worth avoiding for one line that is already present in `:app` and is one line to add elsewhere.

It also cannot carry `src/test/resources/robolectric.properties`, which every module running a Robolectric test needs while `targetSdk` is 37: Robolectric picks its SDK from `targetSdk` and there is no android-all artifact for 37, so a module without the file fails with a dependency-resolution error rather than a legible one. `:app` has carried this file since its first Robolectric test. It stays a per-module file — that is where Robolectric looks, and the framework supports per-package files deliberately — so the convention's job is to *say so*, in its own comment, at the place an author applies it. Task 10's generator stamps it, and `check_isolation.py` makes its absence in a plugin module a lint failure rather than a confusing test error.

**One change while extracting, and the shape it has to take.** `copyRobolectricRuntime` currently stages the android-all jar into the consuming module's own build directory. The jar is **204 MB**, so at today's three modules that is 612 MB of duplicated build output and about 1.2 GB once Notes and Expense land — plus a 204 MB copy per module per CI job. One shared directory is the goal.

A shared *directory* is not enough on its own: N modules each registering their own `Copy` into it is N tasks in N projects claiming one output path, and Gradle rejects that as an implicit dependency the moment two of their `Test` tasks run in a single invocation — which the verification command below does, and which a plain `./gradlew test` will do as soon as Task 6 lands a Robolectric test in `:apps-todo-ui`. So the **producer is registered once, in the root build script**, and the convention plugin only consumes it by task path. Registering it on `rootProject` from inside the convention would be cross-project mutation, which works here only because project isolation is off; `dependsOn(":stageRobolectricRuntime")` is an ordinary task dependency and needs no such licence.

**Test:** the build itself. `:platform-sdk:testDebugUnitTest` must run a Robolectric test offline after this task, which Task 2 provides; here the check is that all three modules configure and that `./gradlew ktlintCheck testDebugUnitTest` stays green with no new downloads.

Be honest about what this cannot prove: `:platform-sdk` and `:apps-todo-ui` have no Robolectric test yet, so a green run in those two modules shows only that they configure. Robolectric's SDK-picker does not run until a `RobolectricTestRunner` class exists, so the first test in each module is the real proof that the wiring works — Task 2 for the SDK, Task 6 for Todo.

**Files:**
- Create: `build-logic/src/main/kotlin/superin.compose-test.gradle.kts`
- Modify: `build.gradle.kts` (the root script — gains the one staging task), `app/build.gradle.kts` (remove `:98-114`, the four dependency lines and the `robolectricRuntime(libs.robolectric.android.all)` line, apply the plugin), `platform/android/sdk/build.gradle.kts`, `build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts`

**Interfaces:**
- Produces: a plugin id `superin.compose-test`, applicable to any module that has already applied an AGP plugin. After it, `createComposeRule`, `RobolectricTestRunner` and `@Config` are available in that module's `test` source set. Also produces the root task `:stageRobolectricRuntime`, the build's single android-all staging step.

- [ ] **Step 1: Register the one staging task in the root build script**

`build.gradle.kts`, after the existing `subprojects { }` block. `libs` accessors are available in root build scripts, so the catalog is reached directly:

```kotlin
// Robolectric downloads its android-all jar on first use unless told otherwise, which
// would make the test gate depend on the network. Staged from a resolved configuration
// instead, and pointed at with robolectric.offline in `superin.compose-test`.
//
// One task for the whole build, here, rather than one per consuming module. The jar is
// 204 MB, so a per-module copy costs that again for every plugin ui module -- but a
// shared *directory* alone is not enough either: N modules each registering their own
// copy into it is N tasks in N projects claiming one output path, which Gradle rejects
// as an implicit dependency the moment two of their Test tasks run in one invocation.
// One producer, N consumers.
val robolectricRuntime = configurations.create("robolectricRuntime")

dependencies {
    add(robolectricRuntime.name, libs.robolectric.android.all)
}

tasks.register<Copy>("stageRobolectricRuntime") {
    from(robolectricRuntime)
    into(layout.buildDirectory.dir("robolectric-runtime"))
}
```

- [ ] **Step 2: Write the convention plugin**

`build-logic/src/main/kotlin/superin.compose-test.gradle.kts`:

```kotlin
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType

// Compose UI tests run on the JVM under Robolectric, so they live in the ordinary
// `test` source set and inside the same `./gradlew test` gate as everything else.
// Three modules need this identically -- :app, :platform-sdk, and every
// apps/<id>/ui -- and the offline wiring below needed a comment to explain itself,
// so it lives here once rather than in three copies that can drift apart.
//
// Apply AFTER an AGP plugin: this script configures dependencies and Test tasks and
// deliberately does not touch the `android {}` block. `isIncludeAndroidResources`
// stays in each module's own build file, because reaching it from here means casting
// to a CommonExtension across both the application and library plugins for the sake
// of one line.
//
// Two things a module must still bring itself, because this script cannot:
//  - `testOptions { unitTests { isIncludeAndroidResources = true } }`, per above.
//  - `src/test/resources/robolectric.properties` pinning `sdk=36`. Robolectric picks
//    its SDK from targetSdk, which is 37 here, and no android-all artifact exists for
//    37 yet; without the file the first Robolectric test in the module fails on
//    dependency resolution instead of saying what is wrong. Per-module because that is
//    where Robolectric looks. Lint enforces it for plugin modules.
val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
fun library(name: String) = libs.findLibrary(name).get()

dependencies {
    add("testImplementation", library("robolectric"))
    add("testImplementation", platform(library("compose-bom")))
    add("testImplementation", library("compose-ui-test-junit4"))
    // debugImplementation, not testImplementation: -manifest supplies the empty
    // Activity that createComposeRule hosts a composable in, and Robolectric reads
    // it from the merged debug manifest rather than from the test classpath.
    add("debugImplementation", library("compose-ui-test-manifest"))
}

// The producer is `:stageRobolectricRuntime` in the root build script -- one task for
// the whole build, because the jar is large and because Gradle rejects N tasks in N
// projects all claiming the same output directory. See the comment there.
//
// Note for a working copy whose own path contains a space: Robolectric 4.16.1
// percent-encodes the directory it is given (`C:\Users\Tuan%20Linh\...`) and the load
// fails. Unfixed in 4.16.1, and 4.17-beta-4 is worse. CI checks out under a
// space-free path, so this only bites locally.
val runtimeDir = rootProject.layout.buildDirectory.dir("robolectric-runtime")

tasks.withType<Test>().configureEach {
    dependsOn(":stageRobolectricRuntime")
    // inputs.dir as well as the dependency: dependsOn orders the two tasks but leaves
    // the runtime out of the test task's fingerprint, so bumping the android-all
    // version would re-stage the jar and then report the tests UP-TO-DATE against the
    // old one.
    inputs.dir(runtimeDir).withPropertyName("robolectricRuntime")
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", runtimeDir.get().asFile.absolutePath)
}
```

- [ ] **Step 3: Apply it in all three modules and delete the copy in `:app`**

In `app/build.gradle.kts`, add `id("superin.compose-test")` **last** in the `plugins` block — the convention adds to `debugImplementation`, a configuration AGP creates, so it must be applied after the AGP plugin. Then delete lines `98-114` (the `robolectricRuntime` configuration, `copyRobolectricRuntime`, and the `tasks.withType<Test>` block), the `robolectricRuntime(libs.robolectric.android.all)` line that fed the deleted configuration, and these four dependency lines:

```kotlin
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
```

Keep `testOptions { unitTests { isIncludeAndroidResources = true } }` at `:52`.

In `platform/android/sdk/build.gradle.kts`, add `id("superin.compose-test")` to `plugins`, and add to the `android` block:

```kotlin
    testOptions {
        // Robolectric needs the merged resources for the stringResource() lookups a
        // composable under test performs -- ScreenChrome's strings are the first.
        unitTests { isIncludeAndroidResources = true }
    }
```

In `build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts`, add `id("superin.compose-test")` to its `plugins` block and add the same `testOptions` stanza to its `android` block, with the comment naming a plugin screen rather than the SDK's.

- [ ] **Step 4: Verify all three configure and nothing downloads**

Run: `./gradlew ktlintCheck :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest --offline`
Expected: PASS. Two assertions in one command: `--offline` means a missing android-all jar fails here rather than being silently fetched, and **all three `Test` tasks in one invocation** is what catches the overlapping-output shape that a per-module producer would reintroduce.

- [ ] **Step 5: Commit**

```bash
git add build.gradle.kts build-logic/src/main/kotlin/superin.compose-test.gradle.kts build-logic/src/main/kotlin/superin.plugin-ui.gradle.kts app/build.gradle.kts platform/android/sdk/build.gradle.kts
git commit -m "build: share the Robolectric and Compose-test wiring across three modules"
```

---

### Task 2: Five leaf composables that every screen draws by hand

**The defect.** A centred `CircularProgressIndicator` is hand-rolled in all five shell screens and in `TodoScreen`. An error-plus-retry block exists at `AppsScreen.kt:70`, `ChatScreen.kt:402` and `StoreScreen.kt:64` — and **not** in Todo, which has no `todo_action_retry` string at all, so a failed load in a plugin already looks different from a failed load in the shell. The inline `Data.error` line is drawn identically in `StoreScreen`, `ChatScreen` and `TodoScreen`. The generic copy is re-declared per module: `error_prefix` and `todo_error_prefix`, `action_load_more` and `todo_action_load_more` — four strings across two locales today, eight after sub-project 4.

**Why the leaves come before the contract.** `ScreenContent` (Task 3) is built out of them, and two of them (`SuperinInlineError`, `SuperinEmpty`) are called by screens that are not fetch-shaped, so they must exist independently of the contract rather than inside it.

**One behaviour is centralised deliberately.** `SuperinInlineError` carries `liveRegion = LiveRegionMode.Polite`. The shell's chat and profile error rows gained that this week, one at a time, and a plugin author would have had no way to know it was expected. In the SDK it is the default rather than a thing to remember.

**One is deliberately not.** The leaf applies no horizontal inset, because the chat column wants its row full-bleed. Every screen whose siblings are inset — the Store, the Apps tab, Todo — must therefore pass its own: `SuperinInlineError(it, Modifier.padding(horizontal = Spacing.screenMargin))`. Task 4 shipped this call without the margin and the row drew flush to both screen edges while every sibling stayed inset; the review caught it. Check it at each of the four call sites.

**Test:** Robolectric Compose tests in `:platform-sdk` — the first that module has had. Each leaf renders its resolved string, `SuperinErrorRetry` invokes `onRetry` on a tap, and `SuperinInlineError` carries a `Polite` live region.

**Files:**
- Create: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenChrome.kt`
- Create: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScreenChromeTest.kt`
- Modify: `platform/android/sdk/src/main/res/values/strings.xml`, `platform/android/sdk/src/main/res/values-vi/strings.xml`

**Interfaces:**
- Consumes: Task 1's `superin.compose-test`.
- Produces: `SuperinLoading(modifier)`, `SuperinErrorRetry(message: UserMessage, onRetry: () -> Unit, modifier)`, `SuperinEmpty(text: String, modifier)`, `SuperinInlineError(message: UserMessage, modifier)`, `SuperinLoadMoreRow(onLoadMore: () -> Unit, modifier)`, all in package `com.superin.platform.sdk.ui`. String ids `R.string.superin_error_prefix`, `superin_action_retry`, `superin_action_load_more`.

- [ ] **Step 1: Add the three strings**

`platform/android/sdk/src/main/res/values/strings.xml`, inside `<resources>`:

```xml
    <!-- Screen chrome. Here rather than in each module because the shell and every
         plugin render the same three sentences, and a plugin that had to declare its
         own would be one translation away from disagreeing with the app around it. -->
    <string name="superin_error_prefix">Error: %1$s</string>
    <string name="superin_action_retry">Try again</string>
    <string name="superin_action_load_more">Load more</string>
```

`platform/android/sdk/src/main/res/values-vi/strings.xml`:

```xml
    <string name="superin_error_prefix">Lỗi: %1$s</string>
    <string name="superin_action_retry">Thử lại</string>
    <string name="superin_action_load_more">Tải thêm</string>
```

- [ ] **Step 2: Write the failing tests**

`platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScreenChromeTest.kt`:

```kotlin
package com.superin.platform.sdk.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.platform.sdk.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ScreenChromeTest {
    @get:Rule val compose = createComposeRule()

    // Resolved, not hard-coded: values-vi translates these and a hermetic test must
    // not depend on the JVM's default locale.
    private fun string(id: Int, vararg args: Any) =
        RuntimeEnvironment.getApplication().getString(id, *args)

    private val network = UserMessage(R.string.superin_error_network)

    @Test
    fun `the error state names the failure and offers a way out`() {
        var retried = 0
        compose.setContent { SuperinTheme { SuperinErrorRetry(network, onRetry = { retried++ }) } }

        compose.onNodeWithText(
            string(R.string.superin_error_prefix, string(R.string.superin_error_network)),
        ).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.superin_action_retry)).performClick()

        assertEquals(1, retried)
    }

    @Test
    fun `an inline error announces itself`() {
        // Announced, not merely present: the row appears over content the user is
        // already reading, so nothing else on the screen changes to reveal it. The
        // shell's chat and profile rows each had to learn this separately; in here it
        // is the default rather than something a plugin author has to know.
        compose.setContent { SuperinTheme { SuperinInlineError(network) } }

        compose.onNodeWithText(
            string(R.string.superin_error_prefix, string(R.string.superin_error_network)),
        ).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
    }

    @Test
    fun `the load-more row is labelled from the SDK, not the caller`() {
        var loaded = 0
        compose.setContent { SuperinTheme { SuperinLoadMoreRow(onLoadMore = { loaded++ }) } }

        compose.onNodeWithText(string(R.string.superin_action_load_more)).performClick()

        assertEquals(1, loaded)
    }
}
```

- [ ] **Step 3: Run them to verify they fail**

Run: `./gradlew :platform-sdk:testDebugUnitTest --tests 'com.superin.platform.sdk.ui.ScreenChromeTest'`
Expected: FAIL to compile — `SuperinErrorRetry`, `SuperinInlineError` and `SuperinLoadMoreRow` are unresolved.

- [ ] **Step 4: Write `ScreenChrome.kt`**

Route this through `kta-compose-developer`; it is `@Composable` code. The five leaves:

```kotlin
package com.superin.platform.sdk.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.superin.platform.sdk.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.resolve
import com.superin.platform.sdk.ui.theme.Spacing

@Composable
fun SuperinLoading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(Spacing.xxl), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

/**
 * A first load that produced nothing to keep: the message replaces the content,
 * and the button is the only way back, so it is a filled [Button] rather than a
 * text one.
 */
@Composable
fun SuperinErrorRetry(message: UserMessage, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(vertical = Spacing.base),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.superin_error_prefix, message.resolve()),
            color = MaterialTheme.colorScheme.error,
        )
        Button(onClick = onRetry) { Text(stringResource(R.string.superin_action_retry)) }
    }
}

/**
 * A failure over content that still stands, so it is a line and not a screen.
 *
 * A live region because nothing else changes when it appears -- the content the user
 * is reading is still there, so silence would read as the action having worked.
 * Polite rather than Assertive: whatever is being read matters more than this row.
 */
@Composable
fun SuperinInlineError(message: UserMessage, modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.superin_error_prefix, message.resolve()),
        color = MaterialTheme.colorScheme.error,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.sm)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** The caller owns the copy: "no tasks yet" and "no apps yet" are different sentences. */
@Composable
fun SuperinEmpty(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(Spacing.xxl), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun SuperinLoadMoreRow(onLoadMore: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        TextButton(onClick = onLoadMore) {
            Text(stringResource(R.string.superin_action_load_more))
        }
    }
}
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `./gradlew :platform-sdk:testDebugUnitTest --tests 'com.superin.platform.sdk.ui.ScreenChromeTest'`
Expected: PASS, 3 tests.

- [ ] **Step 6: Mutation-verify**

Each mutation must kill exactly one test, with a byte-exact restore afterwards:

| Mutation in `ScreenChrome.kt` | Must kill |
|---|---|
| Drop `.semantics { liveRegion = LiveRegionMode.Polite }` from `SuperinInlineError` | `an inline error announces itself` |
| Change `SuperinErrorRetry`'s `Button(onClick = onRetry)` to `Button(onClick = {})` | `the error state names the failure and offers a way out` |
| Change `SuperinLoadMoreRow`'s label to `R.string.superin_action_retry` | `the load-more row is labelled from the SDK, not the caller` |

- [ ] **Step 7: Commit**

```bash
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenChrome.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScreenChromeTest.kt platform/android/sdk/src/main/res/values/strings.xml platform/android/sdk/src/main/res/values-vi/strings.xml
git commit -m "feat(sdk): ship the screen chrome every screen was drawing by hand"
```

---

### Task 3: The contract, and the rule that a missing state cannot be rendered

**The defect this closes.** `TodoViewModel` has no loading state, `_tasks` starts empty, `TodoScreen.kt:86` fires `refresh()` from `LaunchedEffect(Unit)`, and `TodoScreen.kt:111` is `if (tasks.isEmpty())` → "Chưa có việc nào". So a user with tasks is told they have none until the response lands, and permanently if it fails. `ScreenContent` closes it structurally: while the state is `Loading` the content slot is never called, so the empty check cannot run.

**Why `failing()` is a helper and not a fourth state.** The rule it encodes — a failure with content standing is `Data.error`, a failure with nothing to keep is `Error` — is a *transition* rule. `StoreViewModel` already uses exactly this shape at `:185-187`, while `loadCatalog` at `:220-227` does not, which is the bug Task 4 fixes. Nothing renders a "failed while refreshing" state differently, so putting it in the type would add a branch nobody draws.

**State this honestly in the KDoc.** The contract is enforced on the *render* side only. A ViewModel can still assign `Error` over standing `Data`; `failing()` is the one place that decision is made, and its tests are what hold it.

**Test:** the load-bearing assertion is that the content slot is not invoked for `Loading` or `Error`. Count invocations rather than asserting on drawn text — a slot that runs and draws nothing looks identical from the semantics tree, and that is precisely the Todo defect.

**Files:**
- Create: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenState.kt`, `.../ui/ScreenContent.kt`
- Create: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScreenStateTest.kt`, `.../ui/ScreenContentTest.kt`

**Interfaces:**
- Consumes: Task 2's `SuperinLoading`, `SuperinErrorRetry`.
- Produces: `ScreenState<T>` with `ScreenState.Loading`, `ScreenState.Data<T>(value: T, error: UserMessage? = null)`, `ScreenState.Error(message: UserMessage)`; `fun <T> ScreenState<T>.failing(message: UserMessage): ScreenState<T>`; `@Composable fun <T> ScreenContent(state: ScreenState<T>, onRetry: () -> Unit, modifier: Modifier = Modifier, content: @Composable (T, UserMessage?) -> Unit)`.

- [ ] **Step 1: Write the failing tests**

`platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScreenStateTest.kt`:

```kotlin
package com.superin.platform.sdk.ui

import com.superin.platform.sdk.R
import com.superin.platform.sdk.UserMessage
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenStateTest {
    private val network = UserMessage(R.string.superin_error_network)
    private val gone = UserMessage(R.string.superin_error_not_found)

    @Test
    fun `a failure over standing content keeps the content`() {
        // The rule the type exists for: one failed action must not blank a list the
        // user is still reading.
        val state: ScreenState<List<String>> = ScreenState.Data(listOf("a", "b"))

        assertEquals(ScreenState.Data(listOf("a", "b"), error = network), state.failing(network))
    }

    @Test
    fun `a failure with nothing to keep replaces the screen`() {
        assertEquals(ScreenState.Error(network), ScreenState.Loading.failing(network))
    }

    @Test
    fun `a second failure over content replaces the first message, not the content`() {
        val state: ScreenState<List<String>> = ScreenState.Data(listOf("a"), error = network)

        assertEquals(ScreenState.Data(listOf("a"), error = gone), state.failing(gone))
    }
}
```

`platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScreenContentTest.kt`:

```kotlin
package com.superin.platform.sdk.ui

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.platform.sdk.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ScreenContentTest {
    @get:Rule val compose = createComposeRule()

    private fun string(id: Int, vararg args: Any) =
        RuntimeEnvironment.getApplication().getString(id, *args)

    private val network = UserMessage(R.string.superin_error_network)

    /** Counts invocations, because a slot that runs and draws nothing is invisible. */
    private fun show(state: ScreenState<String>, onRetry: () -> Unit = {}): () -> Int {
        var calls = 0
        compose.setContent {
            SuperinTheme {
                ScreenContent(state, onRetry) { value, _ ->
                    calls++
                    Text(value)
                }
            }
        }
        return { calls }
    }

    @Test
    fun `the content slot is not invoked while loading`() {
        // The whole point of the contract. TodoScreen's `if (tasks.isEmpty())` told a
        // user with tasks they had none for as long as the first request was in
        // flight; a slot that cannot run cannot say it. Asserting on drawn text would
        // pass whether or not the slot ran.
        val calls = show(ScreenState.Loading)
        compose.waitForIdle()

        assertEquals(0, calls())
    }

    @Test
    fun `the content slot is not invoked for a first-load failure`() {
        val calls = show(ScreenState.Error(network))
        compose.waitForIdle()

        assertEquals(0, calls())
        compose.onNodeWithText(
            string(R.string.superin_error_prefix, string(R.string.superin_error_network)),
        ).assertIsDisplayed()
    }

    @Test
    fun `Data hands the payload to the slot`() {
        val calls = show(ScreenState.Data("xin chào"))
        compose.waitForIdle()

        assertEquals(1, calls())
        compose.onNodeWithText("xin chào").assertIsDisplayed()
    }

    @Test
    fun `retry is reachable from the error state`() {
        var retried = 0
        show(ScreenState.Error(network), onRetry = { retried++ })
        compose.onNodeWithText(string(R.string.superin_action_retry)).performClick()

        assertEquals(1, retried)
    }

    @Test
    fun `Data with an error hands the slot both the payload and the failure`() {
        // Data.error is the caller's to draw, so the slot must still run -- the
        // alternative is a failed action blanking the list, which is the bug this
        // type exists to prevent. The message must reach the slot too, since the
        // second parameter is the only route by which a caller can draw it.
        var seen: UserMessage? = null
        var calls = 0
        compose.setContent {
            SuperinTheme {
                ScreenContent(ScreenState.Data("xin chào", error = network), onRetry = {}) { value, error ->
                    calls++
                    seen = error
                    Text(value)
                }
            }
        }
        compose.waitForIdle()

        assertEquals(1, calls)
        assertEquals(network, seen)
        compose.onNodeWithText("xin chào").assertIsDisplayed()
    }
}
```

- [ ] **Step 2: Run them to verify they fail**

Run: `./gradlew :platform-sdk:testDebugUnitTest --tests 'com.superin.platform.sdk.ui.Screen*'`
Expected: FAIL to compile — `ScreenState` and `ScreenContent` are unresolved.

- [ ] **Step 3: Write `ScreenState.kt`**

```kotlin
package com.superin.platform.sdk.ui

import androidx.compose.runtime.Immutable
import com.superin.platform.sdk.UserMessage

/**
 * What a screen that fetches something has to show.
 *
 * Three copies of this shape converged independently before it was extracted --
 * `StoreUiState`, `ChatHistory`, and, missing two of its three states, a set of loose
 * flows in `TodoViewModel`. The one that was not a sealed type is the one that
 * shipped a screen telling users they had no tasks while the request was still in
 * flight, which is the argument for a contract rather than a component library: the
 * author has to have thought of the state before there is anything to draw for it.
 *
 * `T` is the payload, so anything a particular screen needs alongside its list travels
 * inside it -- `pending` for the Store, `nextCursor` for chat history, `hasMore` for
 * Todo. Nothing screen-specific belongs on the branches themselves; that is what keeps
 * this type cheap to change.
 *
 * **Enforced on the render side only.** [ScreenContent] cannot draw content that is not
 * there, but nothing here stops a ViewModel assigning [Error] over a standing [Data].
 * [failing] is the one place that choice is made.
 */
@Immutable
sealed interface ScreenState<out T> {
    data object Loading : ScreenState<Nothing>

    /**
     * @param error an action that failed while this content stands -- a failed install
     *   over a catalogue, a failed toggle over a list. Carried *with* the payload
     *   rather than replacing it, because one failed action must not blank something
     *   the user is still reading. [Error] is for a first load that produced nothing.
     */
    data class Data<T>(val value: T, val error: UserMessage? = null) : ScreenState<T>

    /** A first load that produced nothing to keep, so there is nothing to show but this. */
    data class Error(val message: UserMessage) : ScreenState<Nothing>
}

/**
 * The two error positions, decided in one place.
 *
 * Every `catch` in a ViewModel routes through this instead of choosing for itself.
 * `StoreViewModel` had both behaviours thirty-five lines apart before this existed --
 * `mutate` kept the catalogue, `loadCatalog` blanked it on a failed refresh -- and
 * `TodoViewModel` got it right by hand, which a migration copied from the wrong one of
 * those two would have taken away.
 */
fun <T> ScreenState<T>.failing(message: UserMessage): ScreenState<T> =
    if (this is ScreenState.Data) copy(error = message) else ScreenState.Error(message)
```

**If `copy(error = message)` does not typecheck, construct it instead: `ScreenState.Data(value, message)`.** `ScreenState<out T>` is covariant, so the smart cast inside a `ScreenState<T>` receiver yields an out-projected `Data<out T>`, on which `copy` may be unavailable. `value` is a `val` in out position and reads back as `T`, and `Data` has exactly two properties, so the constructor call is identical in meaning. **Do not drop `out` to make `copy` work** — `Loading` is a `ScreenState<Nothing>` and without covariance it cannot be assigned to a `ScreenState<StoreContent>`, which breaks every call site.

- [ ] **Step 4: Write `ScreenContent.kt`**

Route through `kta-compose-developer`.

```kotlin
package com.superin.platform.sdk.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Draws the two states a screen cannot draw better than the platform can, and hands
 * over only when there is something to hand over.
 *
 * @param content called for [ScreenState.Data] and nowhere else, with that state's payload
 *   and the failure that arrived over it. That the slot runs only for `Data` is the
 *   contract: a screen cannot render its list, or its "nothing here yet" message,
 *   while the first request is still in flight. The error is a parameter rather than
 *   something drawn here because a caller's own header may sit above it -- the Store's
 *   `TopAppBar` does -- so placement is the caller's, with [SuperinInlineError]. A slot
 *   with nothing to draw for it writes `{ value, _ -> … }`.
 * @param modifier needed by both known callers -- a plugin screen puts this under
 *   `weight(1f)` above its composer, and the chat history sheet nests it in a
 *   `ModalBottomSheet`'s column.
 *
 * The empty case is deliberately not here. `Data(emptyList())` is legitimately `Data`,
 * and the sentence for it belongs to the caller ("no tasks yet" is not "no apps yet").
 * Callers draw it with [SuperinEmpty] inside the slot.
 */
@Composable
fun <T> ScreenContent(
    state: ScreenState<T>,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (T, UserMessage?) -> Unit,
) {
    when (state) {
        is ScreenState.Loading -> SuperinLoading(modifier)
        is ScreenState.Error -> SuperinErrorRetry(state.message, onRetry, modifier)
        is ScreenState.Data -> content(state.value, state.error)
    }
}
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `./gradlew :platform-sdk:testDebugUnitTest --tests 'com.superin.platform.sdk.ui.Screen*'`
Expected: PASS, 8 tests.

- [ ] **Step 6: Mutation-verify**

| Mutation | Must kill |
|---|---|
| In `ScreenContent`, change `is ScreenState.Loading -> SuperinLoading(modifier)` to `-> content(...)` with a dummy — or simplest, make `Loading` fall through to drawing nothing *and* invoking `content` | `the content slot is not invoked while loading` |
| In `failing()`, drop the `is ScreenState.Data` branch so every failure becomes `Error` | `a failure over standing content keeps the content` |
| In `failing()`, return `this` unchanged for `Data` | `a failure over standing content keeps the content` |
| In `ScreenContent`, draw `SuperinErrorRetry` without `onRetry` (pass `{}`) | `retry is reachable from the error state` |
| In `ScreenContent`, call `content(state.value, null)` | the test that captures the slot's second parameter and asserts it equals the message — added when the signature changed |

- [ ] **Step 7: Run `kta-code-review` over the diff, then commit**

```bash
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenState.kt platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenContent.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScreenStateTest.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScreenContentTest.kt
git commit -m "feat(sdk): make a missing loading or error state unrepresentable"
```

---

### Task 4: The Store loses its own type, and stops blanking the catalogue

**The defect.** `StoreViewModel.loadCatalog` (`:220-227`) assigns `StoreUiState.Error(...)` on **any** failure:

```kotlin
    private suspend fun loadCatalog() {
        catalog.value = try {
            StoreUiState.Data(api.listApps())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            StoreUiState.Error(e.toUserMessage())
        }
    }
```

So a refresh that fails over a catalogue the user is reading blanks it — contradicting the KDoc at `:26` that the type exists to honour, and reachable because `Shell` calls `refresh()` on sign-in. `mutate` at `:185-187` already does the right thing, which is the shape `failing()` now carries.

**Why the Store goes first of the three migrations.** It is where the migration pattern gets established and where `failing()` earns its first real call sites, and it is the only one of the three whose payload has a companion field (`pending`) — so if a generic payload were going to lose something, it would lose it here.

**What must not change.** `installedApps(state)` returns `null` for `Loading` and `Error` and never `emptyList()`, because "the Store request hasn't answered" and "the user has installed nothing" are different facts that `routeForCard`'s `entitledAppIds` depends on distinguishing. `StoreUiStateTest` pins that; it is renamed `InstalledAppsTest` because the function outlives the type it was named for, and its assertions carry over unchanged in meaning.

`StoreViewModelTest`'s coherence test must keep failing for the same reason it fails today — the moment a suspension point opens between the two writes in `mutate`.

**Test:** a new case that a failed refresh keeps the catalogue, plus the existing suite passing with its meaning intact.

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/StoreViewModel.kt`, `ui/StoreScreen.kt`, `ui/AppsScreen.kt`, `CardRouting.kt`, `MainActivity.kt`, `PluginDestinations.kt`, `ChatViewModel.kt` (a KDoc link at `:171`, not code)
- Modify: `app/src/test/kotlin/com/superin/app/StoreViewModelTest.kt`, `ChatCardRoutingTest.kt`, `PluginRouteParamsTest.kt`, `ui/StoreScreenTest.kt`
- Rename: `app/src/test/kotlin/com/superin/app/StoreUiStateTest.kt` → `InstalledAppsTest.kt`
- Delete: `StoreUiState` (the sealed interface in `StoreViewModel.kt`)

**Interfaces:**
- Consumes: Task 3's `ScreenState`, `failing`, `ScreenContent`; Task 2's leaves.
- Produces: `data class StoreContent(val apps: List<StoreAppOut>, val pending: Set<String> = emptySet())`; `fun installedApps(state: ScreenState<StoreContent>): List<StoreAppOut>?`; `StoreViewModel.state: StateFlow<ScreenState<StoreContent>>`.

- [ ] **Step 1: Write the failing test**

In `app/src/test/kotlin/com/superin/app/StoreViewModelTest.kt`:

```kotlin
    @Test
    fun `a failed refresh keeps the catalogue the user is reading`() = runTest(dispatcher) {
        // loadCatalog used to assign Error unconditionally, so a refresh failing over a
        // loaded catalogue blanked it -- against the rule the state's own KDoc states.
        // Shell calls refresh() on sign-in, so this is not a hypothetical path.
        val engine = MockEngine.create {
            addHandler { respond(APPS_JSON, HttpStatusCode.OK, JSON) }
            addHandler { respond("", HttpStatusCode.ServiceUnavailable) }
            dispatcher = this@StoreViewModelTest.dispatcher
        } as MockEngine
        val vm = StoreViewModel(storeApi(engine))
        testScheduler.advanceUntilIdle()

        vm.refresh()
        testScheduler.advanceUntilIdle()

        val state = vm.state.value
        assertTrue("expected Data, was $state", state is ScreenState.Data)
        assertEquals(1, (state as ScreenState.Data).value.apps.size)
        assertNotNull(state.error)
    }
```

Adapt `MockEngine`/`storeApi` to the helpers already in that file rather than introducing new ones; the shape above is the behaviour, not the plumbing.

- [ ] **Step 2: Run it to verify it fails**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.superin.app.StoreViewModelTest'`
Expected: FAIL — the state is `Error`, not `Data`.

- [ ] **Step 3: Migrate `StoreViewModel`**

Delete the `StoreUiState` sealed interface. Add the payload and move the KDoc that explained `Data.error` out — it now lives on `ScreenState.Data`, so what stays here is only what is Store-specific:

```kotlin
/**
 * @param pending app ids with an install/uninstall in flight, so the row's button can
 *   disable itself. Inside the payload rather than beside it: the screen needs the list
 *   and the in-flight set to agree, and one value is the only way to promise that.
 */
data class StoreContent(
    val apps: List<StoreAppOut>,
    val pending: Set<String> = emptySet(),
)
```

`installedApps` keeps its contract and loses only the type it names — but the predicate splits out from the state-unwrapping, because a `ScreenContent` slot holds only the payload and so cannot call the state-shaped function at all:

```kotlin
/** The installed subset of a catalogue. */
fun StoreContent.installed(): List<StoreAppOut> = apps.filter { it.installed }

fun installedApps(state: ScreenState<StoreContent>): List<StoreAppOut>? =
    (state as? ScreenState.Data)?.value?.installed()
```

One predicate, two entry points: `installed()` for a caller holding a payload — which is what `AppsScreen`'s slot has — and `installedApps` for a caller holding a state, which is what routing has. Without the split, `AppsData` re-inlines `filter { it.installed }` and `installedApps`'s KDoc goes false while still claiming to be the one source of truth. Rewrite that paragraph to describe the two entry points; **keep the null-versus-`emptyList()` reasoning untouched** — that belongs to `installedApps` and `entitledAppIds` still depends on it.

`catalog` becomes `MutableStateFlow<ScreenState<StoreContent>>(ScreenState.Loading)`. The `combine` at `:100-102` keeps its shape and gains one hop into the payload:

```kotlin
    val state: StateFlow<ScreenState<StoreContent>> = combine(catalog, inFlight) { snapshot, pending ->
        if (snapshot is ScreenState.Data) snapshot.copy(value = snapshot.value.copy(pending = pending)) else snapshot
    }
```

`mutate`'s hand-written branch becomes the helper:

```kotlin
                val message = e.toUserMessage()
                catalog.update { it.failing(message) }
```

And `loadCatalog` stops choosing for itself — this is the fix:

```kotlin
    private suspend fun loadCatalog() {
        try {
            // Assigned, not merged: a fresh catalogue replaces whatever stood before
            // it, so there is nothing here to preserve.
            val apps = api.listApps()
            catalog.value = ScreenState.Data(StoreContent(apps))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Outside the request, and with a pure lambda: `update` is a compare-and-set
            // loop that may re-invoke what it is given, which a network call must never be.
            val message = e.toUserMessage()
            catalog.update { it.failing(message) }
        }
    }
```

The failure path needs `failing()`, which needs the state it is failing over — but the request must stay outside `update`. `MutableStateFlow.update` is a compare-and-set loop and may run its lambda more than once, so a suspend call inside it can fire twice under contention: a concurrent install of a second app is enough. Work outside, pure lambda inside — the same shape `mutate` already has thirty lines up.

- [ ] **Step 4: Migrate the two screens onto `ScreenContent`**

Route through `kta-compose-developer`. In `ui/StoreScreen.kt` and `ui/AppsScreen.kt`, replace the hand-written three-way `when` (`StoreScreen.kt:60-72`, `AppsScreen.kt:66-78`) with:

```kotlin
    ScreenContent(state, onRetry = vm::refresh, modifier = Modifier.weight(1f)) { content, error ->
        StoreData(content, error, vm, ..., modifier = Modifier.weight(1f))
    }
```

The failure comes from the slot's second parameter, not from a `(state as? ScreenState.Data)?.error` cast at the top of the screen: three screens each writing that cast is the unwrapping this sub-project exists to delete.

**`AppsScreen` draws it too, which it never used to.** It had no inline error row before, so ignoring the parameter would preserve behaviour — but `mutate` sets `Data.error` for *uninstall* as well as install, and uninstall happens on the Apps tab, so a failed uninstall there has always failed silently. The contract makes that omission visible, which is the argument for the contract: `error?.let { SuperinInlineError(it, Modifier.padding(horizontal = Spacing.screenMargin)) }` at the top of `AppsData`'s column, margin because that screen's siblings are inset.

**Where the layout modifier goes.** `ScreenContent`'s `modifier` reaches only the states the platform draws — loading and error. The content slot is emitted in the caller's own layout scope, which is what lets a slot emit several siblings and lets `Modifier.weight` resolve inside it, so **the slot's own root carries the layout modifier**. A slot that omits it gets a weighted spinner and then an unweighted list, which squeezes whatever sits below.


and inside each `Data` body draw `error?.let { SuperinInlineError(it) }` — the slot's second parameter — where that screen drew its inline error line, and `SuperinEmpty(stringResource(R.string.apps_empty))` where `AppsScreen` drew its empty state — with no modifier of its own, since the leaf already insets by `Spacing.xxl` and the old call site's `padding(top = Spacing.base)` would stack on top of it. Point these two screens' chrome at the SDK's strings.

**Leave `error_prefix`, `action_retry` and `action_load_more` in `app/src/main/res/values{,-vi}/strings.xml`.** This task owns three of their seven main-source call sites; `ChatScreen` and `ProfileScreen` hold the rest, and `action_load_more` has no call site here at all. Task 5 deletes all three once the last caller is gone.

Do not restructure either screen beyond this; the redesign's layout decisions stay.

- [ ] **Step 5: Update the remaining references and the tests**

`CardRouting.kt` (`:69`, `:71`), `MainActivity.kt` (`:216`) and `PluginDestinations.kt` (`:52`) refer to `StoreUiState` only as a parameter or a cast; change the type and nothing else. `ChatViewModel.kt:171` is a **KDoc link**, not code — retarget it to `[ScreenState]` (Task 5 rewrites that paragraph when it removes `ChatHistory`). In tests, `StoreUiState.Data(apps)` becomes `ScreenState.Data(StoreContent(apps))` — mechanical, and `StoreUiStateTest.kt` is renamed to `InstalledAppsTest.kt` with its three assertions unchanged in meaning.

- [ ] **Step 6: Run the whole `:app` suite**

Run: `./gradlew ktlintCheck :app:testDebugUnitTest`
Expected: PASS. The new test passes and the coherence test still passes for its own reason.

- [ ] **Step 7: Mutation-verify**

| Mutation | Must kill |
|---|---|
| In `loadCatalog`, replace `current.failing(...)` with `ScreenState.Error(e.toUserMessage())` | `a failed refresh keeps the catalogue the user is reading` |
| In `installedApps`, return `emptyList()` instead of `null` for a non-`Data` state | the renamed `InstalledAppsTest`'s null assertions |
| Open a suspension point between the two writes in `mutate` | `StoreViewModelTest`'s existing coherence test |

- [ ] **Step 8: `kta-code-review` the diff, then commit**

```bash
git add app/src/main/kotlin/com/superin/app app/src/test/kotlin/com/superin/app
git commit -m "refactor(app): move the Store onto ScreenState, and stop blanking the catalogue"
```

---

### Task 5: The chat history sheet is a fetch, so it uses the contract

**The defect.** `ChatHistory` (`ChatViewModel.kt:178-189`) is the third independent copy of the same shape, down to `Data.error` and a `nextCursor`. `ChatScreen.kt:394-413` hand-draws its own three-way `when` with a centred spinner and an error-plus-retry column.

**The boundary, restated because it is the thing most likely to be got wrong later.** `ChatUiState` itself does **not** migrate. It has no `Loading`/`Error` pair to model: it carries `messages`, `streaming`, `error`, `quotaExhausted` and `history` in one snapshot, and its own comment records why — "one emission makes that combination unrepresentable", after four separate flows let a render pair `streaming = true` with a `quotaExhausted` the same `send` was clearing. A streaming screen is not a fetch. The sheet is, and nests as `history: ScreenState<ChatHistoryContent>?` where `null` still means closed.

**Two chrome sites outside the sheet come with it.** `ChatScreen.kt:177` (`state.error`) and `ProfileScreen.kt:198` (`deleteError`) are inline errors over standing content — the same shape as `SuperinInlineError`, down to the `liveRegion = Polite` each acquired separately — and `ChatScreen.kt:455` is the load-more row. They are the last callers of `error_prefix`, `action_retry` and `action_load_more`, so this task is where those three strings can finally be deleted. Task 4 deliberately left them alive.

**Test:** the existing `ChatViewModelTest` history cases, retyped. No new behaviour — this task is a deletion.

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/ChatViewModel.kt`, `ui/ChatScreen.kt`, `ui/ProfileScreen.kt`, `app/src/main/res/values/strings.xml`, `app/src/main/res/values-vi/strings.xml`, `app/src/test/kotlin/com/superin/app/ChatViewModelTest.kt`, `ui/ChatScreenTest.kt`, `ui/ProfileScreenTest.kt`
- Delete: `ChatHistory` (the sealed interface); the `error_prefix`, `action_retry` and `action_load_more` strings in both locales

**Interfaces:**
- Produces: `data class ChatHistoryContent(val items: List<ConversationRow>, val nextCursor: String? = null)`; `ChatUiState.history: ScreenState<ChatHistoryContent>?`.

- [ ] **Step 1: Retype the state and the payload**

Replace the `ChatHistory` sealed interface with:

```kotlin
/**
 * @param nextCursor cursor for the next page, or null when the server has no more.
 *   Inside the payload for the same reason the Store's `pending` is: the sheet needs
 *   the rows and the cursor to agree, and one value is what promises it.
 */
data class ChatHistoryContent(
    val items: List<ConversationRow>,
    val nextCursor: String? = null,
)
```

In `ChatUiState`, `history: ChatHistory?` becomes `history: ScreenState<ChatHistoryContent>?`. Keep the KDoc explaining why it lives in the snapshot rather than in a flow of its own — that reasoning is untouched by the retyping.

- [ ] **Step 2: Retype the three history functions**

`openHistory` (`:407-419`) becomes:

```kotlin
    fun openHistory() {
        _state.update { it.copy(history = ScreenState.Loading) }
        viewModelScope.launch {
            val loaded = try {
                api.conversations().let { ScreenState.Data(ChatHistoryContent(it.rows(), it.nextCursor)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ScreenState.Error(e.toUserMessage())
            }
            _state.update { it.copy(history = loaded) }
        }
    }
```

`ScreenState.Error` directly rather than `failing()`, and the reason belongs in a comment: `openHistory` always starts from `Loading`, so there is never content to keep — using the helper here would read as though there might be. `loadMoreHistory` (`:433-458`) **does** use it, because its failure is over standing rows; its `(_state.value.history as? ChatHistory.Data)?.nextCursor` becomes `(_state.value.history as? ScreenState.Data)?.value?.nextCursor`, and its dedupe-by-id guard is unchanged.

- [ ] **Step 3: Move the sheet onto `ScreenContent`**

Route through `kta-compose-developer`. In `ChatScreen.kt`, the `when (history)` inside `ChatHistorySheet` becomes:

```kotlin
            ScreenContent(history, onRetry = onRetry) { content, error ->
                if (content.items.isEmpty()) {
                    SuperinEmpty(stringResource(R.string.chat_history_empty))
                } else {
                    ChatHistoryList(content, error, onSelect, onLoadMore)
                }
            }
```

`ChatHistoryList` takes the failure as a parameter now — it used to read `data.error` off its own state object — and draws it with `SuperinInlineError`; its load-more row becomes `SuperinLoadMoreRow`.

The sheet passes no layout modifier, so nothing extra is needed here — but note the rule it is relying on: `ScreenContent`'s `modifier` governs only the loading and error states, and the slot is emitted in the caller's own scope. The sheet's slot emits one child that sizes itself, which is why it needs nothing; Tasks 4 and 6 do not have that luxury.

- [ ] **Step 4: Retire the last three app-level chrome strings**

Route through `kta-compose-developer`. Three call sites, then the deletion:

`ChatScreen.kt:177` — keep the `AnimatedVisibility(visible = state.error != null)` wrapper and the null-check inside it; only the `Text` becomes the leaf. The row is full-bleed in the chat column, so the horizontal margin travels in the modifier:

```kotlin
                SuperinInlineError(message, Modifier.padding(horizontal = Spacing.screenMargin))
```

Its vertical padding becomes the leaf's `Spacing.sm` instead of `Spacing.xs` — a deliberate 4dp normalisation, which is what the shared leaf is for. The long comment above it explaining *why* the row announces stays: it argues Polite over Assertive for this screen specifically, which the leaf's own KDoc cannot say.

`ProfileScreen.kt:198` — the same swap, and this one needs no modifier: its padding is already the leaf's.

`ChatScreen.kt:455` — the `TextButton` inside `if (data.nextCursor != null)` becomes `SuperinLoadMoreRow(onLoadMore)`.

Then delete `error_prefix`, `action_retry` and `action_load_more` from `app/src/main/res/values/strings.xml` and `values-vi/strings.xml`, and retarget the test call sites (`ChatScreenTest.kt:384`, `:394`, `:447`, `:512`, `ProfileScreenTest.kt:160`) at the SDK's `superin_*` ids.

A build failure here is the check: nothing may still reference the deleted ids.

- [ ] **Step 5: Run the suite**

Run: `./gradlew ktlintCheck :app:testDebugUnitTest`
Expected: PASS, with `ChatViewModelTest`'s four history cases retyped and passing.

- [ ] **Step 6: Mutation-verify**

| Mutation | Must kill |
|---|---|
| In `loadMoreHistory`, replace `failing(...)` with `ScreenState.Error(...)` | a `ChatViewModelTest` case that a failed load-more keeps the rows already on screen — add it if the existing four do not cover it |
| Drop the dedupe-by-id guard in `loadMoreHistory` | the existing double-tap case |

- [ ] **Step 7: `kta-code-review`, then commit**

Two concerns, two commits — the sheet's retyping, then the chrome retirement:

```bash
git add app/src/main/kotlin/com/superin/app/ChatViewModel.kt app/src/test/kotlin/com/superin/app/ChatViewModelTest.kt
git commit -m "refactor(app): the chat history sheet is a fetch, so it uses ScreenState"
git add app/src/main/kotlin/com/superin/app/ui app/src/test/kotlin/com/superin/app/ui app/src/main/res/values/strings.xml app/src/main/res/values-vi/strings.xml
git commit -m "refactor(app): the shell's last hand-drawn chrome moves to the SDK"
```

---

### Task 6: Todo gains the two states it never had, and keeps the one it got right

**The defect.** `TodoViewModel` exposes `tasks`, `hasMore` and `error` and no loading state at all. With `_tasks` starting empty, `TodoScreen.kt:86` refreshing from `LaunchedEffect(Unit)` and `TodoScreen.kt:111` reading `if (tasks.isEmpty())`, a user with tasks is told "Chưa có việc nào" until the response lands and permanently if it fails — with no retry, because `todo_action_retry` does not exist.

**The risk that makes this the most careful task in the plan.** `launchGuarded` (`TodoViewModel.kt:39-55`) already does the *right* thing for a failure over standing content: it keeps `_tasks` and sets `_error`. And that path is reachable today, because `LaunchedEffect(Unit)` refreshes on every entry — a rotation while offline is exactly "refresh over content fails". A migration written by copying `loadCatalog`'s old shape would have taken that away. `failing()` is what prevents it, and the last two rows of the table below are no-regression requirements, not improvements.

| | before | after |
|---|---|---|
| entering the screen, first load in flight | "Chưa có việc nào" | spinner |
| first load fails | "Chưa có việc nào" + error line, no retry | `Error` + retry |
| `add`/`toggle`/`remove` fails | error line | `Data.error`, list intact |
| refresh over content, in flight | *(no state)* | stays `Data` — never `Loading` |
| refresh over content fails | error line, list intact | `Data.error`, list intact — **unchanged** |

**Test:** the first Compose screen tests a plugin has ever had, one per row. Row 1 is the assertion that could not exist before Task 1.

Each of rows 3 and 5 is **two** claims — the list survives *and* the message appears — and a test that checks only the first leaves a real mutation alive: keep the payload, drop the message, and a suite asserting only "the row is still displayed" stays green. Assert both halves. Row 1 likewise needs its positive anchor: assert the spinner rendered, with `hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)` as `ScreenContentTest` does, not merely that the empty sentence is absent — otherwise a blank screen passes.

**How the screen test fakes its transport, and why it matters beyond this task.** Drive the real, final `TodoApi` over a Ktor `MockEngine`, exactly as `app/src/test/.../ui/StoreScreenTest.kt` drives the real `StoreApi` — including a hang, which it gets by awaiting a `CompletableDeferred` inside the engine handler. Do **not** extract `TodoApi` into an interface to hand-roll a fake against: `TodoApi`'s own comment records that unit tests drive this exact production class over a `MockEngine` "rather than via a test-only seam", `superin.plugin-ui` already puts `ktor-client-mock` on every plugin's test classpath, and a fake at the API layer skips serialization and the wire format. The reason this is worth stating in the plan rather than left to taste: **Task 10's generator stamps whatever shape this module has into every future plugin**, so the choice here is the choice for every mini-app. Hoist the module's `platformHttp` test helper to an `internal` one of its own, mirroring `:app`'s `TestPlatformHttp.kt`.

**Files:**
- Modify: `apps/todo/ui/src/main/kotlin/TodoViewModel.kt`, `TodoScreen.kt`, `apps/todo/ui/src/main/res/values{,-vi}/strings.xml`
- Create: `apps/todo/ui/src/test/kotlin/TodoScreenTest.kt`, `apps/todo/ui/src/test/resources/robolectric.properties`
- Modify: `apps/todo/ui/src/test/kotlin/TodoViewModelTest.kt`

`TodoScreenTest` is this module's first Robolectric test, so it needs `src/test/resources/robolectric.properties` with `sdk=36` — copy `:app`'s file, comment included. Without it the test fails on dependency resolution rather than on anything you wrote. Task 1's convention documents this; Task 10 makes it automatic for plugins created afterwards.

**Interfaces:**
- Produces: `data class TodoContent(val tasks: List<TodoTaskOut>, val hasMore: Boolean = false)`; `TodoViewModel.state: StateFlow<ScreenState<TodoContent>>`.

- [ ] **Step 1: Write the failing screen tests**

Route through `kta-unit-test`. `apps/todo/ui/src/test/kotlin/TodoScreenTest.kt`, with a hand-rolled `FakeTodoApi` in the file (no MockK in this repo) that can answer, hang, or fail:

```kotlin
    @Test
    fun `a first load in flight is a spinner, not an empty list`() {
        // The defect this whole sub-project exists for: _tasks started empty and the
        // screen read `if (tasks.isEmpty())`, so a user with tasks was told they had
        // none for as long as the request took -- and for good, if it failed.
        val vm = TodoViewModel(FakeTodoApi(hang = CompletableDeferred()))
        render(vm)

        compose.onNodeWithText(string(R.string.todo_empty)).assertDoesNotExist()
    }

    @Test
    fun `a failed first load offers a way out`() {
        val vm = TodoViewModel(FakeTodoApi(fail = IOException("offline")))
        render(vm)
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.todo_empty)).assertDoesNotExist()
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertIsDisplayed()
    }

    @Test
    fun `a failed refresh over content keeps the content`() {
        // No-regression: launchGuarded already behaved this way, and LaunchedEffect(Unit)
        // makes it reachable on every entry -- a rotation while offline is this case.
        val api = FakeTodoApi(pages = listOf(page("Mua sữa")))
        val vm = TodoViewModel(api)
        render(vm)
        compose.waitForIdle()

        api.failNext(IOException("offline"))
        vm.refresh()
        compose.waitForIdle()

        compose.onNodeWithText("Mua sữa").assertIsDisplayed()
    }
```

Add the remaining two rows in the same shape: a failed `add` keeping the list, and a refresh in flight over content not showing a spinner in place of the list.

- [ ] **Step 2: Run them to verify they fail**

Run: `./gradlew :apps-todo-ui:testDebugUnitTest --tests 'TodoScreenTest'`
Expected: FAIL — the first two on the empty text still being present, the third to compile if `refresh()` changes shape.

- [ ] **Step 3: Migrate `TodoViewModel`**

Three flows become one. `launchGuarded` keeps its name, its `onSuccess` contract and its `CancellationException`-first ordering — only what it writes changes:

```kotlin
    private val _state = MutableStateFlow<ScreenState<TodoContent>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<TodoContent>> = _state
```

and its catch becomes `_state.update { it.failing(e.toUserMessage(messages)) }`, with the success path clearing `error` by writing a fresh `Data`. `reload()` sets `ScreenState.Data(TodoContent(page.items, page.nextCursor != null))`, and `loadMore()` reads the cursor from the payload.

Keep the `messages` map (`:21`) as it is — a plugin's own error codes are its own business, and `toUserMessage(messages)` is the documented way in.

- [ ] **Step 4: Migrate `TodoScreen`**

Route through `kta-compose-developer`. The content column becomes:

```kotlin
        ScreenContent(state, onRetry = vm::refresh, modifier = Modifier.weight(1f)) { content, error ->
            error?.let { SuperinInlineError(it) }
            if (content.tasks.isEmpty()) {
                SuperinEmpty(stringResource(R.string.todo_empty), Modifier.weight(1f))
            } else {
                TodoListSection(..., modifier = Modifier.weight(1f))
            }
        }
```

**Where the layout modifier goes.** `ScreenContent`'s `modifier` reaches only the states the platform draws — loading and error. The content slot is emitted in the caller's own layout scope, which is what lets a slot emit several siblings and lets `Modifier.weight` resolve inside it, so **the slot's own root carries the layout modifier**. A slot that omits it gets a weighted spinner and then an unweighted list, which squeezes whatever sits below.

This slot is also why `ScreenContent` emits its content inline rather than inside a `Box`: the error row and the list are siblings in a column, and a `Box` would stack them.

**This draw order is the canonical one for the whole app**: the error first, then the empty-or-list branch. Put the empty check first and a `Data` carrying an empty list *and* a failure drops the message — which is what the chat history sheet did until Task 6 settled the order. All three migrated screens must agree.

Delete `todo_error_prefix` and `todo_action_load_more` from both locales; their call sites move to the SDK's strings. `todo_empty` stays — it is this plugin's own sentence.

- [ ] **Step 5: Run the tests to verify they pass**

Run: `./gradlew ktlintCheck :apps-todo-ui:testDebugUnitTest`
Expected: PASS, five new screen tests plus the existing `TodoViewModelTest` and `TodoFilterTest` retyped.

- [ ] **Step 6: Mutation-verify**

| Mutation | Must kill |
|---|---|
| Start `_state` at `ScreenState.Data(TodoContent(emptyList()))` instead of `Loading` | `a first load in flight is a spinner, not an empty list` |
| In `launchGuarded`'s catch, use `ScreenState.Error(...)` instead of `failing(...)` | `a failed refresh over content keeps the content` |
| In `reload()`, keep the old `_tasks.value = page.items` shape without a state write | rows 3, 4 and 5 — **not** rows 1 and 2, which exercise failure paths that never reach a successful reload |
| In `launchGuarded`'s catch, keep the payload but drop the message (`if (it is ScreenState.Data) it else it.failing(…)`) | the assertion that `Data.error` is *set* after a failed mutation over a loaded list |

- [ ] **Step 7: `kta-code-review`, then commit**

```bash
git add apps/todo/ui
git commit -m "fix(todo): a first load is a spinner, not a claim that the list is empty"
```

---

### Task 7: Adding a task stops discarding the pages already loaded

**The defect.** `add()`, `toggle()` and `remove()` all end in `launchGuarded { ... reload() }`, and `reload()` replaces the list with page one. So a user who loaded three pages and then added a task drops back to one page. The KDoc at `TodoViewModel.kt:57-58` records the behaviour ("which is why a mutation returns the user to the top of a paged list") without defending it.

**Why here rather than earlier or later.** Task 6 rewrites `reload()` and every caller of it, so this is the one moment the fix is nearly free. Its own commit, because it is a behaviour change with a different rationale from the migration's.

**The fix — and why it is not the merge this plan first proposed.** The obvious repairs are to re-request the N pages already loaded, or to re-request page one and merge it into the list by id. Re-requesting N pages turns one tap into N requests. But the merge is *wrong*, not merely costly, and the reason is worth spelling out because it is the trap in this task:

- `remove(task)` — a task on page 2 is not in page one, so a merge that keeps ids it already has keeps the deleted row forever. A ghost the user cannot dismiss.
- `toggle(task)` — same shape: a task on page 2 is not in page one, so the merge keeps the stale, un-toggled copy and the checkbox visibly does not move. Worse than the bug being fixed.
- `add(title)` — the only case a merge gets right, because the server sorts `-created_at, -_id` so a new task lands on page one.

So each mutation applies what it already knows, and none of them reloads. `TodoApi` returns the updated object from `create` and `setDone` precisely so a client can do this:

```kotlin
    fun add(title: String, onSuccess: () -> Unit = {}) = launchGuarded(onSuccess) {
        // Prepended, not appended: the server sorts -created_at, so the newest task is the
        // first row. Applied locally rather than by reloading page one, which would drop
        // every page after it.
        val created = api.create(title)
        update { it.copy(tasks = listOf(created) + it.tasks) }
    }

    fun toggle(task: TodoTaskOut) = launchGuarded {
        // In place, by id: a reload of page one would leave a task on any later page
        // showing its old checkbox.
        val updated = api.setDone(task.id, !task.done)
        update { c -> c.copy(tasks = c.tasks.map { if (it.id == updated.id) updated else it }) }
    }

    fun remove(task: TodoTaskOut) = launchGuarded {
        api.delete(task.id)
        update { c -> c.copy(tasks = c.tasks.filterNot { it.id == task.id }) }
    }
```

`update` is a small private helper that maps the payload inside a standing `ScreenState.Data` and leaves any other state alone — a mutation cannot succeed against a screen that never loaded, so there is nothing to do in the other branches. `reload()` survives for `refresh()` alone, and the clause in its KDoc that says "any mutation ends here, which is why a mutation returns the user to the top of a paged list" becomes false and goes. So does the part of `launchGuarded`'s comment that promises `onSuccess` runs only after "both `block()` and the reload" succeed. Pagination is untouched: `cursor` and the `hasMore` flag are the server's answer about pages, and a mutation is not a page.

**Test:** four cases, not one — the plan's original single test would have passed against the broken merge.

1. Adding a task keeps the pages already loaded (the original case).
2. A new task appears at the **head** of the list, matching the server's `-created_at` order.
3. Toggling a task that lives on page two updates it **in place** — the case a merge gets wrong, and the reason to write it is that it fails against the merge while case 1 passes.
4. Removing a task that lives on page two makes it disappear — the ghost-row case.

Task 6's assertion that a failed mutation keeps the list and sets `Data.error` must still hold now that no reload runs; check it rather than assume it.

**Files:**
- Modify: `apps/todo/ui/src/main/kotlin/TodoViewModel.kt`, `apps/todo/ui/src/test/kotlin/TodoViewModelTest.kt`

- [ ] **Step 1: Write the failing test**

```kotlin
    @Test
    fun `adding a task keeps the pages already loaded`() = runTest(dispatcher) {
        val vm = TodoViewModel(FakeTodoApi(pages = listOf(page("a", next = "c1"), page("b"))))
        testScheduler.advanceUntilIdle()
        vm.loadMore()
        testScheduler.advanceUntilIdle()

        vm.add("c")
        testScheduler.advanceUntilIdle()

        val tasks = (vm.state.value as ScreenState.Data).value.tasks.map { it.title }
        assertTrue("lost page two: $tasks", tasks.containsAll(listOf("a", "b")))
    }
```

- [ ] **Step 2: Run it to verify it fails**

Run: `./gradlew :apps-todo-ui:testDebugUnitTest --tests 'TodoViewModelTest'`
Expected: FAIL — `tasks` holds page one only.

- [ ] **Step 3: Apply each mutation locally instead of reloading**

Write the three mutations and the `update` helper as above. Then correct the two comments the change falsifies: `reload()`'s "any mutation ends here" clause, and `launchGuarded`'s promise about `onSuccess` waiting on a reload. Leave `launchGuarded`'s `CancellationException`-rethrown-first comment exactly as it is — that reasoning is untouched.

- [ ] **Step 4: Verify, mutation-verify, commit**

Run: `./gradlew ktlintCheck :apps-todo-ui:testDebugUnitTest` — expected PASS.
Mutations, one per case:

| Mutation | Must kill |
|---|---|
| Put `reload()` back at the end of `add` | `adding a task keeps the pages already loaded` |
| Append the created task instead of prepending | the head-of-list case |
| Replace `toggle`'s local update with `reload()` | the toggle-on-page-two case |
| Replace `remove`'s local update with `reload()` | the ghost-row case |

The second and third rows are the ones that would have caught the merge this plan first proposed.

```bash
git add apps/todo/ui
git commit -m "fix(todo): a mutation no longer discards the pages already loaded"
```

---

### Task 8: A mis-declared tool reaches a user instead of failing at boot

**The defect, stated narrowly because the wide version is false.** Cross-plugin tool-name collisions **are** caught: `server/agent/registry.py:52-58` raises with both names and `test_agent_registry.py::test_duplicate_wire_names_raise_loudly_naming_both_tools` pins it, and `test_plugin_conformance.py` already asserts the `<app_id>.` prefix over the real `apps/`. What is open is *when* — both fire when a toolset is first built, which is a user's first chat turn — and that a **within-plugin** duplicate (`todo.add` declared twice) is caught nowhere at all. Those two are the whole delta: the refusal of an undecorated `TOOLS` entry already exists in `_tools`, and the review of this task caught the plan claiming otherwise.

`_documents` (`server/loader.py:66-79`) already refuses a badly-namespaced collection at load. Tools get the same treatment, for the same reason: a plugin that cannot be served correctly should not boot.

**Test:** two `test_loader.py` cases against fixture apps — a tool without its prefix, and a tool declared twice.

**Files:**
- Modify: `server/loader.py`, `server/tests/test_loader.py`, and the fixture tree under `server/tests/fixtures/`

- [ ] **Step 1: Write the failing tests**

```python
def test_a_tool_not_namespaced_under_its_app_fails_at_load(tmp_path):
    # The prefix is what keeps two plugins' tools apart on the wire. Caught when the
    # toolset is built today, which is a user's first chat turn; a plugin that cannot
    # be served correctly should not boot.
    app = _write_app(tmp_path, "notes", tool_name="list")
    with pytest.raises(TypeError, match="notes.list"):
        discover_apps(tmp_path)


def test_a_tool_declared_twice_fails_at_load(tmp_path):
    app = _write_app(tmp_path, "notes", tool_names=["notes.add", "notes.add"])
    with pytest.raises(TypeError, match="declared twice"):
        discover_apps(tmp_path)
```

Write `_write_app` as a small local helper that stamps a minimal `app.toml` plus a `service/` exporting `TOOLS`, following how `server/tests/fixtures/` already builds its apps.

- [ ] **Step 2: Run them to verify they fail**

Run: `uv run pytest server/tests/test_loader.py -k tool -v`
Expected: FAIL — `discover_apps` returns a registry instead of raising.

- [ ] **Step 3: Add the two checks to `_tools`**

```python
def _tools(app_id: str, module) -> list[ToolDef]:
    tools: list[ToolDef] = []
    seen: set[str] = set()
    for fn in getattr(module, "TOOLS", []):
        tool_def = getattr(fn, "__tool__", None)
        if tool_def is None:
            # Skipping it silently was the old behaviour: a forgotten @tool
            # meant a tool that quietly never reached the model.
            raise TypeError(f"{app_id}: TOOLS entry {getattr(fn, '__name__', fn)!r} is not decorated with @tool")
        # Mirrors what _documents does for a collection name, and for the same
        # reason: the prefix is the plugin's namespace, and a name without it is
        # one plugin away from colliding. registry.py catches the collision when
        # the toolset is built -- that is a user's first chat turn, not boot.
        if not tool_def.name.startswith(f"{app_id}."):
            raise TypeError(f"{app_id}: tool {tool_def.name!r} must be named '{app_id}.<something>'")
        if tool_def.name in seen:
            raise TypeError(f"{app_id}: tool {tool_def.name!r} is declared twice")
        seen.add(tool_def.name)
        tools.append(tool_def)
    return tools
```

- [ ] **Step 4: Verify and mutation-verify**

Run: `uv run pytest server/tests/test_loader.py -v` — expected PASS.
Mutations: drop the `startswith` check (must kill the first test only); drop the `seen` check (must kill the second only).

- [ ] **Step 5: Commit**

```bash
git add server/loader.py server/tests/test_loader.py server/tests/fixtures
git commit -m "fix(server): refuse a mis-declared tool at load rather than at the first chat turn"
```

---

### Task 9: Nothing in the repo can currently notice a plugin going missing

**The defect.** `AppRegistry.load()` is a `ServiceLoader` over the classpath. Ruling R36 concluded that AGP merges `META-INF/services/**` by default and that `superin.plugin-ui` must therefore add no `packaging` block — and the only test of discovery, `TodoEntryDiscoveryTest`, lives in the Todo module where Todo is the sole plugin, so it can never observe a merge failure. In `:app`, only `MainActivity.kt:130` calls `load()`; no test does. A dropped plugin would present as "the plugin wasn't discovered", not as a packaging error.

R36 itself is not an open risk: `PackagingOptionsUtilsKt.class` in the AGP **9.4.0** jar puts `/META-INF/services/**` and `jacoco-agent.properties` in a `SetsKt.setOf(...)` immediately after the excludes list, the same structure R36 read in 8.7.3. That is the same class of inference R36 made, which is why this test is the real net.

**What replaces `TodoEntryDiscoveryTest`.** One test in `:app` that covers every plugin at once, so a per-plugin copy is never stamped again. It asserts the entry set equals the bundled module set, and that each entry's three resource ids belong to that plugin's own prefix — which is what its three retired tests were really checking, generalised.

**Test:** it *is* the test. Its own mutation is deleting a plugin's services file.

**Files:**
- Create: `app/src/test/kotlin/com/superin/app/AppEntryConformanceTest.kt`
- Modify: `app/build.gradle.kts`
- Delete: `apps/todo/ui/src/test/kotlin/TodoEntryDiscoveryTest.kt`

- [ ] **Step 1: Hoist the bundled-id list in `app/build.gradle.kts` and inject it**

The loop at `:118-122` already computes this; give it a name so the test can read the same source of truth:

```kotlin
// The plugin ui modules this APK bundles. One list, read twice: once to depend on
// them and once to tell AppEntryConformanceTest what it should find, so the test
// cannot drift from the build.
val bundledAppIds: List<String> = rootDir.resolve("apps").listFiles()
    ?.filter { it.resolve("ui/build.gradle.kts").exists() }
    ?.map { it.name }
    ?.sorted()
    .orEmpty()
```

Use it in `dependencies` in place of the inline loop. Then add the property in its own block — Task 1 moved `:app`'s only `tasks.withType<Test>` block into the `superin.compose-test` convention, and this property must not go there, because it is about the shell's contents and every plugin module applies that convention. Gradle allows more than one `configureEach`:

```kotlin
tasks.withType<Test>().configureEach {
    systemProperty("superin.bundledAppIds", bundledAppIds.joinToString(","))
}
```

- [ ] **Step 2: Write the test**

Route through `kta-unit-test`.

```kotlin
package com.superin.app

import androidx.test.core.app.ApplicationProvider
import com.superin.platform.sdk.AppRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppEntryConformanceTest {
    // From the build, not restated here: a hand-written list would pass by agreeing
    // with itself while the APK bundled something else.
    private val bundled = System.getProperty("superin.bundledAppIds").orEmpty()
        .split(",").filter { it.isNotBlank() }.sorted()

    @Test
    fun `every bundled plugin is on the service loader's classpath`() {
        // The only place this can be asserted: a plugin's own module sees only itself,
        // so a META-INF/services entry dropped by resource merging would look like
        // "the plugin wasn't discovered" everywhere else.
        assertEquals(bundled, AppRegistry.load().map { it.appId }.sorted())
    }

    @Test
    fun `every entry's resources are its own`() {
        // Generalises the three tests TodoEntryDiscoveryTest used to hold: an id wired
        // to another module's resource draws the wrong plugin's name or icon, and the
        // resourcePrefix convention is what makes that checkable for every plugin at
        // once rather than one assertion per plugin per resource.
        val resources = ApplicationProvider.getApplicationContext<android.app.Application>().resources
        AppRegistry.load().forEach { entry ->
            listOf(entry.titleRes, entry.iconRes, entry.descriptionRes).forEach { id ->
                val name = resources.getResourceEntryName(id)
                assertTrue(
                    "${entry.appId} points at resource '$name', which is not ${entry.appId}_*",
                    name.startsWith("${entry.appId}_"),
                )
            }
        }
    }
}
```

- [ ] **Step 3: Run it, then delete the retired test**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.superin.app.AppEntryConformanceTest'` — expected PASS, 2 tests.
Then `git rm apps/todo/ui/src/test/kotlin/TodoEntryDiscoveryTest.kt` and re-run `./gradlew :apps-todo-ui:testDebugUnitTest`.

- [ ] **Step 4: Mutation-verify**

Rename `apps/todo/ui/src/main/resources/META-INF/services/com.superin.platform.sdk.AppEntry` aside and run the test: it must fail on the id set, not on an exception. Restore byte-exactly. Second mutation: point `TodoAppEntry.titleRes` at `com.superin.platform.sdk.R.string.superin_action_retry`; it must kill `every entry's resources are its own`.

- [ ] **Step 5: Commit**

```bash
git add app/build.gradle.kts app/src/test/kotlin/com/superin/app/AppEntryConformanceTest.kt
git rm apps/todo/ui/src/test/kotlin/TodoEntryDiscoveryTest.kt
git commit -m "test(app): notice a plugin the service loader failed to discover"
```

---

### Task 10: A new plugin starts from the contract, not from whatever Todo looks like

**Why, stated honestly.** Not because the failure modes are silent — they mostly are not. A missing or misspelled services file is caught by `check_isolation.py::_entry_violations` ("thiếu … — ServiceLoader không thấy plugin"), and a mistyped directory name breaks `resourcePrefix`, which is a fatal AGP lint under `abortOnError = true`. The generator is a time argument and a consistency one: it stamps a plugin that already uses `ScreenState`, already has its services file, already has a screen test, and already passes every gate, so the README's twenty-step walk becomes one command and plugin four starts from the contract rather than from whatever Todo has grown into.

**What keeps the template honest.** A test that generates into `tmp_path` and lints the output. Gradle-side drift — a template that no longer compiles — is **not** covered, and is caught only by the next real plugin. Recorded here rather than papered over.

**One lint rule comes with it.** Every plugin ui module needs `src/test/resources/robolectric.properties` pinning `sdk=36` while `targetSdk` is 37, and a module without it fails its first Compose test on dependency resolution — a confusing error a long way from its cause. `check_isolation.py` already refuses a plugin whose `META-INF/services/com.superin.platform.sdk.AppEntry` is missing, for exactly this reason; this is the same guard for the same class of mistake, and it is what makes the generator's output the only shape that passes.

**Do not stamp a per-plugin discovery test.** Task 9 covers every plugin at once.

**Files:**
- Create: `tools/new_app.py`, `tools/test_new_app.py`
- Modify: `tools/lint/check_isolation.py`, `tools/lint/test_check_isolation.py`, `README.md` §"Thêm một app con (plugin) mới"

- [ ] **Step 1: Write the failing test**

```python
def test_a_generated_app_passes_the_isolation_and_string_lints(tmp_path):
    # The template's only guard. A generated plugin that trips the repo's own lints
    # would hand every future plugin the same violation on its first commit.
    new_app.generate(apps_dir=tmp_path, app_id="notes", name="Notes", icon="📝")

    assert check_isolation.check_apps_dir(tmp_path) == []
    assert check_composable_strings.check_composable_strings(tmp_path) == []
```

- [ ] **Step 2: Run it to verify it fails**

Run: `uv run pytest tools/test_new_app.py -v`
Expected: FAIL — `tools/new_app.py` does not exist.

- [ ] **Step 3: Write the generator**

`tools/new_app.py` exposes `generate(apps_dir: Path, app_id: str, name: str, icon: str, premium: bool = False) -> None` and a `__main__` that takes them as arguments. It writes, with `app_id` substituted and the Kotlin class name title-cased:

`app.toml`, `service/__init__.py`, `service/models.py` (one Beanie document with `user_id` and `Settings.name = "<app_id>.items"`), `service/api.py` (one cursor-paginated `GET` through `ctx.repo`), `service/tools.py` (one `@tool("<app_id>.list", ...)` with an English description), `tests/test_<app_id>.py`, `ui/build.gradle.kts`, `ui/src/main/AndroidManifest.xml`, `ui/src/main/kotlin/<Id>AppEntry.kt`, `<Id>Api.kt`, `<Id>ViewModel.kt` (a `StateFlow<ScreenState<<Id>Content>>` and a `launchGuarded` routing through `failing()`), `<Id>Screen.kt` (a `ScreenContent` with `SuperinInlineError` and `SuperinEmpty` in the `Data` slot), `ui/src/main/res/values{,-vi}/strings.xml` with `<app_id>_`-prefixed keys, `ui/src/main/res/drawable/<app_id>_ic_app.xml`, `ui/src/main/resources/META-INF/services/com.superin.platform.sdk.AppEntry`, `ui/src/test/resources/robolectric.properties` (`sdk=36`, with `:app`'s comment), `ui/src/test/kotlin/TestPlatformHttp.kt` (the `internal` MockEngine helper, per Task 6), and `ui/src/test/kotlin/<Id>ScreenTest.kt` covering the first-load-spinner row — driving the real API class over that helper, never an interface plus a hand-rolled fake. The template's test shape is the one every future plugin inherits, so it is the one place where getting the seam wrong costs N times.

Refuse to overwrite an existing `apps/<app_id>/`, and reject an `app_id` that is not `[a-z][a-z0-9_]*` — the id becomes a Kotlin package segment, a resource prefix and a Mongo collection prefix.

- [ ] **Step 4: Verify, then check the generated app end to end**

Run: `uv run pytest tools/test_new_app.py -v` — expected PASS.
Then generate into the real tree once, run the full gate on it, and **revert it**: `uv run python tools/new_app.py --app-id scratch --name Scratch --icon 🧪`, `./gradlew ktlintCheck :app:assembleDebug testDebugUnitTest lintDebug`, `uv run pytest`, then `git clean -fd apps/scratch`. This is the only check that the template compiles.

- [ ] **Step 5: Require the properties file in `check_isolation.py`**

Add a check beside `_entry_violations`, in its style: a plugin ui module with no `src/test/resources/robolectric.properties` is a violation, with a message in the same Vietnamese register as the existing ones, naming the file and saying that its absence shows up as a dependency-resolution error in the module's first Robolectric test. Add the matching case to that lint's own test file — a fixture module missing the file must be reported, and one with it must not.

This is what stops the pin from being something a plugin author has to know.

- [ ] **Step 6: Rewrite the README section**

Replace §"Thêm một app con (plugin) mới" with the one command, then what the generator does *not* decide (the plugin's own tools, models and screen), and keep the isolation rules. Sub-project 2d flagged this section as load-bearing because sub-project 4 follows it.

- [ ] **Step 7: Commit**

```bash
git add tools/new_app.py tools/test_new_app.py tools/lint README.md
git commit -m "feat(tools): generate a plugin that starts from the contract"
```

---

## Self-Review

**Spec coverage.** Spec §"Architecture & components": platform-sdk → Tasks 2 and 3; app → Tasks 4 and 5; apps/todo → Tasks 6 and 7; Build → Task 1; tools/new_app.py → Task 10. §Testing: SDK → Tasks 2, 3; Shell → Task 4; Todo → Task 6; Conformance Python → Task 8; Conformance Kotlin → Task 9. §"The second defect: refresh over standing content" → `failing()` in Task 3, applied in Tasks 4, 5, 6. Binding decisions 1–5 → Tasks 3, 5, 3, 2, 8 respectively. No spec section is unimplemented.

**Deferred, per the spec's non-goals, and deliberately absent from this plan:** `PagedListViewModel<T>`, a `refreshing` flag on `Data`, migrating `ChatUiState`.

**Type consistency.** `ScreenState`, `ScreenState.Data`, `ScreenState.Error`, `ScreenState.Loading`, `failing()`, `ScreenContent`, `SuperinLoading`, `SuperinErrorRetry`, `SuperinInlineError`, `SuperinEmpty`, `SuperinLoadMoreRow` are spelled the same in every task. Payload types are `StoreContent`, `ChatHistoryContent`, `TodoContent`, each introduced in the task that uses it first. `installedApps` keeps its name across the rename of the file that tests it.

**Known gap, named rather than solved.** Task 10's generated template is lint-checked by CI but not build-checked; Step 4's manual round trip is the only thing that compiles it, and template rot will surface at the next real plugin rather than in CI.

**A second gap, found during Task 4 and deliberately left.** `SuperinErrorRetry` renders only for `ScreenState.Error`, so a *refresh* that fails over standing content leaves the content, an inline error row, and no way to re-request — the next successful action clears the message, but nothing offers a retry. This is byte-for-byte the pre-migration behaviour on all three screens, so it is a pre-existing gap rather than a regression, and closing it means either a retry action on `SuperinInlineError` or pull-to-refresh — a design decision beyond this sub-project's scope. Every screen migrated here shares it, which is the argument for fixing it once, later, in the SDK.
