# F5 Rest + Audit Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Finish the flat-frosted redesign. Profile, Activity, the paywall, sign-in, the intro and the first-apps picker move into the flat-frosted language. Dialogs and snackbars are pinned to the spec. Every F4 carry is closed. A final WCAG and motion audit runs. Roborazzi goldens recorded on Linux CI are committed and verified in CI. Then the branch merges, and the owner is asked about `v0.4.0`.

**Architecture:** Four SDK changes come first, and every screen inherits them:
- `ScreenContent` cross-fades by state kind and can draw the screen's `LargeTitle` over the skeleton and the error.
- `insetGroupItem` eases its corners.
- `CapsuleSegmentedControl` and `CapsuleChip` learn radio semantics.
- `SettingsRow` grows a trailing value and a chevron.

The shell's plugin chrome is generalised into one `DetailChrome`. Plugin routes, Activity and the paywall all lay out through it, so the interim `clearOfTabBar()` can go. Profile becomes inset groups in a `SuperinScaffold`. The signed-out screens take the new type, inset groups and capsules. Roborazzi goldens are recorded by a Linux workflow that runs on a push to a throwaway `roborazzi-record` branch and uploads an artifact. The coordinator commits that artifact, and `ci.yml` verifies it.

**Tech Stack:** Kotlin 2.4.10, Compose BOM 2026.08.00 (material3 1.4.0, foundation 1.12.0, so `TextAutoSize` exists), AGP 9.4.0, Robolectric 4.16.1 (sdk 36), JUnit4, Roborazzi 1.76.0 with the Composable Preview Scanner (`:platform-sdk` only), GitHub Actions, and Python 3 with pytest for `tools/new_app.py`.

**Spec:** `docs/superpowers/specs/2026-10-06-flat-frosted-design.md`. Before any task, read these sections:
- the Global constraints and the Binding decisions, especially 2 (rollout) and 7 (Roborazzi);
- §1, for the tokens and the contrast rules;
- §2, for the chrome kit, the plugin route chrome and the IME rule;
- §4 "Profile" and "Everything else": Activity, Paywall, sign-in and intro, first-apps, dialogs and snackbars;
- the §5 F5 row and its Roborazzi bullets.

The spec wins over this plan, except where "Rulings" below says otherwise. The F4 ledger `.superpowers/sdd/2026-10-06-f4-plugins/progress.md` is where every carry below comes from.

## Global Constraints

**Toolchain and dependencies**
- Versions are fixed: Kotlin 2.4.10, AGP 9.4.0, Gradle 9.7.1, `minSdk 26`, `compileSdk/targetSdk 37`, and `jvmTarget 17` on JDK 21. Never bump them incidentally.
- Dependency versions live only in `gradle/libs.versions.toml`. F5 adds no dependency.

**Design tokens and strings**
- Tokens come only from `:platform-sdk` `ui.theme`:
  - colours from `MaterialTheme.colorScheme` or `SuperinTheme.colors`;
  - text from `MaterialTheme.typography`;
  - corners from `MaterialTheme.shapes`, `PillShape` or `AppIconShape`;
  - gaps from `Spacing`.
- No raw `Color(0x…)` outside `ui/theme/`. Tests may use raw colours.
- No bare `dp` literal for a gap. A component size (48 dp, 20 dp) is allowed as a named private constant.
- Every user-visible string is a resource, in both `values/strings.xml` (English) and `values-vi/strings.xml` (Vietnamese). A plugin's names start with `<app_id>_` and live in the plugin's own `res/`. No literal in `Text(`. A preview literal carries `// noqa: i18n`.

**Code structure**
- Route/Screen split: a Route collects state and owns effects. A Screen is a pure function of state, with `@Preview`s built from state literals. Never pass a ViewModel into a Screen.
- Kotlin packages go by feature. A composable or helper used by more than one feature lives in the `:app` root (`com.superin.app`). `apps/*/ui` declares no `project(":` dependency, and no plugin references another plugin.
- Kotlin work goes through the `kta-*` skills:
  - `kta-compose-developer` for `@Composable` code;
  - `kta-unit-test` for tests;
  - `kta-code-review` for the final review.

**Forbidden**
- No SF Pro or SF Symbols, no blur library, no `RenderEffect` and no FAB.

**Motion (owner rule, binding): every UI state change animates.**
- Use only the SDK specs in `…/sdk/ui/theme/Motion.kt`: `Motion.fast()`, `Motion.medium(threshold)`, `Motion.rowEnter`, `Motion.rowExit`, `animatedColor`, `animatedEnabled`, `AnimatedRow` and `rowMotion()`. Never write a literal duration, a `tween(…)` or a `spring(…)` in a screen.
  - Infinite ambient loops are exempt: the mascot bob, the skeleton shimmer, the tool spinner and the thinking dots.
  - The spec'd install pop in `InstallMoment.kt` is also exempt.
- Any `AnimatedContent` or `Crossfade` whose content is read aloud puts `Modifier.semanticsOnlyWhen(current)` **first** in the child's modifier chain.
- Every `AnimatedContent` ends its `transitionSpec` with `using SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }`.
- Never use `Color.Transparent` as an `animatedColor` endpoint. Fade to `colour.copy(alpha = 0f)` instead.
- A `LazyColumn` row carries `rowMotion()`.

**Roborazzi**
- Until Task 11, Roborazzi stays record-only into `build/`.
- From Task 11 on, **nobody runs `recordRoborazziDebug` on this machine.** Windows font rasterisation differs, so goldens are recorded only by the Linux workflow (spec §5).

**Running and testing**
- **Gradle runs only as `cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh <args>`.** Every "Run:" line below that names Gradle tasks means exactly that command. Never run two Gradle builds at once. Implementers run serially.
- Module names are `:app`, `:platform-sdk` and `:apps-<name>-ui` (todo, reminders, notes, expenses, habits, journal, shopping).
- Tests are Robolectric, with `@Config(application = android.app.Application::class)` and sdk 36 (from `robolectric.properties`).
  - Match the file you edit: a file importing `androidx.compose.ui.test.junit4.v2.createComposeRule` keeps v2.
  - Robolectric has no keyboard inset, so IME behaviour is checked on the emulator (Task 12).

**Committing**
- Run `ktlintFormat` through the lock script before every commit.
- **Lint every module a task touches.** Each task's last run before its commit adds bare `lintDebug` (all modules), or `:<module>:lintDebug` for each module touched, never only `:app:lintDebug`. F4's merge went red because only `:app:lintDebug` ran locally.
- Use conventional commits ending with the trailer `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Stage explicit paths only, and check `git diff --cached --stat` before committing.

**Worktree:** `C:\dev\superin-flat`, branch `feat/flat-frosted`, at master `9646441` (F1–F4 merged).

**Owner decisions, settled (never re-ask):**
- Inter is the font.
- Each phase merges `--no-ff` to master and pushes.
- There is **one Play release, `v0.4.0`, after F5, and the owner is asked before tagging.**
- The composer mic is real.
- The "Superin ›" pill opens the Apps sheet.
- Add actions live in the bottom accessory.
- M3 is the base, with tokens and the SDK kit.
- Roborazzi goldens are recorded and verified on Linux CI after F5.
- Fable replaces the owner at review gates.

## Carries

| # | Carry (source) | Where |
|---|---|---|
| 1 | `ScreenContent` hard-cuts Loading→Data, and `LargeTitle` is absent during the skeleton, so every plugin's title pops in with its data (F4 device) | Task 2 |
| 2 | The `insetGroupItem` corner radius snaps on insert/delete and on a move between groups (F4 T3, T9 device) | Task 1 |
| 3 | `insetFieldColors()` makes the error indicator transparent, so an error shows by colour only (F4 Fable minor 5) | Task 1 |
| 4 | `CapsuleSegmentedControl` is always `Role.Tab`, but a form choice (Reminders' repeat, Journal's mood) is a radio group (F4 T10) | Task 1 (param) + Task 7 (callers) |
| 5 | A single-choice `CapsuleChip` row reads as toggles, not radios; the KDoc's "single-choice row" wording follows from that (F4 T5, T10) | Task 1 (param, KDoc) + Task 7 (callers) |
| 6 | Journal's mood at fontScale 2.0 (F4 T10) | Task 1 (auto-sized segment labels) + Task 7 (test) |
| 7 | The Reminders delete content description is the same on every row (F4 T4) | Task 7 |
| 8 | Shopping: `ListHeader`'s uppercase is spoken letter by letter, Clear needs the description "Clear bought items", and the accessory being disabled before load is untested (F4 T9) | Task 7 |
| 9 | `HabitSheet`'s held spinner keeps its progress semantics during its exit (F4 Fable) | Task 7 |
| 10 | Todo row density: a 48 dp title row plus a 48 dp deadline row (F4 device) | Task 7 |
| 11 | The Notes tag-chip tap is untested (F4 T5) | Task 7 |
| 12 | The wave-2 titles (expenses/habits/journal/shopping) are English in `values-vi` (F4 device) | Task 7 (ruling below) |
| 13 | Landscape chrome takes about 45 % of a 1080 px height (F4 device) | Ruling (no code) + Task 12 device check |
| 14 | `new_app` stamps `SuperinEmpty`, while the shipped plugins use `IllustratedState` + `_empty_body` (F4 T11) | Task 10 |
| 15 | Cross-feature imports in `:app` (F3 Fable minor 4) | Task 9 |
| 16 | IntroScreen's inactive dot needs `outline` for 3:1 (F1) | Task 6 |
| 17 | The Roborazzi skeleton preview must record a still, deterministic frame before it becomes a golden (F1) | Task 2 |
| 18 | Delete the interim `clearOfTabBar()` once Profile, Activity and the paywall are framed (F2–F4) | Tasks 3, 4, 5 (Task 5 deletes it) |
| 19 | Shopping's swipe springs back under the row's fade-out (F4 device, pre-existing) | Ruling (kept) |
| 20 | TalkBack order on device was not run, and no API 26–29 emulator image exists (F4) | Task 12 (element-tree check; the image gap is stated) |

## Rulings on the spec, recorded

**Wave-2 VI titles (carry 12): translate the four wave-2 titles in `values-vi`.** The new values are `expenses_title` → "Chi tiêu", `habits_title` → "Thói quen", `journal_title` → "Nhật ký" and `shopping_title` → "Mua sắm". `new_app.py`'s VI title gets a comment that says to translate it.

The ledger frames the question as "match the tile's English `app.toml` name, or translate everything". That premise is wrong. My apps tiles, Store rows, chat card headers, the pill and the install banner all name a bundled app through `appNameOf()`, which reads `AppEntry.titleRes` (spec R7-5: "its plugin's own title when bundled, so it follows the app language"). So the tile and the large title already agree. The real inconsistency is between plugins: Todo, Reminders and Notes translate their title, and wave 2 copied the English name into VI.

The two consistent options each touch about four strings:
- Translating the four wave-2 titles keeps R7-5 and the wave-1 VI names that v0.3.0 users already see.
- Un-translating wave 1 would rename three apps under existing VI users and contradict R7-5.

Trade-off: the agent's model-facing text and `app.toml` stay English, so a VI user can read "Chi tiêu" on the tile while a reply mentions "Expenses". That was already true of Todo, Reminders and Notes.

No conformance test is added. A true brand name may legitimately read the same in both languages, and the rule lives in the stamp's comment.

**The large title shows in Loading and Error too (carry 1). This reverses F4's "Data state only" ruling.**
- `ScreenContent` gains `title: String? = null`. When it is set, Loading draws `LargeTitle(title)` over the skeleton, and Error draws it over the retry illustration.
- Data still draws its own title as the list's first item, at the same position, so the cross-fade between them shows no movement.
- Every plugin, Store, My apps and Activity pass it.

**`ScreenContent` now wraps its slot in a `Column` inside an `AnimatedContent`. This changes its contract.**
- The slot still draws siblings in sequence: `ChatHistorySheet` draws an error line over a list.
- A slot's root can no longer take a `weight` from the caller's own `Column`. Activity was the only caller doing that, and Task 3 rewrites it.
- The KDoc says so.

**One frame for every pushed detail: `DetailChrome`.** The body of `pluginDestinations` becomes an internal `DetailChrome(onBack, onAskSuperin, backIcon, backDescription, content)` in `PluginDestinations.kt`.
- Plugin routes pass the Ask avatar.
- Activity passes `onAskSuperin = null`, because it is a detail, not an app.
- The paywall passes `superin_ic_close` with a new `billing_cd_close` ("Close" / "Đóng"). Its "✕" therefore sits where Back sits, on the leading side. The owner may move it to the trailing side; that is a one-argument change.

**The paywall loses its app-bar title.** The spec's paywall is a "✕" circle and the mascot hero, and the hero's `billing_hero_title` is the heading. `billing_title` would be unused, and lint's `UnusedResources` would fail, so it is deleted in both locales. The loading and unavailable states are short-lived, and the "Close" circle still names the way out.

**Profile (spec §4):**
- The Free/Premium pill leaves the identity row. The plan now lives in "Your plan", whose rows are:
  - the plan line;
  - the allowance, with its bar and reset line;
  - "Upgrade to Premium ›" in tint, or "Manage subscription ›" for a subscriber, cross-fading when the plan arrives.
- Sign out and Delete account form the red group, Sign out first, as iOS Settings orders them. The red group has no header and sits under Privacy.
- `NotificationsOffCard` becomes the last row of the Settings group: a red headline, the body as supporting text, and a chevron. It eases in and out with `Motion.rowEnter` / `Motion.rowExit`.

**`SettingsRow` gains `value: String? = null` and `chevron: Boolean = false`.**
- The value sits trailing, in label2. Both texts may wrap. The value takes at most half the row.
- The chevron is `superin_ic_chevron_right` in label2. Rows that navigate pass it; Sign out, Delete account and Store's Uninstall do not.
- The whole row stays one 48 dp button that reads "Appearance, Light".

**Segmented labels auto-shrink (carry 6), and wrap if that is not enough.** `CapsuleSegmentedControl`'s label uses M3 `Text`'s `autoSize = TextAutoSize.StepBased(minFontSize = labelSmall.fontSize, maxFontSize = labelLarge.fontSize)`. A long label shrinks toward 11 sp-scaled before it would ellipsize, as iOS segmented controls do. TalkBack always reads the full label. The cost is that, at 200 % text, a segment label can render smaller than the body text around it. That is accepted: it is still twice its 100 % size, and the alternative is a cut-off word. If a label cannot fit even at `labelSmall` (Journal's mood at 200 %, Task 7), it wraps to two lines and the 34 dp track becomes a minimum height (`heightIn(min = …)`). Ellipsis stays forbidden.

**Single choice reads as radios (carries 4, 5).**
- `CapsuleSegmentedControl(role: Role = Role.Tab)`: Reminders' repeat and Journal's mood pass `Role.RadioButton`. Todo's and Store's filters stay tabs.
- `CapsuleChip(singleChoice: Boolean = false)` sets `Role.RadioButton` over FilterChip's own role. The rows that need it are the Expenses category, the Shopping aisle, the Expenses currency and the Notes tag filter. Each passes it and puts `selectableGroup()` on its row.

**Todo density (carry 10): keep both 48 dp targets and trim the padding.** The title row loses its `xs` top and bottom padding (the 48 dp delete button sets its height). The deadline row's bottom padding drops from `sm` to `xs`. A dated task goes from about 112 dp to about 100 dp.

The rejected alternative was hiding "Set deadline" on undated tasks. That would leave no visible way to add a deadline, because the row's tap toggles done.

**Landscape (carry 13): no code.** In landscape the content scrolls and nothing is clipped, and the app is portrait-first. A compact tab bar would save about 14 dp at the cost of a second bar layout and label-less tabs. Task 12 checks Profile, Activity and the paywall in landscape and records the result.

**Shopping's swipe spring-back (carry 19) is kept.**
- The row resets right after asking for the delete, so a delete the ViewModel drops does not leave a blank red row.
- The cost is a short spring back under the fade-out.
- Both motions are smooth, so this is not a hard cut. Fixing it needs a delete-dropped callback the ViewModel does not have.

**Motion exemptions:**
- The ambient loops (mascot bob, skeleton shimmer, tool spinner, thinking dots) keep their own named periods.
- `InstallMoment.kt` keeps the spec'd bouncy install pop (§3 Store: "the install-moment pop animation stays").
- Everything else moves to `Motion`:
  - the intro tile fan's bouncy spring becomes `Motion.medium()`;
  - the paywall success reveal's `spring()` becomes `Motion.medium()`;
  - the avatar's `tween(FADE_MILLIS)` becomes `Motion.fast()`.

**Google's button keeps the capsule, the outline and the 1 px stroke.** It uses `SuperinTheme.colors.card` fill with `label` text and a `1.dp` stroke in `outline` (`private val GoogleStroke = 1.dp`). Not `Dp.Hairline`: that is one physical pixel, a third of the stroke on xxhdpi, which spec §4 rejects.
- In light this is spec §4's white capsule.
- In dark the fill is `#1C1C1F` with a light stroke, which follows Google's dark-theme neutral button rather than putting a white slab on black.

**Dialogs and snackbars are already right by role mapping.**
- `AlertDialog` reads `shapes.extraLarge`, which is 28, and `surfaceContainerHigh`, which is the `dialog` token.
- `Snackbar` reads `inverseSurface`, which is opaque, and both hosts draw it as `PillShape`.
- Task 1 pins this with a test.
- The raw `SnackbarHost`s in Profile, Activity and the paywall go away by moving those screens onto `SuperinScaffold`. Task 12's grep proves that only the shell and `SuperinScaffold` host a snackbar.

**First-apps (spec §4): each app is an inset-group check row.** A tint ✓ trails the row and scales and fades in when the row is ticked, replacing the M3 `Checkbox`. The toggleable `Role.Checkbox` semantics are unchanged, so the existing tests hold. The bottom is a full-width `Button` "Start" over a full-width `TextButton` "Skip".

**Activity's day headers are no longer sticky.** Each day is a `SectionHeader` item over its own inset group, as in iOS grouped lists, and TalkBack still hears each day as a heading.

**Feature hygiene (carry 15).** Every symbol `:app/src/main` uses across two feature folders moves to the root, or is passed in. Tests may still import across features, because they mirror the source. Task 12 greps main.

**Roborazzi goldens (spec §5).**
- `:platform-sdk` only, which is the one module the F1 spike wired. They cover every SDK preview, every SDK composable that the screens are built from, in light and dark.
- `roborazzi { outputDir }` points at `platform/android/sdk/src/test/screenshots/`, which is committed.
- `.github/workflows/roborazzi-record.yml` runs `:platform-sdk:recordRoborazziDebug` on `ubuntu-latest` and uploads the directory as the artifact `roborazzi-goldens`.
  - It triggers on `push` to the branch `roborazzi-record`. A `workflow_dispatch` trigger alone would only be usable once the file sits on master: GitHub only dispatches workflows present on the default branch.
  - It also has `workflow_dispatch`, for re-records after F5.
- The coordinator pushes `HEAD` to `roborazzi-record`, downloads the artifact into the directory, commits it, and deletes the branch.
- `ci.yml`'s android job adds `:platform-sdk:verifyRoborazziDebug` and, on failure, uploads the diff images.
- Extending goldens to `:app` is a later decision; see the open questions in the report.

**Keyboard on the device.** The `Pixel_4` AVD has `hw.keyboard=yes`, so no soft keyboard shows, and the AVD is not edited. Task 12 instead flips the emulator's own secure setting `show_ime_with_hard_keyboard` to 1, after recording its old value, and restores it afterwards. This is the "Show on-screen keyboard while a physical keyboard is connected" toggle, stored in the emulator's userdata rather than its `config.ini`. If Gboard still shows only its stylus toolbar, the phase report says so, and the IME rule rests on the Robolectric union pins plus the F3/F4 device checks.

