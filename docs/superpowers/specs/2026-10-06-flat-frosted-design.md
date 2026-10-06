# Flat Frosted Redesign — Design

**Status:** settled in chat with the owner on 2026-10-06, section by section. The direction,
"flat frosted", was approved on 2026-10-05 from HTML mocks. This spec is awaiting the
owner's review.

**Goal:** Superin should look and feel like iOS 26 in its layout, controls and rhythm, but
flat. Chrome floats on near-opaque frosted surfaces with a hairline edge. Content is opaque.
There is no refraction, no specular sheen and no gloss. The 3D mascot is the one deliberate
exception. It ships before the public launch. Store screenshots are re-shot once, after the
last phase, and that is not part of this effort.

**Inputs:**
- Brief `.superpowers/handoff/flat-frosted-redesign.md`.
- Approved mocks in `.superpowers/screens/glass-lite/`:
  - Chat: `chat-fallback-flat.png` and `chat-dark-fallback-flat.png`.
  - Store and My apps: `titled-set.png`, `store-t-*` and `apps-t-*`. These keep the large
    title and drop the subtitle. The `*-nt-*` no-title variants were rejected.
- The mocks' CSS is the source of the numbers: `chat.tpl.html` holds the shared tokens and
  `screens.py` holds the Store and My apps extras. Use only the modes `fallback+flat` and
  `dark+fallback+flat`. The refraction and "glass" CSS in the same file is the rejected
  direction.
- Proposals mocked and approved in this session, in `.superpowers/screens/flat-frosted/`:
  - `font/font-compare.png`: Inter vs Be Vietnam Pro, EN and VI.
  - `plugin/plugin-options.png`: the plugin screen with option A (add action at the
    bottom), Todo and Profile, light and dark.
- The previous redesign spec, `2026-10-03-agent-superapp-redesign-design.md`. Its
  information architecture, vocabulary, data-honesty rule and §9 feedback placement rule
  carry over. **Its binding decision 5 ("the palette does not change") is superseded
  here.**

## Global constraints

Everything in `AGENTS.md` binds every phase:
- the fixed toolchain versions, and versions only in the catalogue;
- tokens only from `:platform-sdk` `ui.theme`, so no raw `Color(0x…)` and no bare gap `dp`
  in a screen;
- string resources in EN and VI;
- the Route/Screen split, with previews built from state literals;
- plugin isolation;
- Kotlin goes through the `kta-*` skills;
- the ponytail ladder;
- the four PR gates.

Two more constraints apply. Never use SF Pro or SF Symbols, because their licence is for
Apple platforms only. Use no blur library and no `RenderEffect`.

## Binding decisions (owner, 2026-10-06)

1. **Font: Inter** replaces Be Vietnam Pro everywhere.
2. **Rollout.** Each phase merges to `master` when it is done (`merge --no-ff`, then push)
   and work continues without pausing. Phases touch only the app, so deploy-server does not
   run. There is **one Play release, `v0.4.0`, after the last phase**, and the owner is
   asked before tagging. A hotfix for `v0.3.0` branches from its tag.
3. **Composer mic is real.** It uses Android `RecognizerIntent`. It is hidden when the
   device has no recognizer.
4. **The "Superin ›" pill opens the Apps sheet**, which shows what Superin can do. The
   composer "+" opens the same sheet, so there are two entry points. The pill also carries
   the live status.
5. **A plugin's add action sits at the bottom of the screen**, in a bottom accessory above
   the tab bar. FABs are removed.
6. **Approach: tokens plus an SDK chrome kit.** Material 3 stays the component base. The
   options rejected were "tokens only", which can't produce the layout, and a Cupertino
   library, which would be a new dependency, drop M3 and look like iOS 17.
7. **Screenshot tests: Roborazzi, staged.**
   - F1 opens with a spike of at most half a day.
   - If the spike works, F1 to F5 only record images, for review.
   - After F5, goldens are committed and verified in CI on Linux.
   - If the spike fails, Roborazzi is dropped.

