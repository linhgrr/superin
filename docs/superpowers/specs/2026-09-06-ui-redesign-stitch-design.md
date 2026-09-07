# UI Redesign to the Stitch "Modern Material Iris" Design — Design

**Status:** approved for planning (2026-09-06)

**Goal:** Replace the Material 3 *baseline* appearance every screen currently
renders with the design published in Stitch, and standardise the design tokens so
the shell and every plugin UI draw from one source.

**Design source (authoritative):** Stitch project
`projects/17199739861751046433` — *Superin Android AI Superapp Design* — design
system **"Modern Material Iris"** (`assets/55d10572486e4f00bca55e0429e6bb17`,
version 1). Five screens: Chat, Store, App của tôi, Todo mini-app, app icon.
The screens' generated HTML (Tailwind classes that name design tokens directly)
is the structural reference; the design system's `designMd` front-matter is the
token reference.

## Global Constraints

Inherited from `AGENTS.md`; every task is bound by these.

- **Toolchain, fixed:** Kotlin 2.4.10, AGP 9.4.0, Gradle 9.7.1, `minSdk 26`,
  `compileSdk`/`targetSdk 37`, `jvmTarget 17` on JDK 21.
- **Version catalog only.** No version literal in a `build.gradle.kts`.
- **Kotlin work routes through `kta-*` skills:** `kta-compose-developer` for
  `@Composable` code, `kta-unit-test` for Kotlin tests, `kta-code-review` for
  every Kotlin diff.
- **Every user-visible string is a resource**, English in `values/`, Vietnamese
  in `values-vi/`. A plugin's names start with `<app_id>_`; `:platform-sdk`
  resources start with `superin_`. `tools/lint/check_composable_strings.py`
  gates this.
- **`apps/*/ui` may declare no `project(":")` dependency** beyond what the
  `superin.plugin-ui` convention plugin already gives it (`:platform-sdk`).
  `tools/lint/check_isolation.py` gates this.
- **Never hand-edit `generated/`.** This redesign adds no DTO and regenerates
  nothing — it consumes the models that already exist.
- Conventional commits; `./gradlew ktlintFormat` before committing.

## Non-Goals

- **No backend change, no schema change, no codegen run.** Anything the design
  draws that no existing field can supply is dropped, listed in §9.
- No chat history screen (the `ConversationPage` DTO exists; no UI consumes it).
- No search, no category taxonomy, no sort, no per-app AI configuration.
- No dynamic colour (Material You wallpaper extraction) — it would override the
  palette this design specifies.
- No animation work beyond what M3 components do by default.

## Binding Decisions

1. **The design system's machine token block is the palette of record for
   light.** The document disagrees with itself: its `designMd` front-matter says
   `primary #183ce6` / `primary-container #3d5afe`, while its prose says
   `primary #3D5AFE` / `primary-container #E0E7FF`. The rendered screens use the
   front-matter (a chat user bubble is saturated blue with near-white text —
   `primary-container #3d5afe` on `on-primary-container #f1f0ff`, which the pale
   prose container cannot produce). Front-matter wins; prose is treated as
   commentary.
2. **Dark comes from the prose, which is the only place a dark set exists.**
   Roles the prose names are copied verbatim; the rest fall back to
   `darkColorScheme()` defaults or are derived from the light palette's own
   `*-fixed` roles (§2.2), never invented.
3. **The design system maps onto `ColorScheme` / `Typography` / `Shapes` with no
   remainder.** No bespoke token layer, no `CompositionLocal` of our own: a
   plugin screen inherits the whole system through `MaterialTheme` the moment the
   shell wraps it. Only *spacing* has no M3 slot, so only spacing gets an object.
4. **The theme moves to `:platform-sdk`.** It is the one module both the shell
   and every plugin UI already depend on, so it is the only place a shared token
   can live without breaking plugin isolation. A plugin `@Preview` then renders
   the real theme instead of the baseline.
5. **Each screen owns its top bar; the shell owns the navigation bar.** The four
   destinations have four different top-bar shapes (Chat carries an avatar,
   status line and no actions; Store, App của tôi and a plugin route carry a
   plain title, the plugin route also a back arrow). Pushing that into the shell
   would make the shell know every screen's chrome.
6. **Uninstall moves from Store to App của tôi.** The design's Store shows
   *Cài đặt* / *Mở*, and puts *Gỡ bỏ* in the per-app overflow menu on App của
   tôi. Following it keeps the capability, in one place, where the design put it.
7. **Data honesty over pixel fidelity.** No control is drawn that cannot act, and
   no number is drawn that is not measured. §9 lists every element dropped for
   this reason.

## §1 — Where the work lands