**Fable's plan-gate rulings (2026-10-07), binding:**
- (a) Goldens cover `:platform-sdk` previews only for `v0.4.0`. `:app` goldens are a later decision.
- (b) The paywall's ✕ sits on the leading side, where Back sits.
- (c) The paywall drops its app-bar title, and the hero headline (`billing_hero_title`) carries `heading()`.
- (d) The Vietnamese names are Chi tiêu, Thói quen, Nhật ký and Mua sắm.
- (e) The paywall catalogue is covered by Robolectric only, because the device account is Premium and shows the active state. This is accepted as a device limitation.
- (f) No API 26–29 emulator image exists. `lintDebug`'s `NewApi` check guards the API floor, and the phase report states the gap.

## File map

| File | Responsibility | Task |
|---|---|---|
| `…/sdk/ui/FloatingChrome.kt` | animated `insetGroupItem` corners; `insetFieldColors` error line; `CapsuleSegmentedControl(role)` + auto-sized labels | 1 |
| `…/sdk/ui/Components.kt` | `CapsuleChip(singleChoice)` + KDoc; `SettingsRow(value, chevron)`; preview rows | 1 |
| `…/sdk/ui/MonthSwitcher.kt` | `SizeTransform` on `Motion`; the next arrow eases its enabled colour | 1 |
| `…/sdk/ui/Mascot.kt` | the avatar's think cross-fade on `Motion.fast()` | 1 |
| `…/sdk/ui/ScreenContent.kt` | cross-fade by state kind; `title`; still skeleton in inspection mode; titled-loading preview | 2 |
| `…/app/store/StoreScreen.kt`, `AppsScreen.kt`, `apps/*/ui/src/main/kotlin/*Screen.kt` (7) | pass `title =` to `ScreenContent` | 2 |
| `…/app/PluginDestinations.kt` | `DetailChrome` + `DetailTopControls` (Ask optional) | 3 |
| `…/app/activity/ActivityScreen.kt`, `ActivityRow.kt` | Activity in the frame: scaffold, large title, day-grouped inset groups | 3 |
| `…/app/MainActivity.kt` | the activity, profile and billing destinations framed; no `clearOfTabBar` | 3, 4, 5 |
| `…/app/ProfileScreen.kt` | Profile in inset groups | 4 |
| `…/app/billing/BillingScreen.kt` | the paywall: hero, benefits group, product cards, success cross-fade | 5 |
| `…/app/CapsuleTabBar.kt` | `clearOfTabBar` deleted | 5 |
| `…/app/auth/SignInScreen.kt`, `IntroScreen.kt`, `…/app/store/FirstAppsScreen.kt` | signed-out screens | 6 |
| `apps/{reminders,shopping,habits,todo,notes,journal,expenses}/ui/…` | the a11y, density and copy carries | 7 |
| `…/app/chat/ChatScreen.kt`, `ChatToolTrace.kt` | the last `Motion`-less animations | 8 |
| `…/app/{Bubble,Plan,PreviewEntries,ServerTime,NotificationPermission,PremiumPill,StoreAction}.kt`, `AppViews.kt`, `store/AppsScreen.kt`, `store/NotificationApi.kt` | feature-package moves | 9 |
| `tools/new_app.py`, `tools/test_new_app.py` | stamp the titled `ScreenContent` and the mascot empty state | 10 |
| `platform/android/sdk/build.gradle.kts`, `.github/workflows/roborazzi-record.yml` (new), `.github/workflows/ci.yml` | goldens infra | 11 |
| `platform/android/sdk/src/test/screenshots/*.png` (new) | goldens, committed by the coordinator | 12 |
| tests (listed per task) | | each |

`…/sdk/` means `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/`. `…/app/` means `app/src/main/kotlin/com/superin/app/`.

---

### Task 1: SDK kit — eased group corners, an error line on inset fields, radio semantics, auto-sized segments, `SettingsRow` value and chevron, dialog and snackbar tokens pinned

**Files:**
- Modify: `…/sdk/ui/FloatingChrome.kt`: `insetGroupItem`, `insetFieldColors`, `CapsuleSegmentedControl`
- Modify: `…/sdk/ui/Components.kt`: `CapsuleChip`, `SettingsRow`, `ComponentsPreview`
- Modify: `…/sdk/ui/MonthSwitcher.kt`, `…/sdk/ui/Mascot.kt`
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/FloatingChromeTest.kt`, which gets three new tests
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ComponentsTest.kt`, which gets three new tests

**Interfaces:**
- Consumes: `Motion.fast()`, `Motion.medium(threshold)`, `animatedColor`, `animatedEnabled`, `LargeCorner` (Shape.kt, internal) and `SuperinTheme.colors`.
- Produces (public in `com.superin.platform.sdk.ui`):
  - `fun CapsuleSegmentedControl(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, role: Role = Role.Tab)`
  - `fun CapsuleChip(selected: Boolean, onClick: () -> Unit, label: String, modifier: Modifier = Modifier, leadingIcon: (@Composable () -> Unit)? = null, singleChoice: Boolean = false)`
  - `fun SettingsRow(headline: String, onClick: () -> Unit, modifier: Modifier = Modifier, supporting: String? = null, headlineColor: Color = Color.Unspecified, value: String? = null, chevron: Boolean = false)`
  - `Modifier.insetGroupItem(index, count)` keeps its signature, and its corners now ease. `insetGroupShape(index, count)` stays as the target, and its test is unchanged.
  - `insetFieldColors()` keeps its signature, and its `errorIndicatorColor` is now `colorScheme.error`.

- [ ] **Step 1: Write the failing tests.** Append to `FloatingChromeTest.kt`:

```kotlin
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real drawing, so the corner's pixels are the shape's
    fun `a row's corner eases when the group around it grows`() {
        // Carry 2: an insert or a move changed the radius in one frame.
        var count by mutableIntStateOf(1)
        rule.setContent {
            SuperinTheme(darkTheme = false) {
                Box(Modifier.size(120.dp, 60.dp).background(Color.Black).testTag("frame")) {
                    Box(Modifier.fillMaxSize().insetGroupItem(0, count))
                }
            }
        }
        // Just inside the card's bottom-left: outside a 24 dp corner, inside a square one.
        fun cornerFilled(): Boolean {
            val pixels = rule.onNodeWithTag("frame").captureToImage().toPixelMap()
            val x = with(rule.density) { (Spacing.screenMargin + 1.dp).roundToPx() }
            return pixels[x, pixels.height - 2] != Color.Black
        }
        assertFalse("a lone row is rounded at the bottom", cornerFilled())

        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { count = 2 }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        assertFalse("two frames in, the corner is still mostly round", cornerFilled())

        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertTrue("the first of two rows is square at the bottom", cornerFilled())
    }

    @Test fun `an inset field in error keeps an error line, so the error is not colour alone`() {
        // Carry 3 (WCAG 1.4.1): only the label turned red before.
        var colors: TextFieldColors? = null
        var error = Color.Unspecified
        rule.setContent {
            SuperinTheme {
                colors = insetFieldColors()
                error = MaterialTheme.colorScheme.error
            }
        }
        rule.runOnIdle {
            assertEquals(error, colors!!.errorIndicatorColor)
            assertEquals(Color.Transparent, colors!!.unfocusedIndicatorColor)
        }
    }

    @Test fun `a segmented form choice reads as radio buttons, a filter as tabs`() {
        // Carry 4.
        rule.setContent {
            SuperinTheme {
                Column {
                    CapsuleSegmentedControl(listOf("All", "Done"), selectedIndex = 0, onSelect = {})
                    CapsuleSegmentedControl(listOf("Great", "Bad"), selectedIndex = 0, onSelect = {}, role = Role.RadioButton)
                }
            }
        }
        rule.onNodeWithText("All").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        rule.onNodeWithText("Great")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsSelected()
    }
```

  Add any imports these need that the file does not already have:
  - `androidx.compose.foundation.background`
  - `androidx.compose.foundation.layout.Box`, `androidx.compose.foundation.layout.Column` and `androidx.compose.foundation.layout.size`
  - `androidx.compose.material3.MaterialTheme` and `androidx.compose.material3.TextFieldColors`
  - `androidx.compose.ui.graphics.Color` and `androidx.compose.ui.graphics.toPixelMap`
  - `androidx.compose.ui.test.captureToImage`
  - `com.superin.platform.sdk.ui.theme.Spacing`
  - `org.junit.Assert.assertFalse`
  - `org.robolectric.annotation.GraphicsMode`

  Append to `ComponentsTest.kt`:

```kotlin
    @Test
    fun `a single-choice chip reads as a radio button, a filter chip does not`() {
        // Carry 5: one category of ten is a radio group, not ten toggles.
        compose.setContent {
            SuperinTheme {
                Row {
                    CapsuleChip(selected = true, onClick = {}, label = "Food", singleChoice = true)
                    CapsuleChip(selected = false, onClick = {}, label = "Work")
                }
            }
        }
        compose.onNodeWithText("Food")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsSelected()
        compose.onNodeWithText("Work").assert(
            SemanticsMatcher("not a radio button") { it.config.getOrNull(SemanticsProperties.Role) != Role.RadioButton },
        )
    }

    @Test
    fun `a settings row reads its value with its name, as one 48 dp button`() {
        compose.setContent { SuperinTheme { SettingsRow("Appearance", onClick = {}, value = "Light", chevron = true) } }

        compose.onNode(hasText("Appearance") and hasText("Light") and hasClickAction())
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `a dialog is 28 dp on the dialog surface, a snackbar an opaque inverse capsule`() {
        // Spec §4: dialogs and snackbars come from the role mapping; this pins that nothing overrides it.
        var checks: () -> Unit = {}
        compose.setContent {
            SuperinTheme(darkTheme = true) {
                val shape = AlertDialogDefaults.shape
                val container = AlertDialogDefaults.containerColor
                val snackbar = SnackbarDefaults.color
                val scheme = MaterialTheme.colorScheme
                checks = {
                    assertEquals(RoundedCornerShape(28.dp), shape)
                    assertEquals(scheme.surfaceContainerHigh, container)
                    assertEquals(scheme.inverseSurface, snackbar)
                    assertEquals(1f, snackbar.alpha)
                }
            }
        }
        compose.runOnIdle { checks() }
    }
```

  Add any imports these need that the file does not already have:
  - `androidx.compose.foundation.layout.Row`
  - `androidx.compose.foundation.shape.RoundedCornerShape`
  - `androidx.compose.material3.AlertDialogDefaults`, `androidx.compose.material3.MaterialTheme` and `androidx.compose.material3.SnackbarDefaults`
  - `androidx.compose.ui.semantics.Role` and `androidx.compose.ui.semantics.SemanticsProperties`
  - `androidx.compose.ui.test.SemanticsMatcher`, `androidx.compose.ui.test.assert`, `androidx.compose.ui.test.hasClickAction`, `androidx.compose.ui.test.hasText` and `androidx.compose.ui.test.assertIsSelected`
  - `org.junit.Assert.assertEquals`

- [ ] **Step 2: Run them and watch them fail.**

  Run: `:platform-sdk:testDebugUnitTest --tests "*FloatingChromeTest*" --tests "*ComponentsTest*"`

  Expected:
  - compile FAIL on the `role =`, `singleChoice =`, `value =` and `chevron =` parameters.
  - Once those compile, the corner test fails at "two frames in" (it snaps), and the error-line test fails, because the error indicator is `Transparent`.

- [ ] **Step 3: Implement.** Dispatch `kta-compose-developer`.

  In `FloatingChrome.kt`, replace `insetGroupItem`:

```kotlin
/**
 * One row of an inset group inside a LazyColumn (spec §2): card fill, 24 dp corners on the
 * group's first and last row, inset 16 dp from the screen edge. Put an [InsetSeparator] at the
 * top of the row's own content for every row but the first, so it sits on the card.
 *
 * The corners ease with [Motion.medium] when the row's place in its group changes -- a row
 * inserted under it, the row below deleted, the row moving into another group -- so a corner
 * rounds or squares off as the rows settle instead of in one frame.
 */
@Composable
fun Modifier.insetGroupItem(index: Int, count: Int): Modifier {
    val top by animateDpAsState(
        if (index == 0) LargeCorner else 0.dp,
        Motion.medium(Dp.VisibilityThreshold),
        label = "groupTop",
    )
    val bottom by animateDpAsState(
        if (index == count - 1) LargeCorner else 0.dp,
        Motion.medium(Dp.VisibilityThreshold),
        label = "groupBottom",
    )
    val shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
    return this.padding(horizontal = Spacing.screenMargin).background(SuperinTheme.colors.card, shape).clip(shape)
}
```

  Keep `insetGroupShape(index, count)` as it is. Its test pins the targets, and the expressions above are the same ones it uses. Add the imports `androidx.compose.animation.core.animateDpAsState` and `androidx.compose.animation.core.VisibilityThreshold`, plus `getValue` if it is missing.

  In `insetFieldColors()`, replace `errorIndicatorColor = Color.Transparent,` with:

```kotlin
    // Not transparent: in error the line comes back in the error colour, so the state has a shape as
    // well as a colour (WCAG 1.4.1). A field in error should still say why in supportingText.
    errorIndicatorColor = MaterialTheme.colorScheme.error,
```

  Then delete the KDoc's last two sentences ("The error underline is transparent too … colour only."), because they are no longer true.

  Change `CapsuleSegmentedControl`:
  - Add `role: Role = Role.Tab,` as the last parameter.
  - Pass `role = role` to `.selectable(…)`.
  - Replace the segment `Text(…)` with:

```kotlin
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = c.label,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        // At large text a long label shrinks toward labelSmall before it would cut off
                        // (carry 6); TalkBack reads the whole label either way.
                        autoSize = TextAutoSize.StepBased(
                            minFontSize = MaterialTheme.typography.labelSmall.fontSize,
                            maxFontSize = MaterialTheme.typography.labelLarge.fontSize,
                        ),
                    )
```

  Update the KDoc's second sentence to: "Each segment is a Tab in one selectable group, or a RadioButton when [role] says the control is a form choice (Reminders' repeat, Journal's mood), 48 dp tall for touch; the 34 dp visual is drawn inside." Add the import `androidx.compose.foundation.text.TextAutoSize`.

  In `Components.kt`, change `CapsuleChip`. Add `singleChoice: Boolean = false,` as the last parameter, change the `modifier =` line to:

```kotlin
        // Set outside FilterChip's own role, so it wins: one choice of several is a radio, not a toggle.
        modifier = modifier
            .then(if (singleChoice) Modifier.semantics { role = Role.RadioButton } else Modifier)
            .minimumInteractiveComponentSize(),
```

  and replace the KDoc's last line with:

```kotlin
 * Multi-select by default (FilterChip: a toggle). With [singleChoice] it reads as a radio button: one
 * category, aisle, currency or tag of several. Put `selectableGroup()` on the row that holds them.
```

  Replace `SettingsRow`:

```kotlin
/**
 * A settings line (spec §4 Profile), the whole row one 48 dp button, padded 16 dp each side. It is
 * meant to sit inside a full-width [InsetGroup] frame, where its text lines up with the
 * [SectionHeader] above that group. [value] trails in label2 ("Light", "System default") and takes
 * at most half the row; [chevron] marks a row that opens something.
 */
