# R6 Onboarding Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A first launch sells the product's one idea before asking for an account: one agent, and every app teaches it something. A first sign-in with nothing installed ends with the user picking their first abilities.

**Architecture:**
- The signed-out root becomes a four-page `HorizontalPager`:
  1. Meet Superin.
  2. A live Compose mini-demo.
  3. App tiles floating in around the mascot.
  4. Today's sign-in content.
- A device-level `IntroStore` remembers `intro_seen` and survives sign-out. A returning device opens on page 4.
- After a *fresh* sign-in (a signed-out → signed-in transition in this process), the signed-in root shows a first-apps gate before the Shell:
  - While the catalogue loads, the gate waits.
  - If anything is installed, or the load fails, it hands straight to the Shell.
  - Otherwise it shows **Pick your first apps**. Start installs the selection and opens Chat; Skip opens Chat.
- No backend change.

**Tech Stack:** Kotlin 2.4, Jetpack Compose Material 3 (BOM 2026.08.00), `androidx.compose.foundation.pager`, Ktor `MockEngine` in tests, Robolectric.

**Spec:** `docs/superpowers/specs/2026-10-03-agent-superapp-redesign-design.md` (§6, §9, §11 R6 row, §12)

## Global Constraints

- **`AGENTS.md` binds every task:**
  - Fixed toolchain, version catalog only.
  - Tokens come from `:platform-sdk` `ui.theme`: no raw `Color(0x…)`, no bare gap `dp`. Component sizes such as 52.dp and 112.dp are fine.
  - Every user-visible string is a resource: `values/` English, `values-vi/` Vietnamese, using the shell prefixes `intro_`, `first_apps_`, `sign_in_`.
  - Route/Screen split, with previews built from state literals (light and dark).
  - Ponytail ladder.
- **Vocabulary (spec binding decision 2):**
  - *Store* / *Cửa hàng*, *My apps* / *App của tôi*, *Install* / *Cài đặt*.
  - The agent is *Superin*.
  - Copy frames every app as an ability of Superin.
- **Data honesty:** no control that cannot act. A premium app the user is not entitled to is shown with its pill and cannot be selected.
- **Palette unchanged:** colour roles only.
- **Mascot:** `MascotArt(MascotPose.Idle | Happy, …)` from the SDK; decorative unless it is a page's only content.
- **Reduced motion:** every animation checks `ValueAnimator.areAnimatorsEnabled()`, the pattern `SuperinSkeleton` and `InstallMoment` use. With it off, show the final frame, static.
- **Plugin isolation:** the shell never references a plugin's classes or resources. App identity comes through `AppEntry` (`appId`, `titleRes`, `descriptionRes`, `iconRes`, `accent`) and the SDK's `appIconOf`/`accentOf`.
- **Android Lint runs in CI** (`lintDebug`). Never call `LocalContext.current.getString`/`.resources` in a composable or effect; use `stringResource` or `LocalResources.current`.
- **Robolectric:**
  - Resolve strings by id, never by English literal.
  - Use `useUnmergedTree = true` for text inside merged clickable nodes.
- **Environment:**
  - `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"`.
  - Mass Robolectric "Unknown type of test metadata" means: delete that module's `build/test-results` and rerun once.
  - The emulator is the controller's; never run `installDebug` or connected tests.
- **Gates per task:**
  - `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug ktlintFormat`
  - `uv run python tools/lint/check_composable_strings.py`
- **Commits:**
  - Conventional message, ending with the line `Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>`.
  - Stage explicit paths and check `git diff --cached --stat`.
  - Local `master` only. Never push.
- **Existing behaviour to keep:**
  - Sign-in states: idle, loading (the button disables and shows a spinner), and error with message.
  - The consent line's two links (`SignInScreenTest`).
  - The no-Google-account error copy.
  - Every sign-out path clears what it clears today; `intro_seen` is **not** cleared.

## Refinements (controller rulings before execution)

- **R6-1 Intro persistence.**
  - `intro_seen` lives in its own `SharedPreferences` file (`superin_intro`), not in `UserIdentityStore`, which is cleared at sign-out. It describes the device, not the account.
  - It is written when page 4 becomes the settled page, by Skip or by swiping.
