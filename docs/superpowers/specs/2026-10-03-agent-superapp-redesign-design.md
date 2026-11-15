# Agent Superapp Redesign — Design

**Status:** direction settled in chat (2026-10-03): keep the four bottom tabs, modern
chatbot-style UI (ChatGPT as the reference point), mascot B, Android only, backend
changes allowed, pattern-before-plugins; the owner delegated look-and-feel calls
("whatever is most attractive to users"). Spec awaiting owner review.

**Goal:** Turn the beta into a polished product whose mental model is *"I have one AI
agent, and every app I install gives it a new ability."* The agent conversation is the
centre and the default tab; apps read as the agent's abilities everywhere they appear
(Store copy, chat cards, suggestions), while staying one tap away to use directly —
including when the chat quota is used up.

**Scope:** Android only (owner ruling — no web client in this effort). Phone first,
tablets/foldables adapt. Backend changes are allowed wherever the experience needs them
(owner ruling). New apps (Calendar, Finance, …) are **not** built here; this effort ships
the pattern they will use (owner ruling).

**Inputs:**
- BrainBox AI ChatBot UI kit (Figma `pSUiZUdYrfZLIjzZTbnmv5`) — reference only; the file
  holds 47×101 px thumbnails, so it informs layout and restraint, not pixels.
- ChatGPT / Claude / Gemini mobile as the reference for the conversation surface:
  bubble-less assistant turns, pill composer with `+`, suggestion cards on an empty chat,
  structured results inline.
- Prior-art consult (Fable + research, 2026-10-03) recommended a drawer instead of
  tabs. **Overruled by the owner:** the tabs stay because *My apps* must remain a
  first-class, one-tap destination — the apps are what still works when the chat quota is
  exhausted. The consult's discovery points are kept: an empty chat that sells apps, the
  composer `+`, and agent-proposed installs.
- The previous redesign (`2026-09-06-ui-redesign-stitch-design.md`): its palette, type
  scale and data-honesty rule carry over; its §9 "dropped" list is partly reversed here
  because backend changes are now allowed.

## Global constraints

Everything in `AGENTS.md` binds every phase, notably: fixed toolchain versions; version
catalog only; tokens from `:platform-sdk` `ui.theme` (no raw `Color(0x…)`, no bare gap
`dp`); every user-visible string a resource (`values/` English, `values-vi/` Vietnamese,
`<app_id>_` / `superin_` prefixes); model-facing text English literals; backend never
emits prose; `AppError` envelopes; plugin isolation (`check_isolation.py`); Route/Screen
split with previews from state literals; `kta-*` skills for Kotlin; ponytail ladder for all
code; the four PR gates.

## Binding decisions

1. **Navigation keeps four tabs:** Chat · Store · My apps · Profile, Chat as the start
   destination, today's tab semantics (`openTab`, launching tab stays lit on a plugin
   route). The bar is restyled; on wide screens it becomes a rail (§1).
2. **Vocabulary stays "app":** *Store* / *Cửa hàng*, *My apps* / *App của tôi*,
   *Install* / *Cài đặt*. The agent is **Superin** (was *SUPERIN Assistant*). Copy
   frames every app as an ability of Superin (*"Let Superin manage your tasks"*).
3. **Store and My apps stay separate:** Store is for discovering and installing; My apps
   is for using and managing, and is where Activity lives.
4. **An app is described by its plugin, on the client.** Abilities, example prompts,
   data use, tool labels and the chat card are `AppEntry` members backed by the plugin's
   own resources (§10). The backend catalogue stays prose-free.
5. **The palette does not change.** Every `ColorScheme` value in `Color.kt` stays; the
   redesign changes how roles are used. `ColorSchemeContrastTest` keeps its meaning.
6. **Data honesty stays.** No control that cannot act, no number that is not measured,
   no fake apps in the Store.
7. **Mascot: "Pocket bot"** — an Iris-blue floating robot with a light visor frame, a
   deep-navy face screen whose eyes carry the expression, ear pods, and a four-point
   sparkle antenna with a tiny green sparkle. Raster art in `design/mascot/clean/`,
   shipped as WebP; used deliberately, not on every surface.