@Composable
fun SettingsRow(
    headline: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    headlineColor: Color = Color.Unspecified,
    value: String? = null,
    chevron: Boolean = false,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.base, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Column(Modifier.weight(1f)) {
            Text(headline, style = MaterialTheme.typography.bodyLarge, color = headlineColor)
            if (supporting != null) {
                Text(
                    supporting,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (value != null) {
            Text(
                value,
                Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
            )
        }
        if (chevron) {
            Icon(
                painterResource(R.drawable.superin_ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(ChevronSize),
            )
        }
    }
}

private val ChevronSize = 20.dp
```

  In `ComponentsPreview`, after the chip `Row`, add:

```kotlin
                InsetGroup {
                    SettingsRow("Appearance", onClick = {}, value = "Light", chevron = true) // noqa: i18n
                    InsetSeparator()
                    SettingsRow("Sign out", onClick = {}, headlineColor = MaterialTheme.colorScheme.error) // noqa: i18n
                }
```

  Add the imports `androidx.compose.material3.Icon`, `androidx.compose.ui.res.painterResource`, `androidx.compose.ui.semantics.role`, `androidx.compose.ui.semantics.semantics` and `com.superin.platform.sdk.R`, if they are missing.

  In `MonthSwitcher.kt`, end the label's `transitionSpec` with a size transform on the shared spec:

```kotlin
                transitionSpec = {
                    fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                        SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
                },
```

  Then give the next arrow an eased enabled colour, because it snapped as `canGoNext` flipped:

```kotlin
            IconButton(
                onClick = onNext,
                enabled = canGoNext,
                colors = IconButtonDefaults.iconButtonColors().animatedEnabled(canGoNext),
            ) {
```

  Add the imports `androidx.compose.animation.SizeTransform`, `androidx.compose.animation.core.VisibilityThreshold`, `androidx.compose.material3.IconButtonDefaults`, `androidx.compose.ui.unit.IntSize` and `com.superin.platform.sdk.ui.theme.animatedEnabled`.

  In `Mascot.kt`, change the avatar's `animationSpec = if (animate) tween(FADE_MILLIS) else snap(),` to `animationSpec = if (animate) Motion.fast() else snap(),`. Delete `FADE_MILLIS` and add `import com.superin.platform.sdk.ui.theme.Motion`. The bob's `tween(BOB_MILLIS)` is an infinite ambient loop, so it stays.

- [ ] **Step 4: Run the SDK tests.**

  Run: `:platform-sdk:testDebugUnitTest`

  Expected: PASS, and every existing test unchanged:
  - `MonthSwitcherTest` passes, because the label still swaps through one `AnimatedContent`.
  - The existing `SettingsRow` tests pass: one clickable, merged row, and `supporting` is unchanged.
  - The existing `insetGroupShape` test passes.

- [ ] **Step 5: Run the plugins whose controls changed underneath.**

  Run: `:apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest :apps-journal-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest :apps-expenses-ui:testDebugUnitTest :apps-shopping-ui:testDebugUnitTest :app:testDebugUnitTest --continue`

  Expected: PASS.
  - Auto-sized labels only shrink when a label would not fit.
  - Every caller keeps its defaults (`Role.Tab`, multi-select chips, no value).
  - The corners settle by idle.

  If a test measured a row's bounds in the first frame after an insert, it now sees an easing corner. Corners do not change bounds, so no assertion should move.

- [ ] **Step 6: Record and commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh :platform-sdk:recordRoborazziDebug ktlintFormat
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/FloatingChrome.kt platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/Components.kt platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/MonthSwitcher.kt platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/Mascot.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/FloatingChromeTest.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ComponentsTest.kt
git diff --cached --stat
git commit -m "feat(sdk): group corners ease, inset fields keep an error line, radio semantics for form choices, auto-sized segments, settings rows with a value and a chevron" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

  Open `platform/android/sdk/build/outputs/roborazzi/` (or wherever the F4 run wrote, such as `build/intermediates/roborazzi`). Check that the `Components` PNGs show the settings rows. Do not commit PNGs.

---

### Task 2: `ScreenContent` cross-fades by state and draws the large title while loading; a still skeleton for previews

**Files:**
- Modify: `…/sdk/ui/ScreenContent.kt`
- Modify (one argument each): `…/app/store/StoreScreen.kt`, `…/app/store/AppsScreen.kt`, and `apps/{todo,reminders,notes,expenses,habits,journal,shopping}/ui/src/main/kotlin/<Name>Screen.kt`
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScreenContentTest.kt`, which gets four new tests

**Interfaces:**
- Consumes: `LargeTitle`, `SuperinSkeleton`, `SuperinErrorRetry`, `semanticsOnlyWhen`, `Motion`
- Produces: `fun <T> ScreenContent(state: ScreenState<T>, onRetry: () -> Unit, modifier: Modifier = Modifier, title: String? = null, content: @Composable (T, UserMessage?) -> Unit)`. Existing callers compile unchanged. Tasks 3 and 10 pass `title`.
- Produces: `SuperinSkeleton(modifier, animate = ValueAnimator.areAnimatorsEnabled() && !LocalInspectionMode.current)`.

- [ ] **Step 1: Write the failing tests.** Append to `ScreenContentTest.kt`:

```kotlin
    @Test
    fun `a titled screen shows its large title while the first load is in flight`() {
        // Carry 1: the title popped in with the data on every plugin.
        compose.setContent {
            SuperinTheme { ScreenContent<String>(ScreenState.Loading, onRetry = {}, title = "Todo") { _, _ -> } }
        }

        compose.onNode(hasText("Todo") and isHeading()).assertIsDisplayed()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
    }

    @Test
    fun `a titled first-load failure keeps the title over the retry`() {
        compose.setContent {
            SuperinTheme { ScreenContent<String>(ScreenState.Error(network), onRetry = {}, title = "Todo") { _, _ -> } }
        }

        compose.onNode(hasText("Todo") and isHeading()).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.superin_action_retry)).assertIsDisplayed()
    }

    @Test
    fun `the first load cross-fades into the content, and mid-fade only the content is spoken`() {
        var state: ScreenState<String> by mutableStateOf(ScreenState.Loading)
        compose.setContent { SuperinTheme { ScreenContent(state, onRetry = {}) { value, _ -> Text(value) } } }
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.mainClock.autoAdvance = false

        compose.runOnUiThread { state = ScreenState.Data("Buy milk") }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        // The skeleton is still fading on screen, but it is no longer announced.
        compose.onNodeWithText("Buy milk").assertExists()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("Buy milk").assertIsDisplayed()
    }

    @Test
    fun `a new payload updates the content in place, with no second copy fading out`() {
        // Keyed on the state's kind: Data -> Data must not cross-fade a list into itself.
        var state: ScreenState<String> by mutableStateOf(ScreenState.Data("Buy milk"))
        var live = 0
        compose.setContent {
            SuperinTheme {
                ScreenContent(state, onRetry = {}) { value, _ ->
                    DisposableEffect(Unit) {
                        live++
                        onDispose { live-- }
                    }
                    Text(value)
                }
            }
        }
        compose.mainClock.autoAdvance = false

        compose.runOnUiThread { state = ScreenState.Data("Buy bread") }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()

        assertEquals(1, live)
        compose.onNodeWithText("Buy bread").assertExists()
    }
```

  Add the imports `androidx.compose.runtime.DisposableEffect`, `androidx.compose.runtime.getValue`, `androidx.compose.runtime.mutableStateOf`, `androidx.compose.runtime.setValue`, `androidx.compose.ui.test.hasText` and `androidx.compose.ui.test.isHeading`.

- [ ] **Step 2: Run them and watch them fail.**

  Run: `:platform-sdk:testDebugUnitTest --tests "*ScreenContentTest*"`

  Expected:
  - compile FAIL on `title =`.
  - Once it compiles, the cross-fade test fails mid-fade if the swap is a cut. The in-place test passes, and it is the guard against a later regression.

- [ ] **Step 3: Implement.** Dispatch `kta-compose-developer`. Replace `ScreenContent` and its KDoc:

```kotlin
/**
 * Draws the two states a screen cannot draw better than the platform can, and hands
 * over only when there is something to hand over.
 *
 * @param content called for [ScreenState.Data] and nowhere else. That is the contract:
 *   a screen cannot render its list, or its "nothing here yet" message, while the
 *   first request is still in flight. Drawn inside a Column inside the cross-fade, so a slot
 *   may still draw several siblings (an error line over a list) and they sequence; a slot's
 *   root can no longer take a weight from the caller's own Column. The second parameter is
 *   [ScreenState.Data.error] -- the failure that arrived over this content, shown with
 *   `SuperinMessageSnackbar` -- handed to the slot because placement is the caller's.
 * @param modifier applies only to the states the platform draws -- [ScreenState.Loading]
 *   and [ScreenState.Error] -- and not to the content slot.
 * @param title the screen's large title (spec §2). Given, Loading and Error draw it above the
 *   skeleton or the retry, at the place the slot's own first-item title will stand, so the
 *   first load cross-fades with no title popping in. The slot still draws its own.
 *
 * The three states cross-fade with [Motion.fast], keyed on the state's kind: a new payload,
 * or a refresh, updates the content in place. Only the state on screen is spoken. Two
 * identical titles cross-fading dip to about 75 % opacity mid-fade; accepted -- the first-load
 * 10x motion burst on the device is the judge.
 *
 * The empty case is deliberately not here. `Data(emptyList())` is legitimately `Data`,
 * and the sentence for it belongs to the caller ("no tasks yet" is not "no apps yet").
 */
@Composable
fun <T> ScreenContent(
    state: ScreenState<T>,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable (T, UserMessage?) -> Unit,
) {
    AnimatedContent(
        targetState = state,
        contentKey = { it::class },
        transitionSpec = {
            fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                SizeTransform(clip = false) { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
        },
        label = "screenContent",
    ) { shown ->
        // First in each chain, so it clears what the state's own modifiers set (the skeleton's
        // progress role among them) while it fades out.
        val spoken = Modifier.semanticsOnlyWhen(shown::class == state::class)
        when (shown) {
            // A skeleton over a spinner: the list screens all load into the same row shape.
            is ScreenState.Loading -> if (title == null) {
                SuperinSkeleton(spoken.then(modifier))
            } else {
                Column(spoken.then(modifier)) {
                    LargeTitle(title)
                    SuperinSkeleton()
                }
            }
            is ScreenState.Error -> if (title == null) {
                SuperinErrorRetry(shown.message, onRetry, spoken.then(modifier))
            } else {
                Column(spoken.then(modifier)) {
                    LargeTitle(title)
                    SuperinErrorRetry(shown.message, onRetry, Modifier.fillMaxWidth().weight(1f))
                }
            }
            is ScreenState.Data -> Column(spoken) { content(shown.value, shown.error) }
        }
    }
}
```

  Change `SuperinSkeleton`'s default to `animate: Boolean = ValueAnimator.areAnimatorsEnabled() && !LocalInspectionMode.current`. Extend its KDoc's `@param animate` with: "and in inspection mode (previews, screenshot tests), so a recorded frame is the still one (carry 17)".

  Add after the existing skeleton previews:

```kotlin
/** Carry 1 and 17: a plugin's first load, the title over a still skeleton -- a golden must not catch a sweep. */
@Preview(name = "Screen content, titled loading, light", showBackground = true, widthDp = 360, heightDp = 480)
@Composable
private fun TitledLoadingLight() = TitledLoadingPreview(darkTheme = false)

@Preview(
    name = "Screen content, titled loading, dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 480,
    uiMode = UI_MODE_NIGHT_YES,
)
@Composable
private fun TitledLoadingDark() = TitledLoadingPreview(darkTheme = true)

@Composable
private fun TitledLoadingPreview(darkTheme: Boolean) {
    // Set here as well, so the frame is still whatever the screenshot harness provides.
    CompositionLocalProvider(LocalInspectionMode provides true) {
        SuperinTheme(darkTheme = darkTheme) {
            Surface(color = SuperinTheme.colors.groupedBackground) {
                ScreenContent<String>(
                    ScreenState.Loading,
                    onRetry = {},
                    modifier = Modifier.fillMaxSize(),
                    title = "Todo", // noqa: i18n
                ) { _, _ -> }
            }
        }
    }
}
```

  Add the imports `androidx.compose.animation.AnimatedContent`, `androidx.compose.animation.SizeTransform`, `androidx.compose.animation.core.VisibilityThreshold`, `androidx.compose.animation.fadeIn`, `androidx.compose.animation.fadeOut`, `androidx.compose.animation.togetherWith`, `androidx.compose.foundation.layout.fillMaxSize`, `androidx.compose.runtime.CompositionLocalProvider`, `androidx.compose.ui.platform.LocalInspectionMode`, `androidx.compose.ui.unit.IntSize`, `com.superin.platform.sdk.ui.theme.Motion` and `com.superin.platform.sdk.ui.theme.semanticsOnlyWhen`.

  Then pass the title at each caller by adding `title = stringResource(<res>),` after `modifier = …` in its `ScreenContent(` call. The string resources are:

| File | `title =` |
|---|---|
| `…/app/store/StoreScreen.kt` | `stringResource(R.string.store_title)` |
| `…/app/store/AppsScreen.kt` | `stringResource(R.string.apps_title)` |
| `apps/todo/ui/src/main/kotlin/TodoScreen.kt` | `stringResource(R.string.todo_title)` |
| `apps/reminders/ui/src/main/kotlin/RemindersScreen.kt` | `stringResource(R.string.reminders_title)` |
| `apps/notes/ui/src/main/kotlin/NotesScreen.kt` | `stringResource(R.string.notes_title)` |
| `apps/expenses/ui/src/main/kotlin/ExpensesScreen.kt` | `stringResource(R.string.expenses_title)` |
| `apps/habits/ui/src/main/kotlin/HabitsScreen.kt` | `stringResource(R.string.habits_title)` |
| `apps/journal/ui/src/main/kotlin/JournalScreen.kt` | `stringResource(R.string.journal_title)` |
| `apps/shopping/ui/src/main/kotlin/ShoppingScreen.kt` | `stringResource(R.string.shopping_title)` |

  `ChatHistorySheet` and Activity are untouched here: the sheet has its own title row, and Activity is Task 3.

  Until Task 3, Activity's slot root takes `Modifier.weight(1f)` from Activity's own Column, but it now sits inside the `AnimatedContent`'s Column, so that `weight` is inert and the list may not fill the remaining height. This is transient, because Task 3 rewrites Activity. Do not chase it in this task.

- [ ] **Step 4: Run every module.**

  Run: `:platform-sdk:testDebugUnitTest :app:testDebugUnitTest :apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest :apps-expenses-ui:testDebugUnitTest :apps-habits-ui:testDebugUnitTest :apps-journal-ui:testDebugUnitTest :apps-shopping-ui:testDebugUnitTest --continue`

  Expected: PASS.
  - A Loading→Data test that asserts on the data after idle still passes.
  - A test that counts title nodes in Data still sees one: the Loading title has left by idle.

  If a test fails because it asserted on Loading content *after* moving to Data without waiting for idle, add `compose.waitForIdle()` where it changes state. Do not weaken the assertion.

- [ ] **Step 5: Record and commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh :platform-sdk:recordRoborazziDebug ktlintFormat
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/ScreenContent.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ScreenContentTest.kt app/src/main/kotlin/com/superin/app/store/StoreScreen.kt app/src/main/kotlin/com/superin/app/store/AppsScreen.kt apps/todo/ui/src/main/kotlin/TodoScreen.kt apps/reminders/ui/src/main/kotlin/RemindersScreen.kt apps/notes/ui/src/main/kotlin/NotesScreen.kt apps/expenses/ui/src/main/kotlin/ExpensesScreen.kt apps/habits/ui/src/main/kotlin/HabitsScreen.kt apps/journal/ui/src/main/kotlin/JournalScreen.kt apps/shopping/ui/src/main/kotlin/ShoppingScreen.kt
git diff --cached --stat
git commit -m "feat(sdk): screens cross-fade from skeleton to content and keep their large title while loading" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

  Open `SuperinSkeletonPreviewDark.png` and the two titled-loading PNGs in the Roborazzi output. The bars must be one solid fill, with no sweep.

---

### Task 3: `DetailChrome` for every pushed detail; Activity with a Back circle, a large title and day-grouped inset groups

**Files:**
- Modify: `…/app/PluginDestinations.kt`, which adds `DetailChrome`; `PluginTopControls` becomes `DetailTopControls`
- Modify: `…/app/MainActivity.kt`, the `"activity"` destination only
- Modify: `…/app/activity/ActivityScreen.kt`, `…/app/activity/ActivityRow.kt`
- Test: `app/src/test/kotlin/com/superin/app/activity/ActivityScreenTest.kt`, `app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt`

**Interfaces:**
- Consumes: `ScreenContent(title)` (Task 2), `insetGroupItem` (Task 1), `SuperinScaffold`, `SuperinRefreshBox`, `SectionHeader`, `InsetSeparator`, `rowMotion()`, `LocalChromeInsets`, `PluginControlsHeight`
- Produces: `@Composable internal fun DetailChrome(onBack: () -> Unit, onAskSuperin: (() -> Unit)?, @DrawableRes backIcon: Int = SdkR.drawable.superin_ic_chevron_left, backDescription: String = stringResource(SdkR.string.superin_cd_back), content: @Composable () -> Unit)` in `com.superin.app`. Task 5 uses it for the paywall.
- Produces: `fun ActivityScreen(state, bundled, apps, zone, today, onRefresh, onLoadMore, onRow, onErrorShown)`, with **no `onBack`**; `fun ActivityRoute(vm, bundled, apps, entitledAppIds, onOpen)`, also with no `onBack`; and `internal val ActivityTileSize = 40.dp`.

- [ ] **Step 1: Write the failing tests.** In `ShellNavigationTest.kt`, replace `the floating bar never covers Activity` with:

```kotlin
    @Test
    fun `Activity draws under the floating bar and keeps its rows above it`() {
        // F5 frames Activity (spec §4): no interim padding, so its list runs to the window's bottom.
        start()
        openActivityFromMyApps()

        val list = compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("Buy milk"))).getUnclippedBoundsInRoot()
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        assertEquals(root.bottom.value, list.bottom.value, 0.5f)
        val row = compose.onNodeWithText("Buy milk").getUnclippedBoundsInRoot()
        assertTrue("row ends at ${row.bottom}, bar starts at ${barTop()}", row.bottom <= barTop())
    }

    @Test
    fun `Activity has a Back circle over its large title, and Back returns to My apps`() {
        start()
        openActivityFromMyApps()

        val back = compose.onNodeWithContentDescription(string(com.superin.platform.sdk.R.string.superin_cd_back))
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val title = compose.onNode(hasText(string(R.string.activity_title)) and isHeading()).getUnclippedBoundsInRoot()
        assertTrue("title starts at ${title.top}, Back ends at ${back.bottom}", title.top >= back.bottom)
        // A detail, not an app: there is nothing to ask Superin about here.
        compose.onNodeWithContentDescription(string(R.string.cd_ask_superin)).assertDoesNotExist()

        compose.onNodeWithContentDescription(string(com.superin.platform.sdk.R.string.superin_cd_back)).performClick()
        compose.waitForIdle()
        compose.onNode(hasText(string(R.string.apps_title)) and isHeading()).assertIsDisplayed()
    }
```

  In `ActivityScreenTest.kt`:
  - In `show(…)`, delete the `onBack` parameter, and remove `onBack, ` from the `ActivityScreen(…)` call.
  - Delete the test `back calls onBack`. The shell test above replaces it.
  - Add:

```kotlin
    @Test fun `the large title is the list's first item`() {
        show(data())

        compose.onNode(hasScrollToIndexAction()).onChildren().onFirst()
            .assert(hasText(string(R.string.activity_title)) and isHeading())
    }

    @Test fun `a day's rows are one inset group under its header`() {
        show(data())

        val header = compose.onNodeWithText(string(R.string.chat_history_today)).getUnclippedBoundsInRoot()
        val row = compose.onNodeWithText("Buy milk").getUnclippedBoundsInRoot()
        assertTrue("header ${header.bottom} above row ${row.top}", header.bottom <= row.top)
    }
```

  Add the imports `androidx.compose.ui.test.assert`, `androidx.compose.ui.test.hasScrollToIndexAction`, `androidx.compose.ui.test.hasText`, `androidx.compose.ui.test.isHeading`, `androidx.compose.ui.test.onChildren`, `androidx.compose.ui.test.onFirst` and `androidx.compose.ui.test.getUnclippedBoundsInRoot`, plus `org.junit.Assert.assertTrue` if they are missing.

- [ ] **Step 2: Run them and watch them fail.**

  Run: `:app:testDebugUnitTest --tests "*ActivityScreenTest*" --tests "*ShellNavigationTest*"`

  Expected: compile FAIL on `ActivityScreen` (`onBack` is still a parameter). Once the call compiles, the large-title test fails (the title is in a `TopAppBar`, not the list), and so does the Back-circle test.

- [ ] **Step 3: Implement.** Dispatch `kta-compose-developer`.

  In `PluginDestinations.kt`, replace the `Box(Modifier.fillMaxSize()) { … }` body inside `pluginDestinations` with `DetailChrome(back, onAskSuperin) { entry.Content(platform, params) }`. Delete the `chrome` / `pluginChrome` locals there, then add:

```kotlin
/**
 * A pushed detail's frame (spec §2, §4): the shell's top chrome grows by the circles' row, the
 * content lays out under it, and the circles float over the content -- "‹" (a paywall's "✕") on the
 * left and, on a plugin, the Ask Superin avatar on the right. Plugin routes, Activity and the
 * paywall all go through it, so the three cannot drift.
 *
 * @param onAskSuperin null on a detail that is not an app (Activity, the paywall): no avatar circle.
 */
@Composable
internal fun DetailChrome(
    onBack: () -> Unit,
    onAskSuperin: (() -> Unit)?,
    @DrawableRes backIcon: Int = SdkR.drawable.superin_ic_chevron_left,
    backDescription: String = stringResource(SdkR.string.superin_cd_back),
    content: @Composable () -> Unit,
) {
    val chrome = LocalChromeInsets.current
    val detailChrome = remember(chrome) { chrome.add(WindowInsets(top = PluginControlsHeight)) }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalChromeInsets provides detailChrome) { content() }
        // Drawn after the content, so it floats over the list; placed under the shell's top chrome.
        DetailTopControls(
            onBack,
            onAskSuperin,
            backIcon,
            backDescription,
            Modifier.windowInsetsPadding(chrome.only(WindowInsetsSides.Top)),
        )
    }
}
```

  Rename `PluginTopControls` to `DetailTopControls` with this signature:

```kotlin
@Composable
private fun DetailTopControls(
    onBack: () -> Unit,
    onAskSuperin: (() -> Unit)?,
    @DrawableRes backIcon: Int,
    backDescription: String,
    modifier: Modifier = Modifier,
)
```

  Its `FloatingCircleButton` takes `backIcon` and `backDescription`. Its Ask circle becomes `onAskSuperin?.let { ask -> FloatingCircle(onClick = ask, …) { … } }`. Its KDoc becomes: "The detail's circles: Back (or a paywall's Close) on the left, Superin on the right when the detail is an app (spec §2). A scrolled detail shows only these -- the spec's known trade-off." Add `import androidx.annotation.DrawableRes`.

  In `MainActivity.kt`, replace the `composable("activity") { Box(Modifier.fillMaxSize().clearOfTabBar()) { ActivityRoute(…) } }` block with:

```kotlin
                // A pushed detail over My apps (spec §1, §4): Back circle, large title, under the bar.
                composable("activity") {
                    // The entry's lifecycle, as the plugin Back circle: a double tap pops once.
                    DetailChrome(onBack = dropUnlessResumed { navController.popBackStack() }, onAskSuperin = null) {
                        ActivityRoute(
                            activityViewModel,
                            bundled = bundled,
                            apps = storeState.apps,
                            entitledAppIds = entitledAppIds,
                            onOpen = openActivityTarget,
                        )
                    }
                }
```

  In `ActivityRow.kt`, add `internal val ActivityTileSize = 40.dp` above the composable, and use it in `AppTile(row.appId, bundled, apps, ActivityTileSize)`.

  Replace `ActivityRoute`, `ActivityScreen` and `ActivityList` in `ActivityScreen.kt` with:

```kotlin
/** The ViewModel is the shell's, like the Store's; every visit refreshes, so a return shows what happened since. */
@Composable
fun ActivityRoute(
    vm: ActivityViewModel,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    entitledAppIds: Set<String>?,
    onOpen: (ActivityTarget) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }
    ActivityScreen(
        state = state,
        bundled = bundled,
        apps = apps,
        zone = remember { ZoneId.systemDefault() },
        // Once per visit: a screen left open across midnight keeps yesterday's labels until re-entry. Accepted.
        today = remember { LocalDate.now() },
        onRefresh = vm::refresh,
        onLoadMore = vm::loadMore,
        onRow = { row -> onOpen(activityTarget(row, entitledAppIds, bundled.keys)) },
        onErrorShown = vm::errorShown,
    )
}