- **R6-2 Fresh sign-in.** The gate shows only on a signed-out → signed-in transition seen in this process, held in `rememberSaveable` so a rotation keeps it. A cold start with a stored session goes straight to the Shell. If the process dies at the picker, a restore from saved state shows it again; a cold start with the task gone skips it. That is acceptable: the picker is an offer, not a requirement.
- **R6-3 Permission timing.**
  - Start installs the selection and hands to the Shell at once. The Shell's existing `installed` collector asks `POST_NOTIFICATIONS` when a notifying app's install lands, and skips the banner because Chat is current.
  - The gate asks for nothing itself. `installed` is a `SharedFlow` with no replay, so asking in both places could show the dialog twice.
  - ponytail: an install that lands before the Shell's collector subscribes (within a frame) asks nothing; the switch-on path still asks later.
- **R6-4 The demo card is a picture, not a plugin card.** Page 2 draws the SDK `ActionCard` from literal strings, using the Reminders entry's icon and accent when bundled. A plugin's `ChatCard` has live actions (Delete/Undo hit the network) and has no place before sign-in.
- **R6-5 Selection defaults.**
  - Show every bundled catalogue app.
  - Preselect `todo` and `reminders` when they are free.
  - A premium app is selectable only when `entitled == true`. Otherwise its row shows the Premium pill and is disabled.
  - Start is enabled only with a selection.

---

### Task 1: The intro pager and the sign-in page

**Files:**
- Create: `app/src/main/kotlin/com/superin/app/auth/IntroStore.kt`
- Create: `app/src/main/kotlin/com/superin/app/auth/IntroScreen.kt`. It holds the pager, pages 1 and 3 laid out statically, the page indicator, and Skip/Next. Pages 2 and 3 get their motion in Task 2.
- Modify: `app/src/main/kotlin/com/superin/app/auth/SignInScreen.kt`. Expose the sign-in content as the pager's last page and keep `SignInScreen` working: the existing test and previews use it.
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatBubble.kt` (extract `UserBubbleCard`; chat tests unchanged)
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt`. The signed-out branch builds `IntroStore` and calls the new route.
- Modify: `app/src/main/res/values/strings.xml`, `app/src/main/res/values-vi/strings.xml`.
- Test: `app/src/test/kotlin/com/superin/app/auth/IntroScreenTest.kt`, `app/src/test/kotlin/com/superin/app/auth/IntroStoreTest.kt`

**Interfaces:**
- Produces:
  - `class IntroStore(context: Context) { fun seen(): Boolean; fun markSeen() }`
  - `@Composable fun SignInRoute(viewModel: AuthViewModel, introSeen: Boolean, onIntroSeen: () -> Unit, entries: List<AppEntry>)`. This replaces today's one-argument `SignInRoute`.
  - `@Composable fun IntroScreen(state: SignInUiState, introSeen: Boolean, entries: List<AppEntry>, onSignIn: () -> Unit, onIntroSeen: () -> Unit)`
  - `const val INTRO_PAGES = 4` (internal), with the last page index `INTRO_PAGES - 1`.
  - Two internal composable slots for Task 2: `IntroDemo(playing: Boolean)` and `IntroAppsArt(entries: List<AppEntry>, playing: Boolean)`. In Task 1 they render their final, static frames. Task 2 animates them without changing their signatures.

Strings, all new:

| name | en | vi |
|---|---|---|
| `intro_meet_title` | Meet Superin, your personal agent | Gặp Superin, trợ lý riêng của bạn |
| `intro_meet_body` | Just tell it what you need. | Cứ nói điều bạn cần. |
| `intro_say_title` | Just say it | Cứ nói thôi |
| `intro_say_body` | Superin turns what you say into done. | Superin biến lời bạn nói thành việc đã xong. |
| `intro_apps_title` | Install apps, gain abilities | Cài app, thêm khả năng |
| `intro_apps_body` | Each app you install teaches Superin something new. | Mỗi app bạn cài dạy Superin thêm một điều mới. |
| `intro_skip` | Skip | Bỏ qua |
| `intro_next` | Next | Tiếp |
| `intro_page` | Page %1$d of %2$d | Trang %1$d/%2$d |
| `intro_demo_prompt` | Remind me to pay the electricity bill at 9am tomorrow | Nhắc mình trả tiền điện lúc 9 giờ sáng mai |
| `intro_demo_event` | Reminder set | Đã đặt lời nhắc |
| `intro_demo_title` | Pay the electricity bill | Trả tiền điện |
| `intro_demo_when` | Tomorrow, 9:00 AM | 9:00 sáng mai |