**Decisions the controller made that the owner may override:**
- The Featured card's eyebrow says "FEATURED / NỔI BẬT", not "NEW", because "NEW" would be
  untrue for an old app.
- Store capsules keep the existing wording "Install / Open" (*Cài đặt / Mở*) rather than
  "Get".
- Activity's entry is an inset row above the My apps grid.

## §1 Foundation (tokens, type, shape, icons)

### Colour

M3 `ColorScheme` roles are remapped so that stock components render on the new palette.
Roles M3 does not have go in a new `SuperinColors`, an immutable class provided through a
`staticCompositionLocalOf` by `SuperinTheme` and read as `SuperinTheme.colors`. Text
colours are opaque. Fills, hairlines and the frosted surface are translucent, because they
must read on both a card and the background, as iOS fills do. Contrast tests composite them
over each surface they are used on.

| Token | Light | Dark | M3 role(s) / use |
|---|---|---|---|
| groupedBackground | `#F4F5FA` | `#000000` | `background`, `surface` |
| card | `#FFFFFF` | `#1C1C1F` | `surfaceContainerLowest`; card / group / tile surface |
| sheetSurface | `#F4F5FA` | `#1C1C1F` | `surfaceContainerLow` (M3's sheet default) |
| elevatedCard | `#FFFFFF` | `#2A2A2F` | a card inside a sheet: `SuperinSheet` provides `colors.copy(card = elevatedCard)`, so a dark card never vanishes into a dark sheet |
| dialog | `#FFFFFF` | `#2C2C30` | `surfaceContainerHigh` (dialogs, menus); `surfaceContainerHighest` one step further |
| label | `#0A0A0F` | `#FFFFFF` | `onBackground`, `onSurface` |
| label2 | `#6D6D72` | `#9C9CA4` | `onSurfaceVariant`; secondary text **on card and background only** |
| outline | `#949498` | `#6F6F75` | `outline`; unchecked rings, field borders (≥ 3:1 non-text) |
| hairline | `rgba(0,0,0,.08)` | `rgba(255,255,255,.12)` | `outlineVariant`; 0.5 dp chrome edge, separators |
| tint | `#3150F5` | `#8C9BFF` | `primary`; sent bubble light `#3150F5`, dark `#3D5AFE` |
| tintSoft | tint @ 10% | `#7C8DFF` @ 16% | `secondaryContainer` (+ `onSecondaryContainer` = tint) → `FilledTonalButton` is the tinted capsule |
| grayFill | `rgba(118,118,128,.12)` | `rgba(118,118,128,.24)` | segmented track, gray "Install/Open" capsule, "…" circle |
| receivedBubble | `#E9E9EF` | `#2A2A2F` | `surfaceContainer`; the agent's bubble (text on it is `label`) |
| red | `#C8251C` | `#FF6961` | `error`; destructive text and capsules |
| redSoft | red @ 10% | red @ 16% | destructive capsule fill |
| frosted | `rgba(250,250,253,.94)` | `rgba(30,30,34,.94)` | floating chrome; **alpha floor 0.90 is a token** |
| edgeFade | groupedBackground @ 98.5% → 0 | same | scroll-edge gradient |

Values differ from the mock CSS in three places. The mock values fail WCAG AA:
- the mock's label2 (alpha .62) measures 3.6:1;
- the mock's label3 (alpha .34) measures 1.9:1, so it is no longer used for text, and a
  placeholder uses label2;
- the mock's light red `#E5352B` measures 4.3:1 on a card.

**Per-app hues.** `AppAccent` changes from 3 values to 8 named hues. The glyph on each is
white. The value is the same in light and dark. Hues are decorative identity only: they are
used for icon backgrounds and are never a text colour.

| Hue | Value | White glyph | App |
|---|---|---|---|
| Iris | `#3150F5` | 5.8:1 | default, catalogue-only apps |
| Teal | `#0D9488` | 3.7:1 | Reminders |
| Green | `#16A34A` | 3.3:1 | Todo |
| Violet | `#8B5CF6` | 4.2:1 | Notes |
| Sky | `#0284C7` | 4.1:1 | Expenses |
| Orange | `#EA580C` | 3.6:1 | Habits |
| Pink | `#EC4899` | 3.5:1 | Shopping |
| Indigo | `#6366F1` | 4.5:1 | Journal |

- Teal, Green, Sky and Orange are the -600 shades of the mock's hues. The mock values give
  2.3 to 2.8:1, which is under the 3:1 that WCAG 1.4.11 requires for a graphic.
- Each plugin declares its hue once, on `AppEntry.accent`.
- Chat cards read `entry.accent` instead of declaring it again. Today they re-declare it,
  for example `TodoChatCard.kt:122`.
- `AppAccent.colors()` and `AccentColors` reduce to the hue plus white.
- Journal's `Mood.colors()` remaps onto these hues.

**`ColorSchemeContrastTest`** is extended for both themes. It pins:
- every pair in the table that is actually used;
- tint on `grayFill` and on `tintSoft`;
- red on card, background and `redSoft`;
- white on the sent bubble, and label on `receivedBubble`;
- nav labels and tint on `frosted`, composited over a worst case of black (light) and white
  (dark);
- the white glyph on every hue at ≥ 3:1;
- `frosted` alpha ≥ the floor.

### Type

- **Inter** replaces Be Vietnam Pro.
- `fetch_design_assets.py` fetches the OFL variable font `Inter[opsz,wght].ttf` from
  google/fonts, plus its OFL licence.
- `Type.kt` uses `FontVariation.Settings` (API 26+). Each type slot sets its `wght` and
  sets `opsz` to its own size clamped to 14..32. This is what the mock's CSS optical sizing
  rendered.
- If the variable font misbehaves under Compose or Robolectric, fall back to static
  instances generated by the same script. That fallback is a plan-level call.
- Be Vietnam Pro files and their licence are deleted.

The scale is iOS's default Dynamic Type mapped onto M3's 15 slots. Tracking is the mock's.
`LineHeightStyle(Center, Trim.None)` is kept so that Vietnamese stacked diacritics have room.

| M3 slot | Size / line | Weight | iOS role |
|---|---|---|---|
| displaySmall | 34 / 41 | Bold | Large Title |
| headlineLarge | 28 / 34 | Bold | Title 1 |
| headlineMedium | 22 / 28 | Bold | Title 2 (section headers "All apps") |
| headlineSmall, titleLarge | 20 / 25 | SemiBold | Title 3 (card title) |
| titleMedium | 17 / 22 | SemiBold | Headline (row name) |
| bodyLarge | 17 / 22 | Regular | Body |
| titleSmall, labelLarge | 15 / 20 | SemiBold | Subhead emphasised, capsule buttons |
| bodyMedium | 15 / 20 | Regular | Subhead |
| bodySmall, labelMedium | 13 / 18 | Regular / Medium | Footnote, card header, status |
| labelSmall | 11 / 13 | SemiBold | tab labels, badges |
| displayLarge, displayMedium | 57 / 64, 45 / 52 (M3 defaults) | Bold | unused today |

### Shape

- `extraSmall` is 8.
- `small` is a capsule, so every M3 chip becomes a capsule through the token.
- `medium` is 16.
- `large` is 24, used for cards, groups and tiles.
- `extraLarge` is 28, used for sheets and dialogs.
- `PillShape` stays.
- The app icon is a squircle drawn as `RoundedCornerShape(23%)`.

### Icons

- Material Symbols Rounded is kept through the existing script. Weight 400 is the default.
  A selected tab uses `fill1` for SF ".fill" cut-outs.
- New glyphs are added to the script: search, mic, chevron, ellipsis, and add-circle for
  the accessory.

### Blur

There is none. "Frosted" is a near-opaque colour, so every API level from 26 up renders the
same.

## §2 SDK chrome kit and shell

**M3 first.** A role mapping restyles stock components before any wrapper is written:
- `FilledTonalButton` becomes the tinted capsule;
- `Button` becomes the tint capsule;
- `TextButton` becomes tint text;
- `ModalBottomSheet` and `AlertDialog` take the grouped surface with a 28 corner.

**New in `:platform-sdk`.** Most of this goes in one file, `ui/FloatingChrome.kt`. The rest
is edits in `Components.kt`:

| Composable | Contract |
|---|---|
| `Modifier.frosted(shape)` | frosted fill, 0.5 dp hairline, soft shadow in light only |
| `FloatingCircleButton(icon, contentDescription, onClick, enabled)` | 44 dp visual, ≥ 48 dp touch target |
| `BottomAccessory` + `AccessoryButton(icon, label, onClick)` + `AccessoryField(value, onValueChange, placeholder, onPlus?, trailing)` | frosted capsule slot above the tab bar; rides above the IME; field grows to 6 lines |
| `SuperinScaffold(accessory?, snackbarHost?, content: (PaddingValues) -> Unit)` | wraps M3 `Scaffold`: grouped background, top/bottom `edgeFade`, padding from `LocalChromeInsets` + accessory height, snackbar above the accessory |
| `LargeTitle(text)` | 34 Bold heading semantics, the first list item, scrolls away |
| `CapsuleSegmentedControl(options, selected, onSelect)` | gray track, card thumb, `selectableGroup` + `Role.Tab` |
| `InsetGroup` / `Modifier.insetGroupItem(index, count)` | 24 corners on first/last item, inset separators; works inside `LazyColumn` |
| `LocalChromeInsets` | `PaddingValues` the shell provides (status bar, floating controls, tab bar) |
| `SuperinSheet` | `ModalBottomSheet` on `sheetSurface`, 28 corners, provides `elevatedCard` to its content; the chat history/apps sheets, the app detail sheet, `HabitSheet` and `SuperinEditorSheet` all go through it |
| `AppTile` (restyled) | hue squircle + white glyph |
| `ActionCard`, `RaisedCard`, `StatusPill`, `SuggestionCard`, `MonthSwitcher`, `SuperinEditorSheet`, `IllustratedState`, `ScreenChrome` | restyled to flat 24-corner cards, capsules, grouped sheets |

**Deleted:**
- `FabClearance`, `ComposerClearance` and `NewNoteClearance` (six copies);
- the four FABs;
- `TodoComposer`, which is the second copy of the composer;
- `NewNoteButton`;
- the hand-rolled accent tile in `PluginDestinations.kt`;
- the duplicated card-border chrome in `ActionCard`, `SuggestionCard`, `QuotaCard` and
  `SignInScreen`.

**Shell (`:app`):**
- **`CapsuleTabBar`** lives in `:app` because only the shell uses it.
  - It is a floating capsule inset 16 dp, 62 dp tall, above the navigation bar inset.
  - The selected tab shows a `tintSoft` pill, the `fill1` icon and a tint label.
  - Tab semantics are unchanged: `openTab`, and the launching tab stays lit on a plugin
    route.
- **The `NavigationRail` is deleted.** On screens ≥ 600 dp the capsule is centred and
  capped at 420 dp. The 840 and 720 dp content caps stay.
- The shell's `Scaffold` no longer has a `bottomBar`. Content draws under the floating bar,
  and the shell provides `LocalChromeInsets`.
- With the keyboard open, the accessory rides above the IME. The tab bar stays behind the
  keyboard, as it does today.
- **Plugin route chrome.** The shell's `TopAppBar` is removed. Instead the shell overlays
  floating circles: "‹" Back on the left and the `AgentAvatar` "Ask Superin" on the right,
  with a top `edgeFade`. The plugin renders `LargeTitle(stringResource(titleRes))` as its
  first list item. The content descriptions stay the same.

## §3 Chat, Store, My apps

### Chat (mocks `chat-*-fallback-flat.png`)

- **Top.** There is no app bar. Floating circles sit at the top: History on the left and
  New chat on the right. Both are disabled while streaming, as today.
  - A centred 3D `AgentAvatar` at 52 dp keeps its thinking bob.
  - Below it is the frosted pill "Superin ›", which opens the Apps sheet.
  - The pill is a polite live region. It reads "Superin" at rest and
    "Thinking…" / "Using Todo…" while working.
  - The "Ready · N apps" line is removed.
- **Timestamps** are centred footnotes ("Today 12:32 PM"). The `DateDivider` pill is gone.
- **Bubbles are iMessage-style with tails**, using one `Shape` with a tail path.
  - The user's bubble is iris with white text. `UserBubbleCard`'s luminance branch is
    deleted.
  - The agent's reply moves from bubble-less to a `receivedBubble` with a tail. Markdown
    renders inside it. A code block gets a one-step-darker fill and keeps horizontal
    scrolling.
  - The `ChatMarkdown` colours and sizes come from tokens.
- **Trace row above a reply:** a 22 dp avatar, the squircle chips of the apps used, then
  "Used Reminders · Todo ›". The "›" expands the steps as today. The time and copy row under
  the bubble stays and is restyled.
- **Cards.** `ActionCard` becomes a flat 24-corner card with no border.
  - Header: a 26 dp squircle, the app name, and on the right the event with a check
    ("✓ Reminder set").
  - Body: the title in Title 3 and a subtitle.
  - Actions are right-aligned: a tinted capsule ("Edit") and a red-soft capsule ("Delete").
  - Every plugin's chat card inherits this.
- **Empty state, quota card, history sheet and Apps sheet** keep their structure and
  content. They move to inset groups and flat cards on grouped sheets.
- **Composer** is an `AccessoryField`:
  - a "+" circle that opens the Apps sheet;
  - a capsule field with the hint "Ask Superin anything…" that grows to 6 lines;
  - on the trailing side, a mic when the field is empty and a filled tint send circle when
    it has text.
  - **Mic:**
    - It launches `RecognizerIntent.ACTION_RECOGNIZE_SPEECH` with free-form language and
      the app locale.
    - The result is appended to the field and is never auto-sent.
    - Availability comes from `PackageManager` resolving the intent. The manifest declares
      `<queries>` for `RECOGNIZE_SPEECH`.
    - It needs no `RECORD_AUDIO`, because the system UI records.
    - Availability is passed into the Screen as a boolean, so previews and tests cover both
      branches.

### Store (mocks `store-t-*`)

- `LargeTitle("Store")` is the first item, with no subtitle. A floating search circle sits
  top-right.
  - **Search** opens a frosted capsule field that filters the list by name and description
    on the client.
  - A screen reader announces the result count.
  - Closing the search clears the filter.
- **`CapsuleSegmentedControl` "All / Installed"** has no counts.
- **Featured card (iris):**
  - It shows the first catalogue app that this build bundles and the user has not
    installed. It is hidden when there is none.
  - Content: the eyebrow "FEATURED", the app name in Title 2, its store description, its
    first example prompt as a quoted chip, and a white capsule "Install" (or "Upgrade" for
    a locked premium app, as today).
  - No new per-plugin strings.
  - It is drawn on the Iris hue in both themes, as in the mocks, with white text and a
    white capsule whose text is Iris.
- **"All apps"** is an `InsetGroup`. Each row has:
  - a 52 dp squircle;
  - the name in Headline and a `Premium` tint-soft badge;
  - the description in Footnote, at most 2 lines;
  - a gray capsule with tint text.
  
  The italic example prompts leave the row and appear in the detail sheet only. The
  install-moment pop animation stays.
- **App detail sheet:**
  - A 72 dp squircle, the name in Title 2 and the capsule action.
  - Inset groups for abilities (check rows), prompts (tinted capsules), data use, the
    notifications switch row, and "Uninstall" in red.
- The status-bar overlap of the inline titles on Store and My apps is fixed by
  `LocalChromeInsets`.

### My apps (mocks `apps-t-*`)

- `LargeTitle("My apps")` with no count. The floating "+" circle opens the Store.
- **The "Recent activity" inset row** sits above the grid. It shows the latest event and
  "›" opens Activity. It is hidden when there is no activity.
- **The grid has 2 columns** (`Fixed(2)` on a phone, adaptive when wide). Each tile is flat
  and about 148 dp tall:
  - a 48 dp squircle;
  - a gray "…" circle that opens the existing menu;
  - the name;
  - the status: a green dot "Active", or a bell-off "Notifications off".
  
  The last tile is the dashed "Add more" tile, which opens the Store.
- **"Suggested"** is an inset group of apps not yet installed, with install capsules. It is
  hidden when there is none.
- The empty state stays the `IllustratedState` mascot.

## §4 Plugins and the remaining screens

**The common plugin frame** is option A in `plugin/plugin-options.png`:
- The plugin renders its content in a `SuperinScaffold`. The shell overlays the circles,
  and the plugin's first item is its `LargeTitle`.
- Lists are inset groups. A group label is an uppercase caption in label2.
- The primary action lives in the bottom accessory.
- Chips are capsules through `shapes.small`: a gray fill, tint-soft when selected.

| Plugin | Changes |
|---|---|
| Todo | Progress card; `CapsuleSegmentedControl` All / To do / Done; tint check rings; accessory `AccessoryField` "Add a task…" (replaces `TodoComposer`) |
| Reminders | Day-grouped inset lists; accessory "⊕ Add reminder"; editor `SegmentedButton` → `CapsuleSegmentedControl` |
| Notes | Gray capsule search field under the title; capsule tag chips; accessory "⊕ New note" (replaces `NewNoteButton`) |
| Expenses | As mocked: capsule `MonthSwitcher`, 34 Bold total, "By category" card, day-grouped inset list; accessory "⊕ Add expense" |
| Habits | Habit rows with week dots; accessory "⊕ Add habit" |
| Journal | `MonthSwitcher`, mood card, entry inset groups; accessory "⊕ New entry"; `Mood.colors()` on hues |
| Shopping | The top `AddField` moves to the accessory `AccessoryField` "Add items…"; aisles become inset groups; "Bought" keeps "Clear"; swipe-to-delete stays |

- Existing strings are reused where they exist (`*_add`). New accessory labels follow the
  `<app_id>_` prefix, in EN and VI.
- **Editor sheets** (`SuperinEditorSheet`): grouped background, fields inside inset groups
  with no outline. Actions and the "Discard changes?" guard are unchanged.

**Profile** (mock `profile`):
- `LargeTitle`.
- An identity group: an initial avatar on tint-soft, the name and the email.
- "Your plan": the plan, a quota bar with its reset line, and "Upgrade to Premium ›" in tint.
- "Settings": Appearance › and Language ›. These still open the existing dialogs.
- "Privacy": Privacy policy › and Terms of use ›.
- A red group: "Sign out" and "Delete account". The delete flow is unchanged.
- A version footnote.
- `NotificationsOffCard` becomes an inset warning row.

**Everything else** follows the same language without a mock:
- **Activity:** Back circle, `LargeTitle`, day-grouped inset groups.
- **Paywall:**
  - A "✕" circle and the 3D mascot hero.
  - The benefits in an inset group with checks.
  - The product card with a full-width tint `Button` capsule.
  - The success state keeps its mascot animation.
- **Sign-in and intro:**
  - The 3D mascot mark and a Title 1 headline.
  - Feature rows in an inset group. `primary.copy(alpha = 0.12f)` becomes `tintSoft`.
  - The Google button becomes a white capsule with a hairline, as Google's brand rules
    allow for neutral buttons.
  - The intro demo inherits the new bubble and card.
  - The page dots become capsules.
- **First-apps picker:** an inset group of check rows. The bottom holds a `Button` "Start"
  and a `TextButton` "Skip".
- **Dialogs:** a 28 corner on a card surface.
- **Snackbars:** an opaque `inverseSurface` capsule. Text never sits on translucent chrome
  except nav labels.
- The §9 feedback-placement rule of the previous spec is unchanged.
- The 3D mascot stays in every empty, error and paywall state.

## §5 Phases, testing, risks

**Workflow.**
- Work happens in worktree `C:\dev\superin-flat` on branch `feat/flat-frosted`.
- Each phase goes through writing-plans, then subagent-driven development with
  implementers one at a time, then review, gates and an emulator check.
  - The emulator check covers light and dark, and EN and VI on text-heavy screens.
  - Screenshots go to `.superpowers/screens/flat-frosted/<phase>/`.
- Then `merge --no-ff` to `master` and push. The branch continues from `master`.
- Gradle runs through `/c/dev/gradle-locked.sh`.
- Gates:
  - the four `AGENTS.md` commands;
  - `lintDebug` and `assembleRelease`, run in the main checkout at merge time because the
    keystore lives there;
  - `connectedDebugAndroidTest` on the emulator.

| Phase | Content |
|---|---|
| **F1 Foundation (SDK)** | Roborazzi spike (≤ ½ day); Inter + type scale; colour remap + `SuperinColors`; 8 hues (every plugin's `AppEntry` and chat card updated in the same phase so it builds green); shapes; new icons; the whole chrome kit with previews and tests; SDK component restyles. After F1 the app has the new font/colours on the old layout |
| **F2 Shell + Store + My apps** | `CapsuleTabBar`, `LocalChromeInsets`, rail removal, Store (search, segmented, Featured, inset list, detail sheet), My apps (tiles, Activity row, Suggested) |
| **F3 Chat** | Floating controls, avatar + pill, bubbles with tails, received-bubble markdown, trace row, cards, composer + mic, sheets, empty state, quota |
| **F4 Plugins** | Shell plugin chrome; all 7 plugins onto `SuperinScaffold` + `LargeTitle` + inset groups + accessory; FAB/clearance/composer deletions; editor sheets; chips |
| **F5 Rest + audit** | Profile, Activity, Paywall, sign-in/intro/first-apps, dialogs/snackbars; full device pass light/dark × EN/VI; final WCAG audit; Roborazzi goldens committed + CI verify; ask the owner about `v0.4.0` |

**Testing:**
- `ColorSchemeContrastTest` is extended as described in §1.
- **Robolectric Compose tests for the kit:**
  - touch targets ≥ 48 dp;
  - segmented `selectableGroup` and roles;
  - the pill's live region;
  - the mic/send swap, and the mic hidden when unavailable;
  - `insetGroupItem` corners;
  - the last list item scrolls clear of the tab bar and the accessory.
- **Existing screen tests** are updated where structure changes, for example `FilterChip`
  becoming a segmented control or `TopAppBar` becoming circles. Content descriptions are
  kept so that semantic tests survive.
- **Roborazzi** (if the spike passes):
  - `roborazzi`, `roborazzi-compose` and the Composable Preview Scanner capture all
    `@Preview`s;
  - turn on `separateOutputDirs` if the spike hits the Gradle 9 input race;
  - F1 to F5 record images only, without committing them, for review;
  - after F5, goldens recorded by the Linux CI job are committed and `verifyRoborazziDebug`
    joins CI;
  - goldens are never recorded on Windows, because its font rasterisation differs.

**Risks:**
- **The IME, accessory and tab bar can interact badly** on Chat, Todo, Shopping and the
  editor sheets. Each phase checks this on the emulator.
- **Content scrolls under the chrome.** The `.94` frosted surface and the worst-case
  composite tests cover it.
- **The app could read as an iOS knock-off.** No Apple assets, fonts or icons are used, and
  the 3D mascot is the signature.
- **Other tabs may touch plugins at the same time.** Merging per phase keeps the branch
  short.
- **Markdown in a bubble 75% wide** could overflow. Code blocks scroll horizontally.
- **Long VI tab labels** such as "App của tôi" at 11 sp. The VI mock shows they fit.
- **A Roborazzi or AGP 9.4 incompatibility.** The spike bounds this risk, and the fallback
  is previews plus device screenshots.

## Out of scope

- The store listing, screenshots and Play Console. The coordinating session re-shoots after
  F5.
- The mascot art.
- Any Liquid Glass refraction, blur or Haze.
- A new "About Superin" screen and an agent-memory UI.
- Changing the vocabulary of the previous spec.
