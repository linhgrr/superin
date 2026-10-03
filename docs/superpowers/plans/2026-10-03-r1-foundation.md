# R1 Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Lay the redesign's foundation: Rounded icons, the Pocket bot mascot in the app (launcher, sign-in, reusable `MascotArt`/`AgentAvatar`), app identity (icon + accent) owned by the SDK, and the app contract every plugin uses to describe itself to the user and the agent.

**Architecture:** Everything shared lives in `:platform-sdk` (the one module the shell and every plugin depend on). Plugins describe themselves through new `AppEntry` members backed by their own string resources; `AppEntryConformanceTest` enforces completeness, including a label for every backend tool (read from `apps/<id>/service/tools.py`). Raster mascot art is exported from `design/mascot/clean/` by `design/mascot/process.py` into WebP.

**Tech Stack:** Kotlin 2.4.10, Jetpack Compose (BOM 2026.08.00, Material 3), Robolectric unit tests, Python 3 + Pillow (asset export, run via `uv run --with pillow`), Material Symbols Rounded SVGs.

**Spec:** `docs/superpowers/specs/2026-10-03-agent-superapp-redesign-design.md` (§9 Design system, §10 App contract, §11 R1).

**Refinements to the spec (ponytail ruling, recorded in the spec in Task 6):**
- The new `AppEntry` data members get defaults (`AppAccent.Primary`, `emptyList()`, `null`); completeness for *bundled* plugins is enforced by `AppEntryConformanceTest`. Same guarantee, and the five test fakes that implement `AppEntry` stay untouched.
- Components are built in the phase that first renders them, so each API is shaped by a real screen: `SuggestionCard` → R2, `ActionCard` + `AppEntry.ChatCard` → R3, `StatusPill` → R4, `SettingsRow` → R7. `IllustratedState` and `SectionHeader` → R2. R1 ships only what R1 itself uses.

## Global Constraints

- Versions fixed: Kotlin 2.4.10, AGP 9.4.0, Gradle 9.7.1, `minSdk 26`, `compileSdk`/`targetSdk 37`, `jvmTarget 17` on JDK 21. Do not bump.
- Dependency versions only in `gradle/libs.versions.toml`; no version literal in a `build.gradle.kts`. No new dependency in this plan.
- Colours from `MaterialTheme.colorScheme`, text from `MaterialTheme.typography`, corners from `MaterialTheme.shapes`, gaps from `Spacing`. No raw `Color(0x…)`, no bare `dp` gap in a screen. The palette in `Color.kt` does not change.
- Every user-visible string is a resource: `values/` English, `values-vi/` Vietnamese. A plugin's resources start with `<app_id>_` (enforced by `resourcePrefix`); `:platform-sdk` resources start with `superin_`. No literal in `Text(`.
- `apps/*/ui` declares no `project(":…")` dependency; no plugin references another plugin.
- Never hand-edit anything under `generated/`.
- Route/Screen split; never pass a ViewModel into a Screen; previews from state literals.
- Kotlin is formatted by ktlint: run `./gradlew ktlintFormat` before every commit.
- `@Composable` code goes through the `kta-compose-developer` agent; Kotlin tests through `kta-unit-test`; every Kotlin diff gets `kta-code-review`. Implementers invoke `ponytail:ponytail` before writing code.
- Conventional commits, ending with `Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>`. Commit on local `master`; never push.
- **Environment (this machine):** before any Gradle command run `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"` (Robolectric SDK 36 needs Java 21). For pytest start a private Mongo: `docker run -d --rm --name superin-r1-mongo -p 27019:27017 mongo:7` and run with `SUPERIN_MONGODB_URI=mongodb://localhost:27019`; `docker stop superin-r1-mongo` afterwards.
- The four PR gates:
  ```
  uv run pytest -v
  uv run python tools/lint/check_isolation.py
  uv run python tools/lint/check_composable_strings.py
  ./gradlew :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest
  ```

---

### Task 1: Rounded icon set

Every SDK and plugin icon is regenerated from Material Symbols **Rounded** (was Outlined). The Notes icon, hand-added before, comes under the script.

**Files:**
- Modify: `tools/assets/fetch_design_assets.py`
- Regenerated (script output, do not hand-edit): `platform/android/sdk/src/main/res/drawable/superin_ic_*.xml`, `apps/todo/ui/src/main/res/drawable/todo_ic_app.xml`, `apps/reminders/ui/src/main/res/drawable/reminders_ic_app.xml`, `apps/notes/ui/src/main/res/drawable/notes_ic_app.xml`

**Interfaces:**
- Consumes: nothing.
- Produces: the same resource names as today (`superin_ic_<name>`, `<app_id>_ic_app`), Rounded glyphs.

- [ ] **Step 1: Point the script at the Rounded family and own the Notes icon**

In `tools/assets/fetch_design_assets.py`:

```python
SYMBOL_URL = "https://fonts.gstatic.com/s/i/short-term/release/materialsymbolsrounded/{n}/default/24px.svg"
```

```python
PLUGIN_ICONS = {
    "apps/todo/ui/src/main/res/drawable/todo_ic_app.xml": "task_alt",
    "apps/reminders/ui/src/main/res/drawable/reminders_ic_app.xml": "alarm",
    "apps/notes/ui/src/main/res/drawable/notes_ic_app.xml": "sticky_note_2",
}
```

Also change the module docstring's first sentence to say "Material Symbols Rounded".

- [ ] **Step 2: Regenerate**

Run: `uv run python tools/assets/fetch_design_assets.py`
Expected: one `icon  …` line per icon (23 SDK + 3 plugin), no `SystemExit`. `git diff --stat` shows only `pathData` changes in the listed drawables plus the three font files rewritten byte-identical (no diff) and the script.

- [ ] **Step 3: Build**

Run: `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13" && ./gradlew :app:assembleDebug`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit**