- [ ] **Step 1: Write the failing tests.**

`IntroStoreTest` runs under Robolectric with `RuntimeEnvironment.getApplication()`. It checks three things:
- a fresh store says not seen;
- after `markSeen()` it says seen;
- a new `IntroStore` over the same context still says seen.

`IntroScreenTest` drives `IntroScreen` from literals with an empty or `TestAppEntry` list:
- **Not seen:** page 1's `intro_meet_title` shows, plus Skip and Next; the sign-in button (`sign_in_google_button`) does not.
- **Next:** each tap advances one page. On page 4 the Google button shows, Skip and Next are gone, and `onIntroSeen` ran once.
- **Skip:** from page 1 it lands on page 4, and `onIntroSeen` ran.
- **Seen:** the screen opens on page 4 (Google button visible). `onIntroSeen` is not called again; it is already seen.
- **Sign-in states:** on page 4 the loading state disables the button, and the error state shows the error string. These are the behaviours today's `SignInScreen` has.
- **Page indicator:** it is one node whose content description is `intro_page` with the current page number and the total.

Use `compose.mainClock`/`waitForIdle` after page changes, since `animateScrollToPage` needs frames.

- [ ] **Step 2: Run them and watch them fail.**

- [ ] **Step 3: Implement.**

`IntroStore`:

```kotlin
/**
 * Whether this device has seen the intro (spec §6). Device-level on purpose: it survives sign-out, so a
 * returning user lands on the sign-in page, and it is not identity -- plain SharedPreferences, like
 * UserIdentityStore, in its own file because that one is cleared when a session ends.
 */
class IntroStore(context: Context) {
    private val prefs = context.getSharedPreferences("superin_intro", Context.MODE_PRIVATE)

    fun seen(): Boolean = prefs.getBoolean(KEY_SEEN, false)

    fun markSeen() {
        prefs.edit().putBoolean(KEY_SEEN, true).apply()
    }

    private companion object {
        const val KEY_SEEN = "intro_seen"
    }
}
```

`IntroScreen`:
- `val pager = rememberPagerState(initialPage = if (introSeen) INTRO_PAGES - 1 else 0) { INTRO_PAGES }`.
- Mark the intro seen when the last page settles:
  ```kotlin
  LaunchedEffect(pager.settledPage) {
      if (pager.settledPage == INTRO_PAGES - 1 && !introSeen) onIntroSeen()
  }
  ```
- Layout: a `Column(Modifier.fillMaxSize().systemBarsPadding())` holding a `HorizontalPager(pager, Modifier.weight(1f))`. Under it is a bottom bar shown only while `pager.currentPage < INTRO_PAGES - 1`:
  - a `TextButton` Skip that animates to the last page;
  - the page dots: a `Row` of four 8.dp circles, `primary` for current and `outlineVariant` otherwise, with `clearAndSetSemantics { contentDescription = <intro_page> }` on the row;
  - a `Button` Next that animates to the next page.
- Use `rememberCoroutineScope()` for the scroll calls.
- Pages 1–3 share a private `IntroPage(art: @Composable () -> Unit, title: String, body: String)`. It is a column centred in the page, with the art, then the title in `headlineSmall` with `textAlign = Center`, then the body in `bodyLarge`, `onSurfaceVariant`, centred.
  - Page 1's art is `MascotArt(MascotPose.Idle, Modifier.size(160.dp))`.
  - Page 2's art is `IntroDemo(playing = pager.settledPage == 1)`.
  - Page 3's art is `IntroAppsArt(entries, playing = pager.settledPage == 2)`.
