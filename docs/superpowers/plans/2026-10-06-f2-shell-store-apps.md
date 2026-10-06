# F2 Shell + Store + My apps Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the shell's `NavigationBar`/`NavigationRail` with the floating `CapsuleTabBar`,
provide `LocalChromeInsets`, keep every unmigrated route clear of the bar, and rebuild Store and
My apps in the flat-frosted layout: large titles, search, segmented control, Featured card, inset
lists, the detail sheet, tiles, the Activity row and Suggested.

**Architecture:** The shell becomes a `Box`. The `NavHost` fills it, the capsule bar floats over
its bottom, and the snackbar host sits above the bar. The shell provides `LocalChromeInsets`.
Store and My apps lay out inside `SuperinScaffold`, take the chrome insets as content padding, and
draw under the bar. Every other route gets one interim bottom padding, `Modifier.clearOfTabBar()`,
until F3 and F4 migrate it. The Store's inset row is one shared composable, `StoreAppRow`, which
My apps' Suggested group reuses.

**Tech Stack:** Kotlin 2.4.10, Compose BOM 2026.08.00 (material3 1.4.0), AGP 9.4.0, Robolectric
(sdk 36), JUnit4, Roborazzi (record-only, `:platform-sdk`).

**Spec:** `docs/superpowers/specs/2026-10-06-flat-frosted-design.md`. Read the Global constraints,
the Binding decisions, §1, §2 ("SDK chrome kit and shell", including the interim rule for F2–F4),
§3 Store, §3 My apps, and the §5 F2 row before any task. The spec wins over this plan except
where "Deviations" below says otherwise.

## Global Constraints

- Versions fixed: Kotlin 2.4.10, AGP 9.4.0, Gradle 9.7.1, `minSdk 26`, `compileSdk/targetSdk 37`, `jvmTarget 17` on JDK 21. Never bump incidentally.
- Dependency versions only in `gradle/libs.versions.toml`. F2 adds no dependency.
- Tokens only from `:platform-sdk` `ui.theme`: colours from `MaterialTheme.colorScheme` / `SuperinTheme.colors`, text from `MaterialTheme.typography`, corners from `MaterialTheme.shapes` / `PillShape` / `AppIconShape`, gaps from `Spacing`. No raw `Color(0x…)` outside `ui/theme/`. No bare `dp` literal for a gap. A component size (62 dp, 48 dp, 30 dp) is allowed as a named private constant.
- Every user-visible string is a resource in both `app/src/main/res/values/strings.xml` (English) and `values-vi/strings.xml` (Vietnamese). No literal in `Text(`.
- Route/Screen split: a Route collects state and owns effects; a Screen is a pure function of state with `@Preview`s from state literals. Never pass a ViewModel into a Screen.
- Kotlin packages go by feature: shell files live in the `:app` root (`com.superin.app`), Store and My apps in `store/`.
- Kotlin goes through the `kta-*` skills: `kta-compose-developer` for `@Composable` code, `kta-unit-test` for tests, `kta-code-review` for the final review.
- Never SF Pro or SF Symbols. Never a blur library or `RenderEffect`.
- Roborazzi stays record-only. Every new SDK composable gets light and dark `@Preview`s so `:platform-sdk:recordRoborazziDebug` records them.
- **Gradle runs only as `cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh <args>`.** Every "Run:" line below that names Gradle tasks means exactly that command. Never run two Gradle builds at once.
- Module names: `:app`, `:platform-sdk`, `:apps-<name>-ui`.
- Tests are Robolectric with `createComposeRule` and `@Config(application = android.app.Application::class)`, sdk 36 (from `robolectric.properties`). Match the file you are editing: `:app` tests use `androidx.compose.ui.test.junit4.v2.createComposeRule`, SDK tests use `androidx.compose.ui.test.junit4.createComposeRule`.
- Run `ktlintFormat` through the lock script before every commit. Use conventional commits, ending with the attribution line from your session instructions. Stage explicit paths only and check `git diff --cached --stat` before committing.
- Worktree: `C:\dev\superin-flat`, branch `feat/flat-frosted`, based on master `52a83e9` (F1 merged).
- Owner decisions, settled: the plugin add action is a bottom accessory (no FABs); the "Superin ›" pill is F3 Chat; the Featured eyebrow is "FEATURED" / "NỔI BẬT"; the capsules keep "Install"/"Open"; the Activity row sits above the My apps grid.

## Carries from F1

| # | Carry | Where |
|---|---|---|
| 1 | Large titles sit under the status bar on Store and My apps, because nothing provides `LocalChromeInsets` | Task 3 provides it; Tasks 4 and 8 lay Store and My apps out with it, and pin it with a test |
| 2 | `SectionHeader` bakes a 32 dp start, `SettingsRow`'s KDoc "flush with its SectionHeader" is false, and the header's semantics read uppercase | Task 1 |
| 3 | `ChatAppsSheet` and `AppDetailSheet` are not on `SuperinSheet` | Task 7 |

## Deviations from the spec, recorded

- **The F2 top chrome inset is the status bar + 8 dp (`Spacing.sm`), not the status bar + 62 dp.** On a tab root the single floating circle shares the large title's row, as the approved `*-t-*` mocks show. With an 8 dp top, a 48 dp touch box centres the 44 dp circle at status bar + 32 dp, which is level with the 41 sp title line. The 62 dp value exists for plugin routes, where a left Back circle cannot share the title's row. F4 adds that value when the shell's plugin overlay lands.
- **My apps is one `LazyColumn` whose tile rows are chunked, not a `LazyVerticalGrid`.** `LargeTitle`, `insetGroupItem` and `InsetGroup` all pad themselves, so they assume a full-width parent. A grid's `contentPadding` would double their margins. The column count `tileColumns(width)` gives 2 on every phone and more from 600 dp, which is the spec's "`Fixed(2)` on a phone, adaptive when wide".
- **The search result count is a visible footnote under the field**, a polite live region ("2 apps"), not a semantics-only node. A zero-size live region is not reliably announced. Zero matches show `SuperinEmpty` with `store_search_empty`, which is also a polite live region.
- **Featured shows only on the "All" segment, and hides while search is open.** The "All apps" section title follows the same rule. The spec does not say; featuring an uninstalled app under "Installed", or above search results, would contradict them.
- **The Featured card's tap opens the detail sheet, and its prompt chip is decorative.** This matches the inset rows. The chip fill is white at 12% on Iris, which measures 4.69:1 with white text and is pinned in a test.
- **The Recent activity row opens Activity, not the event's own target.** The whole row is one button (spec: "›" opens Activity). The per-row routing stays on the Activity screen.
- **`SettingsRow` gains only its 16 dp horizontal padding now.** The F1 plan put "horizontal padding and a trailing value" in F2. The trailing value moves to F5 with Profile, its first consumer.
- **The shell snackbar becomes a `PillShape` capsule in F2, not F5.** The host moves in Task 3 anyway, and `SuperinScaffold` already draws its snackbar this way.
- **`CapsuleTabBar`'s preview is not recorded by Roborazzi.** The spec puts the bar in `:app`, and Roborazzi runs on `:platform-sdk` only. Its review artefact is the emulator screenshot.
- **My apps tiles keep a third status, the Attention pill for Premium ended** (spec §3 lists Active / Notifications off only). It is the one status the user can act on. Recorded after the F2 final review.

## File map

| File | Responsibility | Task |
|---|---|---|
| `…/sdk/ui/FloatingChrome.kt` | `CapsuleSearchField` (new) | 1 |
| `…/sdk/ui/Components.kt` | `SectionHeader` semantics + KDoc, `SettingsRow` inset padding + KDoc | 1 |
| `platform/android/sdk/src/test/…/ui/{FloatingChromeTest,ComponentsTest}.kt`, `…/ui/theme/ColorSchemeContrastTest.kt` | tests, contrast pin | 1 |
| `…/app/CapsuleTabBar.kt` (new) | `ShellTab`, `TABS`, `CapsuleTabBar`, `TabBarClearance`, `clearOfTabBar()` | 2, 3 |
| `…/app/MainActivity.kt` | shell layout, `LocalChromeInsets`, interim padding, snackbar host | 3, 4, 8, 9 |
| `…/app/PluginDestinations.kt` | interim padding on plugin routes | 3 |
| `…/app/store/StoreAction.kt` | `StoreActionButton(colors)`, `grayCapsuleColors()` | 4 |
| `…/app/store/StoreAppRow.kt` (new) | `StoreAppRow`, `StoreSectionTitle` | 4 |
| `…/app/store/StoreScreen.kt` | Store layout, segmented control, search, `matchesQuery` | 4, 5, 6 |
| `…/app/store/StoreFeatured.kt` (new) | `featuredApp`, `FeaturedCard` | 5 |
| `…/app/store/AppDetailSheet.kt`, `…/app/chat/ChatAppsSheet.kt` | onto `SuperinSheet`; detail sheet inset groups | 7 |
| `…/app/store/AppsScreen.kt` | My apps layout, tiles, Activity row, Suggested | 8, 9 |
| `app/src/main/res/values{,-vi}/strings.xml` | strings | 4, 5, 6, 8, 9 |
| `app/src/test/kotlin/com/superin/app/…` | tests (listed per task) | each |
| `app/src/androidTest/kotlin/com/superin/app/store/RefreshGestureTest.kt` | `AppsRoute` signature | 9 |

Paths shortened as `…/sdk/` mean `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/`.
Paths shortened as `…/app/` mean `app/src/main/kotlin/com/superin/app/`.

---

### Task 1: SDK — `CapsuleSearchField`, `SectionHeader` semantics, `SettingsRow` inset padding

**Files:**
- Modify: `…/sdk/ui/FloatingChrome.kt` (append `CapsuleSearchField` and its previews)
- Modify: `…/sdk/ui/Components.kt` (`SectionHeader`, `SettingsRow`)
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/FloatingChromeTest.kt` (add), `…/ui/ComponentsTest.kt` (replace one test, add one), `…/ui/theme/ColorSchemeContrastTest.kt` (add one case)

**Interfaces:**
- Consumes: F1's `SuperinTheme.colors`, `PillShape`, `Spacing`, `R.drawable.superin_ic_search`.
- Produces:
  - `@Composable fun CapsuleSearchField(value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier)`. `modifier` lands on the `BasicTextField`, so `Modifier.focusRequester(…)` works. It is at least 48 dp tall and single-line. Its IME action is Search, which hides the keyboard.
  - `SectionHeader(text: String, modifier: Modifier = Modifier)`: the signature is unchanged. Its semantics text is now `text` as given (not uppercased), and it is still a heading.
  - `SettingsRow(...)`: the signature is unchanged. The row is now padded `Spacing.base` horizontally.

- [ ] **Step 1: Write the failing tests.**

  In `ComponentsTest.kt`, replace the test `` `a section header is announced as a heading` `` with:

```kotlin
    @Test
    fun `a section header shows uppercase but reads its own words, as a heading`() {
        compose.setContent { SuperinTheme { SectionHeader("Today") } }
        // Exact case: TalkBack can spell an all-caps word letter by letter, so the node keeps the caller's text.
        compose.onNodeWithText("Today").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText("TODAY").assertDoesNotExist()
    }

    @Test
    fun `a settings row insets its text by a row's padding, as a row of an inset group`() {
        compose.setContent { SuperinTheme { SettingsRow("Appearance", onClick = {}) } }
        compose.onNodeWithText("Appearance", useUnmergedTree = true).assertLeftPositionInRootIsEqualTo(16.dp)
    }
```

  Add the import `androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo`.

  In `FloatingChromeTest.kt`, add:

```kotlin
    @Test fun `the search field shows its placeholder, takes text, and is a 48dp target`() {
        rule.setContent {
            SuperinTheme {
                var q by remember { mutableStateOf("") }
                CapsuleSearchField(q, { q = it }, placeholder = "Search apps", modifier = Modifier.testTag("search"))
            }
        }
        rule.onNodeWithText("Search apps").assertExists()
        rule.onNodeWithTag("search").assertHeightIsAtLeast(48.dp).performTextInput("todo")
        rule.onNodeWithTag("search").assert(hasText("todo"))
        rule.onNodeWithText("Search apps").assertDoesNotExist()
        // Throws unless the IME action is Search and wired (Default/None have no action to perform).
        rule.onNodeWithTag("search").performImeAction()
    }
```

  Add the imports `androidx.compose.runtime.mutableStateOf`, `androidx.compose.ui.Modifier`,
  `androidx.compose.ui.platform.testTag`, `androidx.compose.ui.test.hasText`,
  `androidx.compose.ui.test.onNodeWithTag`, `androidx.compose.ui.test.performImeAction` and
  `androidx.compose.ui.test.performTextInput`.
  `getValue`, `setValue` and `remember` are already imported there.

  In `ColorSchemeContrastTest.kt`, append this case to the `listOf(...)` that `cases()` returns,
  after the `label2/frosted` case:

```kotlin
            // The search field's placeholder: label2 on its gray capsule, on the grouped background it sits on.
            ContrastCase("label2/grayFill on background (search placeholder)", c.label2, c.grayFill, s.background),
            // The lit tab's label (Task 2). tintSoft over frosted over black measures 4.27:1 in light,
            // so the pill lays tintSoft on an opaque card base; this pins that pair.
            ContrastCase("tint/tintSoft on card (lit tab pill)", c.tint, c.tintSoft, c.card),