```
platform/android/sdk/src/main/
  kotlin/com/superin/platform/sdk/ui/theme/
    Color.kt      SuperinLightColors, SuperinDarkColors
    Type.kt       SuperinTypography (Be Vietnam Pro, 15 slots)
    Shape.kt      SuperinShapes (4/8/12/16/28 dp)
    Spacing.kt    object Spacing
    Theme.kt      SuperinTheme  (moved from :app)
  res/font/       superin_bevietnampro_{regular,medium,semibold}.ttf
  res/drawable/   superin_ic_*.xml     (Material Symbols, see §1.2)
  res/values{,-vi}/strings.xml         (+ shared contentDescription strings)

app/src/main/kotlin/com/superin/app/
  MainActivity.kt        edge-to-edge, vector nav icons, Hồ sơ tab
  ui/ChatScreen.kt       rewritten (§4)
  ui/StoreScreen.kt      rewritten (§5)
  ui/AppsScreen.kt       rewritten (§6)
  ui/ProfileScreen.kt    replaces SettingsScreen.kt (§7)
  ui/theme/Theme.kt      DELETED
  ChatViewModel.kt       tool-trace state (§4.3) + message timestamps (§4.2)
app/src/main/res/values{,-vi}/strings.xml

apps/todo/ui/src/main/kotlin/TodoScreen.kt   rewritten (§8)
apps/todo/ui/src/main/res/values{,-vi}/strings.xml

build-logic/.../superin.plugin-ui.gradle.kts  + compose-ui-tooling-preview
```

### §1.1 Import churn

`SuperinTheme` moves package, so three call sites change import only:
`MainActivity.kt`, `app/src/test/.../ui/StoreScreenTest.kt`, and the previews in
`ui/ChatMarkdown.kt`.

### §1.2 Icons

Material Symbols (outlined, weight 400) exported as vector drawables into
`:platform-sdk` `res/drawable/`, `superin_ic_` prefixed. The set the screens
actually reference — nothing speculative:

`chat`, `storefront`, `apps`, `account_circle`, `arrow_back`, `more_vert`,
`send`, `open_in_new`, `check_circle`, `progress_activity`, `add_task`,
`extension`, `auto_awesome`, `delete`, `logout`, `error`.

The `androidx.compose.material:material-icons-*` artifacts are deliberately not
added: the core set lacks `chat`/`storefront`/`apps`/`open_in_new`, and the
extended artifact is deprecated upstream and is the older Material Icons set, not
the Material Symbols set this design draws.

`StoreAppOut.icon` stays an emoji — it is backend data, and the shell has no
mapping from an app id to a glyph. It is rendered inside the design's tonal
rounded-square tile, so the tile shape and colour come from the design and only
the glyph comes from the server.

**Revised 2026-09-07.** The shell has such a mapping now: a bundled plugin
declares `AppEntry.iconRes` and ships the drawable in its own module, and the
emoji is what a tile falls back to. See §5 for the order and why it is the reverse
of the title's. A plugin's own icon is `<app_id>_ic_app`, not `superin_ic_*` — it
belongs to the plugin, and `superin.plugin-ui`'s `resourcePrefix` enforces that.
It is fetched by the same `tools/assets/fetch_design_assets.py` run, which now
writes plugin-owned symbols alongside the SDK's.

## §2 — Tokens

### §2.1 Light — `lightColorScheme()`, verbatim from the front-matter

```
primary #183ce6   onPrimary #ffffff   primaryContainer #3d5afe   onPrimaryContainer #f1f0ff
secondary #006b5e onSecondary #ffffff secondaryContainer #94f0df onSecondaryContainer #006f62
tertiary #006429  onTertiary #ffffff  tertiaryContainer #0b7f38  onTertiaryContainer #caffcc
error #ba1a1a     onError #ffffff     errorContainer #ffdad6     onErrorContainer #93000a
background #f9f9fc onBackground #1a1c1e
surface #f9f9fc   onSurface #1a1c1e   surfaceVariant #e2e2e5     onSurfaceVariant #444656
surfaceDim #dadadc  surfaceBright #f9f9fc
surfaceContainerLowest #ffffff  surfaceContainerLow #f3f3f6  surfaceContainer #eeeef0
surfaceContainerHigh #e8e8ea    surfaceContainerHighest #e2e2e5
outline #757688   outlineVariant #c5c5d9
inverseSurface #2f3133  inverseOnSurface #f0f0f3  inversePrimary #bbc3ff
surfaceTint #2848ee
primaryFixed #dee0ff  primaryFixedDim #bbc3ff  onPrimaryFixed #000f5d  onPrimaryFixedVariant #002ccd
secondaryFixed #97f3e2 secondaryFixedDim #7ad7c6 onSecondaryFixed #00201b onSecondaryFixedVariant #005047
tertiaryFixed #93f9a2 tertiaryFixedDim #77dc89  onTertiaryFixed #002109 onTertiaryFixedVariant #005321
```

Note `primaryContainer` is *more* saturated than `primary` here, inverting the
usual M3 relation. That is the design's intent, not a transcription error: the
saturated container is what the chat user bubble, the selected filter chip and
the tonal "Mở" button are drawn with in the mockups.

### §2.2 Dark — `darkColorScheme()` overridden per role