- Page 4 is today's sign-in content. Refactor `SignInScreen`'s body into `internal fun SignInContent(state, onSignIn, modifier)`, and have `SignInScreen` call it with the full-screen modifier it has today. Page 4 calls `SignInContent` without `systemBarsPadding`, because the pager's column already applies it.

Task 1's static frames:
- `IntroDemo`: a right-aligned user bubble holding `intro_demo_prompt`. It must look exactly like the chat's: `ChatBubble.kt`'s private `UserBubble` picks shape and colours (`primaryFixed` in light, `primaryContainer` in dark, by surface luminance). Extract that `Card` into `internal fun UserBubbleCard(modifier: Modifier = Modifier, content: @Composable () -> Unit)` in `ChatBubble.kt`, have `UserBubble` call it (its `SelectionContainer` stays inside), and use it here. Below it, the card: `ActionCard(icon, accent, appName, event = intro_demo_event) { Text(intro_demo_title, titleMedium); Text(intro_demo_when, bodyMedium) }`. The icon, accent and name come from `entries.firstOrNull { it.appId == "reminders" }`. Use `appIconOf("reminders", bundled, null)` and `accentOf("reminders", bundled)`, where `bundled = entries.associateBy { it.appId }`, and take the name from the entry's `titleRes`. With no Reminders entry, show the card with the SDK fallbacks those functions already return and no app name: `appName = ""`. Read `ActionCard` for how it renders an empty name; if it reads wrong, render the bubble only.
- `IntroAppsArt`: `MascotArt(MascotPose.Happy, Modifier.size(140.dp))` in a `Box`, with each entry's `AppTile(appIconOf(id, bundled, null), accentOf(id, bundled), 48.dp)` placed on an arc above it. Place them with `Modifier.offset`, spread over 150° to 30°, at a radius of about 120.dp. Use at most six tiles.

`SignInRoute`:

```kotlin
@Composable
fun SignInRoute(viewModel: AuthViewModel, introSeen: Boolean, onIntroSeen: () -> Unit, entries: List<AppEntry>) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    IntroScreen(state, introSeen, entries, onSignIn = viewModel::signIn, onIntroSeen = onIntroSeen)
}
```

`MainActivity`'s signed-out branch:
- Build `val introStore = remember { IntroStore(applicationContext) }` beside `identityStore`.
- Hold `var introSeen by rememberSaveable { mutableStateOf(introStore.seen()) }`.
- Hoist `val entries = remember { AppRegistry.load() }` above the `if (signedIn)` so both branches use it. `Shell` already takes `entries`.
- Call `SignInRoute(authViewModel, introSeen, onIntroSeen = { introStore.markSeen(); introSeen = true }, entries)`.

Previews for `IntroScreen`, light and dark: page 1 (not seen), page 4 (seen), page 4 loading, and page 4 error.

- [ ] **Step 4: Run the tests and watch them pass.** Keep `SignInScreenTest` green unchanged.

- [ ] **Step 5: Gates, then commit.**

```bash
git add app/src/main/kotlin/com/superin/app/auth/IntroStore.kt app/src/main/kotlin/com/superin/app/auth/IntroScreen.kt app/src/main/kotlin/com/superin/app/auth/SignInScreen.kt app/src/main/kotlin/com/superin/app/MainActivity.kt app/src/main/res/values/strings.xml app/src/main/res/values-vi/strings.xml app/src/test/kotlin/com/superin/app/auth/IntroScreenTest.kt app/src/test/kotlin/com/superin/app/auth/IntroStoreTest.kt
git diff --cached --stat
git commit -m "feat(onboarding): a four-page intro sells one agent with many abilities before sign-in, and a returning device opens on sign-in"
```

---