```bash
git add tools/assets/fetch_design_assets.py platform/android/sdk/src/main/res/drawable apps/*/ui/src/main/res/drawable
git commit -m "feat(design): switch every icon to Material Symbols Rounded

The redesign's friendlier glyph family. The Notes icon was hand-added before; it now
comes from the script like the other two plugin icons.

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 2: The app contract

`AppEntry` gains the members a plugin uses to describe itself; the three plugins implement them with real copy; the conformance test makes completeness mandatory for every bundled plugin.

**Files:**
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/AppEntry.kt`
- Modify: `apps/todo/ui/src/main/kotlin/TodoAppEntry.kt`, `apps/todo/ui/src/main/res/values/strings.xml`, `apps/todo/ui/src/main/res/values-vi/strings.xml`
- Modify: `apps/reminders/ui/src/main/kotlin/RemindersAppEntry.kt`, `apps/reminders/ui/src/main/res/values/strings.xml`, `apps/reminders/ui/src/main/res/values-vi/strings.xml`
- Modify: `apps/notes/ui/src/main/kotlin/NotesAppEntry.kt`, `apps/notes/ui/src/main/res/values/strings.xml`, `apps/notes/ui/src/main/res/values-vi/strings.xml`
- Modify: `app/build.gradle.kts` (one system property)
- Test: `app/src/test/kotlin/com/superin/app/AppEntryConformanceTest.kt`

**Interfaces:**
- Consumes: nothing.
- Produces (package `com.superin.platform.sdk`):
  ```kotlin
  enum class AppAccent { Primary, Secondary, Tertiary }
  data class AppPrompt(@StringRes val textRes: Int, val sendNow: Boolean = false)
  // on AppEntry, all with defaults:
  val accent: AppAccent                       // default AppAccent.Primary
  val abilities: List<Int>                    // @StringRes, default emptyList()
  val prompts: List<AppPrompt>                // default emptyList()
  val dataUse: List<Int>                      // @StringRes, default emptyList()
  @StringRes fun toolLabel(tool: String): Int?   // default null
  ```
  Tool names are the backend's readable names (`todo.add`, `reminders.list`, `notes.search`).

- [ ] **Step 1: Write the failing conformance tests**

Add to `app/build.gradle.kts`, inside the existing `tasks.withType<Test>().configureEach { … }` block:

```kotlin
    // AppEntryConformanceTest reads each bundled plugin's tools.py to check every tool
    // has a user-facing label; the test's working directory is app/, not the repo root.
    systemProperty("superin.repoRoot", rootDir.absolutePath)
```

Replace the body of `every entry's resources are its own` in `AppEntryConformanceTest.kt` so it also covers the new resources, and add two tests and a helper:

```kotlin
    @Test
    fun `every entry's resources are its own`() {
        val resources = ApplicationProvider.getApplicationContext<android.app.Application>().resources
        AppRegistry.load().forEach { entry ->
            val ids = listOf(entry.titleRes, entry.iconRes, entry.descriptionRes) +
                entry.abilities + entry.prompts.map { it.textRes } + entry.dataUse +
                toolNames(entry.appId).mapNotNull(entry::toolLabel)
            ids.forEach { id ->
                val name = resources.getResourceEntryName(id)
                assertTrue(
                    "${entry.appId} points at resource '$name', which is not ${entry.appId}_*",
                    name.startsWith("${entry.appId}_"),
                )
            }
        }
    }

    @Test
    fun `every entry says what it lets Superin do`() {
        // The Store, the chat's suggestions and the apps sheet are built from these;
        // an entry without them would render as an empty card.
        AppRegistry.load().forEach { entry ->
            assertTrue("${entry.appId}: needs at least 2 abilities", entry.abilities.size >= 2)
            assertTrue("${entry.appId}: needs at least 2 prompts", entry.prompts.size >= 2)
            assertTrue("${entry.appId}: needs at least 1 data-use line", entry.dataUse.isNotEmpty())
        }
    }

    @Test
    fun `every tool a plugin's backend registers has a label`() {
        // The chat's step list and Activity show this label instead of the raw tool
        // name; a tool added to tools.py without one would surface as "Used Todo".
        AppRegistry.load().forEach { entry ->
            val tools = toolNames(entry.appId)
            assertTrue("${entry.appId}: found no @tool in tools.py — has the decorator changed?", tools.isNotEmpty())
            tools.forEach { tool ->
                assertNotNull("${entry.appId}: no toolLabel for $tool", entry.toolLabel(tool))
            }
        }
    }

    // The backend is the source of truth for which tools exist; reading the file keeps
    // this test from agreeing with a hand-copied list while tools.py moves on.
    private fun toolNames(appId: String): List<String> {
        val root = System.getProperty("superin.repoRoot").orEmpty()
        assertFalse("superin.repoRoot is not set; run this test through Gradle", root.isEmpty())
        val source = java.io.File(root, "apps/$appId/service/tools.py").readText()
        return Regex("""@tool\(\s*"([a-z0-9_]+\.[a-z0-9_]+)"""").findAll(source).map { it.groupValues[1] }.toList()
    }
```

Add `import org.junit.Assert.assertNotNull` to the imports.

- [ ] **Step 2: Run them to verify they fail to compile**

Run: `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13" && ./gradlew :app:testDebugUnitTest --tests "com.superin.app.AppEntryConformanceTest"`
Expected: compilation FAILS — `Unresolved reference 'abilities'` (and `prompts`, `dataUse`, `toolLabel`).

- [ ] **Step 3: Add the contract to `AppEntry.kt`**

Above `interface AppEntry`:

```kotlin
/**
 * Which of the palette's three tonal pairs an app wears: its tile, its chat-card glyph
 * and its suggestion chips. One of three on purpose — the `*Fixed` pairs are already
 * checked for WCAG AA by `ColorSchemeContrastTest` and are the same in light and dark,
 * so an app picks an identity without adding a colour anyone has to verify.
 */
enum class AppAccent { Primary, Secondary, Tertiary }

/**
 * A sentence a user might say to Superin that this app answers, shown as a tappable
 * example. [sendNow] for a prompt that is complete as written ("What should I focus on
 * today?"); false for one the user will want to finish ("Remind me to … at 9am"), which
 * fills the composer instead of sending.
 */
data class AppPrompt(@StringRes val textRes: Int, val sendNow: Boolean = false)
```

Inside `interface AppEntry`, after `descriptionRes`:

```kotlin
    /** See [AppAccent]. */
    val accent: AppAccent get() = AppAccent.Primary

    /**
     * What this app lets Superin do, one short line each ("Add tasks with due dates"),
     * for the Store's detail sheet. Defaults to empty so a test fake need not care;
     * every *bundled* app must declare at least two (AppEntryConformanceTest).
     */
    val abilities: List<Int> get() = emptyList()

    /** Example requests, first two shown in the apps sheet and as chat suggestions. At least two. */
    val prompts: List<AppPrompt> get() = emptyList()

    /** What this app stores or sends, one line each, for the Store's detail sheet. At least one. */
    val dataUse: List<Int> get() = emptyList()

    /**
     * The past-tense label a user reads for one of this app's backend tools ("Added a
     * task" for `todo.add`), in the chat's step list and in Activity. `null` for a tool
     * this app does not know; every tool in the plugin's `tools.py` must have one.
     */
    @StringRes
    fun toolLabel(tool: String): Int? = null
```

- [ ] **Step 4: Implement it in Todo**

`TodoAppEntry.kt`, after `descriptionRes`:

```kotlin
    override val accent = AppAccent.Tertiary

    override val abilities = listOf(
        R.string.todo_ability_add,
        R.string.todo_ability_review,
        R.string.todo_ability_complete,
    )

    override val prompts = listOf(
        AppPrompt(R.string.todo_prompt_add),
        AppPrompt(R.string.todo_prompt_focus, sendNow = true),
    )

    override val dataUse = listOf(R.string.todo_data_tasks, R.string.todo_data_push)

    override fun toolLabel(tool: String): Int? = when (tool) {
        "todo.add" -> R.string.todo_tool_add
        "todo.list" -> R.string.todo_tool_list
        "todo.update" -> R.string.todo_tool_update
        else -> null
    }
```

Add imports `com.superin.platform.sdk.AppAccent` and `com.superin.platform.sdk.AppPrompt`.

Append to `apps/todo/ui/src/main/res/values/strings.xml` (before `</resources>`):

```xml
    <string name="todo_ability_add">Add tasks, with due dates if you want</string>
    <string name="todo_ability_review">Tell you what is still open</string>
    <string name="todo_ability_complete">Tick tasks off or change them</string>
    <string name="todo_prompt_add">Add “finish my report” to my list, due Friday</string>
    <string name="todo_prompt_focus">What should I focus on today?</string>
    <string name="todo_data_tasks">Your tasks and due dates, stored in your Superin account</string>
    <string name="todo_data_push">A notification when a task is due</string>
    <string name="todo_tool_add">Added a task</string>
    <string name="todo_tool_list">Checked your tasks</string>
    <string name="todo_tool_update">Updated a task</string>
```

Append to `apps/todo/ui/src/main/res/values-vi/strings.xml`:

```xml
    <string name="todo_ability_add">Thêm việc cần làm, kèm hạn chót nếu bạn muốn</string>
    <string name="todo_ability_review">Cho bạn biết việc nào còn dang dở</string>
    <string name="todo_ability_complete">Đánh dấu xong hoặc sửa việc</string>
    <string name="todo_prompt_add">Thêm “hoàn thành báo cáo” vào danh sách, hạn thứ Sáu</string>
    <string name="todo_prompt_focus">Hôm nay mình nên tập trung vào việc gì?</string>
    <string name="todo_data_tasks">Các việc và hạn chót của bạn, lưu trong tài khoản Superin</string>
    <string name="todo_data_push">Thông báo khi một việc đến hạn</string>
    <string name="todo_tool_add">Đã thêm việc</string>
    <string name="todo_tool_list">Đã xem danh sách việc</string>
    <string name="todo_tool_update">Đã cập nhật việc</string>
```

- [ ] **Step 5: Implement it in Reminders**

`RemindersAppEntry.kt`, after `descriptionRes`:

```kotlin
    override val accent = AppAccent.Secondary

    override val abilities = listOf(
        R.string.reminders_ability_once,
        R.string.reminders_ability_repeat,
        R.string.reminders_ability_manage,
    )

    override val prompts = listOf(
        AppPrompt(R.string.reminders_prompt_once),
        AppPrompt(R.string.reminders_prompt_repeat),
        AppPrompt(R.string.reminders_prompt_list, sendNow = true),
    )

    override val dataUse = listOf(R.string.reminders_data_items, R.string.reminders_data_push)

    override fun toolLabel(tool: String): Int? = when (tool) {
        "reminders.add" -> R.string.reminders_tool_add
        "reminders.list" -> R.string.reminders_tool_list
        "reminders.delete" -> R.string.reminders_tool_delete
        else -> null
    }
```

Imports as in Todo. `values/strings.xml`:

```xml
    <string name="reminders_ability_once">Remind you at the time you choose</string>
    <string name="reminders_ability_repeat">Repeat every day, week or month</string>
    <string name="reminders_ability_manage">List or cancel your reminders</string>
    <string name="reminders_prompt_once">Remind me to pay the electricity bill tomorrow at 9am</string>
    <string name="reminders_prompt_repeat">Remind me to drink water every day at 3pm</string>
    <string name="reminders_prompt_list">What reminders do I have?</string>
    <string name="reminders_data_items">Your reminders and their times, stored in your Superin account</string>
    <string name="reminders_data_push">Notifications at the times you set</string>
    <string name="reminders_tool_add">Set a reminder</string>
    <string name="reminders_tool_list">Checked your reminders</string>
    <string name="reminders_tool_delete">Deleted a reminder</string>
```

`values-vi/strings.xml`:

```xml
    <string name="reminders_ability_once">Nhắc bạn vào đúng giờ bạn chọn</string>
    <string name="reminders_ability_repeat">Lặp lại hằng ngày, hằng tuần hoặc hằng tháng</string>
    <string name="reminders_ability_manage">Liệt kê hoặc huỷ các nhắc nhở</string>
    <string name="reminders_prompt_once">Nhắc mình trả tiền điện lúc 9 giờ sáng mai</string>
    <string name="reminders_prompt_repeat">Nhắc mình uống nước lúc 3 giờ chiều mỗi ngày</string>
    <string name="reminders_prompt_list">Mình đang có những nhắc nhở nào?</string>
    <string name="reminders_data_items">Các nhắc nhở và thời gian của chúng, lưu trong tài khoản Superin</string>
    <string name="reminders_data_push">Thông báo vào đúng giờ bạn hẹn</string>
    <string name="reminders_tool_add">Đã đặt nhắc nhở</string>
    <string name="reminders_tool_list">Đã xem các nhắc nhở</string>
    <string name="reminders_tool_delete">Đã xoá nhắc nhở</string>
```

- [ ] **Step 6: Implement it in Notes**

`NotesAppEntry.kt`, after `descriptionRes`:

```kotlin
    override val accent = AppAccent.Primary

    override val abilities = listOf(R.string.notes_ability_save, R.string.notes_ability_find)

    override val prompts = listOf(
        AppPrompt(R.string.notes_prompt_save),
        AppPrompt(R.string.notes_prompt_find),
    )

    override val dataUse = listOf(R.string.notes_data_items)

    override fun toolLabel(tool: String): Int? = when (tool) {
        "notes.add" -> R.string.notes_tool_add
        "notes.search" -> R.string.notes_tool_search
        else -> null
    }
```

Imports as in Todo. `values/strings.xml`:

```xml
    <string name="notes_ability_save">Save notes and group them with tags</string>
    <string name="notes_ability_find">Find any note by what is in it</string>
    <string name="notes_prompt_save">Note down my ideas for the weekend trip</string>
    <string name="notes_prompt_find">Find my notes about the project</string>
    <string name="notes_data_items">Your notes and tags, stored in your Superin account</string>
    <string name="notes_tool_add">Saved a note</string>
    <string name="notes_tool_search">Searched your notes</string>
```

`values-vi/strings.xml`:

```xml
    <string name="notes_ability_save">Lưu ghi chú và nhóm chúng bằng thẻ</string>
    <string name="notes_ability_find">Tìm lại bất kỳ ghi chú nào theo nội dung</string>
    <string name="notes_prompt_save">Ghi lại ý tưởng cho chuyến đi cuối tuần</string>
    <string name="notes_prompt_find">Tìm các ghi chú về dự án</string>
    <string name="notes_data_items">Ghi chú và thẻ của bạn, lưu trong tài khoản Superin</string>
    <string name="notes_tool_add">Đã lưu ghi chú</string>
    <string name="notes_tool_search">Đã tìm trong ghi chú</string>
```

- [ ] **Step 7: Run the conformance tests**

Run: `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13" && ./gradlew :app:testDebugUnitTest --tests "com.superin.app.AppEntryConformanceTest"`
Expected: 4 tests PASS.

- [ ] **Step 8: Prove the tool check bites**

Temporarily delete the `"todo.update" -> …` line from `TodoAppEntry.toolLabel`, rerun Step 7.
Expected: FAIL with `todo: no toolLabel for todo.update`. Restore the line, rerun, PASS.

- [ ] **Step 9: String lint, format, commit**

Run: `uv run python tools/lint/check_composable_strings.py && uv run python tools/lint/check_isolation.py && ./gradlew ktlintFormat`
Expected: both lints exit 0.

```bash
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/AppEntry.kt apps/*/ui/src/main app/build.gradle.kts app/src/test/kotlin/com/superin/app/AppEntryConformanceTest.kt
git commit -m "feat(sdk): apps describe themselves — accent, abilities, prompts, data use, tool labels

The Store, chat suggestions, the step list and Activity need to say what an app lets
Superin do in the user's language; the plugin owns that copy, so it is AppEntry
members backed by the plugin's own resources. The conformance test makes them
mandatory for every bundled plugin, including a label for every tool tools.py
registers.

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 3: App identity moves into the SDK

`AppIcon`/`appIconOf`/`AppGlyph` move from `:app` to `:platform-sdk` so plugins (R3 chat cards) draw app identity the same way the shell does. The hash-based accent is replaced by each app's declared `AppAccent`.

**Files:**
- Create: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/AppIdentity.kt`
- Delete: `app/src/main/kotlin/com/superin/app/AppIcon.kt`
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatBubble.kt`, `app/src/main/kotlin/com/superin/app/chat/ChatScreen.kt`, `app/src/main/kotlin/com/superin/app/store/StoreScreen.kt`, `app/src/main/kotlin/com/superin/app/store/AppsScreen.kt` (imports + accent call sites)
- Move: `app/src/test/kotlin/com/superin/app/AppIconTest.kt` → `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/AppIconTest.kt`
- Delete: `app/src/test/kotlin/com/superin/app/AppAccentTest.kt`
- Create: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/AccentOfTest.kt`

**Interfaces:**
- Consumes: `AppAccent`, `AppEntry.accent` (Task 2).
- Produces (package `com.superin.platform.sdk.ui`):
  ```kotlin
  sealed interface AppIcon { data class Drawable(@DrawableRes val res: Int); data class Emoji(val text: String) }
  fun appIconOf(appId: String, bundled: Map<String, AppEntry>, emoji: String?): AppIcon
  @Immutable data class AccentColors(val container: Color, val onContainer: Color)
  @Composable fun AppAccent.colors(): AccentColors
  fun accentOf(appId: String, bundled: Map<String, AppEntry>): AppAccent
  @Composable fun AppGlyph(icon: AppIcon, tint: Color, style: TextStyle)
  ```

- [ ] **Step 1: Write the failing test**

`platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/AccentOfTest.kt`:

```kotlin
package com.superin.platform.sdk.ui

import androidx.compose.runtime.Composable
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext
import org.junit.Assert.assertEquals
import org.junit.Test

class AccentOfTest {
    private fun entry(id: String, accent: AppAccent) = object : AppEntry {
        override val appId = id
        override val titleRes = 0
        override val iconRes = 0
        override val descriptionRes = 0
        override val accent = accent

        @Composable
        override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
    }

    @Test
    fun `a bundled app wears the accent it declares`() {
        val bundled = mapOf("todo" to entry("todo", AppAccent.Tertiary))
        assertEquals(AppAccent.Tertiary, accentOf("todo", bundled))
    }

    @Test
    fun `an app this build does not bundle falls back to primary`() {
        // The Store lists catalogue apps that are not on this classpath; they have no
        // entry to declare an accent, and primary is the brand's own colour.
        assertEquals(AppAccent.Primary, accentOf("expenses", emptyMap()))
    }
}
```

- [ ] **Step 2: Run it to verify it fails**

Run: `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13" && ./gradlew :platform-sdk:testDebugUnitTest --tests "com.superin.platform.sdk.ui.AccentOfTest"`
Expected: compilation FAILS — `Unresolved reference 'accentOf'`.

- [ ] **Step 3: Create `AppIdentity.kt` (dispatch `kta-compose-developer`: it contains `@Composable`)**

Move `AppIcon`, `appIconOf` and `AppGlyph` from `app/src/main/kotlin/com/superin/app/AppIcon.kt` verbatim (KDoc included) into `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/AppIdentity.kt`, package `com.superin.platform.sdk.ui`; inside the SDK the fallback is `R.drawable.superin_ic_extension` with `com.superin.platform.sdk.R`. Delete `AppAccent` (the old data class), `appAccentIndex` and `appAccentOf`, and add:

```kotlin
/** A tile's fill and the `on-` role that stays legible on it. */
@Immutable
data class AccentColors(val container: Color, val onContainer: Color)

/**
 * The tonal pair an [AppAccent] names. `*Fixed` roles: identical in light and dark by
 * definition and already asserted at AA by `ColorSchemeContrastTest`.
 */
@Composable
fun AppAccent.colors(): AccentColors {
    val scheme = MaterialTheme.colorScheme
    return when (this) {
        AppAccent.Primary -> AccentColors(scheme.primaryFixed, scheme.onPrimaryFixed)
        AppAccent.Secondary -> AccentColors(scheme.secondaryFixed, scheme.onSecondaryFixed)
        AppAccent.Tertiary -> AccentColors(scheme.tertiaryFixed, scheme.onTertiaryFixed)
    }
}

/**
 * The accent an app wears: the one its [AppEntry] declares, or [AppAccent.Primary] for a
 * catalogue app this build does not bundle. Pure, so every tile asks the same question.
 */
fun accentOf(appId: String, bundled: Map<String, AppEntry>): AppAccent = bundled[appId]?.accent ?: AppAccent.Primary
```

Then delete `app/src/main/kotlin/com/superin/app/AppIcon.kt`.

- [ ] **Step 4: Repoint the four `:app` call sites**

In `ChatBubble.kt`, `ChatScreen.kt`, `StoreScreen.kt`, `AppsScreen.kt`: replace the imports `com.superin.app.AppGlyph`, `com.superin.app.AppIcon`, `com.superin.app.appIconOf`, `com.superin.app.appAccentOf` with `com.superin.platform.sdk.ui.AppGlyph`, `com.superin.platform.sdk.ui.AppIcon`, `com.superin.platform.sdk.ui.appIconOf`, `com.superin.platform.sdk.ui.accentOf`, `com.superin.platform.sdk.ui.colors` (only the ones each file uses). `MainActivity.kt:250` mentions `appIconOf` in a comment only; leave it. Replace each accent call:

- `ChatBubble.kt` (≈ line 211): `val accent = appAccentOf(card.appId)` → `val accent = accentOf(card.appId, bundled).colors()`
- `StoreScreen.kt` (≈ line 244): `val accent = appAccentOf(app.id)` → `val accent = accentOf(app.id, bundled).colors()`
- `AppsScreen.kt` (≈ line 315): `val accent = appAccentOf(app.id)` → `val accent = accentOf(app.id, bundled).colors()`

`accent.container` / `accent.onContainer` keep their names, so nothing else changes. `ChatScreen.kt` only references `appIconOf` in KDoc; update that `[appIconOf]` link to `[com.superin.platform.sdk.ui.appIconOf]`. If any call site has no `bundled` in scope, thread the `Map<String, AppEntry>` the screen already receives (every one of them already passes `bundled` to `appIconOf`).

- [ ] **Step 5: Move and adapt the icon test; drop the hash test**

```bash
git mv app/src/test/kotlin/com/superin/app/AppIconTest.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/AppIconTest.kt
git rm app/src/test/kotlin/com/superin/app/AppAccentTest.kt
```

In the moved file: package `com.superin.platform.sdk.ui`; `private val generic = com.superin.platform.sdk.R.drawable.superin_ic_extension` stays valid; update the class KDoc's first paragraph to say it lives in `:platform-sdk` beside the resolver (the "plain unit test over a stub entry" reasoning still holds).

- [ ] **Step 6: Run the tests**

Run: `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13" && ./gradlew :platform-sdk:testDebugUnitTest :app:testDebugUnitTest`
Expected: PASS, including `AccentOfTest` (2) and `AppIconTest` (its existing cases) under `:platform-sdk`.

- [ ] **Step 7: Format, review, commit**

Run `./gradlew ktlintFormat`, then `kta-code-review` on the diff.

```bash
git add -A platform/android/sdk/src app/src
git commit -m "refactor(sdk): app identity lives in the SDK; accents are declared, not hashed

Plugins will draw app identity in their own chat cards (R3), so the icon resolver and
glyph move to :platform-sdk. An app's tile colour is now the AppAccent its entry
declares instead of a hash of its id — Todo green, Reminders teal, Notes blue, by
intent.

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 4: The mascot in the app

WebP art and the launcher icon are exported from `design/mascot/clean/`; the SDK exposes `MascotArt` and `AgentAvatar`; the sign-in screen's placeholder mark becomes the mascot.

**Files:**
- Modify: `design/mascot/process.py` (new `export` job)
- Create (script output): `platform/android/sdk/src/main/res/drawable-nodpi/superin_mascot_{idle,listen,think,happy,present,oops,rest,avatar,avatar_think}.webp`
- Create (script output): `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher_foreground.png`, `…/ic_launcher_monochrome.png`
- Modify: `app/src/main/res/mipmap-anydpi/ic_launcher.xml`
- Delete: `app/src/main/res/drawable/ic_launcher_foreground.xml`
- Create: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/Mascot.kt`
- Modify: `platform/android/sdk/src/main/res/values/strings.xml`
- Modify: `app/src/main/kotlin/com/superin/app/auth/SignInScreen.kt` (`BrandMark`)

**Interfaces:**
- Consumes: nothing from earlier tasks.
- Produces (package `com.superin.platform.sdk.ui`):
  ```kotlin
  enum class MascotPose(@DrawableRes val res: Int) { Idle, Listen, Think, Happy, Present, Oops, Rest }
  @Composable fun MascotArt(pose: MascotPose, modifier: Modifier = Modifier, contentDescription: String? = null)
  @Composable fun AgentAvatar(thinking: Boolean, modifier: Modifier = Modifier, size: Dp = 32.dp,
                              animate: Boolean = ValueAnimator.areAnimatorsEnabled())
  ```
  Resource `R.string.superin_agent_name` = "Superin" (both locales; a product name).

- [ ] **Step 1: Add the export job**

In `design/mascot/process.py` add `from pathlib import Path` to the imports and, before the `if __name__ == '__main__':` block:

```python
ROOT = Path(__file__).resolve().parents[2]
SDK_ART = ROOT / 'platform/android/sdk/src/main/res/drawable-nodpi'
LAUNCHER = ROOT / 'app/src/main/res'
HEROES = ['idle', 'listen', 'think', 'happy', 'present', 'oops', 'rest']
AVATARS = ['avatar', 'avatar_think']
# Adaptive-icon canvas is 108 dp; only the central 66 dp survives every mask, so the
# head is drawn at 60% of the canvas width to clear circle, squircle and rounded square.
DENSITIES = {'mdpi': 108, 'hdpi': 162, 'xhdpi': 216, 'xxhdpi': 324, 'xxxhdpi': 432}
HEAD_SHARE = 0.60
SCREEN_LUMA = 70  # the face screen is deep navy; anything darker than this is "screen"


def webp(name: str, limit: int) -> None:
    im = Image.open(f'clean/{name}.png').convert('RGBA')
    im.thumbnail((limit, limit), Image.LANCZOS)
    im.save(SDK_ART / f'superin_mascot_{name}.webp', 'WEBP', quality=90, method=6)
    print('wrote', f'superin_mascot_{name}.webp', im.size)


def launcher() -> None:
    head = Image.open('clean/avatar.png').convert('RGBA')
    for density, px in DENSITIES.items():
        out = LAUNCHER / f'mipmap-{density}'
        out.mkdir(parents=True, exist_ok=True)
        side = int(px * HEAD_SHARE)
        h = head.resize((side, side), Image.LANCZOS)
        canvas = Image.new('RGBA', (px, px), (0, 0, 0, 0))
        canvas.alpha_composite(h, ((px - side) // 2, (px - side) // 2))
        canvas.save(out / 'ic_launcher_foreground.png')
        # Themed icon: one white shape, the face screen cut out so the eyes read.
        alpha = canvas.split()[3]
        luma = canvas.convert('L')
        mono_alpha = Image.eval(alpha, lambda a: a)
        mono_alpha.paste(0, mask=luma.point(lambda v: 255 if v < SCREEN_LUMA else 0))
        mono = Image.new('RGBA', (px, px), (255, 255, 255, 0))
        mono.putalpha(Image.composite(mono_alpha, Image.new('L', (px, px), 0), alpha))
        mono.save(out / 'ic_launcher_monochrome.png')
        print('wrote launcher', density, px)
```

and a branch in the job dispatch:

```python
    elif job == 'export':
        SDK_ART.mkdir(parents=True, exist_ok=True)
        for name in HEROES:
            webp(name, 720)
        for name in AVATARS:
            webp(name, 192)
        launcher()
```

- [ ] **Step 2: Run it and look at the output**

Run: `cd design/mascot && uv run --with pillow python process.py export && cd ../..`
Expected: 9 `wrote superin_mascot_*.webp` lines, 5 `wrote launcher` lines. Open `app/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png` and `ic_launcher_monochrome.png` and check: the head is centred inside the middle 60%; the monochrome shows a white head with the screen cut out and white eyes inside it.

- [ ] **Step 3: Point the adaptive icon at the bitmaps**

Replace `app/src/main/res/mipmap-anydpi/ic_launcher.xml` with:

```xml
<?xml version="1.0" encoding="utf-8"?>
<!--
  In mipmap-anydpi with no version qualifier and no `ic_launcher_round`: minSdk is 26, so
  every device this ships to understands <adaptive-icon> and masks it itself.

  The foreground is the Pocket bot's head (design/mascot/clean/avatar.png), exported per
  density by design/mascot/process.py at 60% of the 108 dp canvas so it clears every
  launcher mask. The background stays Iris primary (values/colors.xml). <monochrome> is a
  separate white silhouette with the face screen cut out, because the themed-icon
  pipeline (API 33+) tints a single alpha shape and the full-colour art would turn into a
  blob.
-->
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
    <monochrome android:drawable="@mipmap/ic_launcher_monochrome" />
</adaptive-icon>
```

Run `git grep -n "drawable/ic_launcher_foreground\|@drawable/ic_launcher_foreground"`; expected: no hits outside the file being deleted. Then `git rm app/src/main/res/drawable/ic_launcher_foreground.xml`.

- [ ] **Step 4: Add the agent name resource**

`platform/android/sdk/src/main/res/values/strings.xml` only (the repo keeps `translatable="false"` strings out of `values-vi/`, like `app_name`):

```xml
    <string name="superin_agent_name" translatable="false">Superin</string>
```

- [ ] **Step 5: Create `Mascot.kt` (dispatch `kta-compose-developer`)**

`platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/Mascot.kt` must provide exactly:

```kotlin
/** The Pocket bot's poses, one raster each in res/drawable-nodpi (design/mascot/README.md). */
enum class MascotPose(@DrawableRes val res: Int) {
    Idle(R.drawable.superin_mascot_idle),
    Listen(R.drawable.superin_mascot_listen),
    Think(R.drawable.superin_mascot_think),
    Happy(R.drawable.superin_mascot_happy),
    Present(R.drawable.superin_mascot_present),
    Oops(R.drawable.superin_mascot_oops),
    Rest(R.drawable.superin_mascot_rest),
}
```

- `MascotArt(pose, modifier, contentDescription = null)`: `Image(painterResource(pose.res), contentDescription, modifier)` with `ContentScale.Fit`. Decorative by default — a caller that shows the mascot as the only content passes a description.
- `AgentAvatar(thinking, modifier, size = 32.dp, animate = ValueAnimator.areAnimatorsEnabled())`: draws `superin_mascot_avatar_think` when `thinking`, else `superin_mascot_avatar`, at `size`, `contentDescription = stringResource(R.string.superin_agent_name)`. When `thinking && animate`, it bobs vertically between −2 dp and +2 dp, 800 ms each way, `FastOutSlowInEasing`, `RepeatMode.Reverse`, via `rememberInfiniteTransition`; the offset is read in the draw/layout phase (`graphicsLayer { translationY = … }`) so the bob does not recompose. `animate = false` (reduced motion, previews, tests) draws the still art. The two images swap with a 150 ms `Crossfade`.
- Previews: one `@Preview` showing all seven poses in a row at 96 dp, light and dark (`uiMode = UI_MODE_NIGHT_YES`), on `MaterialTheme.colorScheme.surface`, wrapped in `SuperinTheme`; one showing `AgentAvatar(thinking = false)` and `AgentAvatar(thinking = true, animate = false)` side by side at 32 dp and 48 dp.

- [ ] **Step 6: The sign-in mark becomes the mascot**

In `app/src/main/kotlin/com/superin/app/auth/SignInScreen.kt`, replace the body of `BrandMark()` with a `MascotArt(MascotPose.Idle, Modifier.size(112.dp))` (component size, not a gap) and delete the now-unused imports. Keep the function name so the screen's layout call site is untouched.

- [ ] **Step 7: Build and test**

Run: `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13" && ./gradlew ktlintFormat :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest`
Expected: BUILD SUCCESSFUL; `SignInScreenTest` still passes.

- [ ] **Step 8: See it on a device**

Boot the headless emulator if none is running (`emulator -avd Pixel_4 -no-window -no-snapshot -no-boot-anim -gpu swiftshader_indirect`, started with PowerShell `Start-Process`), then `adb install -r app/build/outputs/apk/debug/app-debug.apk`, and screenshot the launcher (`adb exec-out screencap -p > launcher.png`) and the signed-out screen. Expected: the robot head on Iris blue in the launcher; the full robot on the sign-in screen.

- [ ] **Step 9: Review, commit**

`kta-code-review` on the Kotlin diff, then:

```bash
git add design/mascot/process.py platform/android/sdk/src/main app/src/main
git commit -m "feat(design): the Pocket bot mascot — launcher icon, sign-in, MascotArt and AgentAvatar

WebP art exported from design/mascot/clean/ into the SDK so every module can draw it;
AgentAvatar is the agent's identity in chat and bobs while it thinks (still under
reduced motion). The launcher's placeholder sparkle becomes the bot's head on Iris
blue, with a cut-out silhouette for themed icons.

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 5: `new_app.py` stamps the contract

A generated plugin must pass the conformance test the day it is created.

**Files:**
- Modify: `tools/new_app.py` (`_APP_ENTRY`, `_STRINGS_EN`, `_STRINGS_VI`)
- Test: `tools/test_new_app.py`

**Interfaces:**
- Consumes: `AppAccent`, `AppPrompt`, the `AppEntry` members (Task 2).
- Produces: a stamped `<Id>AppEntry` with `accent`, `abilities` (2), `prompts` (2), `dataUse` (1) and `toolLabel` for `<app_id>.list`, and their en/vi strings.

- [ ] **Step 1: Write the failing test**

Append to `tools/test_new_app.py`:

```python
def test_a_generated_app_describes_itself(tmp_path):
    # AppEntryConformanceTest refuses a bundled app without abilities, prompts, a
    # data-use line and a label for each tool; a fresh scaffold must already pass it.
    new_app.generate(apps_dir=tmp_path, app_id="pantry", name="Pantry", icon="🥫")
    entry = (tmp_path / "pantry/ui/src/main/kotlin/PantryAppEntry.kt").read_text(encoding="utf-8")
    for member in ("override val accent", "override val abilities", "override val prompts",
                   "override val dataUse", "override fun toolLabel"):
        assert member in entry, member
    assert '"pantry.list" -> R.string.pantry_tool_list' in entry
    for locale in ("values", "values-vi"):
        strings = (tmp_path / f"pantry/ui/src/main/res/{locale}/strings.xml").read_text(encoding="utf-8")
        for name in ("pantry_ability_list", "pantry_ability_more", "pantry_prompt_list",
                     "pantry_prompt_more", "pantry_data_items", "pantry_tool_list"):
            assert f'name="{name}"' in strings, (locale, name)
```

(The file already has `from tools import new_app`.)

- [ ] **Step 2: Run it to verify it fails**

Run: `uv run pytest tools/test_new_app.py -v -k describes_itself`
Expected: FAIL on `override val accent`.

- [ ] **Step 3: Extend the templates**

In `_APP_ENTRY`, add the two imports after `import com.superin.platform.sdk.AppEntry`:

```kotlin
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppPrompt
```

and after the `descriptionRes` line:

```kotlin

    override val accent = AppAccent.Primary

    override val abilities = listOf(R.string.__APP_ID___ability_list, R.string.__APP_ID___ability_more)

    override val prompts = listOf(
        AppPrompt(R.string.__APP_ID___prompt_list, sendNow = true),
        AppPrompt(R.string.__APP_ID___prompt_more),
    )

    override val dataUse = listOf(R.string.__APP_ID___data_items)

    // One label per tool in service/tools.py; AppEntryConformanceTest checks the pair.
    override fun toolLabel(tool: String): Int? = when (tool) {
        "__APP_ID__.list" -> R.string.__APP_ID___tool_list
        else -> null
    }
```

In `_STRINGS_EN`, before `</resources>`:

```xml
    <!-- Placeholders, like the description above: what this app lets Superin do, two
         example requests, what it stores, and the label for each tool. -->
    <string name="__APP_ID___ability_list">Show your __NAME_XML__ items</string>
    <string name="__APP_ID___ability_more">One more thing __NAME_XML__ lets Superin do</string>
    <string name="__APP_ID___prompt_list">What is in my __NAME_XML__?</string>
    <string name="__APP_ID___prompt_more">An example request for __NAME_XML__</string>
    <string name="__APP_ID___data_items">Your __NAME_XML__ items, stored in your Superin account</string>
    <string name="__APP_ID___tool_list">Checked your __NAME_XML__</string>
```

In `_STRINGS_VI`, before `</resources>`:

```xml
    <!-- Placeholder: xem values/strings.xml. -->
    <string name="__APP_ID___ability_list">Hiện các mục __NAME_XML__ của bạn</string>
    <string name="__APP_ID___ability_more">Một việc nữa __NAME_XML__ giúp Superin làm</string>
    <string name="__APP_ID___prompt_list">Trong __NAME_XML__ của mình có gì?</string>
    <string name="__APP_ID___prompt_more">Một câu ví dụ cho __NAME_XML__</string>
    <string name="__APP_ID___data_items">Các mục __NAME_XML__ của bạn, lưu trong tài khoản Superin</string>
    <string name="__APP_ID___tool_list">Đã xem __NAME_XML__</string>
```

- [ ] **Step 4: Run the whole generator suite**

Run: `uv run pytest tools/test_new_app.py -v`
Expected: all PASS — including the existing column-limit and lint tests, which now also cover the new stamped lines. If the column test flags the `abilities` line for a long `__APP_ID__`, wrap it as a multi-line `listOf(` like `prompts`.

- [ ] **Step 5: Commit**

```bash
git add tools/new_app.py tools/test_new_app.py
git commit -m "feat(tools): new_app stamps the app contract so a scaffold passes conformance

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 6: Spec bookkeeping and the full gates

**Files:**
- Modify: `docs/superpowers/specs/2026-10-03-agent-superapp-redesign-design.md` (§10, §11)

- [ ] **Step 1: Record the two refinements in the spec**

In §10, replace the sentence beginning "`ChatCard` has a default" with:

```markdown
The data members have defaults so a test fake stays small; completeness is enforced for
every *bundled* app by `AppEntryConformanceTest` (≥ 2 abilities, ≥ 2 prompts, ≥ 1
data-use line, a label for every tool `tools.py` registers). `ChatCard` arrives in R3
with its first consumer and defaults to `DefaultChatCard`. `tools/new_app.py` stamps all
members, their strings (en + vi) and passes the test as generated.
```

In §11, replace the R1 row's "SDK components (§9) incl. `AppGlyph` move" with "`MascotArt`/`AgentAvatar`, app identity (`AppGlyph`, accents) moved to the SDK" and append to the table's intro: "Each §9 component is built in the phase that first renders it (`SuggestionCard`, `IllustratedState`, `SectionHeader` → R2; `ActionCard` → R3; `StatusPill` → R4; `SettingsRow` → R7)."

- [ ] **Step 2: Run the four gates**

```bash
docker run -d --rm --name superin-r1-mongo -p 27019:27017 mongo:7
SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest -v
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"
./gradlew :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest --continue
docker stop superin-r1-mongo
```
Expected: all green.

- [ ] **Step 3: Commit**

```bash
git add docs/superpowers/specs/2026-10-03-agent-superapp-redesign-design.md
git commit -m "docs(design): R1 refinements — defaulted contract members, components with their first screen

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```