8. **Work lands on `master` locally**, one conventional commit series per phase, gates
   green per phase. Nothing is pushed without the owner's go-ahead (a master push deploys
   the server).

## §1 Information architecture

```
[Chat]  ── top bar: history sheet · new chat
   ├── composer "+" ── Apps sheet (installed apps + prompts, "Browse Store")
   └── chat cards ──── plugin screen, scrolled to the item
[Store] ── app cards ─ App detail sheet ── Install / Open / Upgrade
[My apps]
   ├── Recent activity strip ── Activity screen
   └── app cards (tap = open) ── plugin screen; ⋮ = details, notifications, uninstall
[Profile] ── settings, plan, paywall
```

- **Compact width:** M3 `NavigationBar`, four destinations, Material Symbols Rounded,
  labels always shown.
- **Width ≥ 600 dp:** `NavigationRail` on the start edge with the same destinations;
  the chat column is capped at 720 dp and centred. Chosen by
  `LocalConfiguration.screenWidthDp`; no adaptive library for one breakpoint.
- **Plugin screens** push over the tab that launched them (today's rule): back arrow,
  app glyph + name in the top bar, and a trailing *Ask Superin* button (mascot avatar)
  that switches to the Chat tab with the composer focused.
- **Deep links** (push → plugin route, push → chat) keep today's entitlement rules.

## §2 The Chat tab

### §2.1 Top bar
`[avatar 32dp]  Superin                 [history] [new chat]`
               `<status line>`

The status line is live and comes from real events only:

| State | Text (en / vi) |
|---|---|
| idle | *%d apps · Ready* / *%d app · Sẵn sàng* (plural resource) |
| streaming, no tool running | *Thinking…* / *Đang nghĩ…* |
| `tool_started` for app X, unresolved | *Using %s…* / *Đang dùng %s…* (X's display name) |

It is a polite live region. History and new chat are disabled while streaming (today's
rule).

### §2.2 History sheet
Today's `ModalBottomSheet`, restyled: rows grouped under *Today* / *Yesterday* /
*Previous 7 days* / *Older* (by `updatedAt`), title or the untitled placeholder, relative
time; long-press → *Delete conversation* with a confirm dialog (§8.5). Loading, empty
(`mascot-rest` small + today's copy), error and load-more states keep their behaviour.

### §2.3 A turn
- **User message:** right-aligned bubble, `primaryFixed`/`onPrimaryFixed` in light and `primaryContainer`/`onPrimaryContainer` in dark (`primaryFixed` stays light and glares on a dark transcript; tinted in both, as Google Messages does), corners
  20/20/6/20, max width 85%, selectable, timestamp below (existing formatter).
- **Agent turn:** no bubble (ChatGPT-style). A 24 dp `AgentAvatar` opens the turn;
  content flows full width:
  1. **Apps row** (only if tools ran): app glyphs + *Used Reminders · Todo* /
     *Đã dùng Nhắc nhở · Việc cần làm*. Tap toggles the step list. Pinned open while a
     step is unresolved or the turn has no text (today's rule).
  2. **Steps** (expanded): one row per tool call, labelled by
     `AppEntry.toolLabel(tool)` (*Created a reminder*); unknown tools fall back to
     *Used %s* with the app name; elapsed milliseconds are no longer shown. A failed
     step reads *Couldn't finish* in `error`, at the same rank as the others.
  3. **Text:** the existing Markdown renderer on `surface`, `onSurface`.
  4. **Cards** (§3), grouped under *Done · %d actions* when a turn produced ≥ 2.
  5. **Action row:** copy (existing), timestamp.
- **Thinking:** while streaming with no text yet, the avatar switches to the thinking
  art and bobs gently (±2 dp, 1.6 s); a three-dot shimmer follows. Reduced motion
  (animator scale 0): no bob, art swap only.
- **Errors:** today's inline error row, restyled.
- **Quota exhausted:** today's rules for *when* (refusal reset time in the future, or
  `remaining == 0`) and the low-quota line stay. The exhausted state becomes a card
  above the composer: `mascot-oops` (small), *You've used all your messages for this plan* + reset
  time, *Your apps still work:* followed by one chip per installed app (glyph + name,
  tap opens the app), and *Upgrade* unless Premium.

### §2.4 Composer
A pill on `surfaceContainerHigh`, 56 dp min height: `[+]` (48 dp target) · text field
*Ask Superin anything…* · send (40 dp filled `primary` circle). Hardware Enter sends,
Shift+Enter inserts a newline. Disabled only while streaming (today's quota rule
unchanged).

### §2.5 Apps sheet (`+`)
`ModalBottomSheet`:
1. For each installed app: glyph tile + name, then its first two example prompts as
   chips. A prompt with `sendNow` sends immediately; otherwise it fills the draft and
   puts the cursor at the end.
2. **Browse Store** row at the end (switches to the Store tab).
3. No apps installed: `mascot-present` art + *Give Superin its first app* + the Store
   button.

### §2.6 Empty conversation
Top to bottom, centred column, scrollable:
1. `mascot-listen` art (120 dp) — `mascot-present` when no app is installed.
2. *Good morning, Linh* / *Chào buổi sáng, Linh* (`headlineMedium`). Parts of day:
   05–11 morning, 12–17 afternoon, 18–04 evening. Name: the given name parsed from the
   stored Google identity (Google's `givenName`, stored at sign-in — never parsed from the display name, whose order varies by culture); without a name, *Good morning*.
3. *What can I help with?* (`bodyLarge`, `onSurfaceVariant`).
4. **Suggestions** — up to four `SuggestionCard`s in a 2-column grid:
   - one cross-app prompt when ≥ 2 apps are installed (shell resources:
     *Plan my day tomorrow*, *What's on my plate this week?*), chosen by day of year;
   - then one prompt per installed app, rotated by day of year.
   Card = app glyph + prompt text; tap behaves like a sheet prompt.
5. **"Superin can also…"** — up to two apps not yet installed: glyph, name, tagline,
   *Install* (premium → *Premium* pill and the paywall flow). Hidden when nothing is left.

### §2.7 Agent-proposed apps
When the user asks for something a not-installed app covers, the agent calls the
platform tool `apps.suggest` (§8.4) and the turn shows an **App suggestion card**:
glyph, *Install Notes to do this?* / *Cài Ghi chú để làm việc này?*, tagline,
`[Install]` `[Not now]`. After a successful install the card becomes *Notes installed*
plus `[Try again]`, which re-sends the user message that triggered it. *Not now*
collapses the card for this conversation.

*R4 refinements:* the suggestion is its own card and never a step: `apps.suggest` emits no
`tool_started`/`tool_finished` and leaves no `tool_calls` record, so the platform's tool name
never reaches the status line, the trace or history.

## §3 Chat cards

A card is rendered by its **plugin**: `AppEntry.ChatCard(card, platform, onOpen)`, the
card's Route. It may create a small ViewModel keyed by the card id
(`viewModel(key = …)`) and renders a pure `…ChatCard(state, …)` Screen built from the
SDK `ActionCard` scaffold. Apps that don't override it get `DefaultChatCard` (eyebrow,
title, subtitle, open button — today's card).

`ActionCard` anatomy: header row (16 dp app glyph in the app's accent, app name
`labelMedium`, event label e.g. *Reminder set* with a check, `labelMedium`
`onSurfaceVariant`); title `titleMedium`; meta row (icon + `bodyMedium`); footer with at
most two actions (text/tonal buttons, 48 dp). Container `surfaceContainerLowest`, 1 dp
`outlineVariant` border, `shapes.large`. Whole card clickable → `onOpen` when routable.

*R3 refinements:* the header glyph sits on a 24 dp accent tile (the accents' `on*Fixed`
tints vanish on a dark card); Todo's toggle is the Todo screen's own Checkbox; meta rows
are text lines; Reminders' Edit opens Reminders on that reminder's editor (via
`reminderId`), and Delete reads the reminder first so Undo restores it exactly; card
ViewModels are keyed per card (app, id, event).

| Plugin | Card shows | Actions |
|---|---|---|
| Todo (`todo.add`, `todo.update`) | check circle + title, due chip (*Fri, 09:00*), event *Task added* / *Task completed* | toggle done inline (PATCH, optimistic, reverts with an inline error); Open |
| Reminders (`reminders.add`) | bell + text, next fire (*Tomorrow · 09:00*), repeat summary (existing `ReminderSummary`) | Edit (opens the plugin's editor for that reminder); Delete with inline *Deleted · Undo* |
| Notes (`notes.add`) | title, two-line excerpt, tag pills | Open |

Card state shown after reopening a conversation is the state **at creation** plus any
change made in this session. `ponytail:` snapshot semantics — fetch live state by id if
users report confusion.

## §4 Store and My apps

### §4.1 Store
- **Header:** *Store* (`headlineSmall`) + *Each app gives Superin a new ability*.
- **Filter chips:** *All (n)* · *Installed (n)* (today's behaviour).
- **App card:** 52 dp accent tile, name + *Premium* pill, tagline, two example prompts
  in quotes (`bodyMedium`, `onSurfaceVariant`, italic), action on the trailing edge of
  the footer: *Install* / *Open* / *Upgrade* (today's rules, per-app pending state,
  unbundled → "needs update"). Tap the card → App detail.
- **App detail sheet** (full-height sheet on compact, dialog-width on wide): hero tile +
  name + tagline + primary action; *With this app, Superin can…* (abilities, check
  bullets); *Try saying…* (prompts → switch to Chat and fill/send); *What it uses*
  (data-use lines); for an installed app: proactive-notification switch and *Uninstall*
  (confirm dialog, existing).
- **Install moment:** the button becomes a progress indicator; on success the tile pops
  (scale 0.85 → 1.06 → 1, emphasized spring) with a three-sparkle burst, then a banner
  *Superin can now use Todo* + *Try: "Add buy milk to my list"* → Chat with that
  prompt. Reduced motion: no pop/burst, banner only. Reminders asks for
  `POST_NOTIFICATIONS` (API 33+) right after install, never at launch.

  *R4 refinements:* the banner is a Shell snackbar (*Try it* → Chat with the app's first
  prompt), not shown while the Chat tab is current, where the suggestion card already says
  it; the permission ask covers every app whose manifest says it notifies
  (`StoreAppOut.notifications`), right after install and when a notification switch is
  turned on; the App detail sheet is one `ModalBottomSheet` shared by Store and My apps.
  The banner is also skipped while the detail sheet is open for the app just installed --
  the sheet is its own window, so a snackbar would draw under its scrim, and its *Try
  saying…* chips already are the banner. The pop uses hand-picked springs; R7 moves it onto
  `MaterialTheme.motionScheme` if the BOM exposes one that matches.

### §4.2 My apps
- **Header:** *My apps* (`headlineSmall`) + count.
- **Recent activity strip** (when there is any): the last three Activity rows (§5) in one
  card, then *See all activity* → Activity screen.
- **App cards** in a 2-column grid on compact (3+ on wide): accent tile, name, status
  pill — *Active* · *Notifications off* (the app posts pushes and they are off at OS
  level or for this app) · *Premium ended* (installed, not entitled). **Tapping the card
  opens the app** (one tap, no separate Open button); a locked app opens the paywall.
  The card's ⋮ menu: *Details* (the App detail sheet), the proactive-notification
  switch where one exists, *Uninstall* (confirm dialog).
- **Empty:** `mascot-present` + *No apps yet* + *Browse Store* (switches tab;
  scrollable, today's rule).
- *R4 refinements:* the Recent activity strip lands in R5 with the activity log; the grid is
  `GridCells.Adaptive(148 dp)` (two columns from 360 dp); a locked app this build does not
  bundle is inert (*needs update*), never a paywall for something it cannot open.
- *R5 refinements:* the Recent activity strip is optional -- drawn only when the log has
  rows; a failed activity read shows nothing in My apps, whose job is the apps.

## §5 Activity

Opened from My apps. Timeline of what the agent **did** — successful non-read-only tool
calls — newest first, grouped by day (sticky day headers). Row: app glyph, label from
`toolLabel(tool)`, the card title when one exists, time. Tap: the card's route when
routable, else the source conversation (Chat tab, conversation loaded). Empty:
`mascot-rest` + *Nothing yet — ask Superin to do something*. Paged by cursor with the
existing load-more row.

*R5 refinements:* Activity is a detail pushed over My apps (route `activity`), not a fifth
tab: the bar keeps My apps lit there and on a plugin opened from it, and back returns to the
timeline. A row is an M3 list item -- the plugin's past-tense tool label (the chat step's
rule), the card title, the time. Day headers read *Today* / *Yesterday*, then the weekday and
date. A refresh over standing rows keeps them, so the My apps strip never blinks.

## §6 Onboarding and sign-in

Pre-sign-in pager (shown until `intro_seen`):
1. **Meet Superin** — `mascot-idle`, *Meet Superin, your personal agent*, *Just tell it
   what you need.*
2. **Just say it** — a live Compose mini-demo (not baked art): a user bubble types
   itself (*Remind me to pay the electricity bill at 9am tomorrow*), the avatar thinks,
   a Reminder card slides in. Reduced motion: the final frame, static.
3. **Install apps, gain abilities** — composed in Compose: `mascot-happy` with the real
   app glyph tiles floating in on an arc. *Each app you install teaches Superin
   something new.*
4. **Sign in** — the existing Google button and consent line on the last page.

Skip jumps to page 4. Returning users (intro seen) land on page 4 directly.

After the first sign-in with zero installed apps: **Pick your first apps** — a checklist
of free apps (Todo and Reminders preselected), premium shown with a pill and excluded
from the default; `[Start]` installs the selection, `[Skip]` goes straight to Chat.

*R6 refinements:* `intro_seen` describes the device, not the account: it lives in its own
preferences file, is written when page 4 settles (by Skip or by swiping), and survives
sign-out. A page plays its motion when it settles; before that it waits at its first frame,
and a page left mid-motion shows its last one, so nothing ever sits half-typed. TalkBack
hears the demo's whole request, never the typing. The demo card is a picture -- the SDK
`ActionCard` drawn from literal strings with the Reminders entry's icon and accent -- never a
plugin card, whose actions would reach the network before sign-in. The picker follows a
sign-in seen in this process, not a cold start with a stored session, and only for an
account with nothing installed; a failed catalogue goes straight on. It lists every bundled
catalogue app, preselects Todo and Reminders when free, and a premium app the account is not
entitled to shows its pill and cannot be ticked. When the selection includes an app that
notifies, Start asks for notifications over the picker and hands to Chat on the answer: the
installs land in milliseconds, before the Shell's install collector exists, so the picker is
the only place that moment can be caught -- and with the Shell not yet composed, the dialog
shows once.

## §7 Profile and paywall

Profile keeps its tab and content, restyled: account card (avatar initials, name,
email, plan pill); plan card; *Appearance* — System / Light / Dark (new preference;
see *R7 refinements*); *Language* (existing dialog);
*Notifications* (OS state card, existing); *Privacy* — privacy policy, terms, delete
account (existing); *Sign out*; version footer. The paywall keeps its logic and is
restyled with the mascot and the new components.

*R7 refinements:*
- **Appearance.** Appearance is the platform's night mode (`AppCompatDelegate.setDefaultNightMode`), set at app start from its own device-level preferences file. On Android 12+ it is also the platform's per-app night mode (`UiModeManager.setApplicationNightMode`), so the system splash follows it too. The system bars, platform dialogs and `isSystemInDarkTheme()` all follow it, so `SuperinTheme` needs no hoisted flag.
- **Profile.** Profile reads top to bottom: the account card with its plan pill, the plan card, *Settings* (Appearance, Language, the notifications-off card), and *Privacy* (policy, terms, and *Delete account* as an error-coloured row). A full-width *Sign out* and the version follow.
- **Paywall.** The paywall opens with `mascot-present` above its own headline. Its plans sit on raised cards, and the success and active states show `mascot-happy`. Its copy never says "mini-app".
- **App screens.** The three app screens use `RaisedCard` rows and `IllustratedState` empty states that point to Superin. Notes tags are `StatusPill`s.
- **App names.** A bundled app is named by its plugin's own title in the app's language everywhere. The catalogue name is shown only for an app this build lacks.
- **Wide screens.** Signed-in content is a centred 840 dp column (Chat keeps 720 dp), and the signed-out flow is 600 dp. The bar or rail stays full-bleed.
- **Motion.** `MaterialTheme.motionScheme` is still internal in this BOM's Material 3 (1.4.0), so §9's fallback applies: the install moment keeps its springs, and a new spec is Compose's default `spring()`. Compose's own animations already follow the system *Remove animations* setting. Explicit `areAnimatorsEnabled()` checks remain only where time is not Compose's (`delay` loops and infinite transitions).
- **Speaker attribution.** The 24 dp `AgentAvatar` that opens each agent turn (§2.3) is also TalkBack's speaker attribution, and the user's bubble reads *You: …*. The history sheet slides shut before the chosen conversation opens, and comes back up with the error if that load fails.

## §8 Backend changes

1. **Richer card params** (plugin-owned keys, strings, ≤ 12 entries since the pay-period work (2026-11-15) so the expense card carries `periodFrom`/`periodTo`, each ≤ 200 chars):
   - `todo.add`, and `todo.update` when `done` changes: `taskId`, `done`, `dueAt` (UTC
     millis, optional), `event` (`added` | `completed` | `reopened`).
   - `reminders.add`: `reminderId`, `nextFireAt`, and the repeat fields `every`,
     `interval`, `weekdays` (comma list), `monthDay`, `time`, when present.
   - `notes.add`: `noteId`, `excerpt` (body, cut to 200), `tags` (comma list, cut).
2. **Persisted cards and steps** (R3 ships `cards`; `suggested_apps` lands in R4 with
   `apps.suggest`): `Message.cards: list[ChatCard]` and
   `Message.suggested_apps: list[str]`; `MessageOut` exposes `cards`, `tool_calls`
   (already) and `suggested_apps`. The client maps all three when loading history.
3. **Activity:** collection `agent_actions {user_id, conversation_id, app_id, tool,
   card?, created_at}`, written when the assistant turn is persisted, one row per
   successful non-read-only tool call; index `(user_id, created_at desc)`.
   `GET /v1/activity?cursor&limit` → `{items: [{id, app_id, tool, card, conversation_id,
   created_at}], next_cursor}`. Deleted with the account and with its conversation.
   *R5 refinements:* a call's card is paired with it from the turn's own event stream (the
   card immediately precedes its `tool_finished`); the rows are written after the assistant
   message persists, and a failed write is logged, never a failed turn -- the log records the
   turn, it is not the turn. `created_at` is `UtcMillis` (ISO-8601 on the wire, like every
   other timestamp). One `older_than(field, cursor)` keyset clause serves all three pagers.
4. **App suggestions:** platform tool `apps.suggest(app_id)` — valid only for a
   catalogue app the user has not installed; emits `ChatEvent(type="app_suggestion",
   app_id)`. The system prompt gains *Apps the user can install* — each uninstalled
   app's id plus the first sentence of each of its tool descriptions (no new prose).
   *R4 refinements:* the tool is built per request over the user's installable ids, read
   from the raw `UserApp` set (a lapsed-premium app is installed, so never offered); a
   successful call becomes the event in the loop, by tool name; `StoreAppOut` gains the
   manifest's `notifications` flag.
5. **`DELETE /v1/conversations/{id}`** — removes the conversation, its messages and its
   activity rows; `conversation_not_found` when absent.
6. **Privacy page** (`server/legal/*.html`): add the activity log to the data list.
7. Codegen re-run for the new DTO fields; generated files are never hand-edited.

## §9 Design system

**Colour usage** (roles unchanged):
- Canvas `surface`; raised content `surfaceContainerLowest` + 1 dp `outlineVariant`
  border; inputs and sheets `surfaceContainerHigh`; no elevation shadows except sheets,
  menus and dialogs (M3 defaults).
- `primary` is reserved for: send, primary CTA, selection/active state, agent identity.
- **App accent:** `AppEntry.accent: AppAccent { Primary, Secondary, Tertiary }` maps to
  the `*Fixed`/`on*Fixed` pairs (already AA-tested). Todo → Tertiary, Reminders →
  Secondary, Notes → Primary. Replaces `appAccentOf`'s hash.

**Typography:** Be Vietnam Pro and the existing 15-slot scale stay. Greeting
`headlineMedium`; tab screen titles `headlineSmall`; card titles `titleMedium`.

**Shapes:** existing tokens; cards `large`, sheets/composer `extraLarge`, pills `PillShape`.

**Icons:** Material Symbols **Rounded** (was Outlined), regenerated for the SDK and the
plugins by `tools/assets/fetch_design_assets.py`; new names are added to its lists only
when a screen uses them. Tab icons switch to the filled variant when selected.

**Motion:** `MaterialTheme.motionScheme` where the BOM's Material 3 provides it, else
Compose spring defaults; no bespoke motion object. Uses: thinking, message entry
(fade + placement, no 8 dp rise -- an R2 refinement; removals are instant so a pending
turn never lingers as a ghost), card completion, install moment, tab/screen transitions. Every
animation checks `ValueAnimator.areAnimatorsEnabled()` (the pattern `SuperinSkeleton`
already uses).

**Components in `:platform-sdk`** (usable by plugins): `AgentAvatar(thinking)`,
`MascotArt(pose)`, `AppGlyph(icon, accent, size)`, `ActionCard`, `SuggestionCard`,
`StatusPill`, `SectionHeader`, `SettingsRow`, `IllustratedState(pose, title, body,
action)` (empty and full-screen error) — `StatusPill` tones (R4): *Neutral* `surfaceContainerHigh`, *Positive* `tertiaryFixed` (also the Premium badge), *Attention* `errorContainer`, plus the existing `ScreenContent`, skeleton,
inline error, load-more and editor sheet. (`AppGlyph`/`appIconOf` move from `:app` to
the SDK so plugins and the shell draw app identity the same way.)

**Mascot assets:** WebP in `:platform-sdk` `res/drawable-nodpi/superin_mascot_*.webp` —
`idle`, `listen`, `think`, `happy`, `present`, `oops`, `rest`, `avatar`, `avatar_think`,
exported from `design/mascot/clean/` (heroes ≤ 720 px, avatars 192 px). Launcher: the
mascot head as the adaptive foreground per density on a flat background colour resource,
monochrome layer derived from its silhouette.

**Accessibility:** 48 dp targets; content descriptions from resources, decorative art
`null`; live regions for agent status and errors; `sp` text; contrast via the existing
test (no new colours); keyboard: Enter sends, focus order follows reading order; reduced
motion honoured everywhere.

**Feedback (2026-10-04, after R7):** where a message appears follows what caused it, the way
Material 3 and Google's own apps place it.
- **An action's outcome** (install, uninstall, purchase, restore, delete, a toggle or edit in
  a list) is a snackbar at the bottom of the screen, which stays visible however the screen is
  scrolled and which TalkBack reads by itself. A failed action gets no *Retry*: the control
  that was tapped is still on screen. An outcome that is not a failure ("no purchases found")
  is worded neutrally, never as an error.
- **A reload that fails over content still shown** is the same snackbar with *Retry*. The
  content stays.
- **A first load with nothing to show** is the full-screen error with *Retry*
  (`ScreenContent`).
- **Inside a modal surface** (sheet, dialog, editor), **on a chat card**, and **for a failed
  chat turn**, the message stays inline next to what failed. A snackbar there would sit behind
  the sheet or far from the card. Inline errors carry the error icon, not an "Error:" prefix.
- **Validation** sits with its field.
- Copy says what happened and what to do next. It never starts with "Error:".

## §10 The app contract (scaling to Calendar, Finance, …)

```kotlin
enum class AppAccent { Primary, Secondary, Tertiary }
data class AppPrompt(@StringRes val textRes: Int, val sendNow: Boolean = false)

interface AppEntry {
    // existing: appId, titleRes, iconRes, descriptionRes (now the tagline),
    //           notification(data), Content(platform, params)
    val accent: AppAccent
    val abilities: List<Int>        // @StringRes, 2–4 lines: "Add and organise tasks"
    val prompts: List<AppPrompt>    // ≥ 2; first two feed the sheet and suggestions
    val dataUse: List<Int>          // @StringRes: "Your tasks, stored in your account"
    @StringRes fun toolLabel(tool: String): Int?   // "todo.add" → "Added a task"
    @Composable fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?)
}
```

The data members have defaults so a test fake stays small; completeness is enforced for
every *bundled* app by `AppEntryConformanceTest` (≥ 2 abilities, ≥ 2 prompts, ≥ 1
data-use line, a label for every tool `tools.py` registers). `ChatCard` arrives in R3
with its first consumer and defaults to `DefaultChatCard`. `tools/new_app.py` stamps all
members, their strings (en + vi) and passes the test as generated.

## §11 Phases

Each phase gets its own implementation plan (writing-plans), ends with the four gates
green plus `ktlintFormat`, and is reviewed (`kta-code-review` for Kotlin) before the
next starts. Each §9 component is built in the phase that first renders it
(`SuggestionCard`, `IllustratedState`, `SectionHeader` → R2; `ActionCard` → R3; `StatusPill`
→ R4; `SettingsRow` → R7).

| Phase | Delivers |
|---|---|
| **R1 Foundation** | Rounded icons; mascot WebP + launcher icon; `MascotArt`/`AgentAvatar`, app identity (`AppGlyph`, accents) moved to the SDK; `AppAccent`/`AppPrompt` + `AppEntry` members implemented by Todo, Reminders, Notes (strings en/vi); conformance test; `new_app.py` update |
| **R2 Shell + Chat** | Restyled bar/rail, plugin-screen chrome with *Ask Superin*; Chat tab (§2.1–2.6) incl. history sheet with delete UI, apps sheet, quota card; shell and chat tests migrated; `DELETE /v1/conversations/{id}` (§8.5, minus activity rows) |
| **R3 Cards** | Backend §8.1–8.2 + codegen; plugin `ChatCard`s (§3); history renders cards and steps; §8.2's `suggested_apps` moves to R4 with its producer |
| **R4 Store + My apps** | §4 (Store, detail sheet, install moment, My apps grid); backend §8.4 + suggestion card (§2.7); `Message.suggested_apps` (§8.2) |
| **R5 Activity** | Backend §8.3, §8.5's activity-row deletion, §8.6 + Activity screen and My apps strip (§5, §4.2) |
| **R6 Onboarding** | Intro pager, sign-in page, pick-first-apps (§6) |
| **R7 Polish** | Todo/Reminders/Notes screens restyled onto the components, Profile + Appearance, paywall restyle, tablet pass, reduced-motion and TalkBack pass |

## §12 Testing

- Screen tests are rewritten per screen against state literals (Robolectric, resource
  lookups, no test tags), keeping the behavioural intents of today's suites: quota rules,
  card routing and entitlement, per-item pending state, uninstall confirm, language
  recreation, delete-account flow, tab navigation semantics.
- New pure-function tests: suggestion selection (cross-app threshold, rotation),
  greeting part-of-day and given-name parsing, conversation date buckets, status-line
  derivation from events, step labelling fallback, app status-pill derivation.
- Backend: pytest for card params per tool, message card persistence round-trip,
  activity write/read/paging/deletion (account + conversation), `apps.suggest`
  validation, conversation delete.
- Previews for every new Screen: empty, loading, error-over-content, populated, dark.
- `ShellNavigationTest` keeps its tab semantics; emulator gesture tests updated.

## §13 Out of scope (named follow-ups)

Calendar and Finance apps (next sub-projects, on §10); provenance markers on items the
agent created; conversation search and rename; regenerate; voice input; web client;
live card state refresh; a dedicated waving hero image (onboarding uses `idle` until
one is generated).