### Task 2: The intro's motion — the live demo and the floating tiles

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/auth/IntroScreen.kt` (only `IntroDemo` and `IntroAppsArt` bodies, plus private helpers)
- Test: `app/src/test/kotlin/com/superin/app/auth/IntroScreenTest.kt`

**Interfaces:**
- Consumes: `IntroDemo(playing)` and `IntroAppsArt(entries, playing)` from Task 1. Their signatures are unchanged.
- Produces: no new public API. Add `internal const val DEMO_CARD_TAG = "intro_demo_card"`; the card's `Modifier.testTag` is the only test tag, because a card's appearance has no text that is not already on screen as the bubble.

- [ ] **Step 1: Write the failing tests.**
  - **Reduced motion:** with animators disabled, set as `InstallMomentTest` does (read that file and reuse its `setDurationScale` helper or the pure-helper fallback), page 2 shows the full prompt text and the card (`DEMO_CARD_TAG`) at once.
  - **Played:** with animators on and `compose.mainClock.autoAdvance = false`, the card does not exist at first. After advancing the clock past the full sequence (expose `internal const val DEMO_TOTAL_MS` and advance by `DEMO_TOTAL_MS + 500`), the card exists and the prompt text is complete.
  - **Not playing:** an `IntroDemo(playing = false)` shows the final frame, the same as reduced motion. A page swiped past or not yet reached never sits half-typed.

- [ ] **Step 2: Run them and watch them fail.**

- [ ] **Step 3: Implement.**

`IntroDemo` is one `LaunchedEffect(playing)` driving three pieces of state: `typed: Int` characters of the prompt, `thinking: Boolean`, and `cardShown: Boolean`.

```kotlin
val animate = playing && ValueAnimator.areAnimatorsEnabled()
var typed by remember(prompt) { mutableIntStateOf(if (animate) 0 else prompt.length) }
var thinking by remember { mutableStateOf(false) }
var cardShown by remember { mutableStateOf(!animate) }
LaunchedEffect(animate, prompt) {
    if (!animate) { typed = prompt.length; thinking = false; cardShown = true; return@LaunchedEffect }
    typed = 0; cardShown = false
    while (typed < prompt.length) { delay(TYPE_MS); typed++ }
    thinking = true; delay(THINK_MS); thinking = false
    cardShown = true
}
```

- Use `TYPE_MS = 35L` and `THINK_MS = 900L`.
- `DEMO_TOTAL_MS` is `prompt`-independent: compute it from the English prompt's length as an upper bound, or make the test advance in a loop until the card appears, capped. Choose one and say which in the report.
- The bubble shows `prompt.take(typed)`. Its semantics carry the full prompt (`semantics { contentDescription = prompt }` with `clearAndSetSemantics` on the visible text), so TalkBack never reads half-typed text.
- While `thinking`, show `AgentAvatar(thinking = true, contentDescription = null)` from the SDK (`Mascot.kt`; it bobs and honours reduced motion itself) beside `ThinkingDots()` (`chat/ChatToolTrace.kt`, already `internal`).
- The card appears through `AnimatedVisibility(cardShown, enter = slideInVertically { it / 3 } + fadeIn())`.

`IntroAppsArt`: each tile animates from the mascot's centre to its arc position, with alpha 0 → 1. Use one `Animatable(0f)` per tile, started with a 90 ms stagger by `LaunchedEffect(playing)` and driven by a `spring(dampingRatio = Spring.DampingRatioMediumBouncy)`. When `!playing` or animators are off, snap every tile to 1.

- [ ] **Step 4: Run the tests and watch them pass.** Keep all of Task 1's tests green.

- [ ] **Step 5: Gates, then commit.**

```bash
git add app/src/main/kotlin/com/superin/app/auth/IntroScreen.kt app/src/test/kotlin/com/superin/app/auth/IntroScreenTest.kt
git diff --cached --stat
git commit -m "feat(onboarding): the intro shows Superin at work -- a request types itself, the agent thinks, a reminder lands -- and apps fly in around the mascot"
```

---

### Task 3: Pick your first apps

**Files:**
- Create: `app/src/main/kotlin/com/superin/app/store/FirstAppsScreen.kt`. It holds `FirstAppsGate`, `FirstAppsScreen` and the pure `firstAppsDefaults`.
- Create: `app/src/main/kotlin/com/superin/app/push/NotificationPermission.kt` (`rememberNotificationPermissionAsk`, extracted from the Shell)
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt` (the fresh-sign-in flag and the gate; the Shell uses the extracted helper)
- Modify: `app/src/main/res/values/strings.xml`, `app/src/main/res/values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/store/FirstAppsScreenTest.kt`