/**
 * Activity in the flat-frosted frame (spec §4): under the shell's Back circle ([DetailChrome]), a
 * large title, then each day's header over that day's rows as one inset group.
 */
@Composable
fun ActivityScreen(
    state: ScreenState<ActivityContent>,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    zone: ZoneId,
    today: LocalDate,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onRow: (ActivityOut) -> Unit,
    onErrorShown: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val data = state as? ScreenState.Data
    val title = stringResource(R.string.activity_title)
    SuperinScaffold(snackbarHostState = snackbar) { padding ->
        ScreenContent(
            state,
            onRetry = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
            title = title,
        ) { content, _ ->
            SuperinRefreshBox(state.isRefreshing, onRefresh, padding.calculateTopPadding(), Modifier.fillMaxSize()) {
                ActivityList(content, title, bundled, apps, zone, today, padding, onLoadMore, onRow)
            }
        }
    }
    SuperinMessageSnackbar(
        data?.error,
        snackbar,
        onShown = onErrorShown,
        onRetry = onRefresh.takeIf { data?.reloadFailed == true },
    )
}

@Composable
private fun ActivityList(
    content: ActivityContent,
    title: String,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    zone: ZoneId,
    today: LocalDate,
    padding: PaddingValues,
    onLoadMore: () -> Unit,
    onRow: (ActivityOut) -> Unit,
) {
    val days = remember(content.items, zone) { activityDays(content.items, zone) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item(key = "title") { LargeTitle(title) }
        if (days.isEmpty()) {
            // An item, so the pull still reaches the refresh box through the list's nested scroll.
            item(key = "empty") {
                Column(rowMotion().fillParentMaxHeight(), verticalArrangement = Arrangement.Center) {
                    IllustratedState(
                        pose = MascotPose.Rest,
                        title = stringResource(R.string.activity_empty_title),
                        body = stringResource(R.string.activity_empty_body),
                    )
                }
            }
        }
        days.forEach { (day, rows) ->
            item(key = "day-$day") { SectionHeader(dayLabel(day, today, zone), rowMotion()) }
            itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                Column(rowMotion().insetGroupItem(index, rows.size)) {
                    if (index > 0) InsetSeparator(startIndent = ActivityTextIndent)
                    ActivityRow(row, bundled, apps, onClick = { onRow(row) })
                }
            }
        }
        if (content.nextCursor != null) {
            item(key = "more") { SuperinLoadMoreRow(onLoadMore, rowMotion()) }
        }
    }
}

/** Where a row's text starts (ListItem's 16 dp, the tile, its 16 dp gap), so separators line up with it. */
private val ActivityTextIndent = Spacing.base + ActivityTileSize + Spacing.base
```

  Then:
  - Update `PreviewScreen` to call `ActivityScreen(state, emptyMap(), emptyList(), previewZone, previewToday, {}, {}, {}, {})`.
  - Delete the imports `ExperimentalFoundationApi`, `ExperimentalMaterial3Api`, `TopAppBar`, `IconButton`, `Icon`, `PullToRefreshBox`, `rememberScrollState`, `verticalScroll`, `background`, `heading`, `semantics`, `painterResource` and `SnackbarHost`, as `ktlintFormat` would.
  - Add `itemsIndexed`, `PaddingValues`, `LargeTitle`, `SectionHeader`, `InsetSeparator`, `SuperinScaffold`, `SuperinRefreshBox`, `insetGroupItem` and `rowMotion`.

- [ ] **Step 4: Run `:app`.**

  Run: `:app:testDebugUnitTest`

  Expected: PASS. Every other `ActivityScreenTest` passes unchanged:
  - Day headers are now `SectionHeader`s, which keep heading semantics in natural case, so `onNodeWithText(dayLabel)` still matches.
  - Load more, retry and the snackbar are unchanged.

  `ShellNavigationTest`'s plugin-route tests pass through `DetailChrome` unchanged, and `PluginRouteParamsTest` passes too.

- [ ] **Step 5: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh ktlintFormat
git add app/src/main/kotlin/com/superin/app/PluginDestinations.kt app/src/main/kotlin/com/superin/app/MainActivity.kt app/src/main/kotlin/com/superin/app/activity/ActivityScreen.kt app/src/main/kotlin/com/superin/app/activity/ActivityRow.kt app/src/test/kotlin/com/superin/app/activity/ActivityScreenTest.kt app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt
git diff --cached --stat
git commit -m "feat(activity): Activity under a Back circle with a large title and each day as an inset group; one DetailChrome for every pushed detail" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 4: Profile — large title, identity, "Your plan", Settings with trailing values, Privacy, the red group

**Files:**
- Modify: `…/app/ProfileScreen.kt`
- Modify: `…/app/MainActivity.kt`, the `"profile"` destination only
- Test: `app/src/test/kotlin/com/superin/app/ProfileScreenTest.kt`

**Interfaces:**
- Consumes: `SettingsRow(value, chevron)` (Task 1), `SuperinScaffold`, `LargeTitle`, `InsetGroup`, `InsetSeparator`, `SectionHeader`, `AnimatedRow`, `semanticsOnlyWhen`, `Motion`
- Produces: `ProfileScreen`'s and `ProfileRoute`'s signatures are unchanged.

- [ ] **Step 1: Update and add the tests.** In `ProfileScreenTest.kt`:
  - Replace `the plan pill reads Free with no plan and Premium for a subscriber` with:

```kotlin
    @Test
    fun `the plan reads Free with no plan, once -- the pill left the identity row`() {
        show(entitlement = null)

        compose.onAllNodesWithText(string(R.string.profile_plan_free)).assertCountEquals(1)
        compose.onNodeWithText(string(R.string.store_badge_premium), substring = true).assertDoesNotExist()
    }