Prose-given, verbatim: `primary #536dfe`, `primaryContainer #2a337e`,
`onPrimaryContainer #dde1ff`, `secondary #4db6ac`, `secondaryContainer #004d40`,
`tertiary #4ade80`, `surface`/`background` `#121316`,
`surfaceContainerLowest #0d0e11`, `surfaceContainerLow #1a1c20`,
`surfaceContainer #22252a`, `surfaceContainerHigh #2d3137`,
`surfaceContainerHighest #383c43`, `onSurface`/`onBackground` `#e2e2e6`,
`onSurfaceVariant #c4c6d0`, `outline #8e9099`, `outlineVariant #44474e`.

Derived, with the rule stated: an `on*` role the prose omits takes the light
palette's matching `on*Fixed` value, which is that hue's dark-text tone and is
already part of this palette — `onPrimary #000f5d`, `onSecondary #00201b`,
`onTertiary #002109`, `onSecondaryContainer #97f3e2`,
`tertiaryContainer #005321`, `onTertiaryContainer #93f9a2`.
`surfaceVariant #44474e`, `surfaceDim #121316`, `surfaceBright #383c43`,
`inverseSurface #e2e2e6`, `inverseOnSurface #1a1c1e`, `inversePrimary #183ce6`,
`surfaceTint` = `primary`.

The four `error*` roles and `scrim` keep the `darkColorScheme()` defaults — the
prose's `#ffb4ab` *is* the M3 baseline dark error, so overriding would restate it.

The six `*Fixed` roles are identical in both schemes by M3 definition; the light
values above are used in dark unchanged.

**Rule for every derived value:** a text-on-background pair must clear WCAG AA
(4.5:1 for body, 3:1 for ≥18sp) — the design system claims AA, so a derivation
that breaks it is wrong. This is checked once, by hand, when `Color.kt` is
written; it is not a runtime concern.

### §2.3 Typography — 15 M3 slots ← 15 design tiers

| M3 slot | size / line-height / weight / tracking |
|---|---|
| displayLarge | 57 / 68 / 400 / -0.25 |
| displayMedium | 45 / 56 / 400 / 0 |
| displaySmall | 36 / 44 / 400 / 0 *(no design tier; M3 metric, design font)* |
| headlineLarge | 32 / 44 / 600 / 0 |
| headlineMedium | 24 / 34 / 600 / 0 |
| headlineSmall | 20 / 30 / 600 / 0 |
| titleLarge | 22 / 32 / 500 / 0 |
| titleMedium | 16 / 24 / 600 / 0.15 |
| titleSmall | 14 / 22 / 600 / 0.1 |
| bodyLarge | 16 / 26 / 400 / 0.5 |
| bodyMedium | 14 / 22 / 400 / 0.25 |
| bodySmall | 12 / 18 / 400 / 0.4 |
| labelLarge | 14 / 20 / 500 / 0.1 |
| labelMedium | 12 / 16 / 500 / 0.5 |
| labelSmall | 11 / 16 / 500 / 0.5 |

Font family **Be Vietnam Pro**, three static weights (400 / 500 / 600) bundled as
`.ttf`. The design's `headline-lg-mobile` (28/38) tier is not mapped: no screen
uses `headlineLarge`, and adding a width branch for a tier nothing renders would
be dead code.

Every style carries
`lineHeightStyle = LineHeightStyle(alignment = Center, trim = None)` so the extra
leading these tiers specify sits evenly above and below the line rather than
stacking on top — the design's stated reason for the tall line-heights is
Vietnamese diacritics, which need the room *above* the glyph. `includeFontPadding`
is already `false` by default in this Compose version, so it is not set.

### §2.4 Shapes and spacing

`Shapes(extraSmall = 4.dp, small = 8.dp, medium = 12.dp, large = 16.dp,
extraLarge = 28.dp)`.

```kotlin
object Spacing {
    val xs = 4.dp; val sm = 8.dp; val md = 12.dp; val base = 16.dp
    val lg = 20.dp; val xl = 24.dp; val xxl = 32.dp
    val screenMargin = 16.dp
}
```

Seven steps plus the screen margin — the subset of the design's scale the screens
actually use. It is a plain object, not a `CompositionLocal`: these values do not
vary by theme, and a local would add a lookup for nothing.

## §3 — Shell (`MainActivity.kt`)

- `enableEdgeToEdge()` in `onCreate`.
- `Scaffold(bottomBar = ...)` with `contentWindowInsets = WindowInsets(0)`; each
  screen's own `TopAppBar` consumes the status-bar inset via
  `TopAppBarDefaults.windowInsets`. `NavigationBar` consumes the navigation-bar
  inset by default.
- `NavigationBar` items: `superin_ic_chat` / `superin_ic_storefront` /
  `superin_ic_apps` / `superin_ic_account_circle`, replacing the emoji. The
  selected-item pill is `secondaryContainer` on `onSecondaryContainer` — which is
  the M3 default, confirmed against the design's own markup, so
  `NavigationBarItemDefaults` is left untouched.
- Fourth tab: route `settings` → `profile`, label `tab_profile` (*Hồ sơ* /
  *Profile*).