**Interfaces:**
- Consumes: `StoreViewModel` (`state`, `refreshIfUnloaded()`, `install(appId)`), `StoreContent.installed()`, `PremiumPill`, `AppTile`, `appIconOf`, `accentOf`, `AppEntry.descriptionRes`.
- Produces:
  - `fun firstAppsDefaults(apps: List<StoreAppOut>, bundled: Set<String>): Set<String>`. It returns the free bundled ids among `todo` and `reminders`.
  - `fun selectable(app: StoreAppOut): Boolean = app.premium != true || app.entitled == true`.
  - `fun isFreshSignIn(previous: Boolean?, now: Boolean): Boolean = previous == false && now`.
  - `@Composable fun FirstAppsGate(vm: StoreViewModel, bundled: Map<String, AppEntry>, onDone: () -> Unit)`.
  - `@Composable fun FirstAppsScreen(apps: List<StoreAppOut>, bundled: Map<String, AppEntry>, selected: Set<String>, onToggle: (String) -> Unit, onStart: () -> Unit, onSkip: () -> Unit)`.
  - `@Composable fun rememberNotificationPermissionAsk(): () -> Unit`. This is today's Shell lambda, moved unchanged. The Shell calls it, and nothing else does yet.

Strings, all new:

| name | en | vi |
|---|---|---|
| `first_apps_title` | Pick your first apps | Chọn những app đầu tiên |
| `first_apps_body` | Each one gives Superin a new ability. You can change them anytime in the Store. | Mỗi app cho Superin thêm một khả năng. Bạn có thể đổi bất cứ lúc nào trong Cửa hàng. |
| `first_apps_start` | Start | Bắt đầu |
| `first_apps_skip` | Skip | Bỏ qua |

- [ ] **Step 1: Write the failing tests** in `FirstAppsScreenTest`. The pure parts are plain JUnit; the screen and gate run under Robolectric with the `StoreViewModel`-over-`MockEngine` setup `StoreScreenTest` uses.
  - **`firstAppsDefaults`:**
    - with todo, reminders and notes, where notes is premium, it gives `{todo, reminders}`;
    - with reminders not bundled, it gives `{todo}`;
    - when todo is premium (hypothetical), todo is excluded.
  - **`isFreshSignIn`:** `(false, true)` is true; `(null, true)`, `(true, true)` and `(true, false)` are false.
  - **Screen:**
    - Each bundled catalogue app shows a row. Todo's and Reminders' checkboxes are on, and Notes' is off and disabled, with the Premium pill.
    - Tapping Todo's row toggles it off.
    - With nothing selected, Start is disabled.
  - **Gate:**
    - With catalogue JSON where nothing is installed, the gate shows the screen. Start sends `POST /v1/store/apps/todo/install` and `…/reminders/install` (record them in the engine), and `onDone` runs.
    - Skip runs `onDone` with no install request.
    - With catalogue JSON where one app is installed, `onDone` runs without the screen ever showing.
    - With a catalogue that answers 500, `onDone` runs.

- [ ] **Step 2: Run them and watch them fail.**

- [ ] **Step 3: Implement.**

`FirstAppsGate`:

```kotlin
@Composable
fun FirstAppsGate(vm: StoreViewModel, bundled: Map<String, AppEntry>, onDone: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refreshIfUnloaded() }
    val content = (state as? ScreenState.Data)?.value
    val offer = content?.apps?.filter { it.id in bundled }.orEmpty()
    // Only an account with nothing installed is offered a first pick (spec §6); anything else -- a
    // returning account, a failed catalogue, a build bundling nothing the server lists -- goes on.
    val handOver = state is ScreenState.Error || (content != null && (content.installed().isNotEmpty() || offer.isEmpty()))
    LaunchedEffect(handOver) { if (handOver) onDone() }
    if (content == null || handOver) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    var selected by rememberSaveable { mutableStateOf(firstAppsDefaults(offer, bundled.keys).toList()) }
    FirstAppsScreen(
        apps = offer,
        bundled = bundled,
        selected = selected.toSet(),
        onToggle = { id -> selected = if (id in selected) selected - id else selected + id },
        onStart = { selected.forEach(vm::install); onDone() },
        onSkip = onDone,
    )
}
```