```

  - In `the plan pill reads Premium when the plan is active`, rename it to `the plan reads Premium when the plan is active` and use `onNodeWithText(string(R.string.store_badge_premium), substring = true)`.
  - Replace `the delete row sits under the Privacy header and opens the dialog`'s ordering assertion and name with this, keeping its dialog half:

```kotlin
    @Test
    fun `the red group follows Privacy -- sign out, then delete account, which opens the dialog`() {
        showScreen()

        val header = compose.onNodeWithText(string(R.string.profile_section_privacy), ignoreCase = true)
            .getUnclippedBoundsInRoot()
        val terms = compose.onNodeWithText(string(R.string.settings_terms)).getUnclippedBoundsInRoot()
        val signOut = compose.onNodeWithText(string(R.string.settings_sign_out)).getUnclippedBoundsInRoot()
        val delete = compose.onNodeWithText(string(R.string.settings_delete_account))
            .assert(hasClickAction())
            .getUnclippedBoundsInRoot()
        assertTrue(header.top < terms.top && terms.top < signOut.top && signOut.top < delete.top)
```

  and keep the rest of the original test body from its `performScrollTo()`/`performClick()` onward.
  - Add:

```kotlin
    @Test
    fun `Profile opens on its large title`() {
        showScreen()

        compose.onNode(hasText(string(R.string.profile_title)) and isHeading()).assertExists()
    }

    @Test
    fun `appearance and language show their value at the trailing end of their own row`() {
        showScreen(selectedLanguage = "vi", appearance = Appearance.Dark)

        for ((name, value) in listOf(
            R.string.settings_appearance to R.string.settings_appearance_dark,
            R.string.settings_language to R.string.settings_language_vi,
        )) {
            val n = compose.onNodeWithText(string(name), useUnmergedTree = true).getUnclippedBoundsInRoot()
            val v = compose.onNodeWithText(string(value), useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertEquals("one row", n.top.value, v.top.value, 1f)
            assertTrue("value trails", v.left > n.right)
        }
    }
```

  `sign out is one full-width button, like the rows above it` stays as it is: sign out is a `SettingsRow` in an `InsetGroup`, so it spans the terms row exactly. The notifications tests stay as they are, because the row keeps its texts and opens the same settings.

- [ ] **Step 2: Run them and watch them fail.**

  Run: `:app:testDebugUnitTest --tests "*ProfileScreenTest*"`

  Expected:
  - the Free count is 2, not 1;
  - the red-group order fails (delete sits above sign out);
  - the large title and the trailing value fail.

- [ ] **Step 3: Implement.** Dispatch `kta-compose-developer`. In `ProfileScreen.kt`, replace the body of `ProfileScreen` from `val snackbar = remember { SnackbarHostState() }` through the end of the `Box(…) { … }`:

```kotlin
    val snackbar = remember { SnackbarHostState() }
    val red = MaterialTheme.colorScheme.error
    // Drawn under the floating chrome (spec §2, §4 Profile): the scaffold's padding sits inside the
    // scroll, so the column runs under the tab bar and its last line still scrolls clear of it.
    SuperinScaffold(snackbarHostState = snackbar) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(bottom = Spacing.xl),
        ) {
            LargeTitle(stringResource(R.string.profile_title))
            IdentityGroup(state.displayName, state.email)

            // Directly under identity, because the plan is what people open this tab for. Its own
            // entry point rather than a Store-only one: a user who never opens the Store still has to
            // be able to find it. A subscriber sees Manage instead of an offer to buy it again.
            SectionHeader(stringResource(R.string.profile_plan_title))
            PlanGroup(entitlement, onUpgrade, onManageSubscription)

            SectionHeader(stringResource(R.string.profile_section_settings))
            InsetGroup {
                SettingsRow(
                    headline = stringResource(R.string.settings_appearance),
                    onClick = { choosingAppearance = true },
                    value = stringResource(appearance.labelRes),
                    chevron = true,
                )
                InsetSeparator()
                // One row naming the setting and its value, not three radios under a generic header.
                SettingsRow(
                    headline = stringResource(R.string.settings_language),
                    onClick = { choosingLanguage = true },
                    value = LANGUAGES.find { it.tag == selectedLanguage }?.let { stringResource(it.labelRes) },
                    chevron = true,
                )
                // Reminders and Todo pushes silently never arrive while notifications are off, so the
                // way back is a row of its own, its headline in red: the group's last row, easing in.
                AnimatedVisibility(!notificationsEnabled, enter = Motion.rowEnter, exit = Motion.rowExit) {
                    Column {
                        InsetSeparator()
                        SettingsRow(
                            headline = stringResource(R.string.settings_notifications_off),
                            onClick = onOpenNotificationSettings,
                            supporting = stringResource(R.string.settings_notifications_off_body),
                            headlineColor = red,
                            chevron = true,
                        )
                    }
                }
            }

            SectionHeader(stringResource(R.string.profile_section_privacy))
            InsetGroup {
                SettingsRow(stringResource(R.string.settings_privacy), onClick = onOpenPrivacy, chevron = true)
                InsetSeparator()
                SettingsRow(stringResource(R.string.settings_terms), onClick = onOpenTerms, chevron = true)
            }

            // The red group (spec §4): sign out, then the one irreversible line, which a dialog confirms.
            InsetGroup(Modifier.padding(top = Spacing.xl)) {
                SettingsRow(stringResource(R.string.settings_sign_out), onClick = onSignOut, headlineColor = red)
                InsetSeparator()
                SettingsRow(
                    stringResource(R.string.settings_delete_account),
                    onClick = { confirming = true },
                    headlineColor = red,
                )
            }

            Text(
                stringResource(R.string.profile_version, versionName),
                Modifier.fillMaxWidth().padding(top = Spacing.base),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
    SuperinMessageSnackbar(state.deleteError, snackbar, onShown = onClearDeleteError)
```

  The three dialog blocks that follow stay exactly as they are.

  Replace `NotificationsOffCard` and `PlanCard` with:

```kotlin
/** The account: initials on tint-soft, the name and the email -- one stop for TalkBack. */
@Composable
private fun IdentityGroup(displayName: String?, email: String?) {
    val c = SuperinTheme.colors
    val name = displayName?.takeIf { it.isNotBlank() }
    val mail = email?.takeIf { it.isNotBlank() }
    InsetGroup {
        Row(
            Modifier.fillMaxWidth().padding(Spacing.base).semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (name != null || mail != null) {
                // Decorative next to the visible name, so cleared: the initials would be read before it.
                Box(
                    Modifier.size(AvatarSize).clearAndSetSemantics {}.background(c.tintSoft, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(initialsOf(name, mail), style = MaterialTheme.typography.titleMedium, color = c.tint)
                }
                Column(Modifier.weight(1f).padding(start = Spacing.md)) {
                    Text(name ?: mail.orEmpty(), style = MaterialTheme.typography.titleMedium)
                    // Only when it adds something the name line does not already say.
                    if (mail != null && mail != name) {
                        Text(
                            mail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Icon(
                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_account_circle),
                    contentDescription = null,
                    modifier = Modifier.size(AvatarSize),
                    tint = c.tint,
                )
                Text(
                    stringResource(R.string.profile_signed_in),
                    Modifier.weight(1f).padding(start = Spacing.md),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

private val AvatarSize = 48.dp

/**
 * "Your plan" (spec §4): the plan and, once it is known, the allowance with its bar and reset line --
 * one stop for TalkBack -- then the one action that goes with the plan, in tint. Manage is the row
 * Play policy requires a subscriber can find; everyone else gets the upgrade. The two cross-fade
 * when the plan arrives, and only the current one is spoken.
 *
 * @param entitlement null (not asked yet, or the ask failed) renders as free and without the usage.
 */
@Composable
private fun PlanGroup(entitlement: EntitlementOut?, onUpgrade: () -> Unit, onManage: () -> Unit) {
    val premium = entitlement?.takeIf { it.premiumActive }
    InsetGroup {
        Column(Modifier.fillMaxWidth().padding(Spacing.base).semantics(mergeDescendants = true) {}) {
            val plan = stringResource(if (premium != null) R.string.store_badge_premium else R.string.profile_plan_free)
            val until = premium?.let { activeUntilText(it.premiumUntil) }
            Text(
                if (until != null) stringResource(R.string.profile_plan_detail, plan, until) else plan,
                style = MaterialTheme.typography.bodyLarge,
            )
            AnimatedRow(entitlement) { AllowanceLines(it) }
        }
        InsetSeparator()
        Crossfade(premium != null, animationSpec = Motion.fast(), label = "planAction") { subscriber ->
            Box(Modifier.semanticsOnlyWhen(subscriber == (premium != null))) {
                SettingsRow(
                    stringResource(if (subscriber) R.string.billing_manage else R.string.profile_upgrade),
                    onClick = if (subscriber) onManage else onUpgrade,
                    headlineColor = MaterialTheme.colorScheme.primary,
                    chevron = true,
                )
            }
        }
    }
}
```

  In `AllowanceLines`, give the bar's `animateFloatAsState(…)` the shared spec: `animateFloatAsState(…, animationSpec = Motion.medium(), label = "allowanceUsed")`.

  Then fix the imports:
  - Delete the imports `AnimatedVisibility` (it comes back as the `ColumnScope` overload, which needs the same import, so keep it if `ktlintFormat` flags it as used), `ExperimentalMaterial3Api`, `OutlinedButton`, `SnackbarHost`, `TopAppBar`, `RaisedCard`, `StatusPill` and `StatusTone`, and the `@OptIn(ExperimentalMaterial3Api::class)` on `ProfileScreen`.
  - Add `androidx.compose.animation.Crossfade`, `com.superin.platform.sdk.ui.AnimatedRow`, `InsetGroup`, `InsetSeparator`, `LargeTitle`, `SuperinScaffold`, `com.superin.platform.sdk.ui.theme.Motion` and `com.superin.platform.sdk.ui.theme.semanticsOnlyWhen`.

  In `MainActivity.kt`, replace `composable("profile") { Box(Modifier.fillMaxSize().clearOfTabBar()) { ProfileRoute(…) } }` with the same `ProfileRoute(…)` call directly in the `composable("profile") { … }` block. It now draws under the bar through `SuperinScaffold`.

- [ ] **Step 4: Run `:app`.**

  Run: `:app:testDebugUnitTest`

  Expected: PASS.
  - Every `ProfileScreenTest` passes, including the dialogs, recreation, delete-in-flight, the notifications row and the locale tests.
  - `ShellNavigationTest`'s `Profile's last line scrolls clear of the floating bar` passes through the scaffold's padding, as do the two paywall-from-Profile tests, which reach `profile_upgrade` through `performScrollTo()`.

- [ ] **Step 5: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh :platform-sdk:recordRoborazziDebug ktlintFormat
git add app/src/main/kotlin/com/superin/app/ProfileScreen.kt app/src/main/kotlin/com/superin/app/MainActivity.kt app/src/test/kotlin/com/superin/app/ProfileScreenTest.kt
git diff --cached --stat
git commit -m "feat(profile): large title, identity, your plan, settings with their values, privacy and the red group in inset groups" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 5: Paywall — "✕" circle, mascot hero, benefits with checks, full-width Subscribe; `clearOfTabBar` deleted

**Files:**
- Modify: `…/app/billing/BillingScreen.kt`
- Modify: `…/app/MainActivity.kt`, the `"billing…"` destination only
- Modify: `…/app/CapsuleTabBar.kt`, which deletes `clearOfTabBar`
- Modify: `app/src/main/res/values/strings.xml` and `app/src/main/res/values-vi/strings.xml`: add `billing_cd_close`, delete `billing_title`
- Test: `app/src/test/kotlin/com/superin/app/billing/BillingScreenTest.kt`, `app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt`

**Interfaces:**
- Consumes: `DetailChrome` (Task 3), `SuperinScaffold`, `InsetGroup`, `RaisedCard`, `animatedEnabled`, `semanticsOnlyWhen`, `Motion`
- Produces: `fun BillingRoute(viewModel: BillingViewModel, onPurchased: () -> Unit)` and `fun BillingScreen(uiState, onSubscribe, onManageSubscription, onRetry, onRestore, onErrorShown)`. **Both lose `onClose`.** `internal fun BillingSuccess(onContinue, reduceMotion)` is unchanged.
- Strings: `billing_cd_close` is EN "Close" and VI "Đóng".

- [ ] **Step 1: Update and add the tests.**

  In `BillingScreenTest.kt`:
  - Delete every `onClose = {},` line: `sed -i '/^ *onClose = {},$/d' app/src/test/kotlin/com/superin/app/billing/BillingScreenTest.kt`.
  - In `the catalogue opens with the hero headline`, delete the last two lines (the comment "The bar keeps its title…" and the `billing_title` assertion).
  - Add:

```kotlin
    @Test
    fun `Subscribe is a full-width capsule under its plan's name and price`() {
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(products = listOf(product), loading = false, available = true),
                    onSubscribe = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                    onErrorShown = {},
                )
            }
        }

        val name = compose.onNodeWithText(product.title).getUnclippedBoundsInRoot()
        val subscribe = compose.onNodeWithText(string(com.superin.app.R.string.billing_subscribe)).getUnclippedBoundsInRoot()
        assertTrue("Subscribe ${subscribe.top} under the name ${name.bottom}", subscribe.top >= name.bottom)
        assertEquals("starts where the name does", name.left.value, subscribe.left.value, 1f)
        assertTrue("at least 48 dp", subscribe.height >= 48.dp)
    }
```

  In `ShellNavigationTest.kt`:
  - `billing_title` is read at **four** sites in this file. Swap every one to `R.string.billing_hero_title`:
    - the `PromptingEntry` fixture's `AppPrompt(R.string.billing_title, sendNow = false)` (about line 122), where any string serves as a prompt;
    - the paywall assertions at about lines 653 and 742 (`onNodeWithText(string(R.string.billing_title))`), the second in `a paywall opened from Profile installs nothing`;
    - `val prompt = string(R.string.billing_title)` at about line 669.
  - Then `grep -n billing_title app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt` must print nothing.
  - In `leaving the paywall drops the Install that opened it`, change the Back tap to `compose.onNodeWithContentDescription(string(R.string.billing_cd_close)).performClick()`.
  - Delete `under the interim padding a screen's own imePadding lands on the keyboard, not a bar above it`, because the function it pins is deleted.
  - Add:

```kotlin
    @Test
    fun `the paywall closes from its Close circle, which has no Ask Superin beside it`() {
        start()
        tap(R.string.tab_profile)
        compose.onNodeWithText(string(R.string.profile_upgrade)).performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithContentDescription(string(R.string.cd_ask_superin)).assertDoesNotExist()
        compose.onNodeWithContentDescription(string(R.string.billing_cd_close)).assertHeightIsAtLeast(48.dp).performClick()
        compose.waitForIdle()
        compose.onNode(hasText(string(R.string.profile_title)) and isHeading()).assertIsDisplayed()
    }
```

- [ ] **Step 2: Run them and watch them fail.**

  Run: `:app:testDebugUnitTest --tests "*BillingScreenTest*" --tests "*ShellNavigationTest*"`

  Expected: compile FAIL on `onClose` (still required) and on `R.string.billing_cd_close`.

- [ ] **Step 3: Implement.** Dispatch `kta-compose-developer`.

  Strings:
  - In `values/strings.xml`, add `<string name="billing_cd_close">Close</string>` beside the other `billing_` strings and delete the `billing_title` line.
  - In `values-vi/strings.xml`, add `<string name="billing_cd_close">Đóng</string>` and delete `billing_title`.
  - Afterwards, `grep -rn "billing_title" app/src apps` must print nothing. Its only readers were `BillingScreen.kt`'s app bar, `BillingScreenTest` and the four `ShellNavigationTest` sites above.

  `BillingRoute`: delete the `onClose` parameter and its KDoc mention. Replace the `if (purchased) … else …` with:

```kotlin
    // The success "peak" cross-fades in over the paywall; only the screen on top is spoken.
    AnimatedContent(
        purchased,
        transitionSpec = {
            fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
        },
        label = "paywallSuccess",
    ) { done ->
        Box(Modifier.semanticsOnlyWhen(done == purchased)) {
            if (done) {
                BillingSuccess(onContinue = onPurchased)
            } else {
                BillingScreen(
                    uiState = uiState,
                    onSubscribe = { product -> activity?.let { viewModel.subscribe(it, product) } },
                    onManageSubscription = { uriHandler.openUri(MANAGE_SUBSCRIPTION_URL) },
                    onRetry = viewModel::refreshCatalog,
                    onRestore = viewModel::restore,
                    onErrorShown = viewModel::errorShown,
                )
            }
        }
    }
```

  `BillingSuccess`: change `animationSpec = spring(),` (and its comment) to `animationSpec = Motion.medium(),`. Wrap its `Column(…)` in the scaffold, so the CTA clears the floating bar:

```kotlin
    SuperinScaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = Spacing.screenMargin, vertical = Spacing.base),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // … the existing two children, unchanged except the title style below …
        }
    }
```

  Change the success title's style to `MaterialTheme.typography.headlineLarge`, which is spec §1's Title 1.

  Replace `BillingScreen`, `BillingActive`, `BillingProductCard`, `BillingHero` and `BillingBenefits` with:

```kotlin
/** Which paywall body is up: the four are mutually exclusive, and the swap between them cross-fades. */
private enum class PaywallView { Active, Loading, Unavailable, Catalogue }

/**
 * @param uiState everything the screen renders, in one value. [BillingUiState.loading]
 *   shows a spinner until Play answers, so a slow connect never reads as a failure. Then
 *   [BillingUiState.available] gates the catalogue: false withholds the whole list (and its
 *   Subscribe buttons) in favour of the unavailable message and [onRetry], because a store
 *   the app cannot reach must offer no dead button to press. An active
 *   [BillingUiState.entitlement] outranks all of these; null renders exactly like a free user.
 *
 * Laid out under the shell's Close circle ([com.superin.app.DetailChrome]) and the floating bar.
 * The Close circle also floats over [BillingSuccess]: the shell owns it, so a user who just paid
 * can leave by it as well as by Continue.
 */
@Composable
fun BillingScreen(
    uiState: BillingUiState,
    onSubscribe: (BillingProduct) -> Unit,
    onManageSubscription: () -> Unit,
    onRetry: () -> Unit,
    onRestore: () -> Unit,
    onErrorShown: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    // A subscriber gets their plan in place of the catalogue, never a second Subscribe.
    val premium = uiState.entitlement?.takeIf { it.premiumActive }
    val view = when {
        premium != null -> PaywallView.Active
        uiState.loading -> PaywallView.Loading
        !uiState.available -> PaywallView.Unavailable
        else -> PaywallView.Catalogue
    }
    SuperinScaffold(snackbarHostState = snackbar) { padding ->
        AnimatedContent(
            view,
            transitionSpec = {
                fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                    SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
            },
            label = "paywall",
        ) { shown ->
            val spoken = Modifier.semanticsOnlyWhen(shown == view)
            when (shown) {
                PaywallView.Active ->
                    BillingActive(premium?.premiumUntil, onManageSubscription, spoken.fillMaxSize().padding(padding))
                PaywallView.Loading -> SuperinLoading(spoken.fillMaxSize().padding(padding))
                PaywallView.Unavailable -> SuperinErrorRetry(
                    UserMessage(R.string.billing_unavailable),
                    onRetry,
                    spoken.fillMaxSize().padding(padding),
                )
                PaywallView.Catalogue -> BillingCatalogue(uiState, padding, onSubscribe, onRestore, spoken)
            }
        }
    }
    SuperinMessageSnackbar(uiState.error, snackbar, onShown = onErrorShown)
}

/** The offer: the mascot hero, what Premium buys, a card per plan, Play's renewal terms and Restore. */
@Composable
private fun BillingCatalogue(
    uiState: BillingUiState,
    padding: PaddingValues,
    onSubscribe: (BillingProduct) -> Unit,
    onRestore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = padding) {
        // A purchase or restore in flight: the bar eases in and out rather than snapping.
        item(key = "progress") {
            AnimatedVisibility(uiState.inFlight, enter = Motion.rowEnter, exit = Motion.rowExit) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin))
            }
        }
        item(key = "hero") { BillingHero() }
        item(key = "benefits") { BillingBenefits() }
        items(uiState.products, key = { it.id }) { product ->
            // A purchase already in flight disables every Subscribe: the stub turns one tap into one
            // purchase, and a second tap mid-verify would stack a second unacknowledged purchase.
            BillingProductCard(
                product,
                enabled = !uiState.inFlight,
                onSubscribe = onSubscribe,
                modifier = rowMotion().padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm),
            )
        }
        // Play's Subscriptions policy: renewal terms and how to cancel, on the offer itself.
        item(key = "terms") {
            Text(
                stringResource(R.string.billing_renewal_terms),
                Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // For a purchase this Google account already owns -- a reinstall, a new phone.
        item(key = "restore") {
            TextButton(
                onClick = onRestore,
                enabled = !uiState.inFlight,
                colors = ButtonDefaults.textButtonColors().animatedEnabled(!uiState.inFlight),
                modifier = Modifier.padding(horizontal = Spacing.sm).height(ButtonHeight),
            ) {
                Text(stringResource(R.string.billing_restore))
            }
        }
    }
}

/** A subscriber's plan, and the way to manage or cancel it that Play policy requires. */
@Composable
private fun BillingActive(premiumUntil: String?, onManage: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(Spacing.screenMargin),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // … the existing body, unchanged: mascot, Premium pill, title, until line, outlined Manage …
    }
}

/** One plan: its name, its price in tint, and a full-width tint capsule (spec §4 Paywall). */
@Composable
private fun BillingProductCard(
    product: BillingProduct,
    enabled: Boolean,
    onSubscribe: (BillingProduct) -> Unit,
    modifier: Modifier = Modifier,
) {
    RaisedCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.base)) {
            Text(product.title, style = MaterialTheme.typography.titleMedium)
            Text(
                priceText(product),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Button(
                onClick = { onSubscribe(product) },
                enabled = enabled,
                shape = PillShape,
                colors = ButtonDefaults.buttonColors().animatedEnabled(enabled),
                // Height after the padding, so the gap is not counted inside the 48 dp target.
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.md).height(ButtonHeight),
            ) {
                Text(stringResource(R.string.billing_subscribe))
            }
        }
    }
}

/** Superin presenting the plan: the 3D mascot and a Title 1 headline. */
@Composable
private fun BillingHero() {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin, vertical = Spacing.base),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MascotArt(MascotPose.Present, Modifier.size(HeroSize))
        Text(
            stringResource(R.string.billing_hero_title),
            style = MaterialTheme.typography.headlineLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Spacing.md).semantics { heading() },
        )
    }
}

/** What Premium buys: one inset group, a tint check on each row (spec §4 Paywall). */
@Composable
private fun BillingBenefits() {
    InsetGroup {
        listOf(R.string.billing_benefit_apps, R.string.billing_benefit_messages).forEachIndexed { index, benefit ->
            if (index > 0) InsetSeparator(startIndent = BenefitTextIndent)
            Row(
                Modifier.fillMaxWidth().padding(Spacing.base),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                Icon(
                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_check),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(CheckSize),
                )
                Text(stringResource(benefit), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

private val ButtonHeight = 48.dp
private val HeroSize = 120.dp
private val CheckSize = 24.dp

/** The row's padding, the check and its gap: where the benefit text starts. */
private val BenefitTextIndent = Spacing.base + CheckSize + Spacing.md
```

  Then:
  - Update the previews' `BillingScreen(…)` call by dropping `onClose = {},`.
  - Delete the imports `ExperimentalMaterial3Api`, `IconButton`, `TopAppBar`, `SnackbarHost` and `spring`.
  - Add `AnimatedContent`, `SizeTransform`, `VisibilityThreshold`, `fadeIn`, `fadeOut`, `togetherWith`, `ButtonDefaults`, `IntSize`, `InsetGroup`, `InsetSeparator`, `SuperinScaffold`, `Motion`, `animatedEnabled`, `rowMotion` and `semanticsOnlyWhen`.

  `MainActivity.kt`: replace the billing destination's `Box(Modifier.fillMaxSize().clearOfTabBar()) { BillingRoute(…) }` with:

```kotlin
                    // The paywall's way out is a Close circle where Back sits (spec §4), with no Ask beside it.
                    DetailChrome(
                        onBack = dropUnlessResumed { navController.popBackStack() },
                        onAskSuperin = null,
                        backIcon = SdkR.drawable.superin_ic_close,
                        backDescription = stringResource(R.string.billing_cd_close),
                    ) {
                        BillingRoute(billingViewModel, onPurchased = { navController.popBackStack() })
                    }
```

  If `MainActivity.kt` does not already alias the SDK's `R`, add `import com.superin.platform.sdk.R as SdkR`.

  `CapsuleTabBar.kt`: delete `clearOfTabBar()` and its KDoc. Run `grep -rn "clearOfTabBar\|interim padding\|interim rule" app/src`. Every hit left must be a comment, and each one is rewritten to describe the present: "every route draws under the floating bar and pads by `LocalChromeInsets`". `ktlintFormat` removes the imports that only `clearOfTabBar` used.

- [ ] **Step 4: Run `:app` and the androidTest compile.**

  Run: `:app:testDebugUnitTest :app:assembleDebugAndroidTest`

  Expected: PASS.
  - Every `BillingScreenTest` passes: the spinner, unavailable, active, Restore, snackbar and benefit-copy tests.
  - `ShellNavigationTest` passes, including `the paywall's last row scrolls clear of the floating bar` (the catalogue `LazyColumn` pads by the chrome) and `a premium Install finishes itself once the purchase verifies`.

- [ ] **Step 5: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh ktlintFormat
git add app/src/main/kotlin/com/superin/app/billing/BillingScreen.kt app/src/main/kotlin/com/superin/app/MainActivity.kt app/src/main/kotlin/com/superin/app/CapsuleTabBar.kt app/src/main/res/values/strings.xml app/src/main/res/values-vi/strings.xml app/src/test/kotlin/com/superin/app/billing/BillingScreenTest.kt app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt
git diff --cached --stat
git commit -m "feat(billing): the paywall under a Close circle -- mascot hero, benefits with checks, full-width Subscribe, success cross-fade; the interim tab-bar padding is gone" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 6: Sign-in, intro and first-apps — Title 1, inset groups, a capsule Google button, capsule page dots, check rows

**Files:**
- Modify: `…/app/auth/SignInScreen.kt`, `…/app/auth/IntroScreen.kt`, `…/app/store/FirstAppsScreen.kt`
- Test: `app/src/test/kotlin/com/superin/app/auth/SignInScreenTest.kt`, `app/src/test/kotlin/com/superin/app/auth/IntroScreenTest.kt`, `app/src/test/kotlin/com/superin/app/store/FirstAppsScreenTest.kt`

**Interfaces:**
- Consumes: `InsetGroup`, `InsetSeparator`, `insetGroupItem`, `AnimatedRow`, `animatedColor`, `animatedEnabled`, `semanticsOnlyWhen`, `Motion`
- Produces: every public signature is unchanged (`SignInScreen`, `SignInContent`, `IntroScreen`, `FirstAppsScreen`, `FirstAppsGate`).

- [ ] **Step 1: Write the failing tests.** Append to `SignInScreenTest.kt`:

```kotlin
    @Test
    fun `the brand name is a Title 1 heading`() {
        compose.setContent { SuperinTheme { SignInScreen(state = SignInUiState.Idle, onSignIn = {}) } }

        compose.onNode(hasText(string(R.string.app_name)) and isHeading()).assertExists()
    }

    @Test
    fun `a sign-in failure says why, and the in-flight button speaks one state`() {
        var state by mutableStateOf<SignInUiState>(SignInUiState.Error(UserMessage(R.string.sign_in_no_google_account)))
        compose.setContent { SuperinTheme { SignInScreen(state = state, onSignIn = {}) } }
        compose.onNodeWithText(
            string(R.string.sign_in_error, string(R.string.sign_in_no_google_account)),
        ).assertIsDisplayed()

        compose.runOnUiThread { state = SignInUiState.Loading }
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.sign_in_google_button)).assertDoesNotExist()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
    }
```

  Append to `FirstAppsScreenTest.kt`:

```kotlin
    @Test fun `Start is a full-width button above a full-width Skip`() {
        showScreen()

        val start = compose.onNodeWithText(string(R.string.first_apps_start)).getUnclippedBoundsInRoot()
        val skip = compose.onNodeWithText(string(R.string.first_apps_skip)).getUnclippedBoundsInRoot()
        assertTrue("Start ${start.bottom} above Skip ${skip.top}", start.bottom <= skip.top)
        assertEquals(start.width.value, skip.width.value, 1f)
    }
```

  `IntroScreenTest` gets no new test: the dot's contrast is a colour pin that `ColorSchemeContrastTest` already has (`outline/background (ring, non-text)` at 3:1), and the page indicator's one-node semantics test stays.

  Add the imports the new tests need: `hasText`, `isHeading`, `hasProgressBarRangeInfo`, `ProgressBarRangeInfo`, `getValue`, `setValue`, `mutableStateOf`, `UserMessage`, `getUnclippedBoundsInRoot`, `assertTrue` and `assertEquals`.

- [ ] **Step 2: Run them and watch them fail.**

  Run: `:app:testDebugUnitTest --tests "*SignInScreenTest*" --tests "*FirstAppsScreenTest*"`

  Expected:
  - The heading test fails, because `app_name` is not a heading.
  - The in-flight test fails mid-cross-fade if both labels are spoken. It may pass already; it is the guard.
  - The Start/Skip test fails, because they share one row.

- [ ] **Step 3: Implement.** Dispatch `kta-compose-developer`.

  `SignInScreen.kt`, in `SignInContent`:
  - Change the root `Column`'s `.padding(Spacing.screenMargin)` to `.padding(vertical = Spacing.screenMargin)`, so the inset group spans the width as the kit assumes. Give the brand, tagline and action column their own `padding(horizontal = Spacing.screenMargin)`.
  - Change the `app_name` text to `style = MaterialTheme.typography.headlineLarge` with `modifier = Modifier.padding(top = Spacing.base).semantics { heading() }`.
  - Replace the feature-rows `Column` with:

```kotlin
        // The value props as one inset group (spec §4 Sign-in).
        InsetGroup(Modifier.padding(top = Spacing.xl)) {
            FeatureRow(com.superin.platform.sdk.R.drawable.superin_ic_auto_awesome, R.string.sign_in_feature_answers)
            InsetSeparator(startIndent = FeatureTextIndent)
            FeatureRow(com.superin.platform.sdk.R.drawable.superin_ic_extension, R.string.sign_in_feature_apps)
        }
```

  - Replace the error `AnimatedVisibility { … }` with the SDK's held row, which eases in and out and keeps showing the message while it leaves:

```kotlin
            AnimatedRow((state as? SignInUiState.Error)?.message) { message ->
                Text(
                    stringResource(R.string.sign_in_error, message.resolve()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.md),
                )
            }
```

  Replace `FeatureRow` and `GoogleSignInButton` with:

```kotlin
/** An icon on a tint-soft square, then a label -- one value-prop row of the group. */
@Composable
private fun FeatureRow(@DrawableRes icon: Int, @StringRes label: Int) {
    Row(
        Modifier.fillMaxWidth().padding(Spacing.base),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Box(
            Modifier.size(FeatureIconBox).background(SuperinTheme.colors.tintSoft, MaterialTheme.shapes.medium),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(FeatureIconSize),
            )
        }
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

private val FeatureIconBox = 36.dp
private val FeatureIconSize = 20.dp
private val FeatureTextIndent = Spacing.base + FeatureIconBox + Spacing.md

/**
 * Google's sign-in button (spec §4): a capsule on the card colour with a 1 px `outline` stroke --
 * white in light, as Google's light neutral button; Google's dark neutral in dark -- carrying the
 * 4-colour "G" and its label. Disabled while [loading] guards the credential sheet against a second
 * tap; the label cross-fades to a spinner, and only the one on screen is spoken.
 */
@Composable
private fun GoogleSignInButton(loading: Boolean, onSignIn: () -> Unit) {
    val c = SuperinTheme.colors
    Button(
        onClick = onSignIn,
        enabled = !loading,
        shape = PillShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = c.card,
            contentColor = c.label,
            // Held steady while disabled -- the spinner, not a grey-out, signals work.
            disabledContainerColor = c.card,
            disabledContentColor = c.label,
        ),
        border = BorderStroke(GoogleStroke, c.outline),
        modifier = Modifier.fillMaxWidth().height(GoogleButtonHeight),
    ) {
        Crossfade(loading, animationSpec = Motion.fast(), label = "signInButton") { inFlight ->
            Box(Modifier.semanticsOnlyWhen(inFlight == loading), contentAlignment = Alignment.Center) {
                if (inFlight) {
                    CircularProgressIndicator(Modifier.size(SpinnerSize), strokeWidth = 2.dp, color = c.label)
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        Image(painterResource(R.drawable.ic_google_g), contentDescription = null, modifier = Modifier.size(SpinnerSize))
                        Text(stringResource(R.string.sign_in_google_button), style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
    }
}

private val GoogleButtonHeight = 52.dp

/** Spec §4's 1 px stroke, as 1 dp: `Dp.Hairline` is one physical pixel, too faint on a dense screen. */
private val GoogleStroke = 1.dp
private val SpinnerSize = 20.dp
```

  `IntroScreen.kt`:
  - `IntroPage`'s title becomes `style = MaterialTheme.typography.headlineLarge` (Title 1, spec §4).
  - The bottom row's `AnimatedVisibility(pager.settledPage < LAST_PAGE)` takes `enter = Motion.rowEnter, exit = Motion.rowExit`.
  - `IntroDemo`'s `AnimatedVisibility(thinking)` takes `enter = Motion.rowEnter, exit = Motion.rowExit`.
  - The card's enter becomes `enter = fadeIn(Motion.fast()) + slideInVertically(Motion.medium(IntOffset.VisibilityThreshold)) { it / 3 }`.
  - `IntroAppsArt`'s `p.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))` becomes `p.animateTo(1f, Motion.medium())`.
  - Replace `PageDots`:

```kotlin
/**
 * One node for a screen reader -- "Page 2 of 4" -- not four unlabelled shapes. The current page is a
 * tint capsule that widens and eases in; the others are `outline` dots, 3:1 on the background (WCAG
 * 1.4.11 for a graphic that conveys state; carry 16).
 */
@Composable
private fun PageDots(current: Int) {
    val c = SuperinTheme.colors
    val description = stringResource(R.string.intro_page, current + 1, INTRO_PAGES)
    Row(
        Modifier.clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(INTRO_PAGES) { i ->
            val on = i == current
            val width by animateDpAsState(
                if (on) DotActiveWidth else DotSize,
                Motion.medium(Dp.VisibilityThreshold),
                label = "introDotWidth",
            )
            Box(Modifier.size(width, DotSize).background(animatedColor(if (on) c.tint else c.outline, "introDot"), PillShape))
        }
    }
}

private val DotSize = 8.dp
private val DotActiveWidth = 20.dp
```

  Then remove `animateColorAsState`, `Spring`, `spring` and `CircleShape` from the imports, and add `animateDpAsState`, `VisibilityThreshold`, `Dp`, `PillShape`, `Motion` and `animatedColor`.

  `FirstAppsScreen.kt`: **first try `SuperinScaffold(accessory = { … })`**, with the Start/Skip column below as the accessory, so the bottom sits where every other screen's accessory sits. This signed-out screen has no shell, so `LocalChromeInsets` is at its default. If the accessory then overlaps the list's last row or the system bar (check `FirstAppsScreenTest` and the device pass), fall back to the M3 `Scaffold(bottomBar)` below and say why in the commit body. The fallback, in full: replace `FirstAppsScreen` and `FirstAppRow` with:

```kotlin
@Composable
fun FirstAppsScreen(
    apps: List<StoreAppOut>,
    bundled: Map<String, AppEntry>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onStart: () -> Unit,
    onSkip: () -> Unit,
) {
    CenteredColumn(SignedOutMaxWidth, Modifier.systemBarsPadding()) {
        Scaffold(
            containerColor = SuperinTheme.colors.groupedBackground,
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                // Start over Skip, both full width (spec §4 first-apps).
                Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm)) {
                    val canStart = selected.isNotEmpty()
                    Button(
                        onClick = onStart,
                        enabled = canStart,
                        colors = ButtonDefaults.buttonColors().animatedEnabled(canStart),
                        modifier = Modifier.fillMaxWidth().height(ButtonHeight),
                    ) { Text(stringResource(R.string.first_apps_start)) }
                    TextButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.first_apps_skip))
                    }
                }
            },
        ) { padding ->
            LazyColumn(Modifier.padding(padding)) {
                item(key = "header") {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin, vertical = Spacing.base),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        MascotArt(MascotPose.Present, Modifier.size(HeroSize))
                        Text(
                            stringResource(R.string.first_apps_title),
                            style = MaterialTheme.typography.headlineLarge,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            stringResource(R.string.first_apps_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                itemsIndexed(apps, key = { _, app -> app.id }) { index, app ->
                    Column(rowMotion().insetGroupItem(index, apps.size)) {
                        if (index > 0) InsetSeparator(startIndent = RowTextIndent)
                        FirstAppRow(app, bundled, app.id in selected, onToggle)
                    }
                }
            }
        }
    }
}

/** One app: tile, name and description, and a tint check that eases in when the row is ticked. */
@Composable
private fun FirstAppRow(
    app: StoreAppOut,
    bundled: Map<String, AppEntry>,
    checked: Boolean,
    onToggle: (String) -> Unit,
) {
    val enabled = selectable(app)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle(app.id) })
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .padding(horizontal = Spacing.base, vertical = Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppTile(appIconOf(app.id, bundled, app.icon), accentOf(app.id, bundled), TileSize)
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                Text(appNameOf(app.id, bundled, app.name), style = MaterialTheme.typography.titleMedium)
                if (app.premium) PremiumPill()
            }
            bundled[app.id]?.let {
                Text(
                    stringResource(it.descriptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // A fixed box, so the row does not reflow as the check comes and goes.
        Box(Modifier.size(CheckSize), contentAlignment = Alignment.Center) {
            AnimatedVisibility(
                checked,
                enter = fadeIn(Motion.fast()) + scaleIn(Motion.fast()),
                exit = fadeOut(Motion.fast()) + scaleOut(Motion.fast()),
            ) {
                Icon(
                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_check),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

private val ButtonHeight = 48.dp
private val HeroSize = 96.dp
private val TileSize = 48.dp
private val CheckSize = 24.dp
private val RowMinHeight = 72.dp

/** M3's disabled content alpha: a premium app the user cannot pick reads as unavailable. */
private const val DISABLED_ALPHA = 0.38f

/** Where a row's text starts (padding, tile, gap), so separators line up with it. */
private val RowTextIndent = Spacing.base + TileSize + Spacing.md
```

  Then remove the `Checkbox` import, and add `itemsIndexed`, `alpha`, `fadeIn`, `fadeOut`, `scaleIn`, `scaleOut`, `AnimatedVisibility`, `ButtonDefaults`, `Icon`, `painterResource`, `InsetSeparator`, `insetGroupItem`, `Motion`, `animatedEnabled` and `rowMotion`.

- [ ] **Step 4: Run `:app`.**

  Run: `:app:testDebugUnitTest`

  Expected: PASS. Every existing test still holds:
  - `IntroScreenTest`'s pager, Skip/Next, demo and tablet tests;
  - `FirstAppsScreenTest`'s rows, which keep toggleable `Role.Checkbox` and the disabled premium row;
  - its Gate tests.

- [ ] **Step 5: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh ktlintFormat
git add app/src/main/kotlin/com/superin/app/auth/SignInScreen.kt app/src/main/kotlin/com/superin/app/auth/IntroScreen.kt app/src/main/kotlin/com/superin/app/store/FirstAppsScreen.kt app/src/test/kotlin/com/superin/app/auth/SignInScreenTest.kt app/src/test/kotlin/com/superin/app/store/FirstAppsScreenTest.kt
git diff --cached --stat
git commit -m "feat(onboarding): Title 1 headlines, value props and first apps in inset groups, a capsule Google button, capsule page dots on outline" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 7: Plugin carries — a11y semantics, mood at 200 %, Todo density, wave-2 VI titles

**Files:**
- Modify: `apps/reminders/ui/src/main/kotlin/RemindersScreen.kt`, `ReminderEditor.kt` and `res/values{,-vi}/strings.xml`
- Modify: `apps/shopping/ui/src/main/kotlin/ShoppingScreen.kt`, `ShoppingEditor.kt` and `res/values{,-vi}/strings.xml`
- Modify: `apps/habits/ui/src/main/kotlin/HabitSheet.kt` and `res/values-vi/strings.xml`
- Modify: `apps/todo/ui/src/main/kotlin/TodoScreen.kt`
- Modify: `apps/notes/ui/src/main/kotlin/NotesScreen.kt`
- Modify: `apps/journal/ui/src/main/kotlin/EntryEditor.kt` and `res/values-vi/strings.xml`
- Modify: `apps/expenses/ui/src/main/kotlin/ExpenseEditor.kt`, `ExpensesScreen.kt` and `res/values-vi/strings.xml`
- Test: `apps/reminders/ui/src/test/kotlin/RemindersScreenTest.kt`
- Test: `apps/shopping/ui/src/test/kotlin/ShoppingScreenTest.kt`
- Test: `apps/habits/ui/src/test/kotlin/HabitsScreenTest.kt`
- Test: `apps/todo/ui/src/test/kotlin/TodoScreenTest.kt`
- Test: `apps/notes/ui/src/test/kotlin/NotesScreenTest.kt`
- Test: `apps/journal/ui/src/test/kotlin/EntryEditorSheetTest.kt`

**Interfaces:**
- Consumes: `CapsuleSegmentedControl(role)`, `CapsuleChip(singleChoice)` (Task 1)
- Strings:
  - `reminders_cd_delete` "Delete %1$s" / "Xoá %1$s" replaces `reminders_delete`;
  - `shopping_cd_clear` is "Clear bought items" / "Dọn các món đã mua";
  - VI `expenses_title` "Chi tiêu", `habits_title` "Thói quen", `journal_title` "Nhật ký", `shopping_title` "Mua sắm".

- [ ] **Step 1: Write the failing tests.**

  `RemindersScreenTest.kt` (carry 7):
  - In `deleting a row calls onDelete with that reminder's id`, replace the three-line comment and the `onAllNodesWithContentDescription(…)[0]` tap with `compose.onNodeWithContentDescription(string(R.string.reminders_cd_delete, "Stretch")).performClick()`. `string` must take format args; if the file's helper does not, change it to `private fun string(@StringRes id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)`.
  - Change the `deleteButton(row)` helper, which the undo tests index by row, to match every row's description by its shared prefix:

```kotlin
    // Each row's description names its reminder ("Delete Stretch"); the shared prefix finds them all, in row order.
    private fun deleteButton(row: Int) =
        compose.onAllNodes(hasContentDescription(string(R.string.reminders_cd_delete, ""), substring = true))[row]
```

  - Add:

```kotlin
    @Test
    fun `each delete names its own reminder`() {
        // Carry 7: TalkBack read "Delete reminder" on every row.
        compose.setContent {
            RemindersScreenUnderTest(listOf(dailyReminder("id-1", "Stretch"), onceReminder("id-2", "Pay rent")))
        }

        compose.onNodeWithContentDescription(string(R.string.reminders_cd_delete, "Stretch")).assertExists()
        compose.onNodeWithContentDescription(string(R.string.reminders_cd_delete, "Pay rent")).assertExists()
    }
```

  Add the import `androidx.compose.ui.test.hasContentDescription` if it is missing.

  `ShoppingScreenTest.kt` (carry 8):
  - Change `header()` to return the string as written: `private fun header(id: Int, vararg args: Any) = string(id, *args)`. Delete its KDoc line "A section header as drawn: uppercase." and the `Locale` import if it becomes unused.
  - Add:

```kotlin
    @Test
    fun `an aisle header is a heading spoken as written, not spelled out in capitals`() {
        setScreen()

        compose.onNode(hasText(string(R.string.shopping_aisle_produce)) and isHeading()).assertExists()
        compose.onNodeWithText(string(R.string.shopping_aisle_produce).uppercase(Locale.US)).assertDoesNotExist()
    }

    @Test
    fun `Clear says what it clears`() {
        setScreen()

        compose.onNodeWithContentDescription(string(R.string.shopping_cd_clear)).assert(hasClickAction())
    }

    @Test
    fun `the add field cannot add before the list has loaded`() {
        setScreen()
        compose.runOnUiThread { shown = ScreenState.Loading }
        compose.waitForIdle()

        compose.onNode(hasSetTextAction()).performTextInput("Milk")
        compose.onNodeWithContentDescription(string(R.string.shopping_add)).assertIsNotEnabled()
    }
```

  `HabitsScreenTest.kt` (carry 9). Add, after `the stats cross-fade in over the spinner…`:

```kotlin
    @Test
    fun `stats that fail mid-load take the spinner away, and it is not spoken while it leaves`() {
        setScreen(listOf(habit("h1", "Read", streak = 3)), detail = HabitDetail("h1"))
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.mainClock.autoAdvance = false

        compose.runOnUiThread {
            shown = ScreenState.Data(
                HabitsContent(
                    listOf(habit("h1", "Read", streak = 3)),
                    TODAY,
                    HabitDetail("h1", error = UserMessage(R.string.habits_not_found)),
                ),
            )
        }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        // The block is still shrinking away on screen, but its spinner no longer announces a load.
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.habits_not_found)).assertIsDisplayed()
    }
```

  `TodoScreenTest.kt` (carry 10). It renders a state literal, as `renderTasks` does:

```kotlin
    @Test
    fun `a dated task is a 48 dp title row with its deadline button right under it`() {
        // Carry 10: both targets stay 48 dp, the padding around them goes.
        val dueAt = "2000-01-02T03:04:00Z"
        compose.setContent {
            SuperinTheme {
                TodoScreen(
                    state = ScreenState.Data(
                        TodoContent(
                            listOf(TodoTaskOut(id = "t0", title = "Buy milk", done = false, dueAt = dueAt, createdAt = "now")),
                            hasMore = false,
                        ),
                    ),
                    highlightedTaskId = null,
                    onRefresh = {},
                    onAdd = { _, _ -> },
                    onToggle = {},
                    onSetDueAt = { _, _ -> },
                    onDelete = {},
                    onLoadMore = {},
                    onErrorShown = {},
                )
            }
        }
        val app = RuntimeEnvironment.getApplication()
        val formatted = DateUtils.formatDateTime(
            app,
            Instant.parse(dueAt).toEpochMilli(),
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
        )

        val toggle = compose.onNode(isToggleable() and hasText("Buy milk", substring = true)).getUnclippedBoundsInRoot()
        val deadline = compose.onNode(hasClickAction() and hasText(app.getString(R.string.todo_due_at, formatted)))
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertEquals("the title row is the 48 dp target, no more", 48f, (toggle.bottom - toggle.top).value, 0.5f)
        assertEquals("the deadline starts where the title row ends", toggle.bottom.value, deadline.top.value, 0.5f)
    }
```

  Add the imports `androidx.compose.ui.test.isToggleable`, `androidx.compose.ui.test.hasClickAction` and `androidx.compose.ui.test.assertHeightIsAtLeast`, plus `org.junit.Assert.assertEquals` if they are missing. If the toggle node's bounds include the trailing delete button, it is still the 48 dp row, so the height assertion holds. If the deadline `TextButton` merges its text into a differently-labelled node, match it with `hasText(…, substring = true)`.

  `NotesScreenTest.kt` (carry 11):

```kotlin
    @Test
    fun `tapping a tag filters by it, tapping it again or All clears the filter, and the chips are radios`() {
        val picked = mutableListOf<String?>()
        var tag by mutableStateOf<String?>(null)
        compose.setContent {
            SuperinTheme {
                NotesScreen(
                    state = ScreenState.Data(NotesContent(rows(1), tag = tag, tags = listOf("work", "home"))),
                    highlightedNoteId = null,
                    onRefresh = {},
                    onSearch = {},
                    onSelectTag = {
                        picked += it
                        tag = it
                    },
                    onCreate = { _, _, _, _ -> },
                    onUpdate = { _, _, _, _, _ -> },
                    onDelete = { _, _ -> },
                    onLoadMore = {},
                    onErrorShown = {},
                )
            }
        }

        compose.onNodeWithText("work").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .performClick()
        compose.onNodeWithText("work").assertIsSelected().performClick()
        compose.onNodeWithText("home").performClick()
        compose.onNodeWithText(string(R.string.notes_filter_all)).performClick()

        assertEquals(listOf("work", null, "home", null), picked)
    }
```

  `EntryEditorSheetTest.kt` (carry 6). Add:

```kotlin
    @Test
    @Config(qualifiers = "vi-w360dp-h640dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the five moods still fit one row at 360 dp in Vietnamese with text at 200 percent`() {
        RuntimeEnvironment.setFontScale(2f)
        assertMoodsFitOneRow()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h640dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the five moods still fit one row at 360 dp in English with text at 200 percent`() {
        RuntimeEnvironment.setFontScale(2f)
        assertMoodsFitOneRow()
    }

    @Test
    fun `the mood is a radio group`() {
        show({ EntryDraft.blank(day) })

        compose.onNodeWithText(string(R.string.journal_mood_bad))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
    }
```

- [ ] **Step 2: Run them and watch them fail.**

  Run: `:apps-reminders-ui:testDebugUnitTest :apps-shopping-ui:testDebugUnitTest :apps-habits-ui:testDebugUnitTest :apps-todo-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest :apps-journal-ui:testDebugUnitTest --continue`

  Expected failures:
  - Reminders: compile FAIL on `reminders_cd_delete`.
  - Shopping: compile FAIL on `shopping_cd_clear`, then the heading test (the uppercase text is what is spoken).
  - Habits: the spinner is still spoken during the exit.
  - Todo: the toggle is 56 dp.
  - Notes: role Checkbox.
  - Journal: the radio test fails on role Tab. The two 200 % tests should already pass on Task 1's auto-sized labels. If either fails because a label cannot fit even at `labelSmall`, apply the wrap ruling under **Journal** in Step 3.

- [ ] **Step 3: Implement.** Dispatch `kta-compose-developer`.

  **Reminders.**
  - Replace `reminders_delete` with `<string name="reminders_cd_delete">Delete %1$s</string>` in `values/` and `<string name="reminders_cd_delete">Xoá %1$s</string>` in `values-vi/`.
  - In `RemindersScreen.kt`, the delete `Icon` takes `contentDescription = stringResource(R.string.reminders_cd_delete, item.text)`. Replace the four-line comment above it with `// The reminder's own text, as Todo's and Notes' deletes: a row of identical "Delete"s says nothing.`
  - In `ReminderEditor.kt`, the repeat `CapsuleSegmentedControl(…)` takes `role = Role.RadioButton`. Import `androidx.compose.ui.semantics.Role` if it is missing.

  **Shopping.**
  - Add `shopping_cd_clear` to both locales.
  - In `ListHeader`, replace the header `Text(…)` modifier with:

```kotlin
            // Shown in capitals, spoken as written: a screen reader can spell an all-caps word out.
            modifier = Modifier.weight(1f).clearAndSetSemantics {
                heading()
                this.text = AnnotatedString(text)
            },
```

  - Clear's button becomes `TextButton(onClick = onClear, modifier = Modifier.semantics { contentDescription = clearDescription }) { … }`, with `val clearDescription = stringResource(R.string.shopping_cd_clear)` read above it.
  - In `ShoppingEditor.kt`, the aisle chips take `singleChoice = true`, and their `FlowRow` gets `Modifier.selectableGroup()` (after `ScreenEdge.fillMaxWidth()`).

  **Habits.** In `HabitSheet.kt`, hoist the visibility condition and fold it into the child's semantics:

```kotlin
            val statsShown = detail.stats != null || detail.error == null
            AnimatedVisibility(statsShown, enter = Motion.rowEnter, exit = Motion.rowExit) {
                …
                    Column(
                        // Spoken only while it is the current state *and* the block is staying: a block
                        // shrinking away after a failed load must not keep announcing its spinner.
                        Modifier.semanticsOnlyWhen(statsShown && (stats != null) == (detail.stats != null)),
```

  **Todo.**
  - In `TodoTaskRow`, change the toggle row's `.padding(start = Spacing.base, top = Spacing.xs, bottom = Spacing.xs)` to `.padding(start = Spacing.base)`.
  - In `TodoDeadlineRow`, change `bottom = Spacing.sm` to `bottom = Spacing.xs`.
  - Add a one-line comment on each: `// The 48 dp delete button sets the height; no padding on top of it (carry 10).` and `// Right under the title row: the button's own 48 dp is the gap.`

  **Notes.** The tag chips (`NotesTagRow`) take `singleChoice = true`, and its `Row` adds `.selectableGroup()` before `.horizontalScroll(…)`.

  **Expenses.**
  - The category chips in `ExpenseEditor.kt` take `singleChoice = true`, and their `FlowRow` gets `.selectableGroup()`.
  - The currency chips in `ExpensesScreen.kt` take `singleChoice = true`, and their `Row` gets `.selectableGroup()`.

  **Journal.** In `EntryEditor.kt`, the mood `CapsuleSegmentedControl` takes `role = Role.RadioButton`.

  **Ruling, only if mood still does not fit at 200 % at `labelSmall`:** the labels may wrap to two lines, and ellipsis stays forbidden. In `CapsuleSegmentedControl` (SDK `FloatingChrome.kt`):
  - the label becomes `maxLines = 2` and drops `overflow = TextOverflow.Ellipsis`;
  - the 34 dp visual track's fixed height becomes `heightIn(min = …)` with the same value, so a two-line label grows the track instead of being cut.

  `assertMoodsFitOneRow()` still holds: one row of equal segments, none ellipsized. If its `maxIntrinsicWidth` check fails only because a label wrapped, replace that check with `assertFalse(label.didOverflowHeight)` and say so in the commit body.

  **VI titles (ruling).** In each `values-vi/strings.xml`, set the four wave-2 titles: `expenses_title` "Chi tiêu", `habits_title` "Thói quen", `journal_title` "Nhật ký" and `shopping_title` "Mua sắm". Then run `grep -rn "Expenses\|Habits\|Journal\|Shopping" apps/*/ui/src/main/res/values-vi/`. Any other VI string that names the app in English is translated to the same name, and each one is listed in the report.

- [ ] **Step 4: Run every plugin and `:app`.**

  Run: `:apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest :apps-expenses-ui:testDebugUnitTest :apps-habits-ui:testDebugUnitTest :apps-journal-ui:testDebugUnitTest :apps-shopping-ui:testDebugUnitTest :app:testDebugUnitTest --continue`

  Expected: PASS.
  - Shopping's existing tests find their headers through the natural-case `header()`.
  - `ExpenseEditor` and `ShoppingEditor` tests that `assertIsSelected()` a chip still pass, because radio buttons report selection.
  - Journal's 1.0 and 1.3 tests pass unchanged.

- [ ] **Step 5: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh ktlintFormat
git add apps/reminders/ui apps/shopping/ui apps/habits/ui apps/todo/ui apps/notes/ui apps/journal/ui apps/expenses/ui
git diff --cached --stat
git commit -m "fix(plugins): per-row delete names, headings spoken as written, radio semantics for single choices, mood fits at 200 percent, denser Todo rows, wave-2 names in Vietnamese" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

  The `git diff --cached --stat` must list only `src/` files under those seven modules. Unstage anything under `build/`.

---

### Task 8: Motion sweep — the last animations off the shared specs

**Files:**
- Modify: `…/app/chat/ChatScreen.kt` (the quota row and the failed-turn row), `…/app/chat/ChatToolTrace.kt` (the steps and the chevron)
- Test: none new; `MotionTest` (SDK) pins `AnimatedRow`, and the existing `ChatScreenTest` runs unchanged

**Interfaces:**
- Consumes: `Motion.rowEnter`, `Motion.rowExit`, `Motion.fast()`, `Motion.medium()`, `AnimatedRow` and `semanticsOnlyWhen`.
- Produces: nothing new.

- [ ] **Step 1: No new screen test.** The behaviour these swaps adopt is already pinned in the SDK: `MotionTest` covers `AnimatedRow`, holding the last value through the exit with the leaving row unspoken, and `semanticsOnlyWhen`. The existing `ChatScreenTest` quota and error tests guard the content. This task's check is Step 4's grep, which fails today.

- [ ] **Step 2: Run the grep and watch it list the misses.**

```bash
cd /c/dev/superin-flat
grep -rnE "(fadeIn|fadeOut|expandVertically|shrinkVertically)\(\)|tween\(\)" --include=*.kt app/src/main/kotlin/com/superin/app/chat
```

  Expected now: the `ChatToolTrace.kt` step enter and exit and its chevron `tween()`. The `ChatScreen.kt` failed-turn row's bare `AnimatedVisibility` defaults do not show in this grep; it is fixed in Step 3 anyway.

- [ ] **Step 3: Implement.**

  In `ChatScreen.kt`, the quota row's `transitionSpec` becomes:

```kotlin
                            transitionSpec = {
                                Motion.rowEnter togetherWith Motion.rowExit using
                                    SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
                            },
```

  The child `when { … }` is wrapped in `Box(Modifier.fillMaxWidth().semanticsOnlyWhen(line?.out == quotaLine?.out)) { … }`, so only the current quota line is read.

  The failed-turn row's `AnimatedVisibility(visible = state.error != null) { val message = state.error; if (message != null) { … } }` becomes:

```kotlin
                        AnimatedRow(state.error) { message ->
                            SuperinInlineError(message, Modifier.padding(bottom = Spacing.sm).chatNotice())
                        }
```

  In `ChatToolTrace.kt`:
  - the steps' `enter = if (animate) fadeIn() + expandVertically() else EnterTransition.None` becomes `enter = if (animate) Motion.rowEnter else EnterTransition.None`;
  - its `exit` likewise becomes `Motion.rowExit`;
  - the chevron's `animationSpec = if (animate) tween() else snap()` becomes `if (animate) Motion.fast() else snap()`.

  `ktlintFormat` drops the unused imports `expandVertically`, `shrinkVertically` and the bare `tween`.

- [ ] **Step 4: Run the audit greps and `:app`.**

```bash
cd /c/dev/superin-flat
grep -rnE "(fadeIn|fadeOut|expandVertically|shrinkVertically|scaleIn|scaleOut|slideInVertically|slideOutVertically)\(\)" --include=*.kt app/src/main apps/*/ui/src/main platform/android/sdk/src/main || echo "no default-spec transitions"
grep -rnE "tween\(|spring\(" --include=*.kt app/src/main apps/*/ui/src/main platform/android/sdk/src/main
```

  Expected:
  - The first grep prints `no default-spec transitions`.
  - The second lists only `Motion.kt` and `InstallMoment.kt`, plus the infinite loops: `Mascot.kt`'s bob, `ScreenContent.kt`'s shimmer, and `ChatToolTrace.kt`'s spinner and dots.

  Any other line is a miss: fix it with a `Motion` spec before the commit.

  Run: `:app:testDebugUnitTest`. Expected: PASS.

- [ ] **Step 5: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh ktlintFormat
git add app/src/main/kotlin/com/superin/app/chat/ChatScreen.kt app/src/main/kotlin/com/superin/app/chat/ChatToolTrace.kt
git diff --cached --stat
git commit -m "fix(motion): chat's quota row, failed-turn line and tool steps ease on the shared specs" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 9: Feature packages — nothing in `:app/src/main` imports one feature folder from another

**Files (moves are plain cut-and-paste plus a `package` line; keep each symbol's KDoc):**

| Symbol(s) | From | To |
|---|---|---|
| `PremiumPill` | `…/app/store/PremiumPill.kt` | `…/app/PremiumPill.kt` (`git mv`) |
| `StoreAction`, `storeAction` | `…/app/store/StoreAction.kt` | `…/app/StoreAction.kt` (`git mv`; test `app/src/test/kotlin/com/superin/app/store/StoreActionTest.kt` → `app/src/test/kotlin/com/superin/app/StoreActionTest.kt`) |
| `BubbleCorner`, `BubbleTail`, `TAIL_WIDTH`, `TAIL_HEIGHT`, `BubbleColors`, `bubbleColors`, `BubbleShape`, `Bubble`, `UserBubbleCard` | `…/app/chat/ChatBubble.kt` | `…/app/Bubble.kt` (new) |
| `ThinkingDots` | `…/app/chat/ChatToolTrace.kt` | `…/app/AppViews.kt` |
| `serverTimeMillis` | `…/app/chat/ChatViewModel.kt` | `…/app/ServerTime.kt` (new) |
| `activeUntilText`, `countText`, `messagesResetMillis` (`BillingScreen.kt`) and `MANAGE_SUBSCRIPTION_URL` (`BillingClient.kt`) | `…/app/billing/` | `…/app/Plan.kt` (new) |
| `PreviewEntry` (`AppDetailSheet.kt`) and `PreviewAppEntry` (`StoreScreen.kt`) | `…/app/store/` | `…/app/PreviewEntries.kt` (new) |
| `rememberNotificationPermissionAsk` and its file | `…/app/push/NotificationPermission.kt` | `…/app/NotificationPermission.kt` (`git mv`) |
| `NotificationApi` | `…/app/push/NotificationApi.kt` | `…/app/store/NotificationApi.kt` (`git mv`; only `NotificationsViewModel` and the root `AppGraph` use it) |
| `AppsRoute`'s `activity: ActivityViewModel` | `…/app/store/AppsScreen.kt` | replaced by `latestActivity: ActivityOut?, onRefreshActivity: () -> Unit` |

- Modify the importers that the compiler names: `ChatScreen`, `ChatEmptyState`, `ChatSuggestionCard`, `ChatBubble`, `ChatToolTrace`, `IntroScreen`, `ActivityPresentation`, `ActivityRow`, `ProfileScreen`, `BillingScreen`, `BillingClient`, `FirstAppsScreen`, `AppsScreen`, `StoreScreen`, `AppDetailSheet`, `NotificationsViewModel`, `AppGraph`, `MainActivity` and their tests, plus `app/src/sharedTest/kotlin/com/superin/app/TestPlatformHttp.kt` and `app/src/androidTest/kotlin/com/superin/app/store/RefreshGestureTest.kt`.
- `FirstAppsScreen`'s preview stops importing `chat.PREVIEW_BUNDLED` and uses `mapOf("todo" to PreviewEntry, "reminders" to PreviewEntry, "notes" to PreviewEntry)`.

**Interfaces:**
- Produces: `fun AppsRoute(vm, notifications, latestActivity: ActivityOut?, onRefreshActivity: () -> Unit, bundled, snackbarHostState, onOpenApp, onBrowseStore, onPrompt, onToggleNotifications, onOpenActivity, onSheetShown = {})`.
- Produces: in `activity/ActivityViewModel.kt`, `val ScreenState<ActivityContent>.latest: ActivityOut? get() = (this as? ScreenState.Data)?.value?.items?.firstOrNull()`, used by the shell and by `AppsScreenTest`.
- All moved symbols keep their names and visibility (`internal` stays `internal`).

- [ ] **Step 1: Write the guard first (it fails now).**

```bash
cd /c/dev/superin-flat/app/src/main/kotlin/com/superin/app
for d in activity auth billing chat push store; do grep -Hn "^import com\.superin\.app\.\(activity\|auth\|billing\|chat\|push\|store\)\." $d/*.kt | grep -v "import com\.superin\.app\.$d\."; done
```

  Expected now: 16 lines, from `ActivityPresentation`, `ActivityRow`, `IntroScreen`, `ChatEmptyState`, `ChatScreen`, `ChatSuggestionCard`, `AppsScreen`, `FirstAppsScreen` and `NotificationsViewModel`. Expected after Step 2: no output.

- [ ] **Step 2: Move.** Do this by hand or through `kta-compose-developer` for the composables. It is mechanical:
  - `git mv` where the table says so, and change each moved file's `package` line to `package com.superin.app` (or `com.superin.app.store` for `NotificationApi`).
  - For the cut-and-paste moves, keep each declaration's KDoc. The new files open with a one-line comment that names who shares them, in the voice of `AppViews.kt`. For example:
    - `// Drawn by Chat and by the intro's demo, so owned by neither: the module root (AGENTS.md).`
    - `// The plan's words, read by Profile, Chat and the paywall alike.`
  - `AppsRoute`:
    - Replace the `activity` parameter with `latestActivity: ActivityOut?` and `onRefreshActivity: () -> Unit`.
    - Delete the `activityState` collection and `latestActivity` local.
    - `LaunchedEffect(Unit) { activity.refresh() }` becomes `LaunchedEffect(Unit) { onRefreshActivity() }`.
    - `onRefresh = { vm.refresh(); activity.refresh() }` becomes `onRefresh = { vm.refresh(); onRefreshActivity() }`.
  - `MainActivity`: collect `val activityState by activityViewModel.state.collectAsStateWithLifecycle()` beside `storeState`, and pass `latestActivity = activityState.latest, onRefreshActivity = activityViewModel::refresh` to `AppsRoute`.
  - `AppsScreenTest` and `RefreshGestureTest`: where they build an `ActivityViewModel` for `AppsRoute`, collect it the same way inside `setContent` and pass the two arguments:

```kotlin
                val activityState by activity.state.collectAsStateWithLifecycle()
                AppsRoute(
                    …,
                    latestActivity = activityState.latest,
                    onRefreshActivity = activity::refresh,
                    …,
                )
```

- [ ] **Step 3: Compile and run.**

  Run: `:app:testDebugUnitTest :app:assembleDebugAndroidTest`

  Expected: PASS, with no behaviour change. Then re-run Step 1's guard. Expected: no output.

- [ ] **Step 4: Commit.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh ktlintFormat
git add -A app/src/main/kotlin/com/superin/app app/src/test/kotlin/com/superin/app app/src/sharedTest/kotlin/com/superin/app app/src/androidTest/kotlin/com/superin/app
git diff --cached --stat
git commit -m "refactor(app): what two features share lives in the module root; My apps takes the latest activity as data" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

  `git add -A` is limited to those four source roots. Check that the stat lists only renames and edits of `.kt` files.

---

### Task 10: Plugin contract — `new_app` stamps the titled `ScreenContent` and the mascot empty state

**Files:**
- Modify: `tools/new_app.py`, which holds the `_SCREEN`, `_STRINGS_EN` and `_STRINGS_VI` templates
- Test: `tools/test_new_app.py`

**Interfaces:**
- Consumes: `ScreenContent(title)` (Task 2), `IllustratedState`, `MascotPose`.
- Produces: a stamped plugin whose Loading state shows its title, whose empty state is `IllustratedState(MascotPose.Rest, <id>_empty, body = <id>_empty_body)`, and whose VI title carries a translate comment.

- [ ] **Step 1: Write the failing test.** Append to `test_a_generated_screen_is_in_the_plugin_frame` in `tools/test_new_app.py`, after its `for piece in (…)` loop:

```python
    # F5: the title stands over the first load (carry 1), and the empty state is the mascot's, as in
    # every shipped plugin (carry 14).
    assert "title = stringResource(R.string.pantry_title)" in screen
    assert "IllustratedState(" in screen and "MascotPose.Rest" in screen
    assert "SuperinEmpty" not in screen
    for locale in ("values", "values-vi"):
        strings = (ui / f"main/res/{locale}/strings.xml").read_text(encoding="utf-8")
        assert 'name="pantry_empty_body"' in strings, locale
    vi = (ui / "main/res/values-vi/strings.xml").read_text(encoding="utf-8")
    assert "Translate" in vi.split('name="pantry_title"')[0].rsplit("<string", 1)[0], "the VI title says to translate it"
```

- [ ] **Step 2: Run it and watch it fail.**

  Run: `uv run pytest tools/test_new_app.py -q`

  Expected: FAIL on `title = stringResource(R.string.pantry_title)`.

- [ ] **Step 3: Implement.** In `tools/new_app.py`'s `_SCREEN`:
  - Add `title = stringResource(R.string.__APP_ID___title),` after the `ScreenContent(state, onRetry = onRefresh, modifier = Modifier.fillMaxSize().padding(padding)` argument. Split the call over lines, so the stamped line stays under ktlint's limit. `test_no_stamped_line_breaks_ktlints_column_limit` checks it:

```kotlin
        ScreenContent(
            state,
            onRetry = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
            // The title stands over the first load too, so it does not pop in with the data.
            title = stringResource(R.string.__APP_ID___title),
        ) { content, _ ->
```

  - Replace `SuperinEmpty(stringResource(R.string.__APP_ID___empty))` with:

```kotlin
                                // The mascot's empty state, as every shipped plugin's (spec section 4).
                                IllustratedState(
                                    MascotPose.Rest,
                                    title = stringResource(R.string.__APP_ID___empty),
                                    body = stringResource(R.string.__APP_ID___empty_body),
                                )
```

  - Replace the import `com.superin.platform.sdk.ui.SuperinEmpty` with `com.superin.platform.sdk.ui.IllustratedState` and `com.superin.platform.sdk.ui.MascotPose`.

  In `_STRINGS_EN`, add `<string name="__APP_ID___empty_body">Add one below, or just tell Superin.</string>` after `__APP_ID___empty`.

  In `_STRINGS_VI`, change the title line to:

```xml
    <!-- Translate: a plugin's name follows the app language everywhere it shows (spec R7-5); keep the
         English only for a true brand name. -->
    <string name="__APP_ID___title">__NAME_XML__</string>
```

  and add `<string name="__APP_ID___empty_body">Thêm ở ô bên dưới, hoặc cứ nói với Superin.</string>` after `__APP_ID___empty`.

- [ ] **Step 4: Run the generator's tests and prove the stamp compiles.**

```bash
cd /c/dev/superin-flat
uv run pytest tools/test_new_app.py -q
uv run ruff check tools/new_app.py tools/test_new_app.py && uv run ruff format --check tools/new_app.py tools/test_new_app.py
uv run python tools/new_app.py probe --name "Probe" --icon "🧪"
bash /c/dev/gradle-locked.sh :apps-probe-ui:testDebugUnitTest ktlintCheck
rm -rf apps/probe && git status --short
```

  Use the exact CLI flags `tools/new_app.py --help` shows, which F4 Task 11 used.

  Expected:
  - pytest passes and ruff is clean;
  - the probe plugin compiles and its stamped tests pass;
  - `git status` shows only the two tool files. Delete any `build-logic` or `settings` side effect the probe left, as F4 Task 11 did.

- [ ] **Step 5: Commit.**

```bash
git add tools/new_app.py tools/test_new_app.py
git diff --cached --stat
git commit -m "feat(tools): new_app stamps the title over the first load, the mascot empty state, and a translate note on the VI name" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

---

### Task 11: Roborazzi goldens infrastructure — committed directory, Linux record workflow, CI verify

**Files:**
- Modify: `platform/android/sdk/build.gradle.kts`, the `roborazzi { }` block
- Create: `.github/workflows/roborazzi-record.yml`
- Modify: `.github/workflows/ci.yml`, the android job
- Modify: `AGENTS.md`, one bullet after the last (`androidTest`) bullet

**Interfaces:**
- Produces: goldens live at `platform/android/sdk/src/test/screenshots/<preview>.png`.
  - `./gradlew :platform-sdk:recordRoborazziDebug` writes them there, on Linux only.
  - `./gradlew :platform-sdk:verifyRoborazziDebug` compares against them.
  - The artifact is named `roborazzi-goldens`.

- [ ] **Step 1: Point the output at a committed directory.** In `platform/android/sdk/build.gradle.kts`, at the top of `roborazzi { … }`, add:

```kotlin
    // Goldens are committed (spec §5) and recorded only by .github/workflows/roborazzi-record.yml on
    // Linux: Windows rasterises fonts differently, so a golden recorded here would fail CI's verify.
    outputDir.set(file("src/test/screenshots"))
    // A failed verify writes its diffs to build/, never beside the goldens; CI uploads this directory.
    compareOutputDir.set(layout.buildDirectory.dir("outputs/roborazzi"))
```

- [ ] **Step 2: Prove the wiring locally, then throw the Windows images away.**

```bash
cd /c/dev/superin-flat && bash /c/dev/gradle-locked.sh :platform-sdk:recordRoborazziDebug
ls platform/android/sdk/src/test/screenshots/ | head
rm -rf platform/android/sdk/src/test/screenshots
git status --short
```

  Expected:
  - The `ls` lists PNGs named after the SDK previews, such as `…ComponentsLight.png` and `…TitledLoadingDark.png`.
  - After the `rm`, `git status` shows only `build.gradle.kts`.

  This is the last local record in F5. Never commit a PNG from this machine.

- [ ] **Step 3: Create the record workflow.** `.github/workflows/roborazzi-record.yml`:

```yaml
name: roborazzi-record
# Records :platform-sdk's screenshot goldens on Linux, the only OS they are recorded on (spec §5), and
# uploads them as an artifact for the coordinator to commit. Triggered by pushing a commit to the
# throwaway branch `roborazzi-record` -- workflow_dispatch only lists workflows that already exist on
# the default branch -- and by dispatch once this file is on master.
on:
  push: {branches: [roborazzi-record]}
  workflow_dispatch:

permissions:
  contents: read

jobs:
  record:
    runs-on: ubuntu-latest
    timeout-minutes: 20
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: {distribution: temurin, java-version: "21"}
      - uses: gradle/actions/setup-gradle@ed408507eac070d1f99cc633dbcf757c94c7933a # v4.4.4
        with: {validate-wrappers: true}
      - run: ./gradlew :platform-sdk:recordRoborazziDebug
      - uses: actions/upload-artifact@v4
        with:
          name: roborazzi-goldens
          path: platform/android/sdk/src/test/screenshots/
          if-no-files-found: error
```

- [ ] **Step 4: Verify in CI.** In `.github/workflows/ci.yml`'s android job, append `:platform-sdk:verifyRoborazziDebug` to the `./gradlew …` line, so it runs in the same invocation. Then add after that step:

```yaml
      - name: Screenshot diffs
        if: failure()
        uses: actions/upload-artifact@v4
        with:
          name: roborazzi-diffs
          path: platform/android/sdk/build/outputs/roborazzi/
          if-no-files-found: ignore
```

- [ ] **Step 5: Tell every future contributor.** Append to `AGENTS.md`, after its last bullet (the `androidTest` one):

```markdown
- Screenshot goldens for `:platform-sdk`'s `@Preview`s live in
  `platform/android/sdk/src/test/screenshots/`, and CI verifies them
  (`:platform-sdk:verifyRoborazziDebug`). They are recorded only by
  `.github/workflows/roborazzi-record.yml` on Linux -- push to the `roborazzi-record` branch, or run
  `gh workflow run roborazzi-record.yml --ref <branch>` -- and committed from its `roborazzi-goldens`
  artifact. Never record on Windows: its font rendering differs. A new or changed SDK `@Preview`
  ships with re-recorded goldens, because verify fails on a missing golden.
```

- [ ] **Step 6: Lint the YAML and commit.** The goldens themselves come in Task 12, after the review fixes, so they show the final pixels.

```bash
cd /c/dev/superin-flat
uv run python -c "import yaml,sys; [yaml.safe_load(open(p)) for p in sys.argv[1:]]; print('yaml ok')" .github/workflows/roborazzi-record.yml .github/workflows/ci.yml
git add platform/android/sdk/build.gradle.kts .github/workflows/roborazzi-record.yml .github/workflows/ci.yml AGENTS.md
git diff --cached --stat
git commit -m "ci(roborazzi): goldens live in the SDK's test sources, are recorded by a Linux workflow and verified in CI" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
```

  If `yaml` is not importable through `uv run`, run `uv run --with pyyaml python -c …` instead.

---

### Task 12: Phase gate, device pass, Fable review, goldens, merge — then ask the owner about `v0.4.0`

**Files:**
- Create: `platform/android/sdk/src/test/screenshots/*.png`, from the CI artifact.
- Screenshots go to `C:/dev/superin/.superpowers/screens/flat-frosted/f5/`, the main checkout's ignored `.superpowers/`.

- [ ] **Step 1: Run the full gate set in the worktree, with the emulator closed.** The memory note `superin-local-gate-env` covers RAM. Use a private Mongo for pytest:

```bash
docker run -d --rm --name superin-flat-mongo -p 27023:27017 mongo:7
cd /c/dev/superin-flat
SUPERIN_MONGODB_URI=mongodb://localhost:27023 uv run pytest -q
uv run ruff check && uv run ruff format --check
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
uv run python tools/lint/check_utc_millis.py
# CI's exact android command (ci.yml); bare lintDebug lints every module.
bash /c/dev/gradle-locked.sh ktlintCheck :app:assembleDebug :app:assembleDebugAndroidTest testDebugUnitTest lintDebug :app:assembleRelease --continue
docker stop superin-flat-mongo
```

  Expected: everything is green.
  - `:platform-sdk:verifyRoborazziDebug`, which CI also runs from Task 11 on, is proven on CI in Step 5, after Step 4 commits the goldens: before then there is nothing to compare.
  - `lintDebug` raises no `UnusedResources`: `billing_title` and `reminders_delete` are deleted, and `billing_cd_close`, `shopping_cd_clear` and `reminders_cd_delete` are read.
  - `assembleRelease` builds unsigned in the worktree once the `SUPERIN_UPLOAD*` lines are dropped from its `local.properties` (memory `superin-local-gate-env`).
  - A pytest setup `TimeoutError` while a peer's Gradle is busy is re-run alone before it counts.

  Then run the carry greps, each of which must print its `echo`:

```bash
cd /c/dev/superin-flat
grep -rn "clearOfTabBar" app/src || echo "carry 18: interim padding gone"
grep -rnE "TopAppBar\(" app/src/main apps/*/ui/src/main || echo "every screen framed"
grep -rln "SnackbarHost(" app/src/main apps/*/ui/src/main platform/android/sdk/src/main | grep -v "MainActivity.kt\|FloatingChrome.kt" || echo "snackbars: shell + SuperinScaffold only"
grep -rn "SuperinEmpty" tools/new_app.py || echo "carry 14: stamp is the mascot's"
grep -rnE "(fadeIn|fadeOut|expandVertically|shrinkVertically|scaleIn|scaleOut|slideInVertically|slideOutVertically)\(\)" --include=*.kt app/src/main apps/*/ui/src/main platform/android/sdk/src/main || echo "motion: no default-spec transitions"
(cd app/src/main/kotlin/com/superin/app && for d in activity auth billing chat push store; do grep -Hn "^import com\.superin\.app\.\(activity\|auth\|billing\|chat\|push\|store\)\." $d/*.kt | grep -v "import com\.superin\.app\.$d\."; done) | grep . || echo "carry 15: no cross-feature imports"
grep -n "Expenses\|Habits\|Journal\|Shopping" apps/*/ui/src/main/res/values-vi/strings.xml || echo "carry 12: wave-2 names in Vietnamese"
```

  Finally, run `grep -rnE "tween\(|spring\(" …` (Task 8 Step 4). Its hits must be only the allow-listed ones.

- [ ] **Step 2: Device pass.** Boot the emulator headless (memory `superin-local-gate-env`) and install the debug build as F4 did (memory `superin-on-device-app-testing`: `adb reverse`, `-PserverBaseUrl`, and clipboard paste for Telex). Run `:app:connectedDebugAndroidTest` once against the booted device.

  **Every screen, in light and dark, and EN and VI.** Capture each as `f5-<screen>-<light|dark>[-vi].png`.
  - **Chat:** empty, with a turn, and the history and Apps sheets.
  - **Store**, including search.
  - **My apps**, including the Activity row.
  - **Activity:**
    - the Back circle over the large title;
    - the day headers over inset groups;
    - the last row clear of the bar.
  - **Profile:**
    - the identity, "Your plan" with its bar and reset line, and Upgrade or Manage in tint;
    - Appearance and Language with trailing values;
    - Privacy, then the red group with Sign out over Delete account;
    - the version footnote.
  - **Profile's dialogs:** Appearance, Language and Delete account. Each is a 28 dp dialog on the dialog surface.
  - **The paywall** from Profile:
    - the "✕" circle, which is named "Close";
    - the hero, the benefits with checks, and the full-width Subscribe.
    - The test account is Premium, so the device shows `BillingActive`; the catalogue is covered by Robolectric (`BillingScreenTest`) and says so in the report.
  - **All seven plugins, each with a few rows:**
    - Notes and Shopping in VI;
    - the four wave-2 titles in Vietnamese on the tile, the large title and the Store row;
    - Todo's denser rows.
  - **One editor sheet**, and the Habits detail sheet.
  - **Snackbars:** delete a Todo task, then Undo. The snackbar is an opaque capsule above the accessory.

  **Signed-out screens.** These need a fresh install state.
  1. In My apps, uninstall every app.
  2. Run `adb shell pm clear com.superin.app`.
  3. Capture intro pages 1–4 (`f5-intro-<n>-<light|dark>[-vi].png`). The current page dot is a tint capsule and the others are `outline` dots.
  4. Sign in. With nothing installed, first-apps opens: check rows with tint ✓ and a full-width Start over Skip.
  5. Capture it, then tap Start, which reinstalls Todo and Reminders.
  6. Reinstall the other five from the Store.

  **Motion.** Slow the animations ten times and burst-capture each change:

```bash
adb shell settings put global animator_duration_scale 10
# per change: trigger it, then capture five frames
for i in 1 2 3 4 5; do adb exec-out screencap -p > "/c/dev/superin/.superpowers/screens/flat-frosted/f5/f5-motion-<change>-$i.png"; done
adb shell settings put global animator_duration_scale 1
```

  `<change>` is one of:
  - `plugin-first-load`: Todo from the Store, where the title holds while the skeleton cross-fades into the list (carry 1);
  - `group-corner`: add a Todo task to a one-task list, so the first row's bottom corner squares off (carry 2);
  - `profile-plan`: Profile on entry, as the allowance eases in;
  - `dialog-open`: the Appearance dialog appears;
  - `paywall-open`: Profile to paywall, then ✕ back;
  - `intro-dots`: Next on the intro, where the capsule widens and moves;
  - `first-apps-check`: tick and untick a row;
  - `activity-open`: My apps to Activity;
  - `snackbar`: the Todo delete snackbar in and out.

  Reset the scale to 1 even if a capture fails. Every series must show an in-between frame. A change that jumps from the first frame to the last is a bug: fix it before Step 3.

  **Keyboard.** Use the emulator's own setting and leave the AVD untouched:

```bash
old=$(adb shell settings get secure show_ime_with_hard_keyboard)
adb shell settings put secure show_ime_with_hard_keyboard 1
# focus the accessory field in Todo, Shopping and Chat, and Notes' search; capture f5-<screen>-keyboard.png
adb shell settings put secure show_ime_with_hard_keyboard "$old"
```

  Expected:
  - The accessory sits directly on the keyboard, with no ~94 dp gap.
  - The tab bar is behind the keyboard.
  - The last row scrolls above the accessory.

  If only Gboard's stylus toolbar appears, say so in the report: the keyboard check then rests on the Robolectric union pins and the F3/F4 device checks. Restore `old` either way.

  **Landscape (carry 13).** Run `adb shell settings put system user_rotation 1` with auto-rotate off. Capture Profile, Activity and the paywall as `f5-<screen>-landscape.png`, then restore rotation 0. Confirm that content scrolls and nothing is clipped.

  **TalkBack order (carry 20).** Use `mobile_list_elements_on_screen` on Activity, the paywall and Profile. Check:
  - the Back/Close circle comes before the title;
  - Profile's rows read as "Appearance, Light";
  - Shopping's aisle headers are in natural case;
  - Reminders' deletes name their reminder.

  State in the report that no API 26–29 image exists on this machine.

  List every screenshot path in the phase report.

- [ ] **Step 3: Fable whole-branch review.** Dispatch one reviewer: `Agent` with `model: fable`, `subagent_type: general-purpose`, using the `kta-code-review` skill.
  - Scope: `git diff master...HEAD -- . ':!docs'`.
  - Context: the spec, this plan and the F4 ledger.

  Fix every Critical and Important finding in one dispatch. Re-run the gates those fixes touch, and commit them as `fix(f5): …`. Park any Minor finding in the report, with its cost if it is wrong.

- [ ] **Step 4: Record and commit the goldens (spec §5), after the review fixes, so they show the final pixels.**

```bash
cd /c/dev/superin-flat
gh auth switch --user linhgrr
git push --force origin HEAD:refs/heads/roborazzi-record
sleep 10; run=$(gh run list --workflow roborazzi-record.yml --branch roborazzi-record --limit 1 --json databaseId,headSha -q '.[0].databaseId')
gh run view "$run" --json headSha -q .headSha   # must equal: git rev-parse HEAD
gh run watch "$run" --exit-status
rm -rf platform/android/sdk/src/test/screenshots
gh run download "$run" -n roborazzi-goldens -D platform/android/sdk/src/test/screenshots
ls platform/android/sdk/src/test/screenshots | wc -l
git add platform/android/sdk/src/test/screenshots
git diff --cached --stat
git commit -m "test(sdk): Roborazzi goldens, recorded on Linux CI" -m "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"
git push origin --delete roborazzi-record
```

  Expected: the run's `headSha` is `HEAD`, the job is green, and the PNG count equals the number of SDK `@Preview`s. Open three goldens with the Read tool (`ComponentsLight`, `TitledLoadingDark`, `ChromeKitDark`) and confirm that they render correctly.

- [ ] **Step 5: Merge and push** (spec decision 2, memory `finish-branch-default-merge-push`):

```bash
cd /c/dev/superin
git merge --no-ff feat/flat-frosted -m "Merge branch 'feat/flat-frosted': F5 Rest + audit -- Profile, Activity, paywall and onboarding in the flat-frosted frame; screens keep their title through the first load; radio semantics, per-row names and 200 percent text; Roborazzi goldens verified in CI"
git push origin master
cd /c/dev/superin-flat && git merge --ff-only master
gh run list --limit 3
```

  The push changes no server path, so deploy-server does not run. Watch `ci` on master with `gh run watch <id> --exit-status`.
  - Its `verifyRoborazziDebug` is the first verify against the committed goldens.
  - If verify fails, download `roborazzi-diffs` and read the diff.
  - A one-pixel antialias drift is a non-determinism, not a regression. Re-record with `gh workflow run roborazzi-record.yml --ref master`, then commit the artifact to master as `test(sdk): re-record goldens on master`.
  - Any real visual diff is a bug, so fix it.

- [ ] **Step 6: STOP and ask the owner before tagging `v0.4.0`.** Do not tag. Report:
  - the merge sha, CI's status and the screenshot paths;
  - every parked Minor and every device limitation (keyboard, Premium-only paywall, no API 26–29 image);
  - the open questions below.

  Ask: "F5 is merged and CI is green. Tag `v0.4.0` now (deploy-store ships it to Play internal), or hold?"

---

## Self-review

**Spec coverage** (the §5 F5 row, the §4 "Profile" and "Everything else", and the §5 Roborazzi bullets):

| Spec item | Where it is done |
|---|---|
| Profile: `LargeTitle`, identity, "Your plan" with the quota bar and reset line and Upgrade in tint, Settings with trailing values, Privacy, the red group, a version footnote, `NotificationsOffCard` as an inset warning row | Task 4 |
| Activity: Back circle, `LargeTitle`, day-grouped inset groups | Task 3 |
| Paywall: ✕ circle, the 3D mascot hero, benefits in an inset group with checks, a product card with a full-width tint capsule, the success state keeping its mascot animation | Task 5 |
| Sign-in and intro: mascot mark, Title 1, feature rows in an inset group on `tintSoft`, a white capsule Google button with a 1 px `outline`, the intro demo inheriting the new bubble and card, capsule page dots | Task 6 |
| First-apps: an inset group of check rows, `Button` "Start" and `TextButton` "Skip" | Task 6 |
| Dialogs at 28 dp on a card surface, snackbars as an opaque `inverseSurface` capsule | Task 1 test; the hosts go in Tasks 3–5; Task 12 greps |
| The mascot in every empty, error and paywall state | Activity's `IllustratedState`, `SuperinErrorRetry`'s Oops, the paywall hero and success, and Task 10's stamp |
| Full device pass, light/dark × EN/VI | Task 12 Step 2 |
| Final WCAG audit | See the next table |
| Roborazzi goldens committed, with CI verify, recorded only on Linux | Task 11 (infra) + Task 12 Step 4 (record and commit) + Step 5 (verify on master) |
| Ask the owner about `v0.4.0` | Task 12 Step 6 |

What the WCAG audit covers:

| WCAG area | Covered by |
|---|---|
| Contrast | No new colour pair. Every new pair is already pinned by `ColorSchemeContrastTest` on every surface: tint on card for the Upgrade row; label2 on card for the values; red on card for the red group; tint on tintSoft over card for the initials; `outline` on background for the dots and the Google stroke; tint on background for the active dot |
| 1.4.1 (use of colour) | The inset field error line (Task 1) |
| 1.4.4 (resize text) | Segment auto-size and mood at 200 % (Tasks 1, 7) |
| 1.4.11 (non-text contrast) | The intro dot on `outline` (Task 6) |
| 2.5.8 (target size) | Every new control is at least 48 dp, pinned for the settings row, Subscribe, the Close circle and the Activity Back circle |
| 4.1.2 (name, role, value) | Radios (Tasks 1, 7), per-row names, natural-case headings, the held spinner (Task 7), the read-aloud cross-fades (Tasks 2, 4, 5, 6, 8) |
| On device | The element-tree order check (Task 12) |

**Carries 1–20:** Tasks 2; 1; 1; 1+7; 1+7; 1+7; 7; 7; 7; 7; 7; 7 (ruling); ruling + 12; 10; 9; 6; 2; 3/4/5; ruling; 12.

**Motion rule:**
- Cross-fades with `semanticsOnlyWhen` placed first: `ScreenContent`, the paywall view and its success, Profile's plan action, the Google button, and chat's quota row.
- `AnimatedRow` for the sign-in error, the failed chat turn and Profile's allowance.
- `Motion.rowEnter` / `rowExit` for Profile's notifications row, the paywall's progress bar, the intro's bottom row, the intro demo's thinking row, and the chat trace steps.
- `animatedColor` and `animatedEnabled` for the intro dots, Subscribe, Restore, Start and the month switcher's next arrow.
- `animateDpAsState` on `Motion.medium` for the group corners and the dot width.
- `SizeTransform` on `Motion.medium` everywhere `AnimatedContent` is used.
- Task 8's grep proves no default-spec transition is left.

**Placeholder scan.** Every test is written out. Task 8 adds no screen test, on purpose: its swaps adopt SDK helpers that `MotionTest` already pins, and its guard is the grep. Nothing defers a decision.

**Type consistency:**
- `CapsuleSegmentedControl(…, role)` (Task 1) is used in Task 7: Reminders' repeat and Journal's mood.
- `CapsuleChip(…, singleChoice)` (Task 1) is used in Task 7: the Expenses category and currency, the Shopping aisle and the Notes tags.
- `SettingsRow(…, value, chevron)` (Task 1) is used in Task 4.
- `ScreenContent(…, title)` (Task 2) is used in Tasks 2, 3 and 10.
- `DetailChrome(onBack, onAskSuperin, backIcon, backDescription, content)` (Task 3) is used in Task 5.
- `ActivityScreen` and `ActivityRoute` lose `onBack` in Task 3. `BillingScreen` and `BillingRoute` lose `onClose` in Task 5. `AppsRoute` gains `latestActivity` and `onRefreshActivity` in Task 9.
- `ActivityTileSize` (Task 3) is internal to `activity/`. `ScreenState<ActivityContent>.latest` (Task 9) is used by `MainActivity` and `AppsScreenTest`.