- Plugin routes get a `TopAppBar` with a back arrow, titled with the app's name
  taken from `StoreViewModel`'s already-loaded catalogue.

**Revised 2026-09-07 — tab navigation, and what the bar says on a plugin route.**
Two rules, one model.

A tab tap pops to the start destination and navigates: `popUpTo(start)` +
`launchSingleTop`, no `saveState`/`restoreState`. The idiom this replaced is
Google's, and is right for a graph where every destination sits inside one tab's
nested graph — but a plugin route here is top-level and reachable from three tabs,
so it was saved into whichever tab launched it and restored on the way back in.
Tapping *Cửa hàng* from `apps/todo` landed the user back on `apps/todo`. The rule
is now the user's own: a bar button returns you to that tab, reloading if that is
what it takes.

The bar's selection is the nearest tab route on the back stack, so on a plugin
route the tab that launched it stays lit (it used to match nothing at all, leaving
the bar blank). A plugin screen is a detail pushed over a tab, not a fifth tab:
that is what makes its two exits agree — the top bar's back arrow returns to the
tab below, and so does tapping that tab. The bar is **not** hidden on a plugin
route; it is usable from there, and now says where "there" is.

The cost of dropping `restoreState` is that a tab's destination is recreated on
every switch. `ChatViewModel` therefore moves to the Activity's `ViewModelStore`
(`MainActivity`), which is what keeps the transcript, the streaming turn and a
loaded conversation across a switch — and, because that store outlives a sign-out
too, `ChatViewModel.signOut()` clears it so the next account cannot inherit the
previous one's conversation.

## §4 — Chat

### §4.1 Top bar

Avatar circle 36dp `primary` with `superin_ic_auto_awesome`; title
*SUPERIN Trợ lý* (`titleMedium`); beneath it a 8dp `tertiary` dot and, per
`state.streaming`, *Đang suy nghĩ…* or *Sẵn sàng trợ giúp* (`labelSmall`,
`onSurfaceVariant`).

Two actions, both 40dp visual inside a 48dp touch target, tinted
`onSurfaceVariant`: `history` (*Lịch sử trò chuyện*) opens the history sheet
(§4.6), `add_comment` (*Tạo hội thoại mới*) starts a fresh conversation. Both
are disabled while `state.streaming` — switching or discarding a conversation
mid-turn would strand the in-flight stream.

**Revised 2026-09-06.** These two buttons were dropped in the first pass on the
belief that no history existed to show. That was wrong: `GET
/v1/agent/conversations`, `GET /v1/agent/conversations/{id}/messages` and a
nullable `ChatRequest.conversation_id` were all already shipped, and
`ChatApi.conversations()` / `ChatApi.messages()` already bind them. The design's
re-addition of the buttons is buildable with no backend change.

### §4.2 Bubbles

| | container | shape | notes |
|---|---|---|---|
| user | `primaryFixed` / `onPrimaryFixed` | `RoundedCornerShape(16,16,4,16)` | literal text, unchanged |
| assistant | `surfaceContainerLow` | `RoundedCornerShape(4,16,16,16)` | Markdown, unchanged renderer |

Padding `Spacing.base`; max width 85% as today. `SelectionContainer` and the
whole of `ChatMarkdown.kt` are untouched — only the container colour and shape
change, which the existing previews already cover.

**Revised 2026-09-07 — the assistant badge is removed.** The assistant bubble was
preceded by a *SUPERIN Assistant* badge row (24dp `primary` avatar +
`labelMedium` `primary`), copied from the design. It is gone. This is a 1:1
conversation with one assistant whose name and avatar are already in the top bar
(§4.1), so the badge repeated an identity the reader never doubted, once per
reply, at the cost of a line of vertical space each time. Bubble side and colour
already say who is speaking. The parts of an assistant block are now spaced by
the block's own `Arrangement.spacedBy(Spacing.sm)` rather than by a `Spacer` in
front of each, which with the badge gone would have indented whichever part comes
first.

**Revised 2026-09-07 — an empty transcript gets an empty state.** With no messages
the screen was white space between the top bar and the composer: the app's landing
screen, the first thing a new account sees, and the only list screen here without
an empty state (`apps_empty`, `chat_history_empty`, `todo_empty` all have one). It
now shows `auto_awesome` in `primary`, a `bodyLarge` line naming what the assistant
does, and a `bodyMedium` `onSurfaceVariant` line pointing at the Store — centred,
after `AppsScreen`'s. §9 still holds: **no suggestion chips**, because no event
backs them and a chip that fabricates a prompt is worse than no chip. The Store is
named in prose rather than behind a button; it is a tab one tap away in the bar
below, and a button would thread a tab-switch callback through this screen for a
journey the bar already makes.