`rememberSaveable` holds a `List<String>`, which is saveable, rather than a `Set`. Read `installed()` from `StoreContent`, which exists, and check its exact name.

`FirstAppsScreen`:
- A `Scaffold` with a bottom bar row. Its padding is `Spacing.screenMargin` horizontal plus `navigationBarsPadding()`, and it holds a `TextButton` Skip and a `Button` Start (`enabled = selected.isNotEmpty()`, weight 1).
- The content is a `LazyColumn` with `statusBarsPadding()`:
  - a header item: `MascotArt(MascotPose.Present, Modifier.size(96.dp))`, `first_apps_title` (`headlineSmall`) and `first_apps_body` (`bodyMedium`, `onSurfaceVariant`);
  - one row per app.
- Each row is a `Row` with `Modifier.toggleable(value = id in selected, enabled = selectable(app), role = Role.Checkbox, onValueChange = { onToggle(id) })` and `heightIn(min = 72.dp)`. It holds `AppTile(appIconOf(id, bundled, app.icon), accentOf(id, bundled), 48.dp)`, then a column with the name (`titleMedium`) plus `PremiumPill()` when `app.premium == true`, then the plugin's `descriptionRes` (`bodySmall`, two lines max), then `Checkbox(checked = id in selected, onCheckedChange = null, enabled = selectable(app))`.

`NotificationPermission.kt`: move the Shell's `permissionLauncher` and `askNotificationPermission` lambda into:

```kotlin
/** Asks POST_NOTIFICATIONS (API 33+) when it is not granted yet -- when it matters, never at launch (spec §4.1). */
@Composable
fun rememberNotificationPermissionAsk(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return remember(context, launcher) {
        {
            if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
```

In the Shell, call `val askNotificationPermission = rememberNotificationPermissionAsk()` in place of the moved block. Keep its comment, trimmed to what it still says. The gate does not ask (R6-3).

`MainActivity`:

```kotlin
// R6-2: the first-apps offer follows a sign-in seen in this process, not a cold start with a session.
var lastSignedIn by rememberSaveable { mutableStateOf<Boolean?>(null) }
var offerFirstApps by rememberSaveable { mutableStateOf(false) }
LaunchedEffect(signedIn) {
    if (isFreshSignIn(lastSignedIn, signedIn)) offerFirstApps = true
    if (!signedIn) offerFirstApps = false
    lastSignedIn = signedIn
}
```

Put it beside the existing `LaunchedEffect(signedIn)`, or fold it in. In the signed-in branch, first build `val bundled = remember(entries) { entries.associateBy { it.appId } }`, then:

```kotlin
if (offerFirstApps) FirstAppsGate(storeViewModel, bundled, onDone = { offerFirstApps = false }) else Shell(...)
```

Previews for `FirstAppsScreen`, light and dark, from a literal three-app list (one premium).

- [ ] **Step 4: Run the tests and watch them pass**, along with the whole `:app` suite. The Shell's permission behaviour must be unchanged, and `ShellNavigationTest` must stay green.

- [ ] **Step 5: Gates, then commit.**

```bash
git add app/src/main/kotlin/com/superin/app/store/FirstAppsScreen.kt app/src/main/kotlin/com/superin/app/push/NotificationPermission.kt app/src/main/kotlin/com/superin/app/MainActivity.kt app/src/main/res/values/strings.xml app/src/main/res/values-vi/strings.xml app/src/test/kotlin/com/superin/app/store/FirstAppsScreenTest.kt
git diff --cached --stat
git commit -m "feat(onboarding): a first sign-in with nothing installed picks its first abilities, Todo and Reminders ready to go"
```

---

### Task 4: Spec refinements (controller)

- [ ] **Step 1:** Add the R6 refinements to §6:
  - device-level `intro_seen` (R6-1);
  - fresh sign-in only (R6-2);
  - the permission ask is left to the Shell's install collector (R6-3);
  - the demo card is a picture (R6-4);
  - selection defaults and premium rows (R6-5).
- [ ] **Step 2:** Commit `docs(design): R6 refinements — device-level intro, fresh-sign-in picker, demo card as picture`.