```

  F1 pins `tint/frosted over worst content` and `onSecondaryContainer/secondaryContainer` on the
  four surfaces, but not tint on tintSoft over frosted. Over frosted-over-black that pair fails
  (4.27:1 light; dark is 4.78:1). That is why Task 2's lit pill has a card base, and why the pin
  above uses `card`.

- [ ] **Step 2: Run them and watch them fail.**

  Run: `:platform-sdk:testDebugUnitTest --tests "*ComponentsTest*" --tests "*FloatingChromeTest*" --tests "*ColorSchemeContrastTest*"`

  Expected: compile FAIL on `CapsuleSearchField`. After commenting out that one test, the
  section-header test fails because "Today" is not found, and the settings-row test fails at
  left 0 dp. Both contrast cases PASS already (placeholder: light 4.76:1, dark 6.2:1). They are
  pins, not failing tests.

- [ ] **Step 3: Implement.** Dispatch `kta-compose-developer` with this contract.

  In `Components.kt`, replace `SectionHeader` and `SettingsRow`'s KDoc and body:

```kotlin
/**
 * A group's label above an inset group (spec §4): an uppercase footnote in label2, announced as a
 * heading in the caller's own case -- a screen reader can spell an all-caps word letter by letter.
 *
 * Its frame is the kit's: a full-width parent, the one [InsetGroup] and [insetGroupItem] assume.
 * The 32 dp start (the group's 16 dp margin plus a [SettingsRow]'s 16 dp padding) lines it up with
 * the text of the rows it labels. A parent that pads its own sides moves it one margin further in.
 */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    Text(
        text.uppercase(locale),
        modifier
            .padding(start = Spacing.screenMargin + Spacing.base, top = Spacing.lg, bottom = Spacing.sm)
            // Replaces the Text's own (uppercased) semantics: same node, cleared from here inward.
            .clearAndSetSemantics {
                heading()
                this.text = AnnotatedString(text)
            },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * A settings line (spec §9), the whole row one 48 dp button. Padded 16 dp each side as a row of an
 * [InsetGroup], so its text lines up with the [SectionHeader] above that group.
 */
@Composable
fun SettingsRow(
    headline: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    headlineColor: Color = Color.Unspecified,
) {
    Column(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.base, vertical = Spacing.md),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(headline, style = MaterialTheme.typography.bodyLarge, color = headlineColor)
        if (supporting != null) {
            Text(
                supporting,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
```

  Add the imports `androidx.compose.ui.semantics.clearAndSetSemantics`,
  `androidx.compose.ui.semantics.text` and `androidx.compose.ui.text.AnnotatedString`. Remove
  `semantics` if it is now unused.

  Profile's rows sit in a column that is already padded 16 dp, so they move to 32 dp and line
  up with Profile's headers at 48 dp. Profile is otherwise untouched until F5. Chat history,
  Expenses and HabitSheet keep a 16 dp offset between header and rows until F3/F4 move them
  into the full-width frame. Nothing ships before `v0.4.0`.

  In `FloatingChrome.kt`, append:

```kotlin
private val SearchIconSize = 20.dp

/**
 * iOS's search field (spec §3 Store, §4 Notes): a gray capsule with a magnifier and a placeholder,
 * one line, with Search as the IME action. The caller owns the text and the focus: [modifier]
 * lands on the field itself, so `focusRequester` works. Meant for the grouped background, where
 * label2 on grayFill clears AA (pinned in ColorSchemeContrastTest).
 */
@Composable
fun CapsuleSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val c = SuperinTheme.colors
    val style = MaterialTheme.typography.bodyLarge
    val keyboard = LocalSoftwareKeyboardController.current
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth().heightIn(min = TouchHeight),
        singleLine = true,
        textStyle = style.copy(color = c.label),
        cursorBrush = SolidColor(c.tint),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        // Results update as the user types, so Search only puts the keyboard away.
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        decorationBox = { field ->
            Row(
                Modifier.fillMaxWidth().background(c.grayFill, PillShape).padding(horizontal = Spacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Icon(
                    painterResource(R.drawable.superin_ic_search),
                    contentDescription = null,
                    tint = c.label2,
                    modifier = Modifier.size(SearchIconSize),
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = style, color = c.label2, maxLines = 1)
                    field()
                }
            }
        },
    )
}

@Preview(name = "Search field, light", widthDp = 360, showBackground = true)
@Composable
private fun SearchFieldLight() = SearchFieldPreview(darkTheme = false)

@Preview(name = "Search field, dark", widthDp = 360, showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun SearchFieldDark() = SearchFieldPreview(darkTheme = true)

@Composable
private fun SearchFieldPreview(darkTheme: Boolean) {
    SuperinTheme(darkTheme = darkTheme) {
        Column(
            Modifier.background(SuperinTheme.colors.groupedBackground).padding(Spacing.screenMargin),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            CapsuleSearchField("", {}, placeholder = "Search apps")
            CapsuleSearchField("notes", {}, placeholder = "Search apps")
        }
    }
}
```

  Add the imports `androidx.compose.foundation.text.BasicTextField`,
  `androidx.compose.ui.graphics.SolidColor`, `androidx.compose.ui.platform.LocalSoftwareKeyboardController`
  and `androidx.compose.ui.text.input.ImeAction`. `KeyboardActions` is already imported. The
  preview strings are preview-only literals, which the existing previews in this file use too.
  If `check_composable_strings.py` flags them, add the same `// noqa: i18n` marker that
  `ScaffoldPreview` uses.

- [ ] **Step 4: Run the SDK suite, then every module that renders `SectionHeader` or `SettingsRow`.**

  Run: `:platform-sdk:testDebugUnitTest :app:testDebugUnitTest :apps-expenses-ui:testDebugUnitTest :apps-habits-ui:testDebugUnitTest --continue`

  Expected: PASS. The `ignoreCase = true` lookups in `ProfileScreenTest`, `ChatScreenTest`,
  `StoreScreenTest`, `AppsScreenTest`, `ShellNavigationTest` and `ExpensesScreenTest` still match
  the original-case text, so they stay as they are.

- [ ] **Step 5: Record and commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh :platform-sdk:recordRoborazziDebug ktlintFormat
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/FloatingChrome.kt platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/Components.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/FloatingChromeTest.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ComponentsTest.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/theme/ColorSchemeContrastTest.kt
git diff --cached --stat
git commit -m "feat(sdk): capsule search field; section headers read their own case; settings rows inset"
```

---

### Task 2: `CapsuleTabBar` in `:app`

**Files:**
- Create: `…/app/CapsuleTabBar.kt`
- Modify: `…/app/MainActivity.kt` (delete `private data class Tab`, `TABS` and `TabIcon`; use `ShellTab`/`TABS` from the new file)
- Test: `app/src/test/kotlin/com/superin/app/CapsuleTabBarTest.kt` (new)

**Interfaces:**
- Consumes: `Modifier.frosted`, `PillShape`, `Spacing`, `SuperinTheme.colors`.
- Produces (all `internal`, package `com.superin.app`):
  - `data class ShellTab(val route: String, @StringRes val label: Int, @DrawableRes val icon: Int, @DrawableRes val selectedIcon: Int)`
  - `val TABS: List<ShellTab>` — chat, store, apps, profile, in bar order.
  - `const val TAB_BAR_TAG = "capsule_tab_bar"`
  - `val TabBarMaxWidth: Dp` (420 dp) and `val TabBarClearance: Dp` (62 dp + 2 × `Spacing.sm` = 78 dp)
  - `@Composable fun CapsuleTabBar(tabs: List<ShellTab>, selected: String, onSelect: (route: String) -> Unit, modifier: Modifier = Modifier)`

- [ ] **Step 1: Write the failing test.**

```kotlin
package com.superin.app

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.superin.app.store.assertOneWholeLine
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class CapsuleTabBarTest {
    @get:Rule val compose = createComposeRule()

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun tab(label: Int) = compose.onNode(hasText(string(label)) and isSelectable())

    @Test
    fun `every tab is a Tab in one group and only the lit one is selected`() {
        compose.setContent { SuperinTheme { CapsuleTabBar(TABS, selected = "store", onSelect = {}) } }

        tab(R.string.tab_store).assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        listOf(R.string.tab_chat, R.string.tab_apps, R.string.tab_profile).forEach { tab(it).assertIsNotSelected() }
    }

    @Test
    fun `tapping a tab hands back its route`() {
        val picked = mutableListOf<String>()
        compose.setContent { SuperinTheme { CapsuleTabBar(TABS, selected = "chat", onSelect = { picked += it }) } }

        tab(R.string.tab_apps).performClick()

        assertEquals(listOf("apps"), picked)
    }

    @Test
    fun `each tab is at least a 48 dp target`() {
        compose.setContent { SuperinTheme { CapsuleTabBar(TABS, selected = "chat", onSelect = {}) } }
        TABS.forEach { tab(it.label).assertHeightIsAtLeast(48.dp) }
    }

    @Test
    @Config(application = android.app.Application::class, qualifiers = "w800dp-h600dp")
    fun `on a wide window the bar is capped at 420 dp`() {
        compose.setContent { SuperinTheme { CapsuleTabBar(TABS, selected = "chat", onSelect = {}) } }
        compose.onNodeWithTag(TAB_BAR_TAG).assertWidthIsEqualTo(TabBarMaxWidth)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text layout, see StoreScreenTest's badge tests
    @Config(application = android.app.Application::class, qualifiers = "vi-w360dp-h640dp")
    fun `at 360 dp every Vietnamese tab label is whole on one line`() {
        // Spec §5 risk: "App của tôi" at 11 sp in a quarter of the bar.
        compose.setContent { SuperinTheme { CapsuleTabBar(TABS, selected = "apps", onSelect = {}) } }
        TABS.forEach { compose.onNodeWithText(string(it.label), useUnmergedTree = true).assertOneWholeLine() }
    }
}
```

- [ ] **Step 2: Run it and watch it fail.**

  Run: `:app:testDebugUnitTest --tests "*CapsuleTabBarTest*"`

  Expected: compile FAIL (`CapsuleTabBar`, `TABS`, `TAB_BAR_TAG` unresolved; `TABS` is private
  in `MainActivity.kt`).

- [ ] **Step 3: Create `CapsuleTabBar.kt`.** Dispatch `kta-compose-developer`.

```kotlin
package com.superin.app

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.ui.frosted
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.R as SdkR

/** One tab of the shell's bar: its route, its label, and its outline and filled glyphs. */
internal data class ShellTab(
    val route: String,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    @DrawableRes val selectedIcon: Int,
)

/** The four tabs in bar order. The first is the NavHost's start destination (see Shell). */
internal val TABS = listOf(
    ShellTab("chat", R.string.tab_chat, SdkR.drawable.superin_ic_chat, SdkR.drawable.superin_ic_chat_filled),
    ShellTab("store", R.string.tab_store, SdkR.drawable.superin_ic_storefront, SdkR.drawable.superin_ic_storefront_filled),
    ShellTab("apps", R.string.tab_apps, SdkR.drawable.superin_ic_apps, SdkR.drawable.superin_ic_apps_filled),
    ShellTab(
        "profile",
        R.string.tab_profile,
        SdkR.drawable.superin_ic_account_circle,
        SdkR.drawable.superin_ic_account_circle_filled,
    ),
)

internal const val TAB_BAR_TAG = "capsule_tab_bar"
private val TabBarHeight = 62.dp
private val TabIconSize = 24.dp

/** On a window of 600 dp and more the bar is centred and capped here (spec §2): the rail is gone. */
internal val TabBarMaxWidth = 420.dp

/** What the bar covers above the navigation bar: its height, plus a gap under it and one above it. */
internal val TabBarClearance = TabBarHeight + Spacing.sm * 2

/**
 * The shell's floating tab bar (spec §2): a frosted capsule, 62 dp tall. The lit tab shows a
 * tintSoft pill, its filled glyph and a tint label. Each tab is a Tab in one selectable group.
 * Selection is the caller's: [selected] is the launching tab on a plugin route (Shell).
 */
@Composable
internal fun CapsuleTabBar(
    tabs: List<ShellTab>,
    selected: String,
    onSelect: (route: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = SuperinTheme.colors
    Row(
        modifier
            .widthIn(max = TabBarMaxWidth)
            .fillMaxWidth()
            .height(TabBarHeight)
            // Tag and group on the bar's outer bounds, before the inner padding: the tests measure
            // the bar's real edge (its 420 dp cap, and where content must stop above it).
            .selectableGroup()
            .testTag(TAB_BAR_TAG)
            .frosted(PillShape)
            .padding(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { tab ->
            val lit = tab.route == selected
            val color = if (lit) c.tint else c.label
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(PillShape)
                    // An opaque card base under the translucent tintSoft: over frosted alone, with black
                    // content scrolled beneath, the tint label would fall to 4.27:1 (Task 1's pin).
                    .then(if (lit) Modifier.background(c.card).background(c.tintSoft) else Modifier)
                    .selectable(selected = lit, role = Role.Tab, onClick = { onSelect(tab.route) }),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    painterResource(if (lit) tab.selectedIcon else tab.icon),
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(TabIconSize),
                )
                Text(
                    stringResource(tab.label),
                    style = MaterialTheme.typography.labelSmall,
                    color = color,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Preview(name = "Tab bar, light", widthDp = 360)
@Composable
private fun CapsuleTabBarLight() = CapsuleTabBarPreview(darkTheme = false)

@Preview(name = "Tab bar, dark", widthDp = 360, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun CapsuleTabBarDark() = CapsuleTabBarPreview(darkTheme = true)

@Composable
private fun CapsuleTabBarPreview(darkTheme: Boolean) {
    SuperinTheme(darkTheme = darkTheme) {
        Box(Modifier.background(SuperinTheme.colors.groupedBackground).padding(Spacing.screenMargin)) {
            CapsuleTabBar(TABS, selected = "store", onSelect = {})
        }
    }
}
```

  In `MainActivity.kt`, delete `private data class Tab(...)`, `private val TABS = listOf(...)` and
  `private fun TabIcon(...)`. Leave the `NavigationBar` and `NavigationRail` call sites in place
  for now; Task 3 deletes them. To keep this task compiling, change the two `TabIcon(tab, selected)`
  calls to
  `Icon(painterResource(if (selected) tab.selectedIcon else tab.icon), contentDescription = null)`.
  Remove the `DrawableRes`/`StringRes` imports if they are now unused.

- [ ] **Step 4: Run the tests.**

  Run: `:app:testDebugUnitTest --tests "*CapsuleTabBarTest*" --tests "*ShellNavigationTest*"`

  Expected: PASS. The shell still draws the old bar, so `ShellNavigationTest` is untouched.

- [ ] **Step 5: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh ktlintFormat
git add app/src/main/kotlin/com/superin/app/CapsuleTabBar.kt app/src/main/kotlin/com/superin/app/MainActivity.kt app/src/test/kotlin/com/superin/app/CapsuleTabBarTest.kt
git diff --cached --stat
git commit -m "feat(shell): CapsuleTabBar, a frosted floating tab bar"
```

---

### Task 3: Shell — floating bar, `LocalChromeInsets`, interim padding, no rail

**Files:**
- Modify: `…/app/CapsuleTabBar.kt` (append `clearOfTabBar()`)
- Modify: `…/app/MainActivity.kt` (the `Shell` layout block)
- Modify: `…/app/PluginDestinations.kt` (the destination `Column`)
- Modify: `…/sdk/ui/FloatingChrome.kt` (the `LocalChromeInsets` KDoc only)
- Test: `app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt`

**Interfaces:**
- Consumes: Task 2's `CapsuleTabBar`, `TABS`, `TAB_BAR_TAG`, `TabBarMaxWidth`, `TabBarClearance`; F1's `LocalChromeInsets`.
- Produces:
  - `@Composable internal fun Modifier.clearOfTabBar(): Modifier` (in `CapsuleTabBar.kt`), which is `windowInsetsPadding(LocalChromeInsets.current.only(WindowInsetsSides.Bottom))`.
  - The shell provides `LocalChromeInsets` = status bar (top) + navigation bar (bottom) + `WindowInsets(top = Spacing.sm, bottom = TabBarClearance)`.
  - After this task every destination, Store and My apps included, is wrapped in `clearOfTabBar()`. Task 4 removes it from "store" and Task 8 from "apps".

- [ ] **Step 1: Update and write the failing tests in `ShellNavigationTest.kt`.**

  Add a helper next to `tap`:

```kotlin
    private fun barTop() = compose.onNodeWithTag(TAB_BAR_TAG).getUnclippedBoundsInRoot().top
```

  Replace `` `at 600 dp and wider the rail shows all four tabs and selecting one works` `` with:

```kotlin
    @Test
    @Config(application = android.app.Application::class, qualifiers = "w700dp-h600dp")
    fun `at 600 dp and wider the capsule bar is centred, capped, and still switches tabs`() {
        // The rail is gone (spec §2): one floating bar serves every width.
        start()

        val bar = compose.onNodeWithTag(TAB_BAR_TAG).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val cap = with(Density(RuntimeEnvironment.getApplication())) { TabBarMaxWidth.toPx() }
        assertTrue("bar is ${bar.width}px, cap $cap", bar.width <= cap + 1f)
        assertEquals(root.center.x, bar.center.x, 1f)
        listOf(R.string.tab_chat, R.string.tab_store, R.string.tab_apps, R.string.tab_profile).forEach {
            compose.onNode(hasText(string(it)) and isSelectable() and hasAnyAncestor(hasTestTag(TAB_BAR_TAG)))
                .assertIsDisplayed()
        }

        compose.onNode(hasText(string(R.string.tab_store)) and isSelectable()).performClick()
        compose.waitForIdle()

        compose.onNode(hasText(string(R.string.tab_store)) and isSelectable()).assertIsSelected()
    }
```

  Rename `` `on a tablet the signed-in content is a column of at most 840 dp, beside the rail` ``
  to `` `on a tablet the signed-in content is a column of at most 840 dp` ``. Its body is
  unchanged.

  Add these new tests:

```kotlin
    @Test
    fun `the floating bar never covers the Chat composer`() {
        // Spec §2's interim rule: Chat is not migrated until F3, so the shell keeps it clear of the bar.
        start()

        val field = compose.onNode(hasSetTextAction()).getUnclippedBoundsInRoot()

        assertTrue("composer ends at ${field.bottom}, bar starts at ${barTop()}", field.bottom <= barTop())
    }

    @Test
    fun `the floating bar never covers a plugin screen`() {
        start()
        openTodoFromTheStore()

        // The plugin's scroll node, which fills its whole destination, so its bottom is the route's.
        // TestAppEntry puts verticalScroll on the empty-state Text itself, so the text may be the
        // scroll node or sit under it: match both, never the text's own line height.
        val empty = hasText(string(R.string.apps_empty_title))
        val body = compose.onNode(hasScrollAction() and (empty or hasAnyDescendant(empty))).getUnclippedBoundsInRoot()

        assertTrue("plugin ends at ${body.bottom}, bar starts at ${barTop()}", body.bottom <= barTop())
    }

    @Test
    fun `Profile's last line scrolls clear of the floating bar`() {
        start()
        tap(R.string.tab_profile)

        compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val version = RuntimeEnvironment.getApplication().getString(R.string.profile_version, BuildConfig.VERSION_NAME)
        val line = compose.onNodeWithText(version).getUnclippedBoundsInRoot()
        assertTrue("version ends at ${line.bottom}, bar starts at ${barTop()}", line.bottom <= barTop())
    }
```

  In `` `installing an app offers to try it, and Try it fills the chat composer` ``, add these
  lines after the banner's `assertIsDisplayed()`, before `tap(R.string.store_installed_try)`:

```kotlin
        // The shell's host is lifted above the floating bar, not drawn behind it.
        val banner = compose.onNodeWithText(string(R.string.store_installed_try)).getUnclippedBoundsInRoot()
        assertTrue("banner ends at ${banner.bottom}, bar starts at ${barTop()}", banner.bottom <= barTop())
```

  Add the imports `androidx.compose.ui.semantics.SemanticsActions`,
  `androidx.compose.ui.test.getUnclippedBoundsInRoot`, `androidx.compose.ui.test.hasAnyAncestor`,
  `androidx.compose.ui.test.hasAnyDescendant`,
  `androidx.compose.ui.test.hasScrollAction`, `androidx.compose.ui.test.hasTestTag`,
  `androidx.compose.ui.test.onRoot` and `androidx.compose.ui.test.performSemanticsAction`.

- [ ] **Step 2: Run them and watch them fail.**

  Run: `:app:testDebugUnitTest --tests "*ShellNavigationTest*"`

  Expected: FAIL. The node with `TAB_BAR_TAG` does not exist yet.

- [ ] **Step 3: Implement.** Dispatch `kta-compose-developer`.

  Append to `CapsuleTabBar.kt`:

```kotlin
/**
 * F2–F4 only, spec §2's interim rule: a destination not yet drawn for the floating bar keeps its
 * bottom content (composer, FAB, snackbar) above it. It is padding that consumes the insets, so a
 * screen's own `imePadding()` still lands the composer on the keyboard rather than a bar's height
 * above it. Each phase deletes it from the routes it migrates; F4 deletes the function.
 */
@Composable
internal fun Modifier.clearOfTabBar(): Modifier =
    windowInsetsPadding(LocalChromeInsets.current.only(WindowInsetsSides.Bottom))
```

  Add the imports `androidx.compose.foundation.layout.WindowInsetsSides`,
  `androidx.compose.foundation.layout.only`, `androidx.compose.foundation.layout.windowInsetsPadding`
  and `com.superin.platform.sdk.ui.LocalChromeInsets`.

  In `FloatingChrome.kt`, the `LocalChromeInsets` KDoc says "top = status bar + the
  floating-controls row", which Deviation 1 makes false for F2. Replace the KDoc with:

```kotlin
/**
 * What the floating chrome covers, provided by the shell (spec §2). Top: the status bar plus the
 * gap the shell's floating controls need -- 8 dp on a tab root, where the one circle shares the
 * large title's row (F4 adds plugin routes' row). Bottom: the navigation bar plus the tab bar's
 * clearance. A WindowInsets, not PaddingValues, so the accessory can take `ime.union(...)` -- the
 * larger of keyboard and tab bar, never their sum. Zero by default: previews and tests have no shell.
 */
```

  `SuperinScaffold`'s KDoc says only "under floating chrome" and stays as it is.

  In `PluginDestinations.kt`, change `Column {` (the one holding `TopAppBar` and `entry.Content`)
  to `Column(Modifier.clearOfTabBar()) {`. Add one KDoc sentence to `pluginDestinations`: "Until
  F4 draws plugin routes for the floating bar, each one is kept clear of it ([clearOfTabBar])."
  `RefreshGestureTest`'s `TestPluginHost` provides no chrome, so the padding there is zero.

  In `MainActivity.kt`, replace everything from the comment
  `// One breakpoint, no adaptive-layout library: from 600 dp the bottom bar becomes a rail.`
  through the closing `}` of the `Scaffold(...) { padding -> ... }` call with:

```kotlin
    // The floating chrome a tab root lays out against (spec §2): top = the status bar plus the gap
    // that levels a 44 dp circle with the 34 sp large title beside it; bottom = the navigation bar
    // plus the tab bar's clearance. A WindowInsets, so a screen's accessory can union it with the IME.
    val statusBars = WindowInsets.statusBars
    val navigationBars = WindowInsets.navigationBars
    val chromeInsets = remember(statusBars, navigationBars) {
        statusBars.only(WindowInsetsSides.Top)
            .add(navigationBars.only(WindowInsetsSides.Bottom))
            .add(WindowInsets(top = Spacing.sm, bottom = TabBarClearance))
    }
    CompositionLocalProvider(LocalChromeInsets provides chromeInsets) {
        // No bottomBar and no rail (spec §2): content draws under the floating bar, which sits over
        // it -- centred and capped on a wide window, so one bar serves every width. It stays put
        // behind the keyboard: only the navigation bar inset lifts it.
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            // The first tab, named once: openTab()'s pop target, the selected-tab fallback above and
            // this all mean "the tab the stack is rooted in".
            NavHost(
                navController,
                startDestination = TABS.first().route,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = SignedInMaxWidth)
                    .fillMaxHeight()
                    .testTag(SHELL_CONTENT_TAG),
            ) {
                composable("chat") {
                    // Spec 1: a centred 720 dp column on wide screens; a no-op on a phone.
                    Box(Modifier.fillMaxSize().clearOfTabBar(), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = ChatMaxWidth)) {
                            ChatRoute(
                                chatViewModel,
                                platform = graph.platformContext,
                                entitledAppIds = entitledAppIds,
                                bundled = bundled,
                                apps = storeState.apps,
                                pendingInstalls = (storeState as? ScreenState.Data)?.value?.pending.orEmpty(),
                                givenName = givenName,
                                // A null entitlement is unknown, treated as free -- the same reading
                                // the Profile route below gives it.
                                entitlement = billingState.entitlement,
                                onOpen = { route -> navController.navigate(route) },
                                onUpgrade = { navController.navigate("billing") { launchSingleTop = true } },
                                onInstall = storeViewModel::install,
                                onBrowseStore = { navController.openTab("store") },
                            )
                        }
                    }
                }
                composable("store") {
                    Box(Modifier.fillMaxSize().clearOfTabBar()) {
                        StoreRoute(
                            storeViewModel,
                            notificationsViewModel,
                            bundled,
                            snackbarHostState,
                            onOpenApp = { appId -> navController.navigate(AppRegistry.routeOf(appId)) },
                            onPrompt = { text, sendNow ->
                                navController.openTab("chat")
                                chatViewModel.requestPrompt(text, sendNow)
                            },
                            onToggleNotifications = onToggleNotifications,
                            onSheetShown = { sheetFor = it },
                        )
                    }
                }
                composable("apps") {
                    Box(Modifier.fillMaxSize().clearOfTabBar()) {
                        AppsRoute(
                            storeViewModel,
                            notificationsViewModel,
                            activityViewModel,
                            bundled,
                            snackbarHostState,
                            onOpenApp = { appId -> navController.navigate(AppRegistry.routeOf(appId)) },
                            onOpenActivity = { navController.navigate("activity") },
                            onOpenActivityTarget = openActivityTarget,
                            // The same tap the bar's Store button performs, through the same
                            // function: two ways to reach one tab must not drift apart.
                            onBrowseStore = { navController.openTab("store") },
                            onPrompt = { text, sendNow ->
                                navController.openTab("chat")
                                chatViewModel.requestPrompt(text, sendNow)
                            },
                            onToggleNotifications = onToggleNotifications,
                            onSheetShown = { sheetFor = it },
                        )
                    }
                }
                composable("profile") {
                    Box(Modifier.fillMaxSize().clearOfTabBar()) {
                        ProfileRoute(
                            vm = profileViewModel,
                            onSignOut = { shellScope.launch { graph.authService.logout() } },
                            entitlement = billingState.entitlement,
                            onUpgrade = { navController.navigate("billing") { launchSingleTop = true } },
                        )
                    }
                }
                // A pushed detail over My apps (spec §1), like "billing" -- see DETAIL_TABS for the lit tab.
                composable("activity") {
                    Box(Modifier.fillMaxSize().clearOfTabBar()) {
                        ActivityRoute(
                            activityViewModel,
                            bundled = bundled,
                            apps = storeState.apps,
                            entitledAppIds = entitledAppIds,
                            onBack = { navController.popBackStack() },
                            onOpen = openActivityTarget,
                        )
                    }
                }
                // (keep the existing block comment about installAppId here, unchanged)
                composable(
                    "billing?$INSTALL_APP_ID_ARG={$INSTALL_APP_ID_ARG}",
                    arguments = listOf(
                        navArgument(INSTALL_APP_ID_ARG) {
                            type = NavType.StringType
                            nullable = true
                        },
                    ),
                ) { entry ->
                    val installAppId = entry.arguments?.getString(INSTALL_APP_ID_ARG)
                    if (installAppId != null) {
                        LaunchedEffect(installAppId) {
                            billingViewModel.purchased.collect { storeViewModel.install(installAppId) }
                        }
                    }
                    Box(Modifier.fillMaxSize().clearOfTabBar()) {
                        BillingRoute(
                            billingViewModel,
                            onClose = { navController.popBackStack() },
                            onPurchased = { navController.popBackStack() },
                        )
                    }
                }
                pluginDestinations(
                    entries = entries,
                    platform = graph.platformContext,
                    onBack = { navController.popBackStack() },
                    onAskSuperin = {
                        navController.openTab("chat")
                        chatViewModel.requestComposerFocus()
                    },
                )
            }
            CapsuleTabBar(
                tabs = TABS,
                selected = selectedTab,
                onSelect = { navController.openTab(it) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = Spacing.screenMargin)
                    .padding(bottom = Spacing.sm),
            )
            // Above the bar, not behind it: the host is lifted by the same bottom chrome.
            SnackbarHost(
                snackbarHostState,
                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(chromeInsets.only(WindowInsetsSides.Bottom)),
            ) { Snackbar(it, shape = PillShape) }
        }
    }
```

  Keep the large comment block above `selectedTab` (it explains why the launching tab stays lit).
  Change "the top bar's back arrow returns to the tab below, and so does tapping that tab in the
  bar" only if the wording no longer fits; the behaviour is unchanged.

  Imports: add `androidx.compose.foundation.layout.WindowInsetsSides`, `add`, `only`,
  `navigationBars`, `statusBars`, `windowInsetsPadding`,
  `androidx.compose.runtime.CompositionLocalProvider`,
  `com.superin.platform.sdk.ui.LocalChromeInsets`, `com.superin.platform.sdk.ui.theme.PillShape`
  and `com.superin.platform.sdk.ui.theme.Spacing`. Remove what is now unused:
  `consumeWindowInsets`, `Row`, `LocalConfiguration`, `painterResource`, and `stringResource` if
  nothing else reads it. `ktlintFormat` drops unused imports. `material3.*` still covers
  `SnackbarHost`, `Snackbar` and `MaterialTheme`.

- [ ] **Step 4: Run the shell and screen suites.**

  Run: `:app:testDebugUnitTest --continue`

  Expected: PASS, including every existing `ShellNavigationTest` case. The tab label lookups
  (`onNodeWithText(tab_*)`) now resolve to the capsule's selectable tabs.

- [ ] **Step 5: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh ktlintFormat
git add app/src/main/kotlin/com/superin/app/CapsuleTabBar.kt app/src/main/kotlin/com/superin/app/MainActivity.kt app/src/main/kotlin/com/superin/app/PluginDestinations.kt platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/FloatingChrome.kt app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt
git diff --cached --stat
git commit -m "feat(shell): floating capsule bar replaces the bottom bar and the rail; chrome insets"
```

---

### Task 4: Store — large title, segmented control, inset list, under the bar

**Files:**
- Modify: `…/app/store/StoreAction.kt` (`StoreActionButton` takes `colors`; add `grayCapsuleColors()`)
- Create: `…/app/store/StoreAppRow.kt`
- Modify: `…/app/store/StoreScreen.kt` (`StoreScreen`, `StoreData`; delete `StoreAppCard`)
- Modify: `…/app/MainActivity.kt` (drop `clearOfTabBar()` from "store")
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/store/StoreScreenTest.kt`, `app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt`

**Interfaces:**
- Consumes: `SuperinScaffold`, `LargeTitle`, `CapsuleSegmentedControl`, `insetGroupItem`, `InsetSeparator`, `LocalChromeInsets`; Task 3's shell provider.
- Produces:
  - `@Composable internal fun StoreActionButton(action: StoreAction, busy: Boolean, onAction: (StoreAction) -> Unit, modifier: Modifier = Modifier, colors: ButtonColors? = null)`. With `null`, Open is tonal and the rest are tint, which is today's look.
  - `@Composable internal fun grayCapsuleColors(): ButtonColors` (grayFill container, tint content)
  - `@Composable internal fun StoreAppRow(app: StoreAppOut, bundled: Map<String, AppEntry>, index: Int, count: Int, busy: Boolean, onOpenDetails: () -> Unit, onAction: (StoreAction) -> Unit, modifier: Modifier = Modifier, popKey: String? = null, onPopped: () -> Unit = {})`
  - `@Composable internal fun StoreSectionTitle(text: String, modifier: Modifier = Modifier)`
  - `StoreScreen`'s and `StoreRoute`'s signatures are unchanged.
  - Strings: `store_all_apps`; `store_filter_all`/`store_filter_installed` lose their count argument; `store_subtitle` is deleted.

- [ ] **Step 1: Update and write the failing tests.**

  In `StoreScreenTest.kt`, give `showStore` a chrome parameter. It goes third so the trailing
  `onPrompt` lambda calls keep working:

```kotlin
    private fun showStore(
        vm: StoreViewModel,
        entries: Map<String, AppEntry> = bundled,
        chrome: WindowInsets = WindowInsets(0),
        onOpenApp: (String) -> Unit = {},
        onPrompt: (String, Boolean) -> Unit = { _, _ -> },
    ) = compose.setContent {
        SuperinTheme {
            CompositionLocalProvider(LocalChromeInsets provides chrome) {
                // The shell owns the host the Route posts to; the test draws it the way the shell does.
                Box {
                    StoreRoute(vm, notifications, entries, snackbarHost, onOpenApp, onPrompt, notifications::setEnabled)
                    SnackbarHost(snackbarHost, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }
```

  Replace `` `the header names the Store and what an app gives Superin` `` with:

```kotlin
    @Test
    fun `the large title names the Store, with no subtitle`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasText(string(R.string.store_title)) and isHeading()).assertIsDisplayed()
    }
```

  Replace `` `a card quotes the app's first two prompts` `` with:

```kotlin
    @Test
    fun `a row no longer quotes prompts, which live in the detail sheet`() {
        // Spec §3: the italic example prompts leave the row. Todo (PreviewEntry, two prompts) is
        // installed, so it is a row and never the Featured card (Task 5), which features Notes --
        // an entry with no prompts. No quote anywhere therefore means none in the rows.
        val vm = mixedViewModel()
        showStore(vm, withPrompts)
        vm.refresh()
        compose.waitForIdle()

        compose.onAllNodesWithText(quoted(R.string.apps_action_details), useUnmergedTree = true).assertCountEquals(0)
    }
```

  Add:

```kotlin
    @Test
    fun `the segmented control filters to installed apps, and each segment is a Tab`() {
        val vm = mixedViewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()
        val all = compose.onNode(hasText(string(R.string.store_filter_all)) and isSelectable())
        val installed = compose.onNode(hasText(string(R.string.store_filter_installed)) and isSelectable())
        all.assertIsSelected()

        installed.performClick()
        compose.waitForIdle()

        installed.assertIsSelected()
        compose.onNodeWithText("Todo").assertIsDisplayed()
        compose.onAllNodesWithText("Notes").assertCountEquals(0)
    }

    @Test
    fun `the large title starts below the top chrome`() {
        val vm = viewModel()
        showStore(vm, chrome = WindowInsets(top = 40.dp))
        vm.refresh()
        compose.waitForIdle()

        val title = compose.onNode(hasText(string(R.string.store_title)) and isHeading()).getUnclippedBoundsInRoot()
        assertTrue("title starts at ${title.top}", title.top >= 40.dp)
    }

    @Test
    fun `the last row scrolls clear of the bottom chrome`() {
        val ids = (1..12).map { "a$it" }
        val apps = ids.joinToString(",", "[", "]") { """{"id":"$it","name":"$it","icon":"x","premium":false,"installed":false}""" }
        val vm = storeViewModel(platformHttp(dispatcher) { respond(apps, HttpStatusCode.OK, JSON_HEADERS) })
        showStore(vm, entries = ids.associateWith { TestAppEntry(it) }, chrome = WindowInsets(bottom = 80.dp))
        vm.refresh()
        compose.waitForIdle()
        val list = compose.onNode(hasScrollAction())

        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val last = list.onChildren().onLast().getUnclippedBoundsInRoot()
        val chromeTop = compose.onRoot().getUnclippedBoundsInRoot().bottom - 80.dp
        assertTrue("last row ends at ${last.bottom}, chrome starts at $chromeTop", last.bottom <= chromeTop)
    }
```

  Add the imports `androidx.compose.foundation.layout.WindowInsets`,
  `androidx.compose.runtime.CompositionLocalProvider`, `androidx.compose.ui.test.assertIsSelected`,
  `androidx.compose.ui.test.hasScrollAction`, `androidx.compose.ui.test.isHeading`,
  `androidx.compose.ui.test.isSelectable`, `androidx.compose.ui.test.onChildren`,
  `androidx.compose.ui.test.onLast`, `androidx.compose.ui.test.onRoot`,
  `androidx.compose.ui.unit.dp` and `com.superin.platform.sdk.ui.LocalChromeInsets`.

  In `ShellNavigationTest.kt`, change the assertion in
  `` `a tab tap from a plugin screen lands on that tab` `` to:

```kotlin
        // The Store's large title, a heading: the tab's own label is the same word but no heading.
        compose.onNode(hasText(string(R.string.store_title)) and isHeading()).assertIsDisplayed()
```

  Then add:

```kotlin
    @Test
    @Config(application = android.app.Application::class, qualifiers = "w360dp-h360dp")
    fun `the Store draws under the bar and its last row scrolls clear of it`() {
        // LocalChromeInsets reaching a migrated screen: short enough that the catalogue must scroll.
        start()
        tap(R.string.tab_store)
        val list = compose.onNode(hasScrollAction())
        assertTrue("the Store stops above the bar", list.getUnclippedBoundsInRoot().bottom > barTop())

        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val last = list.onChildren().onLast().getUnclippedBoundsInRoot()
        assertTrue("last row ends at ${last.bottom}, bar starts at ${barTop()}", last.bottom <= barTop())
    }
```

  Add the imports `androidx.compose.ui.test.isHeading`, `androidx.compose.ui.test.onChildren` and
  `androidx.compose.ui.test.onLast`.

- [ ] **Step 2: Run them and watch them fail.**

  Run: `:app:testDebugUnitTest --tests "*StoreScreenTest*" --tests "*ShellNavigationTest*"`

  Expected: FAIL. There is no heading title and no selectable segment, the prompts are still
  quoted, and the shell's Store stops above the bar.

- [ ] **Step 3: Implement.** Dispatch `kta-compose-developer`.

  Strings. In `values/strings.xml`, delete `store_subtitle`. Change
  `store_filter_all` to `All` and `store_filter_installed` to `Installed`. Add, after
  `store_badge_premium`:

```xml
    <string name="store_all_apps">All apps</string>
```

  In `values-vi/strings.xml`, delete `store_subtitle`. Change `store_filter_all` to `Tất cả` and
  `store_filter_installed` to `Đã cài`. Add `<string name="store_all_apps">Tất cả app</string>`.

  `StoreAction.kt`: replace `StoreActionButton` and add `grayCapsuleColors`:

```kotlin
private val SpinnerSize = 20.dp

/**
 * Every Store capsule: one label, busy state and shape wherever it sits. The inset list passes
 * [grayCapsuleColors], the Featured card passes a white capsule, and the detail sheet passes null,
 * which is a tint capsule (tonal for Open).
 *
 * While busy a spinner is drawn over the label, which stays laid out (invisible, and out of the
 * semantics) so the button keeps its width; the button keeps the name for TalkBack instead.
 */
@Composable
internal fun StoreActionButton(
    action: StoreAction,
    busy: Boolean,
    onAction: (StoreAction) -> Unit,
    modifier: Modifier = Modifier,
    colors: ButtonColors? = null,
) {
    val name = stringResource(action.labelRes)
    Button(
        onClick = { onAction(action) },
        enabled = !busy,
        shape = PillShape,
        colors = colors ?: if (action == StoreAction.Open) {
            ButtonDefaults.filledTonalButtonColors()
        } else {
            ButtonDefaults.buttonColors()
        },
        modifier = modifier.semantics { if (busy) contentDescription = name },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(name, if (busy) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier)
            if (busy) {
                CircularProgressIndicator(Modifier.size(SpinnerSize), color = LocalContentColor.current, strokeWidth = 2.dp)
            }
        }
    }
}

/** The inset list's capsule (spec §3): gray fill, tint text -- pinned on card in ColorSchemeContrastTest. */
@Composable
internal fun grayCapsuleColors(): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = SuperinTheme.colors.grayFill,
    contentColor = SuperinTheme.colors.tint,
)
```

  Imports: add `ButtonColors`, `ButtonDefaults`, `LocalContentColor` and `SuperinTheme`. Remove
  `FilledTonalButton`.

  Create `StoreAppRow.kt`:

```kotlin
package com.superin.app.store

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.appNameOf
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

private val RowTileSize = 52.dp

/** Where a row's text starts inside the card, so the separator under it starts there too. */
private val RowTextIndent = Spacing.base + RowTileSize + Spacing.md

/**
 * One app in an inset group: the Store's "All apps" and My apps' "Suggested" (spec §3). A 52 dp
 * squircle, the name in Headline with a Premium badge, the description in Footnote (two lines at
 * most), and a gray capsule.
 *
 * A bundled app's row opens its detail sheet. One this build does not bundle is inert, says to
 * update, and has no button: installing would grant an entitlement for code the user does not
 * have. It is dropped rather than disabled, because a disabled Install reads as "try later".
 */
@Composable
internal fun StoreAppRow(
    app: StoreAppOut,
    bundled: Map<String, AppEntry>,
    index: Int,
    count: Int,
    busy: Boolean,
    onOpenDetails: () -> Unit,
    onAction: (StoreAction) -> Unit,
    modifier: Modifier = Modifier,
    popKey: String? = null,
    onPopped: () -> Unit = {},
) {
    val c = SuperinTheme.colors
    val entry = bundled[app.id]
    // The tap opens Details; say so, so TalkBack does not just announce "double tap to activate".
    val detailsLabel = stringResource(R.string.apps_action_details)
    Column(modifier.insetGroupItem(index, count)) {
        if (index > 0) InsetSeparator(startIndent = RowTextIndent)
        Row(
            Modifier
                .fillMaxWidth()
                .then(
                    if (entry != null) {
                        Modifier.clickable(onClickLabel = detailsLabel, role = Role.Button, onClick = onOpenDetails)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = Spacing.base, vertical = Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PoppingAppTile(appIconOf(app.id, bundled, app.icon), accentOf(app.id, bundled), RowTileSize, popKey, onPopped = onPopped)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                // Wrapping, not sharing: the name keeps the whole line and the badge drops under it
                // when the two do not fit (F-B2, F-Q2). The ellipsis only guards a name wider than the row.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        appNameOf(app.id, bundled, app.name),
                        style = MaterialTheme.typography.titleMedium,
                        color = c.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (app.premium) PremiumPill()
                }
                Text(
                    stringResource(entry?.descriptionRes ?: R.string.store_needs_update),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.label2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            storeAction(app, bundled = entry != null)?.let { action ->
                StoreActionButton(action, busy, onAction, colors = grayCapsuleColors())
            }
        }
    }
}

/** "All apps", "Suggested": a Title 2 heading over an inset group, aligned with the large title. */
@Composable
internal fun StoreSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier
            .fillMaxWidth()
            .padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.lg, bottom = Spacing.sm)
            .semantics { heading() },
        style = MaterialTheme.typography.headlineMedium,
        color = SuperinTheme.colors.label,
    )
}
```

  `StoreScreen.kt`: replace `StoreScreen` and `StoreData`, and delete `StoreAppCard`. Keep the
  KDoc on `StoreScreen` as it is.

```kotlin
private const val SEGMENT_ALL = 0
private const val SEGMENT_INSTALLED = 1

@Composable
fun StoreScreen(
    state: ScreenState<StoreContent>,
    bundled: Map<String, AppEntry>,
    snackbarHostState: SnackbarHostState,
    onRefresh: () -> Unit,
    onInstall: (appId: String) -> Unit,
    onErrorShown: () -> Unit,
    sheetOpen: Boolean = false,
    onOpenApp: (appId: String) -> Unit,
    onOpenDetails: (appId: String) -> Unit,
    popping: String? = null,
    onPopped: () -> Unit = {},
) {
    val data = state as? ScreenState.Data
    // The open detail sheet shows the error inline, so the screen's snackbar would only run out unseen.
    val message = data?.error.takeIf { !sheetOpen }
    // Drawn under the floating chrome (spec §2): the scaffold's padding is LocalChromeInsets.
    SuperinScaffold { padding ->
        // `modifier` reaches only Loading and Error; Data lays out its own list with contentPadding,
        // so the two paddings never stack.
        ScreenContent(state, onRetry = onRefresh, modifier = Modifier.fillMaxSize().padding(padding)) { content, _ ->
            StoreData(
                content = content,
                refreshing = state.isRefreshing,
                bundled = bundled,
                padding = padding,
                onRefresh = onRefresh,
                onInstall = onInstall,
                onOpenApp = onOpenApp,
                onOpenDetails = onOpenDetails,
                popping = popping,
                onPopped = onPopped,
            )
        }
    }
    SuperinMessageSnackbar(
        message,
        snackbarHostState,
        onShown = onErrorShown,
        onRetry = onRefresh.takeIf { data?.reloadFailed == true },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StoreData(
    content: StoreContent,
    refreshing: Boolean,
    bundled: Map<String, AppEntry>,
    padding: PaddingValues,
    onRefresh: () -> Unit,
    onInstall: (appId: String) -> Unit,
    onOpenApp: (appId: String) -> Unit,
    onOpenDetails: (appId: String) -> Unit,
    popping: String?,
    onPopped: () -> Unit,
) {
    // Saveable: a rotation must not silently drop the user back to "All".
    var segment by rememberSaveable { mutableIntStateOf(SEGMENT_ALL) }
    val visibleApps = if (segment == SEGMENT_INSTALLED) content.apps.filter { it.installed } else content.apps
    val refreshState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
        state = refreshState,
        indicator = {
            // Under the top chrome, not under the status bar (spec §2).
            PullToRefreshDefaults.Indicator(
                state = refreshState,
                isRefreshing = refreshing,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = padding.calculateTopPadding()),
            )
        },
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            item(key = "title") { LargeTitle(stringResource(R.string.store_title)) }
            item(key = "segments") {
                CapsuleSegmentedControl(
                    options = listOf(stringResource(R.string.store_filter_all), stringResource(R.string.store_filter_installed)),
                    selectedIndex = segment,
                    onSelect = { segment = it },
                    modifier = Modifier.padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm),
                )
            }
            if (segment == SEGMENT_ALL) {
                item(key = "all-apps") { StoreSectionTitle(stringResource(R.string.store_all_apps)) }
            }
            itemsIndexed(visibleApps, key = { _, app -> app.id }) { index, app ->
                StoreAppRow(
                    app = app,
                    bundled = bundled,
                    index = index,
                    count = visibleApps.size,
                    busy = app.id in content.pending,
                    popKey = popping.takeIf { it == app.id },
                    onPopped = onPopped,
                    onOpenDetails = { onOpenDetails(app.id) },
                    onAction = { action -> if (action == StoreAction.Open) onOpenApp(app.id) else onInstall(app.id) },
                )
            }
        }
    }
}
```

  Imports: add `PaddingValues`, `itemsIndexed`, `mutableIntStateOf`,
  `PullToRefreshDefaults`, `rememberPullToRefreshState`, `CapsuleSegmentedControl`,
  `LargeTitle` and `SuperinScaffold`. Remove `FlowRow`, `Row`, `Column`, `Arrangement`, `height`,
  `FilterChip`, `minimumInteractiveComponentSize`, `FontStyle`, `TextOverflow`, `onClick`,
  `semantics`, `RaisedCard`, `accentOf`, `appIconOf`, `appNameOf`, `MaterialTheme` and
  `items`, as far as they are now unused. The previews are unchanged.

  `MainActivity.kt`: in `composable("store")`, unwrap `StoreRoute` from its
  `Box(Modifier.fillMaxSize().clearOfTabBar())`. The Store now draws under the bar.

- [ ] **Step 3b: Check the remaining StoreScreenTest cases.** The rows are no longer
  `RaisedCard`s, but every other case uses semantic lookups (button labels, the row's merged
  text, `onClick` labels), so it should pass unchanged. If one fails, it is because it relied on
  the removed card structure. Fix the lookup, not the behaviour, and name the test in the commit
  body.

- [ ] **Step 4: Run.**

  Run: `:app:testDebugUnitTest --continue`

  Expected: PASS.

- [ ] **Step 5: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh ktlintFormat
git add app/src/main/kotlin/com/superin/app/store/StoreAction.kt app/src/main/kotlin/com/superin/app/store/StoreAppRow.kt app/src/main/kotlin/com/superin/app/store/StoreScreen.kt app/src/main/kotlin/com/superin/app/MainActivity.kt app/src/main/res/values/strings.xml app/src/main/res/values-vi/strings.xml app/src/test/kotlin/com/superin/app/store/StoreScreenTest.kt app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt
git diff --cached --stat
git commit -m "feat(store): large title, segmented control and an inset list under the floating bar"
```

---

### Task 5: Store — Featured card

**Files:**
- Create: `…/app/store/StoreFeatured.kt`
- Modify: `…/app/store/StoreScreen.kt` (`StoreData`: one item)
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/store/FeaturedCardTest.kt` (new, plain JUnit), `…/store/StoreScreenTest.kt`, `app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt`

**Interfaces:**
- Consumes: Task 4's `StoreActionButton(colors)`, `storeAction`, `StoreAction`; `AppAccent.Iris.colors()`, `AppGlyph`, `appIconOf`, `AppIconShape`, `PillShape`.
- Produces:
  - `internal fun featuredApp(apps: List<StoreAppOut>, bundled: Map<String, AppEntry>): StoreAppOut?`
  - `internal const val STORE_FEATURED_TAG = "store_featured"`, which sits on the card's own (clickable) node.
  - `internal const val FEATURED_CHIP_ALPHA = 0.12f`
  - `@Composable internal fun FeaturedCard(app: StoreAppOut, entry: AppEntry, bundled: Map<String, AppEntry>, busy: Boolean, onOpenDetails: () -> Unit, onAction: (StoreAction) -> Unit, modifier: Modifier = Modifier)`
  - The string `store_featured`.

- [ ] **Step 1: Write the failing tests.**

  Create `FeaturedCardTest.kt`:

```kotlin
package com.superin.app.store

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.colors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class FeaturedCardTest {
    private fun app(id: String, installed: Boolean) =
        StoreAppOut(id = id, name = id, icon = "", premium = false, installed = installed, entitled = installed)

    @Test
    fun `the first catalogue app this build bundles and the user has not installed is featured`() {
        val apps = listOf(
            app("todo", installed = true),
            app("wallet", installed = false), // not bundled
            app("notes", installed = false),
            app("habits", installed = false),
        )
        val bundled = mapOf("todo" to PreviewEntry, "notes" to PreviewEntry, "habits" to PreviewEntry)

        assertEquals("notes", featuredApp(apps, bundled)?.id)
    }

    @Test
    fun `nothing left to install features nothing`() {
        val apps = listOf(app("todo", installed = true), app("wallet", installed = false))
        assertNull(featuredApp(apps, mapOf("todo" to PreviewEntry)))
    }

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance() + 0.05f
        val lb = b.luminance() + 0.05f
        return max(la, lb) / min(la, lb)
    }

    @Test
    fun `white text clears AA on the Iris card and on its prompt chip`() {
        // White on Iris is also Iris on the white capsule: one pair, both directions.
        val hue = AppAccent.Iris.colors()
        val chip = hue.onContainer.copy(alpha = FEATURED_CHIP_ALPHA).compositeOver(hue.container)
        assertTrue(contrast(hue.onContainer, hue.container) >= 4.5f)
        assertTrue("chip ${contrast(hue.onContainer, chip)}", contrast(hue.onContainer, chip) >= 4.5f)
    }
}
```

  In `StoreScreenTest.kt`, replace the class annotation `@Config(application = android.app.Application::class)`
  with `@Config(application = android.app.Application::class, qualifiers = "w360dp-h800dp")`, so the
  taller Store composes its rows. Methods with their own `qualifiers` replace it. Then add matchers below `installLabel`:

```kotlin
    // The Featured card repeats an app's name and Install; a list lookup must skip it.
    private val inFeatured = hasTestTag(STORE_FEATURED_TAG) or hasAnyAncestor(hasTestTag(STORE_FEATURED_TAG))

    private fun inList(matcher: SemanticsMatcher) = matcher and !inFeatured
```

  Change the two helpers so they look only at the list:

```kotlin
    private fun installButtons() = compose.onAllNodes(inList(hasText(installLabel) or hasContentDescription(installLabel)))

    private fun spinners() = compose.onAllNodes(inList(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)))
```

  Update these existing tests. Each now meets the same app twice, in Featured and in its row:
  - `` `a prompt tapped in the sheet closes it and goes to chat` `` and `` `a failed install from the open sheet shows inline in the sheet, and closing it leaves no snackbar` ``: `compose.onNodeWithText(string(PreviewEntry.titleRes)).performClick()` → `compose.onNode(inList(hasText(string(PreviewEntry.titleRes)))).performClick()`.
  - `` `an app this build does not bundle cannot be installed` `` and `` `an installed app offers open and an uninstalled one offers install` ``: `compose.onAllNodesWithText(installLabel)` → `compose.onAllNodes(inList(hasText(installLabel)))`.
  - `` `a failed install is a snackbar with no retry, and the catalogue stays` ``: `compose.onNodeWithText("Todo").assertIsDisplayed()` → `compose.onNode(inList(hasText("Todo"))).assertIsDisplayed()`.
  - `` `a card's tap is named Details for TalkBack` ``: `hasText("Notes") and hasClickAction()` → `inList(hasText("Notes") and hasClickAction())`.
  - `` `a premium row shows its whole name and a whole badge beside the Install button` ``, `` `a name too long to share its line puts the badge on the next one, whole` `` and `` `a bundled app shows its plugin's title in the app language, not the catalogue's name` ``: every `compose.onNodeWithText(X, useUnmergedTree = true)` → `compose.onNode(inList(hasText(X)), useUnmergedTree = true)`, and `onNodeWithText("Catalogue name", …)` likewise.

  Add the Featured tests:

```kotlin
    @Test
    fun `Featured shows the first bundled app not yet installed, with its first prompt`() {
        val vm = viewModel()
        showStore(vm, withPrompts)
        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasText(string(R.string.store_featured)) and inFeatured, useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasText(string(PreviewEntry.titleRes)) and inFeatured, useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasText(quoted(R.string.apps_action_details)) and inFeatured, useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun `Featured skips an installed app`() {
        val vm = mixedViewModel() // todo installed, notes not
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasText("Notes") and inFeatured, useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasText("Todo") and inFeatured, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `no app left to feature hides the card`() {
        val vm = lockedViewModel() // its one app is installed
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasTestTag(STORE_FEATURED_TAG)).assertDoesNotExist()
    }

    @Test
    fun `Featured shows on All only`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasText(string(R.string.store_filter_installed)) and isSelectable()).performClick()
        compose.waitForIdle()

        compose.onNode(hasTestTag(STORE_FEATURED_TAG)).assertDoesNotExist()
    }

    @Test
    fun `Featured's Install installs that app, and its tap opens the detail sheet`() {
        val vm = viewModel()
        showStore(vm, withPrompts)
        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasText(installLabel) and inFeatured).performClick()
        compose.waitForIdle()
        assertEquals(setOf("todo"), (vm.state.value as ScreenState.Data).value.pending)

        compose.onNode(hasTestTag(STORE_FEATURED_TAG)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.store_detail_abilities)).assertIsDisplayed()
    }
```

  Add the imports `androidx.compose.ui.test.SemanticsMatcher`, `androidx.compose.ui.test.hasTestTag`,
  `androidx.compose.ui.test.onAllNodes` (if not present) and
  `com.superin.platform.sdk.ui.ScreenState`.

  In `ShellNavigationTest.kt`, replace the class annotation `@Config(application = android.app.Application::class)`
  with `@Config(application = android.app.Application::class, qualifiers = "w360dp-h800dp")`, so
  the Store's rows sit above the bar in the test window. The method-level `@Config`s keep their
  own sizes. Add:

```kotlin
    private val inFeatured = hasTestTag(STORE_FEATURED_TAG) or hasAnyAncestor(hasTestTag(STORE_FEATURED_TAG))

    /** Notes is the catalogue's one uninstalled bundled app, so the Featured card's Install is Notes'. */
    private fun tapFeaturedInstall() {
        compose.onNode(hasText(string(R.string.action_install)) and inFeatured).performClick()
        compose.waitForIdle()
    }
```

  Replace `scrollAndTap(R.string.action_install)` with `tapFeaturedInstall()` in
  `` `a premium Install finishes itself once the purchase verifies` ``,
  `` `installing an app offers to try it, and Try it fills the chat composer` ``,
  `` `switching to Chat takes the install banner with it` ``,
  `` `a banner still queued behind another does not surface on Chat` `` and
  `` `leaving the paywall drops the Install that opened it` ``. Delete `scrollAndTap` once it is
  unused. In `` `installing from the detail sheet shows no banner behind its scrim` ``, change
  `compose.onNodeWithText(string(R.string.test_app_notes)).performScrollTo().performClick()` to
  `compose.onNode(hasText(string(R.string.test_app_notes)) and !inFeatured).performScrollTo().performClick()`.
  Import `com.superin.app.store.STORE_FEATURED_TAG`.

- [ ] **Step 2: Run them and watch them fail.**

  Run: `:app:testDebugUnitTest --tests "*FeaturedCardTest*" --tests "*StoreScreenTest*" --tests "*ShellNavigationTest*"`

  Expected: compile FAIL (`featuredApp`, `STORE_FEATURED_TAG`, `FEATURED_CHIP_ALPHA` unresolved).

- [ ] **Step 3: Implement.** Dispatch `kta-compose-developer`.

  Strings: in `values/strings.xml`, after `store_all_apps`, add
  `<string name="store_featured">Featured</string>`. In `values-vi/strings.xml` add
  `<string name="store_featured">Nổi bật</string>`. The card uppercases it on screen.

  Create `StoreFeatured.kt`:

```kotlin
package com.superin.app.store

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AppGlyph
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.appNameOf
import com.superin.platform.sdk.ui.colors
import com.superin.platform.sdk.ui.theme.AppIconShape
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing

internal const val STORE_FEATURED_TAG = "store_featured"

/** The prompt chip's white wash on Iris: 4.69:1 with white text (FeaturedCardTest). */
internal const val FEATURED_CHIP_ALPHA = 0.12f

private val FeaturedArtSize = 78.dp

/** The first catalogue app this build bundles and the user has not installed (spec §3), or null. */
internal fun featuredApp(apps: List<StoreAppOut>, bundled: Map<String, AppEntry>): StoreAppOut? =
    apps.firstOrNull { !it.installed && it.id in bundled }

/**
 * The Store's Featured card (spec §3): on the Iris hue in both themes, with white text, the eyebrow
 * "FEATURED", the app's name in Title 2, its store description, its first prompt as a quoted chip,
 * a white capsule, and a 78 dp white squircle holding the glyph in Iris. It needs no per-plugin
 * strings. Its tap opens the detail sheet, as a row's does.
 */
@Composable
internal fun FeaturedCard(
    app: StoreAppOut,
    entry: AppEntry,
    bundled: Map<String, AppEntry>,
    busy: Boolean,
    onOpenDetails: () -> Unit,
    onAction: (StoreAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hue = AppAccent.Iris.colors()
    val type = MaterialTheme.typography
    val eyebrow = stringResource(R.string.store_featured)
    val locale = LocalConfiguration.current.locales[0]
    Column(
        modifier
            .padding(horizontal = Spacing.screenMargin)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(hue.container)
            .clickable(onClickLabel = stringResource(R.string.apps_action_details), role = Role.Button, onClick = onOpenDetails)
            .testTag(STORE_FEATURED_TAG)
            .padding(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(
                    eyebrow.uppercase(locale),
                    // Read in its own case, as SectionHeader is.
                    Modifier.clearAndSetSemantics { text = AnnotatedString(eyebrow) },
                    style = type.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = hue.onContainer,
                )
                Text(appNameOf(app.id, bundled, app.name), style = type.headlineMedium, color = hue.onContainer)
                Text(stringResource(entry.descriptionRes), style = type.bodyMedium, color = hue.onContainer)
            }
            Box(
                Modifier.padding(start = Spacing.md).size(FeaturedArtSize).background(hue.onContainer, AppIconShape),
                contentAlignment = Alignment.Center,
            ) {
                AppGlyph(
                    appIconOf(app.id, bundled, app.icon),
                    tint = hue.container,
                    style = type.headlineLarge,
                    modifier = Modifier.size(FeaturedArtSize * 0.5f),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            entry.prompts.firstOrNull()?.let { prompt ->
                Text(
                    stringResource(R.string.store_prompt_quoted, stringResource(prompt.textRes)),
                    Modifier
                        .weight(1f, fill = false)
                        .background(hue.onContainer.copy(alpha = FEATURED_CHIP_ALPHA), PillShape)
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    style = type.bodyMedium,
                    color = hue.onContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.weight(1f))
            // Bundled by construction (featuredApp), so the rule never returns null here.
            storeAction(app, bundled = true)?.let { action ->
                StoreActionButton(
                    action,
                    busy,
                    onAction,
                    Modifier.padding(start = Spacing.sm),
                    colors = ButtonDefaults.buttonColors(containerColor = hue.onContainer, contentColor = hue.container),
                )
            }
        }
    }
}
```

  If the Text and the Spacer both taking `weight` squeezes the chip on a narrow phone, drop the
  Spacer and use `Arrangement.SpaceBetween` on the Row. The chip keeps `weight(1f, fill = false)`.

  In `StoreScreen.kt`'s `StoreData`, compute
  `val featured = featuredApp(content.apps, bundled).takeIf { segment == SEGMENT_ALL }` next to
  `visibleApps`, and insert this between the `"segments"` item and the `"all-apps"` item:

```kotlin
            featured?.let { app ->
                item(key = "featured") {
                    FeaturedCard(
                        app = app,
                        entry = bundled.getValue(app.id),
                        bundled = bundled,
                        busy = app.id in content.pending,
                        onOpenDetails = { onOpenDetails(app.id) },
                        onAction = { onInstall(app.id) },
                        modifier = Modifier.padding(vertical = Spacing.sm),
                    )
                }
            }
```

  Add one preview to `StoreScreen.kt` whose state has a bundled uninstalled app. The existing
  `PREVIEW_APPS` already has one, `todo`, so the current previews show the card. Nothing to add.

- [ ] **Step 4: Run.**

  Run: `:app:testDebugUnitTest --continue`

  Expected: PASS.

- [ ] **Step 5: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh ktlintFormat
git add app/src/main/kotlin/com/superin/app/store/StoreFeatured.kt app/src/main/kotlin/com/superin/app/store/StoreScreen.kt app/src/main/res/values/strings.xml app/src/main/res/values-vi/strings.xml app/src/test/kotlin/com/superin/app/store/FeaturedCardTest.kt app/src/test/kotlin/com/superin/app/store/StoreScreenTest.kt app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt
git diff --cached --stat
git commit -m "feat(store): Featured card on the Iris hue"
```

---

### Task 6: Store — search

**Files:**
- Modify: `…/app/store/StoreScreen.kt` (`StoreScreen` and `StoreData`, plus `matchesQuery` and `foldForSearch`)
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/store/StoreSearchTest.kt` (new, plain JUnit), `…/store/StoreScreenTest.kt`

**Interfaces:**
- Consumes: Task 1's `CapsuleSearchField`; F1's `FloatingCircleButton`; Task 5's `featuredApp`, `FeaturedCard`; `SuperinEmpty`.
- Produces:
  - `internal fun matchesQuery(query: String, vararg fields: String?): Boolean`
  - `internal fun foldForSearch(text: String): String`
  - Strings `store_search`, `store_search_close`, `store_search_empty`, and the plurals `store_search_results`.
  - `StoreScreen` owns the search state and the search circle, outside `ScreenContent`. The private
    `StoreData` gains `search: String?` (null means closed), `onQueryChange`, `focusPending` and
    `onFocused`, and its list takes `consumeWindowInsets(padding).imePadding()`.

- [ ] **Step 1: Write the failing tests.**

  Create `StoreSearchTest.kt`:

```kotlin
package com.superin.app.store

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreSearchTest {
    @Test
    fun `case and Vietnamese accents are ignored, d-bar included`() {
        assertTrue(matchesQuery("viec", "Việc cần làm"))
        assertTrue(matchesQuery("VIỆC", "viec can lam"))
        assertTrue(matchesQuery("di cho", "Đi chợ"))
    }

    @Test
    fun `any field may match, a null field never does, and a blank query matches everything`() {
        assertTrue(matchesQuery("spend", "Expenses", "Log spending in one line"))
        assertFalse(matchesQuery("todo", "Expenses", null))
        assertTrue(matchesQuery("  ", "Expenses"))
    }
}
```

  In `StoreScreenTest.kt`, add:

```kotlin
    private fun pluralString(id: Int, n: Int) = RuntimeEnvironment.getApplication().resources.getQuantityString(id, n, n)

    private fun openSearch() {
        compose.onNodeWithContentDescription(string(R.string.store_search)).performClick()
        compose.waitForIdle()
    }

    private fun searchField() = compose.onNode(hasSetTextAction())

    @Test
    fun `the search circle opens a focused field between the title and the segments`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        openSearch()

        searchField().assertIsFocused()
        val title = compose.onNode(hasText(string(R.string.store_title)) and isHeading()).getUnclippedBoundsInRoot()
        val field = searchField().getUnclippedBoundsInRoot()
        val segments = compose.onNode(hasText(string(R.string.store_filter_all)) and isSelectable()).getUnclippedBoundsInRoot()
        assertTrue(title.bottom <= field.top && field.bottom <= segments.top)
        compose.onNodeWithContentDescription(string(R.string.store_search_close)).assertExists()
    }

    @Test
    fun `typing filters by name ignoring case, and the count is announced`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()
        openSearch()

        searchField().performTextInput("NOTES")
        compose.waitForIdle()

        compose.onNodeWithText("Notes").assertIsDisplayed()
        compose.onNodeWithText("Todo").assertDoesNotExist()
        compose.onNode(
            hasText(pluralString(R.plurals.store_search_results, 1)) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion),
        ).assertIsDisplayed()
    }

    @Test
    fun `a word from the description matches too`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()
        openSearch()

        // Both fixture apps share TestAppEntry's description; its first word finds both.
        val word = string(R.string.chat_apps_empty_body).substringBefore(' ')
        searchField().performTextInput(word)
        compose.waitForIdle()

        compose.onNodeWithText(pluralString(R.plurals.store_search_results, 2)).assertIsDisplayed()
    }

    @Test
    fun `no match says so, inside the current segment`() {
        val vm = mixedViewModel() // notes is not installed
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()
        compose.onNode(hasText(string(R.string.store_filter_installed)) and isSelectable()).performClick()
        openSearch()

        searchField().performTextInput("notes")
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.store_search_empty)).assertIsDisplayed()
    }

    @Test
    fun `closing search clears the query and brings every row back`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()
        openSearch()
        searchField().performTextInput("notes")

        compose.onNodeWithContentDescription(string(R.string.store_search_close)).performClick()
        compose.waitForIdle()

        searchField().assertDoesNotExist()
        compose.onNode(inList(hasText("Todo"))).assertIsDisplayed()
        openSearch()
        compose.onNodeWithText(string(R.string.store_search)).assertExists() // the placeholder: the field is empty
    }
```

  Add the imports `androidx.compose.ui.semantics.SemanticsProperties`,
  `androidx.compose.ui.test.assertIsFocused`, `androidx.compose.ui.test.hasSetTextAction` and
  `androidx.compose.ui.test.performTextInput`.

- [ ] **Step 2: Run them and watch them fail.**

  Run: `:app:testDebugUnitTest --tests "*StoreSearchTest*" --tests "*StoreScreenTest*"`

  Expected: compile FAIL (`matchesQuery`, `store_search*` unresolved).

- [ ] **Step 3: Implement.** Dispatch `kta-compose-developer`.

  Strings. In `values/strings.xml`, after `store_featured`:

```xml
    <string name="store_search">Search apps</string>
    <string name="store_search_close">Close search</string>
    <string name="store_search_empty">No apps match</string>
    <plurals name="store_search_results">
        <item quantity="one">%d app</item>
        <item quantity="other">%d apps</item>
    </plurals>
```

  In `values-vi/strings.xml`:

```xml
    <string name="store_search">Tìm app</string>
    <string name="store_search_close">Đóng tìm kiếm</string>
    <string name="store_search_empty">Không có app nào khớp</string>
    <plurals name="store_search_results">
        <item quantity="other">%d app</item>
    </plurals>
```

  In `StoreScreen.kt`, add the pure functions at file level:

```kotlin
private val CombiningMarks = Regex("\\p{Mn}+")

/** Lowercase with accents stripped. đ is mapped by hand: Unicode does not decompose it. */
internal fun foldForSearch(text: String): String =
    Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(CombiningMarks, "")
        .replace('đ', 'd')

/** Case- and accent-blind containment in any field (spec §3 Store search); a blank query matches all. */
internal fun matchesQuery(query: String, vararg fields: String?): Boolean {
    val q = foldForSearch(query.trim())
    return q.isEmpty() || fields.any { it != null && foldForSearch(it).contains(q) }
}
```

  Replace `StoreScreen`'s body and `StoreData` with the final versions. The search state and the
  circle move up into `StoreScreen`, outside `ScreenContent`, so the circle does not blink through
  a refresh's skeleton or an error. `StoreScreen`'s signature is unchanged. `StoreData` is private
  and takes the search as `search: String?`: null means closed, otherwise it is the query.

```kotlin
@Composable
fun StoreScreen(
    state: ScreenState<StoreContent>,
    bundled: Map<String, AppEntry>,
    snackbarHostState: SnackbarHostState,
    onRefresh: () -> Unit,
    onInstall: (appId: String) -> Unit,
    onErrorShown: () -> Unit,
    sheetOpen: Boolean = false,
    onOpenApp: (appId: String) -> Unit,
    onOpenDetails: (appId: String) -> Unit,
    popping: String? = null,
    onPopped: () -> Unit = {},
) {
    val data = state as? ScreenState.Data
    // The open detail sheet shows the error inline, so the screen's snackbar would only run out unseen.
    val message = data?.error.takeIf { !sheetOpen }
    // Saveable: a rotation must not drop the user out of a search. The query is the Screen's own
    // state, not the ViewModel's (spec §3).
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // Focus once, on opening: an item scrolled away and back must not pull the keyboard up again.
    var focusPending by remember { mutableStateOf(false) }
    // Drawn under the floating chrome (spec §2): the scaffold's padding is LocalChromeInsets.
    SuperinScaffold { padding ->
        Box(Modifier.fillMaxSize()) {
            // `modifier` reaches only Loading and Error; Data lays out its own list with contentPadding,
            // so the two paddings never stack.
            ScreenContent(state, onRetry = onRefresh, modifier = Modifier.fillMaxSize().padding(padding)) { content, _ ->
                StoreData(
                    content = content,
                    refreshing = state.isRefreshing,
                    bundled = bundled,
                    padding = padding,
                    search = query.takeIf { searching },
                    onQueryChange = { query = it },
                    focusPending = focusPending,
                    onFocused = { focusPending = false },
                    onRefresh = onRefresh,
                    onInstall = onInstall,
                    onOpenApp = onOpenApp,
                    onOpenDetails = onOpenDetails,
                    popping = popping,
                    onPopped = onPopped,
                )
            }
            // Spec §3: the floating search circle, level with the large title; "✕" closes and clears.
            FloatingCircleButton(
                icon = if (searching) SdkR.drawable.superin_ic_close else SdkR.drawable.superin_ic_search,
                contentDescription = stringResource(if (searching) R.string.store_search_close else R.string.store_search),
                onClick = {
                    if (searching) {
                        searching = false
                        query = ""
                    } else {
                        searching = true
                        focusPending = true
                    }
                },
                modifier = Modifier.align(Alignment.TopEnd).padding(top = padding.calculateTopPadding(), end = Spacing.md),
            )
        }
    }
    SuperinMessageSnackbar(
        message,
        snackbarHostState,
        onShown = onErrorShown,
        onRetry = onRefresh.takeIf { data?.reloadFailed == true },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StoreData(
    content: StoreContent,
    refreshing: Boolean,
    bundled: Map<String, AppEntry>,
    padding: PaddingValues,
    search: String?,
    onQueryChange: (String) -> Unit,
    focusPending: Boolean,
    onFocused: () -> Unit,
    onRefresh: () -> Unit,
    onInstall: (appId: String) -> Unit,
    onOpenApp: (appId: String) -> Unit,
    onOpenDetails: (appId: String) -> Unit,
    popping: String?,
    onPopped: () -> Unit,
) {
    // Saveable: a rotation must not silently drop the user back to "All".
    var segment by rememberSaveable { mutableIntStateOf(SEGMENT_ALL) }
    val searchFocus = remember { FocusRequester() }
    val query = search.orEmpty()
    val resources = LocalResources.current
    val segmentApps = if (segment == SEGMENT_INSTALLED) content.apps.filter { it.installed } else content.apps
    val visibleApps = if (query.isBlank()) {
        segmentApps
    } else {
        segmentApps.filter { app ->
            matchesQuery(
                query,
                appNameOf(app.id, bundled, app.name, resources),
                bundled[app.id]?.let { resources.getString(it.descriptionRes) },
            )
        }
    }
    // Neither under "Installed" nor above search results: both would feature an app the list excludes.
    val featured = featuredApp(content.apps, bundled).takeIf { segment == SEGMENT_ALL && search == null }
    val refreshState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
        state = refreshState,
        indicator = {
            // Under the top chrome, not under the status bar (spec §2).
            PullToRefreshDefaults.Indicator(
                state = refreshState,
                isRefreshing = refreshing,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = padding.calculateTopPadding()),
            )
        },
    ) {
        // Spec §2's IME rule: the list's bottom is max(chrome, keyboard), never their sum. The chrome
        // padding is consumed first, so imePadding adds only what the keyboard covers beyond it.
        LazyColumn(
            Modifier.fillMaxSize().consumeWindowInsets(padding).imePadding(),
            contentPadding = padding,
        ) {
            item(key = "title") { LargeTitle(stringResource(R.string.store_title)) }
            if (search != null) {
                item(key = "search") {
                    LaunchedEffect(focusPending) {
                        if (focusPending) {
                            searchFocus.requestFocus()
                            onFocused()
                        }
                    }
                    Column(Modifier.padding(horizontal = Spacing.screenMargin, vertical = Spacing.xs)) {
                        CapsuleSearchField(
                            query,
                            onQueryChange,
                            placeholder = stringResource(R.string.store_search),
                            modifier = Modifier.focusRequester(searchFocus),
                        )
                        if (query.isNotBlank() && visibleApps.isNotEmpty()) {
                            Text(
                                pluralStringResource(R.plurals.store_search_results, visibleApps.size, visibleApps.size),
                                Modifier
                                    .padding(start = Spacing.base, top = Spacing.xs)
                                    .semantics { liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.bodySmall,
                                color = SuperinTheme.colors.label2,
                            )
                        }
                    }
                }
            }
            item(key = "segments") {
                CapsuleSegmentedControl(
                    options = listOf(stringResource(R.string.store_filter_all), stringResource(R.string.store_filter_installed)),
                    selectedIndex = segment,
                    onSelect = { segment = it },
                    modifier = Modifier.padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm),
                )
            }
            featured?.let { app ->
                item(key = "featured") {
                    FeaturedCard(
                        app = app,
                        entry = bundled.getValue(app.id),
                        bundled = bundled,
                        busy = app.id in content.pending,
                        onOpenDetails = { onOpenDetails(app.id) },
                        onAction = { onInstall(app.id) },
                        modifier = Modifier.padding(vertical = Spacing.sm),
                    )
                }
            }
            if (segment == SEGMENT_ALL && search == null) {
                item(key = "all-apps") { StoreSectionTitle(stringResource(R.string.store_all_apps)) }
            }
            if (query.isNotBlank() && visibleApps.isEmpty()) {
                item(key = "no-match") {
                    SuperinEmpty(
                        stringResource(R.string.store_search_empty),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            itemsIndexed(visibleApps, key = { _, app -> app.id }) { index, app ->
                StoreAppRow(
                    app = app,
                    bundled = bundled,
                    index = index,
                    count = visibleApps.size,
                    busy = app.id in content.pending,
                    popKey = popping.takeIf { it == app.id },
                    onPopped = onPopped,
                    onOpenDetails = { onOpenDetails(app.id) },
                    onAction = { action -> if (action == StoreAction.Open) onOpenApp(app.id) else onInstall(app.id) },
                )
            }
        }
    }
}
```

  **The IME padding has no Robolectric test.** Robolectric shows no soft keyboard, and nothing
  delivers an IME inset to the `ComposeView`, so `WindowInsets.ime` stays 0 and the modifier is a
  no-op there. A test would pass with or without it. Task 10's emulator check covers it: with the
  keyboard up, the last search result must scroll fully above the keyboard.

  Imports: add `java.text.Normalizer`, `java.util.Locale`, `Box`, `Column`, `consumeWindowInsets`,
  `imePadding`, `LaunchedEffect`,
  `mutableStateOf`, `remember`, `FocusRequester`, `focusRequester`, `LocalResources`,
  `pluralStringResource`, `LiveRegionMode`, `liveRegion`, `semantics`, `MaterialTheme`, `Text`,
  `CapsuleSearchField`, `FloatingCircleButton`, `SuperinEmpty`, `appNameOf`, `SuperinTheme` and
  `com.superin.platform.sdk.R as SdkR`.

- [ ] **Step 4: Run.**

  Run: `:app:testDebugUnitTest --continue`

  Expected: PASS.

- [ ] **Step 5: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh ktlintFormat
git add app/src/main/kotlin/com/superin/app/store/StoreScreen.kt app/src/main/res/values/strings.xml app/src/main/res/values-vi/strings.xml app/src/test/kotlin/com/superin/app/store/StoreSearchTest.kt app/src/test/kotlin/com/superin/app/store/StoreScreenTest.kt
git diff --cached --stat
git commit -m "feat(store): search under the large title, accent-blind, with an announced count"
```

---

### Task 7: Sheets — the detail sheet in inset groups; both sheets on `SuperinSheet`

**Files:**
- Modify: `…/app/store/AppDetailSheet.kt` (`AppDetailSheet`, `AppDetailContent`)
- Modify: `…/app/chat/ChatAppsSheet.kt` (the sheet call only)
- Test: `app/src/test/kotlin/com/superin/app/store/AppDetailSheetTest.kt` (unchanged, the behaviour pin), `app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt`, `…/store/AppsScreenTest.kt`

**Interfaces:**
- Consumes: F1's `SuperinSheet`, `InsetGroup`, `InsetSeparator`; Task 1's `SectionHeader`, `SettingsRow`; Task 4's `StoreActionButton`.
- Produces: no signature changes. `AppDetailSheet`'s and `ChatAppsSheet`'s parameter lists stay as they are.

- [ ] **Step 1: Update the sibling-scoped lookups first.** Today these find the sheet's primary
  button by its sibling header. After the restyle the header and the button are no longer
  siblings, so scope them to the sheet window instead. That matcher works before and after the
  change:
  - `ShellNavigationTest` `` `installing from the detail sheet shows no banner behind its scrim` ``: `compose.onNode(hasText(string(R.string.action_install)) and hasAnySibling(abilities))` → `compose.onNode(hasText(string(R.string.action_install)) and hasAnyAncestor(isDialog()))`.
  - `AppsScreenTest` `` `Open in the detail sheet opens the app and the sheet goes` ``: `hasText(string(R.string.action_open)) and hasAnySibling(abilities)` → `hasText(string(R.string.action_open)) and hasAnyAncestor(isDialog())`. Update the comment "Scoped to the sheet by its sibling header" to "Scoped to the sheet's window".

  Add `androidx.compose.ui.test.isDialog` to both files' imports, and remove `hasAnySibling`
  where it becomes unused.

- [ ] **Step 2: Run the pin.**

  Run: `:app:testDebugUnitTest --tests "*AppDetailSheetTest*" --tests "*AppsScreenTest*" --tests "*ShellNavigationTest*" --tests "*StoreScreenTest*" --tests "*ChatScreenTest*"`

  Expected: PASS against the old sheets. These tests pin the behaviour the restyle must keep:
  the name, every ability, every prompt quoted, the data use, Install/Open, the busy button,
  the notification switch and its OS-denied state, and Uninstall's confirmation. If one fails
  here, the matcher edit is wrong. Fix it before restyling.

- [ ] **Step 3: Restyle.** Dispatch `kta-compose-developer`.

  `AppDetailSheet.kt`: in `AppDetailSheet`, change only the sheet call. Keep `sheetState`,
  `slideAway` and the leaving guard as they are:

```kotlin
    SuperinSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        AppDetailContent(
            // (arguments unchanged)
        )
    }
```

  Replace `AppDetailContent`'s body (its signature is unchanged):

```kotlin
private val HeroTileSize = 72.dp
private val CheckIconSize = 20.dp

/** Where an ability's text starts inside its card, so the separator under it starts there too. */
private val CheckRowTextIndent = Spacing.base + CheckIconSize + Spacing.md

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppDetailContent(
    // (parameters unchanged)
) {
    var confirmUninstall by rememberSaveable { mutableStateOf(false) }
    val c = SuperinTheme.colors
    // Full width: InsetGroup brings its own margin, and SectionHeader lines up with its rows' text.
    Column(Modifier.verticalScroll(rememberScrollState())) {
        // Spec §3: a 72 dp squircle, the name in Title 2, and the capsule action.
        Row(
            Modifier.padding(horizontal = Spacing.screenMargin),
            horizontalArrangement = Arrangement.spacedBy(Spacing.base),
            verticalAlignment = Alignment.Top,
        ) {
            PoppingAppTile(
                appIconOf(app.id, mapOf(app.id to entry), app.icon),
                entry.accent,
                HeroTileSize,
                popKey,
                onPopped = onPopped,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(entry.titleRes), style = MaterialTheme.typography.headlineMedium, color = c.label)
                    if (app.premium) PremiumPill()
                }
                Text(stringResource(entry.descriptionRes), style = MaterialTheme.typography.bodyMedium, color = c.label2)
                // This sheet only opens for an app the build bundles, so the rule never returns null here.
                storeAction(app, bundled = true)?.let {
                    StoreActionButton(it, busy, onAction, Modifier.padding(top = Spacing.xs))
                }
            }
        }

        // Inline, not a snackbar: this sheet is its own window, so the screen's snackbar would draw
        // under its scrim. No Retry: the button above is still there.
        error?.let { SuperinInlineError(it, Modifier.padding(horizontal = Spacing.screenMargin)) }

        SectionHeader(stringResource(R.string.store_detail_abilities))
        InsetGroup {
            entry.abilities.forEachIndexed { i, ability ->
                if (i > 0) InsetSeparator(startIndent = CheckRowTextIndent)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = Spacing.base, vertical = Spacing.md),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painterResource(SdkR.drawable.superin_ic_check),
                        contentDescription = null,
                        modifier = Modifier.size(CheckIconSize),
                        tint = c.tint,
                    )
                    Text(stringResource(ability), style = MaterialTheme.typography.bodyLarge, color = c.label)
                }
            }
        }

        SectionHeader(stringResource(R.string.store_detail_prompts))
        InsetGroup {
            // Tinted capsules: FilledTonalButton is the tint-soft capsule through the role mapping (spec §2).
            FlowRow(
                Modifier.padding(Spacing.md),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                entry.prompts.forEach { prompt ->
                    val text = stringResource(prompt.textRes)
                    FilledTonalButton(onClick = { onPrompt(text, prompt.sendNow) }, shape = PillShape) {
                        Text(stringResource(R.string.store_prompt_quoted, text))
                    }
                }
            }
        }

        SectionHeader(stringResource(R.string.store_detail_data))
        InsetGroup {
            entry.dataUse.forEachIndexed { i, line ->
                if (i > 0) InsetSeparator()
                Text(
                    stringResource(line),
                    Modifier.padding(horizontal = Spacing.base, vertical = Spacing.md),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.label2,
                )
            }
        }

        if (app.installed) {
            if (notificationsEnabled != null) {
                // Effective state: a pref of on still reads off while the OS notification
                // permission is denied, matching the My apps status. Turning it on from there
                // routes through onToggleNotifications, which asks for that permission.
                val on = notificationsEnabled && osNotificationsAllowed
                InsetGroup(Modifier.padding(top = Spacing.xl)) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(on, role = Role.Switch, onValueChange = onToggleNotifications)
                            .padding(horizontal = Spacing.base),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.apps_proactive_notifications), style = MaterialTheme.typography.bodyLarge, color = c.label)
                        Switch(checked = on, onCheckedChange = null)
                    }
                }
            }
            InsetGroup(Modifier.padding(top = Spacing.xl)) {
                SettingsRow(stringResource(R.string.action_uninstall), onClick = { confirmUninstall = true }, headlineColor = c.red)
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(Spacing.xl))
    }

    if (confirmUninstall) {
        UninstallConfirmDialog(
            appName = stringResource(entry.titleRes),
            onConfirm = {
                confirmUninstall = false
                onUninstall()
            },
            onDismiss = { confirmUninstall = false },
        )
    }
}
```

  Imports: add `FilledTonalButton`, `InsetGroup`, `InsetSeparator`, `SettingsRow`,
  `SuperinSheet`, `PillShape` and `fillMaxWidth` if missing. Remove `ModalBottomSheet`,
  `SuggestionChip`, `TextButton` and `ButtonDefaults` once they are unused. Keep the previews and
  `PreviewEntry` as they are.

  `ChatAppsSheet.kt`: replace the call

```kotlin
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
```

  with

```kotlin
    SuperinSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
```

  and swap the import `ModalBottomSheet` for `com.superin.platform.sdk.ui.SuperinSheet`. The
  content restyle (inset groups, flat cards) is F3's, so nothing else changes here.

- [ ] **Step 4: Run.**

  Run: `:app:testDebugUnitTest --continue`

  Expected: PASS, with `AppDetailSheetTest` unchanged.

- [ ] **Step 5: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh ktlintFormat
git add app/src/main/kotlin/com/superin/app/store/AppDetailSheet.kt app/src/main/kotlin/com/superin/app/chat/ChatAppsSheet.kt app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt app/src/test/kotlin/com/superin/app/store/AppsScreenTest.kt
git diff --cached --stat
git commit -m "feat(store): detail sheet in inset groups; both app sheets on SuperinSheet"
```

---

### Task 8: My apps — large title, "+" circle, flat tiles, under the bar

**Files:**
- Modify: `…/app/store/AppsScreen.kt` (`AppsScreen`, `AppsData`, `InstalledAppCard`, `AddMoreTile`; delete `AppsHeader`; add `MoreCircle`, `AppStatusLine`, `tileColumns`)
- Modify: `…/app/MainActivity.kt` (drop `clearOfTabBar()` from "apps")
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml` (delete `apps_count`)
- Test: `app/src/test/kotlin/com/superin/app/store/AppsScreenTest.kt`

**Interfaces:**
- Consumes: `SuperinScaffold`, `LargeTitle`, `FloatingCircleButton`, `RaisedCard`, `StatusPill`, `SuperinTheme.colors.activeDot`, the `superin_ic_more_horiz` and `superin_ic_notifications_off` drawables.
- Produces:
  - `internal fun tileColumns(width: Dp): Int`, which is ≥ 2 and counts as many 148 dp tiles as fit.
  - `AppsScreen`'s and `AppsRoute`'s signatures are unchanged in this task (Task 9 changes them).
  - The plurals `apps_count` is deleted.

- [ ] **Step 1: Update and write the failing tests in `AppsScreenTest.kt`.**

  Give `show` a chrome parameter (last, named) and wrap the content:

```kotlin
        chrome: WindowInsets = WindowInsets(0),
```

```kotlin
        compose.setContent {
            SuperinTheme {
                CompositionLocalProvider(LocalChromeInsets provides chrome) {
                    Box {
                        AppsRoute( /* arguments unchanged */ )
                        SnackbarHost(snackbarHost, Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }
```

  Replace `` `the header names the screen and counts the apps` `` with:

```kotlin
    @Test
    fun `the large title names the screen, with no count`() {
        show(viewModel())

        compose.onNode(hasText(string(R.string.apps_title)) and isHeading()).assertIsDisplayed()
    }
```

  Add:

```kotlin
    @Test
    fun `the plus circle opens the Store`() {
        show(viewModel())

        compose.onNodeWithContentDescription(string(R.string.apps_action_browse_store)).performClick()

        assertEquals(1, browseCount)
    }

    @Test
    fun `the large title starts below the top chrome`() {
        show(viewModel(), chrome = WindowInsets(top = 40.dp))

        val title = compose.onNode(hasText(string(R.string.apps_title)) and isHeading()).getUnclippedBoundsInRoot()
        assertTrue("title starts at ${title.top}", title.top >= 40.dp)
    }

    @Test
    fun `the last tile scrolls clear of the bottom chrome`() {
        val apps = (1..12).joinToString(",", "[", "]") {
            """{"id":"a$it","name":"App $it","icon":"x","premium":false,"installed":true,"entitled":true}"""
        }
        val vm = storeViewModel(platformHttp(dispatcher) { respond(apps, HttpStatusCode.OK, JSON_HEADERS) })
        show(vm, prefsBody = """{"prefs":[]}""", chrome = WindowInsets(bottom = 80.dp))
        val list = compose.onNode(hasScrollAction())

        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val last = list.onChildren().onLast().getUnclippedBoundsInRoot()
        val chromeTop = compose.onRoot().getUnclippedBoundsInRoot().bottom - 80.dp
        assertTrue("last tile ends at ${last.bottom}, chrome starts at $chromeTop", last.bottom <= chromeTop)
    }

    @Test
    fun `two tile columns on any phone, more when wide`() {
        assertEquals(2, tileColumns(320.dp))
        assertEquals(2, tileColumns(411.dp))
        assertEquals(3, tileColumns(600.dp))
        assertEquals(5, tileColumns(840.dp))
    }
```

  Add the imports `androidx.compose.foundation.layout.WindowInsets`,
  `androidx.compose.runtime.CompositionLocalProvider`, `androidx.compose.ui.test.isHeading`,
  `androidx.compose.ui.test.onChildren`, `androidx.compose.ui.test.onLast`,
  `androidx.compose.ui.test.onRoot` and `com.superin.platform.sdk.ui.LocalChromeInsets`, plus any
  of `hasScrollAction`, `performSemanticsAction`, `SemanticsActions`, `getUnclippedBoundsInRoot`
  and `dp` not already there.

  These existing tests stay as written and must pass on the new tiles:
  `` `two cards share a row on a 360dp phone` ``, `` `each card shows the status it is in` ``,
  `` `the options button is a 48dp touch target` ``, `` `at 360dp every Vietnamese status pill is whole on one line` ``,
  `` `a name too long for its card wraps and leaves the status pill whole below it` ``, and the
  menu, Add more, busy and TalkBack-label tests.

- [ ] **Step 2: Run them and watch them fail.**

  Run: `:app:testDebugUnitTest --tests "*AppsScreenTest*"`

  Expected: compile FAIL (`tileColumns` unresolved). With that test commented out, the
  title-heading, plus-circle and chrome tests FAIL.

- [ ] **Step 3: Implement.** Dispatch `kta-compose-developer`.

  Strings: delete the `apps_count` plurals from both `values/` and `values-vi/`.

  `AppsScreen.kt`. Replace the body of `AppsScreen` (its signature is unchanged):

```kotlin
    val data = state as? ScreenState.Data
    // The open detail sheet shows the error inline, so the screen's snackbar would only run out unseen.
    val message = data?.error.takeIf { !sheetOpen }
    // Drawn under the floating chrome (spec §2): the scaffold's padding is LocalChromeInsets.
    SuperinScaffold { padding ->
        Box(Modifier.fillMaxSize()) {
            // `modifier` reaches only Loading and Error; Data lays out its own list with contentPadding,
            // so the two paddings never stack.
            ScreenContent(state, onRetry = onRefresh, modifier = Modifier.fillMaxSize().padding(padding)) { content, _ ->
                AppsData(
                    content = content,
                    refreshing = state.isRefreshing,
                    bundled = bundled,
                    notificationPrefs = notificationPrefs,
                    osNotificationsAllowed = osNotificationsAllowed,
                    padding = padding,
                    onRefresh = onRefresh,
                    onUninstall = onUninstall,
                    onToggleNotifications = onToggleNotifications,
                    onOpenApp = onOpenApp,
                    onBrowseStore = onBrowseStore,
                    onUpgrade = onUpgrade,
                    onDetails = onDetails,
                    recentActivity = recentActivity,
                    onSeeAllActivity = onSeeAllActivity,
                    onActivityRow = onActivityRow,
                )
            }
            // Spec §3: the floating "+", level with the large title, opens the Store. Outside
            // ScreenContent, so it does not blink through a refresh's skeleton or an error.
            FloatingCircleButton(
                SdkR.drawable.superin_ic_add,
                contentDescription = stringResource(R.string.apps_action_browse_store),
                onClick = onBrowseStore,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = padding.calculateTopPadding(), end = Spacing.md),
            )
        }
    }
    SuperinMessageSnackbar(
        message,
        snackbarHostState,
        onShown = onErrorShown,
        onRetry = onRefresh.takeIf { data?.reloadFailed == true },
    )
```

  Replace `AppsData`:

```kotlin
private val TileMinWidth = 148.dp
private val TileMinHeight = 148.dp
private const val ADD_MORE_KEY = "add-more"

/** As many 148 dp tiles as fit across, never fewer than two: two on every phone (spec §3). */
internal fun tileColumns(width: Dp): Int =
    maxOf(2, ((width - Spacing.screenMargin * 2 + Spacing.md) / (TileMinWidth + Spacing.md)).toInt())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppsData(
    content: StoreContent,
    refreshing: Boolean,
    bundled: Map<String, AppEntry>,
    notificationPrefs: Map<String, Boolean>,
    osNotificationsAllowed: Boolean,
    padding: PaddingValues,
    onRefresh: () -> Unit,
    onUninstall: (appId: String) -> Unit,
    onToggleNotifications: (appId: String, enabled: Boolean) -> Unit,
    onOpenApp: (appId: String) -> Unit,
    onBrowseStore: () -> Unit,
    onUpgrade: (appId: String) -> Unit,
    onDetails: (appId: String) -> Unit,
    recentActivity: List<ActivityOut>,
    onSeeAllActivity: () -> Unit,
    onActivityRow: (ActivityOut) -> Unit,
) {
    // Every installed app, locked ones included -- this tab owns Uninstall, and an app
    // that disappears from it the day a subscription lapses is an app nothing can remove.
    val installed = content.installed()
    val refreshState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
        state = refreshState,
        indicator = {
            // Under the top chrome, not under the status bar (spec §2).
            PullToRefreshDefaults.Indicator(
                state = refreshState,
                isRefreshing = refreshing,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = padding.calculateTopPadding()),
            )
        },
    ) {
        if (installed.isEmpty()) {
            // PullToRefreshBox only ever sees nested-scroll events, so a non-scrollable empty state
            // swallows the gesture and the pull does nothing, silently. An empty tab is exactly where
            // a user pulls to check whether an install landed.
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding)) {
                LargeTitle(stringResource(R.string.apps_title))
                IllustratedState(
                    pose = MascotPose.Present,
                    title = stringResource(R.string.apps_empty_title),
                    body = stringResource(R.string.apps_empty_body),
                    action = {
                        Button(onClick = onBrowseStore) { Text(stringResource(R.string.apps_action_browse_store)) }
                    },
                )
            }
        } else {
            // One LazyColumn, not a grid: the large title and inset rows assume a full-width parent,
            // which a grid's contentPadding would double (plan deviation).
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val columns = tileColumns(maxWidth)
                // The Add more tile rides as the last cell; null marks it.
                val cells: List<StoreAppOut?> = installed + null
                LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                    item(key = "title") { LargeTitle(stringResource(R.string.apps_title)) }
                    if (recentActivity.isNotEmpty()) {
                        item(key = "activity") {
                            Box(Modifier.padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm)) {
                                RecentActivityCard(recentActivity, bundled, content.apps, onRow = onActivityRow, onSeeAll = onSeeAllActivity)
                            }
                        }
                    }
                    items(cells.chunked(columns), key = { row -> row.first()?.id ?: ADD_MORE_KEY }) { row ->
                        Row(
                            Modifier
                                .padding(horizontal = Spacing.screenMargin)
                                .padding(bottom = Spacing.md)
                                .height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                        ) {
                            row.forEach { app ->
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    if (app == null) {
                                        AddMoreTile(onClick = onBrowseStore)
                                    } else {
                                        // Ask routeForApp rather than testing the map directly: the bundled
                                        // precondition stays named in exactly one place.
                                        val route = routeForApp(app.id, bundled.keys)
                                        val notificationsEnabled = notificationPrefs[app.id]
                                        InstalledAppCard(
                                            app = app,
                                            bundled = bundled,
                                            status = appStatus(app, notificationsEnabled, osNotificationsAllowed),
                                            busy = app.id in content.pending,
                                            notificationsEnabled = notificationsEnabled,
                                            osNotificationsAllowed = osNotificationsAllowed,
                                            // Two reasons a card cannot open: no destination in this build
                                            // (inert, says to update) and no entitlement (the tap offers the
                                            // upgrade). The server is the authority on the second.
                                            onClick = when {
                                                route == null -> null
                                                app.entitled == true -> ({ onOpenApp(app.id) })
                                                else -> ({ onUpgrade(app.id) })
                                            },
                                            onDetails = { onDetails(app.id) },
                                            onToggleNotifications = { enabled -> onToggleNotifications(app.id, enabled) },
                                            onUninstall = { onUninstall(app.id) },
                                        )
                                    }
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}
```

  In `InstalledAppCard` (its signature is unchanged), replace the `content` lambda and the two
  `RaisedCard` calls. Keep the menu state, the `confirmUninstall` dialog and the `clickLabel`
  logic:

```kotlin
    val name = appNameOf(app.id, bundled, app.name)
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                AppTile(appIconOf(app.id, bundled, app.icon), accentOf(app.id, bundled), TileIconSize)
                Spacer(Modifier.weight(1f))
                Box {
                    MoreCircle(stringResource(R.string.cd_app_options, name), onClick = { menuOpen = true })
                    AppMenu(
                        expanded = menuOpen,
                        canShowDetails = app.id in bundled,
                        notificationsEnabled = notificationsEnabled,
                        osNotificationsAllowed = osNotificationsAllowed,
                        onDismiss = { menuOpen = false },
                        onDetails = onDetails,
                        onToggleNotifications = onToggleNotifications,
                        onUninstall = { confirmUninstall = true },
                    )
                }
            }
            Text(
                name,
                Modifier.padding(top = Spacing.sm),
                style = MaterialTheme.typography.titleMedium,
                color = SuperinTheme.colors.label,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (app.id in bundled) {
                AppStatusLine(status)
            } else {
                Text(
                    stringResource(R.string.store_needs_update),
                    style = MaterialTheme.typography.bodySmall,
                    color = SuperinTheme.colors.label2,
                )
            }
        }
    }
    val tile = Modifier.fillMaxSize().heightIn(min = TileMinHeight)
    if (onClick != null) {
        // The tap opens the app, or the paywall when locked; say which, for TalkBack.
        val clickLabel = stringResource(storeAction(app, bundled = true)?.labelRes ?: R.string.action_open)
        RaisedCard(
            onClick = onClick,
            enabled = !busy,
            // Busy, the card is disabled and must not advertise a click either.
            modifier = tile.then(
                if (busy) Modifier else Modifier.semantics { semanticsOnClick(label = clickLabel, action = null) },
            ),
            content = { content() },
        )
    } else {
        RaisedCard(tile, content = { content() })
    }
```

  Add below it:

```kotlin
private val TileIconSize = 48.dp
private val MoreCircleSize = 30.dp
private val MoreGlyphSize = 18.dp
private val StatusDotSize = 8.dp
private val StatusIconSize = 14.dp
private val AddCircleSize = 40.dp

/** The tile's 30 dp gray "…" circle (spec §3) in a 48 dp touch target, as FloatingCircle is built. */
@Composable
private fun MoreCircle(contentDescription: String, onClick: () -> Unit) {
    val c = SuperinTheme.colors
    Box(
        Modifier
            .semantics { this.contentDescription = contentDescription }
            .clickable(
                interactionSource = null,
                indication = ripple(bounded = false, radius = MoreCircleSize / 2),
                role = Role.Button,
                onClick = onClick,
            )
            .minimumInteractiveComponentSize(),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(MoreCircleSize).background(c.grayFill, CircleShape), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(SdkR.drawable.superin_ic_more_horiz),
                contentDescription = null,
                modifier = Modifier.size(MoreGlyphSize),
                tint = c.label2,
            )
        }
    }
}

/**
 * The tile's one honest status (spec §3): a green dot and "Active", a muted bell and "Notifications
 * off", or the Attention pill when Premium ended -- the one the user can fix. The word carries the
 * meaning; the dot and bell only echo it.
 */
@Composable
private fun AppStatusLine(status: AppStatus) {
    val c = SuperinTheme.colors
    if (status == AppStatus.PremiumEnded) {
        StatusPill(stringResource(R.string.apps_status_premium_ended), StatusTone.Attention)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        if (status == AppStatus.Active) {
            Box(Modifier.size(StatusDotSize).background(c.activeDot, CircleShape))
        } else {
            Icon(
                painterResource(SdkR.drawable.superin_ic_notifications_off),
                contentDescription = null,
                modifier = Modifier.size(StatusIconSize),
                tint = c.label2,
            )
        }
        Text(
            stringResource(
                if (status == AppStatus.Active) R.string.apps_status_active else R.string.apps_status_notifications_off,
            ),
            style = MaterialTheme.typography.labelMedium,
            color = c.label2,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
```

  If `` `at 360dp every Vietnamese status pill is whole on one line` `` fails on "Đã tắt thông
  báo", shrink `StatusIconSize` to 12 dp and the gap to `Spacing.xs / 2`. Do not shrink the
  text below `labelMedium`, and do not drop the test.

  Replace `AddMoreTile`'s content and colours. Keep the dashed `drawBehind` exactly as it is,
  except that its colour comes from `SuperinTheme.colors.outline`:

```kotlin
@Composable
private fun AddMoreTile(onClick: () -> Unit) {
    val label = stringResource(R.string.apps_add_more)
    val c = SuperinTheme.colors
    val shape = MaterialTheme.shapes.large
    Column(
        Modifier
            .fillMaxSize()
            .heightIn(min = TileMinHeight)
            .clip(shape)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .drawBehind {
                // The stroke is centred on the path, so inset by half of it or clip(shape) cuts it in two.
                val stroke = 1.5.dp.toPx()
                val radius = CornerRadius(shape.topStart.toPx(size, this) - stroke / 2)
                drawRoundRect(
                    color = c.outline,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = radius,
                    style = Stroke(
                        width = stroke,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                    ),
                )
            }
            .padding(Spacing.base),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(AddCircleSize).background(c.tintSoft, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(SdkR.drawable.superin_ic_add), contentDescription = null, tint = c.tint)
        }
        Text(label, style = MaterialTheme.typography.titleMedium, color = c.tint)
    }
}
```

  Delete `AppsHeader` and the import `pluralStringResource`. Delete the
  `// 148dp is two columns…` grid comment with the grid.

  Imports: add `BoxWithConstraints`, `IntrinsicSize`, `Spacer`, `fillMaxHeight`, `height`, `size`,
  `background`, `CircleShape`, `PullToRefreshDefaults`, `rememberPullToRefreshState`,
  `minimumInteractiveComponentSize`, `ripple`, `contentDescription`, `Dp`, `LargeTitle`,
  `FloatingCircleButton`, `SuperinScaffold` and `com.superin.platform.sdk.R as SdkR`. Remove the
  `LazyVerticalGrid`, `GridCells`, `GridItemSpan`, grid `items`, `IconButton` and `heading`
  imports once unused. Replace every `com.superin.platform.sdk.R.drawable.…` in the file with
  `SdkR.drawable.…`.

  `MainActivity.kt`: in `composable("apps")`, unwrap `AppsRoute` from its
  `Box(Modifier.fillMaxSize().clearOfTabBar())`.

- [ ] **Step 4: Run.**

  Run: `:app:testDebugUnitTest --continue`

  Expected: PASS, including every `ShellNavigationTest` case that opens Todo from My apps.

- [ ] **Step 5: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh ktlintFormat
git add app/src/main/kotlin/com/superin/app/store/AppsScreen.kt app/src/main/kotlin/com/superin/app/MainActivity.kt app/src/main/res/values/strings.xml app/src/main/res/values-vi/strings.xml app/src/test/kotlin/com/superin/app/store/AppsScreenTest.kt
git diff --cached --stat
git commit -m "feat(apps): large title, plus circle and flat tiles under the floating bar"
```

---

### Task 9: My apps — the Recent activity row and Suggested

**Files:**
- Modify: `…/app/store/AppsScreen.kt` (`AppsRoute`, `AppsScreen`, `AppsData`; replace `RecentActivityCard` with `RecentActivityRow`; the previews)
- Modify: `…/app/MainActivity.kt` (the `AppsRoute` call)
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml` (add `apps_suggested`, delete `apps_see_all_activity`)
- Modify: `app/src/androidTest/kotlin/com/superin/app/store/RefreshGestureTest.kt` (the `AppsRoute` call)
- Test: `app/src/test/kotlin/com/superin/app/store/AppsScreenTest.kt`, `app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt`

**Interfaces:**
- Consumes: Task 4's `StoreAppRow`, `StoreSectionTitle`; `insetGroupItem`; `com.superin.app.chat.AppTile(appId, bundled, apps, size)` and `com.superin.app.chat.doneStepText(tool, bundled, apps)` (both `internal`).
- Produces:
  - `AppsRoute(vm, notifications, activity, bundled, snackbarHostState, onOpenApp, onBrowseStore, onPrompt, onToggleNotifications, onOpenActivity, onSheetShown = {})`. The `onOpenActivityTarget` parameter is deleted.
  - In `AppsScreen`, `recentActivity: List<ActivityOut>`, `onSeeAllActivity` and `onActivityRow` become `latestActivity: ActivityOut?`, `onOpenActivity: () -> Unit` and the new `onInstall: (appId: String) -> Unit`.
  - The string `apps_suggested`.

- [ ] **Step 1: Update and write the failing tests.**

  `AppsScreenTest.kt`. In `show`, drop `onOpenActivityTarget = { activityTargets += it },`.
  Delete the field `activityTargets` and the imports `ActivityTarget` and `activityTarget`. Delete
  these tests: `` `the strip shows the three newest rows and a way to see all` ``,
  `` `the strip title is a heading for TalkBack` ``, `` `See all activity opens the timeline` `` and
  `` `a strip row routes by activityTarget` ``. Keep `` `pulling the grid refreshes the activity too` ``,
  `` `the empty state never shows the strip` ``, `` `no activity means no strip` ``,
  `` `a failing activity feed shows no strip and no error` `` and `` `entering My apps loads the activity` ``.
  They assert `apps_recent_activity` by its text, which the row keeps. Add:

```kotlin
    @Test
    fun `the Recent activity row shows the newest event only, and opens Activity`() {
        show(viewModel(), activity = activityViewModel(activityPage(fourRows)))

        compose.onNodeWithText("Task 1", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Task 2", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.apps_recent_activity)).performClick()

        assertEquals(1, seeAllCount)
    }

    @Test
    fun `the Recent activity row sits above the tiles`() {
        show(viewModel(), activity = activityViewModel(activityPage(fourRows)))

        val row = compose.onNodeWithText(string(R.string.apps_recent_activity)).getUnclippedBoundsInRoot()
        val tile = compose.onNodeWithText("Todo", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(row.bottom <= tile.top)
    }

    // Todo installed, Notes offered: what Suggested is for.
    private fun suggestingViewModel(): StoreViewModel {
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":true,"entitled":true},
             {"id":"notes","name":"Notes","icon":"y","premium":false,"installed":false}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) posted = request.url.encodedPath
            respond(apps, HttpStatusCode.OK, JSON_HEADERS)
        }
        return storeViewModel(http)
    }

    private val bothBundled = mapOf("todo" to TestAppEntry("todo"), "notes" to TestAppEntry("notes"))

    @Test
    @Config(qualifiers = "w400dp-h900dp") // tall enough that the list composes the Suggested group
    fun `an app not yet installed is suggested, and its Install installs it`() {
        show(suggestingViewModel(), bundled = bothBundled)

        compose.onNode(hasText(string(R.string.apps_suggested)) and isHeading()).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.action_install)).performClick()
        compose.waitForIdle()

        assertEquals("/v1/store/apps/notes/install", posted)
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun `a suggested row opens its detail sheet`() {
        show(suggestingViewModel(), bundled = bothBundled)

        compose.onNode(hasText(string(R.string.test_app_notes)) and hasClickAction()).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.store_detail_abilities)).assertIsDisplayed()
    }

    @Test
    fun `nothing to suggest shows no Suggested group`() {
        show(viewModel()) // both installed

        compose.onNodeWithText(string(R.string.apps_suggested)).assertDoesNotExist()
    }
```

  `ShellNavigationTest.kt`: in `openActivityFromMyApps`, replace
  `tap(R.string.apps_see_all_activity)` with `tap(R.string.apps_recent_activity)`, and rename
  its KDoc "the strip's real button" to "the Recent activity row".

  `RefreshGestureTest.kt`: in `swiping_down_the_empty_Apps_tab_reloads_it`, delete the line
  `onOpenActivityTarget = {},`.

- [ ] **Step 2: Run them and watch them fail.**

  Run: `:app:testDebugUnitTest --tests "*AppsScreenTest*" --tests "*ShellNavigationTest*"`

  Expected: compile FAIL. `AppsRoute` still requires `onOpenActivityTarget`, and `apps_suggested`
  is unresolved.

- [ ] **Step 3: Implement.** Dispatch `kta-compose-developer`.

  Strings. `values/strings.xml`: delete `apps_see_all_activity` and add
  `<string name="apps_suggested">Suggested</string>`. `values-vi/strings.xml`: delete
  `apps_see_all_activity` and add `<string name="apps_suggested">Gợi ý</string>`.

  `AppsRoute`: drop the `onOpenActivityTarget` parameter, the `entitledAppIds` collection, and
  `RECENT_ACTIVITY_ROWS`. Replace the `recent` line with:

```kotlin
    // Fresh on every entry (R5-5). Optional (R5-6): only Data with a row shows it, so a failed or
    // empty feed leaves the tab exactly as it was.
    val latestActivity = (activityState as? ScreenState.Data)?.value?.items?.firstOrNull()
```

  In the `AppsScreen(...)` call, replace `recentActivity = recent, onSeeAllActivity = onOpenActivity, onActivityRow = { … },`
  with `latestActivity = latestActivity, onOpenActivity = onOpenActivity, onInstall = vm::install,`.

  `AppsScreen` and `AppsData`: change the parameters as the Interfaces block says, and thread
  `latestActivity`, `onOpenActivity` and `onInstall` through. In `AppsData`'s `LazyColumn`, replace
  the `"activity"` item with the row below. Add the Suggested group after the tile rows' `items(…)`:

```kotlin
                    latestActivity?.let { latest ->
                        item(key = "activity") {
                            RecentActivityRow(latest, bundled, content.apps, onOpenActivity, Modifier.padding(bottom = Spacing.md))
                        }
                    }
```

```kotlin
                    // Spec §3: apps not yet installed, with install capsules; hidden when none.
                    val suggested = content.apps.filter { !it.installed && it.id in bundled }
                    if (suggested.isNotEmpty()) {
                        item(key = "suggested") { StoreSectionTitle(stringResource(R.string.apps_suggested)) }
                        itemsIndexed(suggested, key = { _, app -> "suggested-${app.id}" }) { index, app ->
                            StoreAppRow(
                                app = app,
                                bundled = bundled,
                                index = index,
                                count = suggested.size,
                                busy = app.id in content.pending,
                                onOpenDetails = { onDetails(app.id) },
                                onAction = { onInstall(app.id) },
                            )
                        }
                    }
```

  Replace `RecentActivityCard` with:

```kotlin
private val ActivityTileSize = 32.dp

/**
 * The Recent activity inset row above the tiles (spec §3): the newest event -- its card's title, or
 * what was done when it left no card -- and a "›". The whole row is one button, and it opens
 * Activity; each event's own target is a tap away there.
 */
@Composable
private fun RecentActivityRow(
    latest: ActivityOut,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    onOpenActivity: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = SuperinTheme.colors
    Row(
        modifier
            .insetGroupItem(0, 1)
            .clickable(role = Role.Button, onClick = onOpenActivity)
            .padding(horizontal = Spacing.base, vertical = Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppTile(latest.appId, bundled, apps, ActivityTileSize)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.apps_recent_activity), style = MaterialTheme.typography.labelMedium, color = c.label2)
            Text(
                latest.card?.title ?: doneStepText(latest.tool, bundled, apps),
                style = MaterialTheme.typography.titleMedium,
                color = c.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(painterResource(SdkR.drawable.superin_ic_chevron_right), contentDescription = null, tint = c.label2)
    }
}
```

  Import `com.superin.app.chat.AppTile` and `com.superin.app.chat.doneStepText`. The SDK
  `AppTile(icon, accent, size)` import stays for the tiles, and Kotlin resolves both by
  signature. Also import `itemsIndexed` and `insetGroupItem`. Remove `ActivityRow`,
  `ActivityTarget`, `activityTarget` and `TextButton` once they are unused.

  Previews: change `AppsScreenPreview`'s `recentActivity: List<ActivityOut> = emptyList()` to
  `latestActivity: ActivityOut? = null`, pass `latestActivity = latestActivity`,
  `onOpenActivity = {}` and `onInstall = {}`, and have the light/dark previews pass
  `PREVIEW_ACTIVITY.first()`. Add an uninstalled app to `PREVIEW_INSTALLED_APPS`'s preview map so
  Suggested shows:
  `StoreAppOut(id = "habits", name = "Habits", icon = "", premium = false, installed = false)`.
  `bundled = apps.associate { it.id to PreviewEntry }` already bundles it.

  `MainActivity.kt`: in the `AppsRoute(...)` call, delete `onOpenActivityTarget = openActivityTarget,`.

- [ ] **Step 4: Run, including the instrumented test compile.**

  Run: `:app:testDebugUnitTest :app:assembleDebugAndroidTest --continue`

  Expected: PASS and BUILD SUCCESSFUL.

- [ ] **Step 5: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh ktlintFormat
git add app/src/main/kotlin/com/superin/app/store/AppsScreen.kt app/src/main/kotlin/com/superin/app/MainActivity.kt app/src/main/res/values/strings.xml app/src/main/res/values-vi/strings.xml app/src/androidTest/kotlin/com/superin/app/store/RefreshGestureTest.kt app/src/test/kotlin/com/superin/app/store/AppsScreenTest.kt app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt
git diff --cached --stat
git commit -m "feat(apps): Recent activity row above the tiles, Suggested apps below"
```

---

### Task 10: Phase gate, device check, review, merge

**Files:** none new. Screenshots go to `C:/dev/superin/.superpowers/screens/flat-frosted/f2/`,
the main checkout's ignored `.superpowers/`.

- [ ] **Step 1: Run the full gate set in the worktree with the emulator closed.** The memory
  note `superin-local-gate-env` covers RAM. Use a private Mongo for pytest:

```bash
docker run -d --rm --name superin-flat-mongo -p 27023:27017 mongo:7
cd /c/dev/superin-flat
SUPERIN_MONGODB_URI=mongodb://localhost:27023 uv run pytest -q
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
bash /c/dev/gradle-locked.sh ktlintCheck :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest :apps-expenses-ui:testDebugUnitTest :apps-habits-ui:testDebugUnitTest :apps-journal-ui:testDebugUnitTest :apps-shopping-ui:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:assembleDebugAndroidTest --continue
docker stop superin-flat-mongo
```

  Expected: everything green. `assembleRelease` signs with the keystore already copied into the
  worktree. Then run `bash /c/dev/gradle-locked.sh :platform-sdk:recordRoborazziDebug` and keep the
  `CapsuleSearchField` and `SectionHeader` PNGs as review material. Do not commit them.

- [ ] **Step 2: Check on the device.** Boot the emulator and install the debug build the way
  F1 Task 9 did. The memory note `superin-on-device-app-testing` covers `adb reverse` and the
  clipboard-paste workaround for Telex. Then run `:app:connectedDebugAndroidTest` once against
  the booted device. Capture these screens, each in light and in dark, and save them as
  `f2-<screen>-<light|dark>.png`:
  - Store at rest (large title level with the search circle, Featured, All apps);
  - Store with search open and a query typed, with the IME up: the last result scrolls fully
    above the keyboard, which is the IME padding Robolectric cannot test;
  - Store's "Installed" segment;
  - the detail sheet, for an installed app and an uninstalled one;
  - My apps (Recent activity row, tiles, Add more, Suggested);
  - Chat (the composer above the bar, then with the keyboard up: the bar stays behind it);
  - one plugin route, Todo (its bottom content above the bar);
  - Profile scrolled to the bottom.

  Switch the app language to VI and capture Store, My apps and the tab bar again
  (`f2-<screen>-<light|dark>-vi.png`). Check these points:
  - No large title sits under the status bar.
  - Pull-to-refresh's indicator appears under the title row, not under the status bar.
  - Every tab label is whole, "App của tôi" included.
  - Nothing is hidden behind the bar.
  - The snackbar (install a free app from the Store) rises above the bar.

  List the screenshot paths in the phase report.

- [ ] **Step 3: Review.** Dispatch the final reviewer (`kta-code-review`) over
  `git diff master...HEAD`, with the spec and this plan. Fix every Critical and Important
  finding, re-run the gates they touch, and commit the fixes as `fix(f2): …`.

- [ ] **Step 4: Merge and push** (spec decision 2):

```bash
cd /c/dev/superin
git merge --no-ff feat/flat-frosted -m "Merge branch 'feat/flat-frosted': F2 shell, Store and My apps"
git push origin master
cd /c/dev/superin-flat && git merge --ff-only master
```

  The push changes no server path, so deploy-server does not run. Confirm with
  `gh run list --limit 3`. Do not tag: the one release, `v0.4.0`, comes after F5.

---

## Self-review

**Spec coverage (F2 row, §2 shell, §3 Store, §3 My apps):**
- `CapsuleTabBar`: floating, 16 dp inset, 62 dp, tintSoft pill, `fill1` glyph and tint label (Task 2). It sits above the navigation bar inset, and tab semantics, `openTab` and the lit launching tab are unchanged (Task 3).
- `LocalChromeInsets` from the shell (Task 3). The interim bottom padding on Chat, Profile, Activity, Billing and plugins (Task 3), removed from Store (Task 4) and My apps (Task 8).
- Rail deletion; the bar centred and capped at 420 dp at ≥ 600 dp; the 840 and 720 dp caps kept (Task 3).
- `PullToRefreshBox` offsets its indicator by the top chrome on Store (Task 4) and My apps (Task 8).
- Store: `LargeTitle` with no subtitle (Task 4); the search circle → field directly under the title, "✕" clearing, local `rememberSaveable`, name + description, case- and diacritic-blind, the announced count, `store_search_empty` (Task 6); `CapsuleSegmentedControl` with no counts (Task 4); Featured with its eyebrow, Title 2 name, description, quoted first prompt, white capsule, 78 dp white squircle with the Iris glyph, and hidden when none is left (Task 5); "All apps" as an inset group with a 52 dp squircle, Headline + Premium badge, two-line Footnote, gray capsule, no prompts in the row, and the pop animation kept (Task 4); the detail sheet with a 72 dp squircle, Title 2, the capsule, and inset groups for check-row abilities, tinted-capsule prompts, data use, the notifications switch and a red Uninstall (Task 7); the status-bar overlap fixed (Tasks 3–4).
- My apps: `LargeTitle` with no count, and the "+" circle → Store (Task 8); the Recent activity row above the grid, hidden when empty, "›" → Activity (Task 9); 2 columns on a phone and adaptive when wide, flat ~148 dp tiles, a 48 dp squircle, a 30 dp "…" circle with a 48 dp target opening the existing menu, Active / Notifications off status, the dashed Add more tile in `outline` (Task 8); Suggested with install capsules, hidden when empty (Task 9); the `IllustratedState` empty state kept (Task 8).
- Carries 1–3: Tasks 3/4/8, Task 1 and Task 7.
- Review fixes (Fable): the tab bar's tag and group sit on its outer bounds; the plugin-cover test measures the scroll node; Task 4's prompt test uses a fixture that stays green through Task 5; Store's list honours the IME union rule, and Search hides the keyboard; the `LocalChromeInsets` KDoc matches Deviation 1; both screens' circles sit outside `ScreenContent`; the lit tab has an opaque base and a contrast pin.
- Out of F2 by the spec: the Chat pill, composer and Chat-owned sheet content (F3); plugin route chrome and the 62 dp plugin top inset (F4); Profile's inset groups and trailing values (F5).

**Placeholder scan:** the only elisions are "(arguments unchanged)" and "(parameters unchanged)" in Task 7, where the surrounding text says what must stay verbatim, and the existing billing block comment in Task 3, which is kept as it is. No step says "add tests" without code.

**Type consistency:** `ShellTab`/`TABS`/`TAB_BAR_TAG`/`TabBarMaxWidth`/`TabBarClearance` (Task 2) are used by Task 3 and the tests. `clearOfTabBar()` (Task 3) is removed per route in Tasks 4 and 8. `StoreActionButton(action, busy, onAction, modifier, colors)` and `grayCapsuleColors()` (Task 4) are used by `StoreAppRow` (Task 4), `FeaturedCard` (Task 5) and the sheet (Task 7). `StoreAppRow(app, bundled, index, count, busy, onOpenDetails, onAction, modifier, popKey, onPopped)` is used by Tasks 4, 6 and 9. `featuredApp`/`FeaturedCard`/`STORE_FEATURED_TAG`/`FEATURED_CHIP_ALPHA` (Task 5) are used by Task 6 and the tests. `matchesQuery`/`foldForSearch` (Task 6). `tileColumns(Dp)` (Task 8). The `AppsRoute`/`AppsScreen` parameter changes (Task 9) are applied to `MainActivity`, `AppsScreenTest` and `RefreshGestureTest` in the same task.