**Timestamps.** `ChatMessage` gains `at: Long = System.currentTimeMillis()`,
stamped where the bubble is created. Each bubble shows its time as `labelSmall`
`onSurfaceVariant` on its own side, and a pill divider
(`surfaceContainerHigh`, `full` shape) sits above the first bubble carrying the
transcript's date. Formatted with `DateFormat.getTimeFormat(context)` so it
follows the device's 12/24-hour setting; the divider uses
`DateUtils.getRelativeDateTimeString`, which is correct across midnight by
construction and follows the in-app locale (`Locale.getDefault()` tracks
`AppCompatDelegate.setApplicationLocales` on every supported API level).

**Revised 2026-09-06 — copy action.** The design's metainfo row under an
assistant reply carries a copy button and a thumbs-up. The copy button is built
(`ClipboardManager`, `contentDescription` *Sao chép câu trả lời*, 48dp target,
shown only on a reply with non-blank text); the thumbs-up is dropped (§9) — there
is no endpoint to send an opinion to, and a control that swallows the tap is
worse than no control.

**Revised 2026-09-06.** The original rule — "the stamp is honest because every
bubble was created in this session" — expires with §4.6. A message loaded from
history takes its `at` from `MessageOut.created_at`, which is the server's own
timestamp; only a bubble created live in this session may use the client clock.
`ChatViewModel.loadConversation` must map the server value in, never re-stamp.

### §4.3 Tool-trace card — the one new capability

`ChatEvent.Type` already has `tool_started` and `tool_finished`, the event
carries `tool` (the tool's name) and `ok`, and `ChatViewModel` currently drops
both events under its `else -> Unit` branch. It gains a per-message list of trace
steps, each `(tool: String, ok: Boolean?, elapsedMs: Long?)`: `tool_started`
appends a step with `ok = null` (still running), `tool_finished` resolves the
step of that name with the event's `ok`. `elapsedMs` is measured by the client
between the two events — the server sends no timing, so the number shown is the
client's own measurement and nothing else is claimed.

The label is the raw tool name (`todo_add`), not a prose sentence: the server
sends an identifier and the client has no catalogue of human names for tools.
It renders inside a localised frame — *Đang gọi %1$s…* / *Called %1$s*.

Rendered as a `surfaceContainerLow` card, `medium` shape, above the reply bubble:

- running — `progress_activity` spinning, `primary`; tool name; elapsed blank.
- succeeded — `check_circle` `tertiary`, tool name, elapsed on the end,
  trailing pill `tertiaryFixed`/`onTertiaryFixed` reading *Hoàn tất*.
- failed — the same row in `errorContainer`/`onErrorContainer` with
  `superin_ic_error`, reading *Lỗi*.

The design's *ID tác vụ: #TD-8942* line is dropped: no event carries a task id.

**Revised 2026-09-06 — header line.** The trace gains a header above the step
rows: a `sync` icon (spinning only while a step is unresolved) and
*Đã gọi %1$s (%2$d ms)*, where `%1$s` is the **app's** display name and `%2$d`
the summed elapsed of the resolved steps. The app name is derived, not invented:
a plugin's tool is named `<app_id>.<verb>` (README, *"Tên tool không được chứa
dấu chấm trên wire"*), so `todo.add` → app id `todo` → the name already in the
Store catalogue this screen receives as `apps: List<StoreAppOut>`.

Both separators are matched, because both reach the client. The readable
`todo.add` is what `server/agent/loop.py`'s `_tool_name` resolves for a tool it
can find; the wire form `todo__add` — a provider rejects dots — is what it falls
back to for one it cannot.

**Corrected 2026-09-07.** The first version of this section said the prefix was
`<app_id>_`, citing AGENTS.md line 42. That line governs **string resource**
names (`todo_title`), not tool names, and the misreading shipped: on a real
device the header read *Called todo.list* instead of *Called Todo*, while the
unit tests passed because their fixtures used the same wrong spelling the rule
did. Caught by running the build, not by the suite.

When the prefix matches no catalogue entry
— catalogue not loaded, or a shell tool with no app — the header falls back to
the raw tool name, and while nothing has resolved yet the elapsed clause is
omitted rather than shown as `0 ms`.

**Revised 2026-09-07 — the step rows collapse behind the header.** A step row's
label is a raw identifier (`todo.list`), and §9 rules out inventing a prose name
for it — the stream sends an identifier and no catalogue of human names exists.
So the identifiers stay identifiers, and what changes is rank: the header, which
already says the readable thing (*Đã gọi Todo (84 ms)*), is the default reading, and
the rows are one tap away behind it. Nothing is hidden and nothing is reworded.

- Collapsed by default once the calls have resolved. The header row becomes the
  control: `Role.Button`, a `stateDescription` of *Đang hiện/ẩn các bước* for
  TalkBack, `heightIn(min = 48.dp)` for the touch target (§10), and a trailing
  `expand_more` that rotates 180° when open. The chevron is decorative
  (`contentDescription = null`) — the row it sits in already announces everything.
- A count — *%1$d bước* — joins the header when there is more than one step, so a
  collapsed trace still says how much it is holding.
- Two things pin it open, and both are facts the data states rather than guesses
  at intent: **a step still unresolved** (the spinner is the whole reason to show
  a trace live) and **a bubble with no reply text** (the steps are then the only
  account of the turn there is — including a turn that died with a call failed).
  While pinned the row is not clickable and grows no chevron, rather than offering
  a tap that would do nothing visible.

**What this deliberately does not do.** A real transcript from the device read
`todo.complete` *Lỗi* → `todo.list` *Hoàn tất* → `todo.complete` *Hoàn tất*: the
assistant recovered and finished the job, and the failed row still shouted at the
same weight as the successes. Ranking it below the header is the whole fix. There
is no *retried* label and no "recovered" state on the header, because
`(tool, ok, elapsedMs)` cannot tell a retry from two independent calls to one tool
— two completes of different tasks look exactly the same — and §9 exists to stop
the client claiming what the data does not say. The header stays a neutral factual
summary.

**Revised 2026-09-06 — pill tokens.** The design moved the success pill to
`bg-tertiary-container/20 text-tertiary`, a pale fill with dark text. That is
rendered with the `tertiaryFixed`/`onTertiaryFixed` pair rather than by
compositing `tertiaryContainer` at 20% alpha: the fixed roles are identical in
both schemes by definition, so the pill reads the same in dark mode with no
second value to tune, and the pair is already asserted at AA by
`ColorSchemeContrastTest`. An alpha-composited colour is asserted by nothing.

### §4.4 Result card

`surfaceContainer`, `medium` shape, `Spacing.base` padding. 48dp tile
(`large` shape, `primaryFixed`) holding the app's icon (§5, revised); eyebrow line — the
app's name, upper-case `labelSmall` `primary`; `card.title` as `titleMedium`, **one line
with an ellipsis** (`truncate` in the design — a title is the user's own text and has no
length limit); `card.subtitle` as `bodySmall` `onSurfaceVariant`. When the card routes, a
pill button `primaryFixed`/`onPrimaryFixed` with `open_in_new` reading *Mở trong <app>*;
when it does not, no button and no click target — same rule the current `routeForCard`
already enforces, now visible.

**Revised 2026-09-07 — the button is on its own line, below the title row.** This
section first said *trailing*, and the implementation put the button in the same `Row`
as the tile and the text. That is a departure from the design, which has two blocks:
`flex items-start` for tile + text, then a separate `mt-space-md ... justify-end` row for
the button. It is also broken. The button is that Row's unweighted child, so it measures
at its intrinsic width **first** and `Modifier.weight(1f)` hands the title whatever is
left — and the label is `chat_card_open` formatted with the app's name, which the
*backend* supplies and this screen cannot bound. On a 392dp device an ordinary name left
the title about 30dp wide, rendering *Họp lúc 3h chiều* as a vertical stack of single
characters. Two blocks removes the competition; capping the label or weighting the button
would only move where it is felt.

Guarded by `ChatScreenTest`'s *a card's open button is on its own line*, which asserts the
button's top edge is at or below the title's bottom. Deliberately geometry and not "the
title keeps half the card": Robolectric measures text at roughly one pixel per character,
so a width assertion reports the same figure on both layouts and passes on the broken
one.

### §4.5 Composer

A pill row: `surfaceContainerHigh`, `extraLarge` shape, min height 56dp, holding
a transparent-background `TextField` and a 40dp circular `FilledIconButton`
(`primary`) with `send`, inside a 48dp touch target
(`minimumInteractiveComponentSize()`). Disabled while `state.streaming`, exactly
as today — including the rule that a cached `quotaExhausted` never disables the
input.

Quota and error text keep their present behaviour: inline, above the composer,
`error` colour, over a transcript that survives.

### §4.6 History sheet — added 2026-09-06

A `ModalBottomSheet` opened by the top bar's `history` action, titled *Lịch sử
trò chuyện* (`titleMedium`).

`ChatApi.conversations(cursor, limit)` returns
`ConversationPage { items: List<ConversationOut>, nextCursor: String? }`, ordered
newest-`updatedAt` first, and `ConversationOut` is
`(id, title: String?, createdAt, updatedAt)`. One row per conversation: `title`
as `bodyLarge`, `updatedAt` through the same `DateUtils` formatter §4.2 uses.
**`title` is nullable** — an untitled conversation renders the localised
*Hội thoại chưa đặt tên*, never a blank row.

Paging is by cursor, not by page number: a *Tải thêm* row appears at the tail
only while `nextCursor != null`, matching the Todo screen's existing
`todo_action_load_more` idiom rather than inventing a second one.

Four states, all required: loading (a centred indicator), empty (*Chưa có hội
thoại nào* — a real state, since a first-run user has none), error (the message
and a *Thử lại*), and data.

Tapping a row calls `ChatApi.messages(id)`, replaces the transcript, adopts that
`conversationId` for the next turn, and dismisses the sheet. Message roles map
`user` → `fromUser = true`, anything else → the assistant side; `at` comes from
`MessageOut.createdAt` per §4.2. A 404 (`conversation_not_found`) is a normal
outcome, not a crash: the conversation was deleted elsewhere, so the sheet shows
the error and the current transcript is left untouched.

The `add_comment` action needs no request: it clears the transcript and drops
`conversationId` to null, and the next `send` creates a conversation server-side
because `ChatRequest.conversation_id` is nullable. It is a no-op when the
transcript is already empty and no conversation is loaded.

## §5 — Store

- `TopAppBar`, title *Cửa hàng Mini-app*.
- Intro block: `extension` icon `primary` + `headlineSmall` heading +
  `bodyMedium` `onSurfaceVariant` description.
- **Filter chips** — `FilterChip`s, `Tất cả (n)` and `Đã cài (n)`, filtering the
  already-loaded list in composable-local state. Both counts come from
  `StoreUiState.Data.apps`.
- **App card** — `surfaceContainer`, `medium` shape, `Spacing.base` padding:
  52dp tile (`large` shape, `primaryFixed`) with the app's icon; `titleMedium` name;
  `bodySmall` `onSurfaceVariant` description; when `app.premium`, a
  `tertiaryFixed`/`onTertiaryFixed` pill reading *Nâng cao*.
- **Action** — not installed: filled `Button` with `add_task`, *Cài đặt*.
  Installed: `FilledTonalButton` with `open_in_new`, *Mở*, navigating to the
  app's route. Both 48dp tall, pill-shaped, disabled while `app.id in
  state.pending`.
- The inline install error stays above the list, unchanged in behaviour.

**Revised 2026-09-07 — a plugin's icon is a drawable it ships, not an emoji.**
`StoreAppOut.icon` is an emoji string the backend sends, and three tiles drew it:
this card, §6's, and §4.4's. `AppEntry` now carries `@get:DrawableRes iconRes`
beside `titleRes`, and the todo plugin ships `todo_ic_app` (`task_alt`) in its own
`res/drawable`. One resolver, `appIconOf`, answers all three tiles in this order:

1. the bundled plugin's own drawable — a real vector asset at the right density;
2. the catalogue's emoji, for an app this build does not bundle (the Store lists
   apps that are not on this classpath, and the server's emoji is the only picture
   that exists for one of those);
3. a generic `superin_ic_extension`, so a card whose app is in neither place still
   gets a tile rather than a blank square.

Note that this is the **reverse** of the title's order (§1's `titleRes` rule, and
`AppEntry.titleRes`): the catalogue wins for the name so the bar matches the
listing the user installed from, and the plugin wins for the icon because only the
plugin ships an asset. §4.4's "no tile when the app is unknown" goes with it —
step 3 replaces it, and claims nothing the screen does not know.

`StoreScreenTest` keeps passing unchanged: its fixture is two *uninstalled* apps,
so both rows still render a button whose text is `R.string.action_install`, and
the per-app `enabled` wiring it exists to protect is untouched.

## §6 — App của tôi

- `TopAppBar`, title *App của tôi*.
- Section header — *Đã kích hoạt* (`titleSmall`) + a count badge
  `primaryFixed`/`onPrimaryFixed`.
- **App card** — `surfaceContainerLow`, `medium` shape: 48dp tile
  (`large` shape, `primaryContainer`) with the app's icon (§5, revised);
  `titleMedium` name; an
  overflow `IconButton` opening a `DropdownMenu` whose single item is *Gỡ bỏ*,
  `error`-toned, calling `vm.uninstall(app.id)`; below, a full-width 48dp
  `FilledTonalButton` with `open_in_new` reading *Mở ứng dụng*.
- Empty state keeps its present copy, restyled: `extension` icon, `bodyLarge`
  centred, and a `Button` that switches to the Store tab.

## §7 — Hồ sơ (replaces `SettingsScreen.kt`)

The design has no mockup for this screen, so it is composed from the design
system's own components rather than copied.

- `TopAppBar`, title *Hồ sơ*.
- **Account block** — `surfaceContainerLow` card, `medium` shape: an
  `account_circle` avatar 56dp and a *Đã đăng nhập* line as `titleMedium`.
  **No e-mail, no name.** Verified against the code: `EncryptedTokenStore` holds
  only the access and refresh tokens, and the access token's claims are
  `sub`/`typ`/`iat`/`exp` (`server/auth/tokens.py`) — `sub` is the internal user
  id, not an address. Nothing identifying reaches the client today, and this
  sub-project adds no endpoint. See §9 for the follow-up that would change that.
- **Cài đặt section** — `titleSmall` header, then the existing language radio
  group verbatim (system / English / Tiếng Việt via `AppCompatDelegate`), each
  row 48dp tall and `selectable(role = RadioButton)`.
- **Sign out** — a `TextButton` at the bottom with `logout`, `error`-toned.

## §8 — Todo (plugin)

- `TopAppBar` with back arrow, title from `todo_title`.
- **Progress card** — `surfaceContainerLow`, `large` shape: *Đã xong X / Y việc*
  (`headlineMedium`), a determinate `CircularProgressIndicator` as the design's
  ring, and a `LinearProgressIndicator` beneath. Counted over the tasks currently
  loaded; the design's *hôm nay* framing is dropped because no field dates a task.
  The card is hidden when the list is empty.
- **Filter chips** — `Tất cả (n)` / `Cần làm (n)` / `Đã xong (n)`, client-side.
- **Task row** — `surfaceContainerLow` card, `large` shape, `Spacing.base`
  padding: a `Checkbox`, the title as `titleSmall`, and a delete `IconButton`.
  A done task is struck through and `onSurfaceVariant`. The whole row is
  `Modifier.toggleable(role = Role.Checkbox)` so the checkbox is not a 24dp
  target and TalkBack announces the row.
- **Composer** — the existing inline add row, restyled as the same pill the chat
  composer uses (`surfaceContainerHigh`, `extraLarge`, trailing circular
  `primary` button). The design's floating *Thêm việc* FAB is deliberately not
  adopted: the pill keeps input always visible, costs one tap less, and makes the
  app's two text-entry surfaces identical.
- **Load more** stays a `TextButton`, restyled.

## §9 — Dropped from the design, and why

Every item here is drawn in the mockups and has no field behind it. Adding any of
them means a backend change, which this sub-project excludes.

| Screen | Element | Missing |
|---|---|---|
| Chat | suggestion chips after a reply (*🔔 Nhắc lúc 17:30*) | no such event; hard-coding them would put words in the assistant's mouth |
| Chat | *Hạn mức tháng: 42/50* meter | `consume_ai_quota` counts internally and `monthly_quota` knows the limit, but **no endpoint returns either** — `GET /v1/billing/entitlement` exposes the tier only. The client sees one `quotaExhausted` boolean, which is a cliff, not a meter |
| Chat | tool-call task id (`#TD-8942`) | no id on the event |
| Chat | tool step as a prose sentence (*Thêm vào Việc cần làm: …*) | the event carries an identifier (`tool`), not a sentence |
| Chat | thumbs-up feedback | no endpoint |
| Chat | `done_all` read receipt under the user bubble | nothing reports delivery or read; the assistant replying is the only acknowledgement, and it is already visible |
| Chat | result card's *Hôm nay, 18:00 • Danh sách cá nhân* | `ChatCard` has `title`/`subtitle`; no due time and no list name |
| Store | search field | no need at three apps; catalogue is fully loaded |
| Store | category chips (*Năng suất*, *Sáng tạo*) | `StoreAppOut` has no category |
| Store | *Trợ lý có thể:* capability block | no per-app capability list |
| Store | health line (*Hoạt động trơn tru*) | nothing reports app health |
| App của tôi | AI quota capsule, *Sắp xếp*, *Lệnh AI*, *Mới thêm* badge | no counts, no ordering key, no per-app command entry, no install date |
| App của tôi | usage stats (*3 tác vụ hôm nay*) | no telemetry |
| Todo | due time, *Tạo bởi Trợ lý AI* badge, *Từ Trợ lý AI* filter | `TodoTaskOut` is `id`/`title`/`done` |
| Todo | *hôm nay* framing on the progress card | no date filter |
| Hồ sơ | the account's e-mail / name | the client holds only tokens; the JWT carries `sub` only |

**Named follow-up, not part of this work:** the Google credential returned at
sign-in *does* carry the address, so persisting it there and clearing it on
logout would give the Hồ sơ screen a real identity line. It is excluded here
because it changes the auth stack — `AuthViewModel`, the credential wrapper and
the token store — which is a different review surface from a redesign, and
`kta-compose-developer` refuses that code. Roughly fifteen lines plus its tests,
worth doing on its own.

## §10 — Accessibility and UX rules applied throughout

- Every interactive element is at least 48×48dp, including icon buttons and
  chips (chips are 32dp tall by design, so their touch target is expanded with
  `Modifier.minimumInteractiveComponentSize()`).
- Every icon-only control has a `contentDescription` from a string resource; a
  decorative icon takes `null`.
- Progress indicators carry a `semantics` description with the same numbers the
  text shows.
- Errors appear inline above content, never replacing it — the rule already
  established in `StoreScreen` and `ChatScreen`, now applied to every screen.
- A disabled control is never used to communicate state a message should carry
  (the existing quota rule generalised).
- Text sizes stay in `sp` throughout, so the system font-size setting works.

## §11 — Verification

Per-task: `./gradlew ktlintFormat`, then the four PR gates —

```
uv run pytest -v
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
./gradlew :app:assembleDebug :app:testDebugUnitTest \
          :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest
```

New tests:

1. `ChatViewModelTest` — a `tool` event followed by its result produces one trace
   step in the right state, and an unresolved tool stays "running".
2. `TodoViewModelTest` or a small screen test — the filter chips partition the
   loaded list and the counts match.
3. `StoreScreenTest` — unchanged, and must stay green as the regression check
   that the rewrite kept per-app `enabled` wiring intact.

Existing `ChatMarkdown.kt` previews are the visual check for the bubble
restyling; they already include a dark-mode variant, which now exercises the real
dark palette rather than the M3 baseline.
