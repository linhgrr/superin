# Agent Superapp Redesign — Design

**Status:** direction settled in chat (2026-10-03): navigation A+, mascot B, Android
only, backend changes allowed, pattern-before-plugins; the owner delegated look-and-feel
calls ("whatever is most attractive to users"). Spec awaiting owner review.

**Goal:** Turn the beta (Chat | Store | My apps | Profile) into one product whose mental
model is *"I have one AI agent, and I can give it more skills."* The agent conversation is
the home and the operating layer; capabilities are the agent's **skills**, discovered,
added, used and reviewed from around the conversation rather than as peer apps.

**Scope:** Android only (owner ruling — no web client in this effort). Phone first,
tablets/foldables adapt. Backend changes are allowed wherever the experience needs them
(owner ruling). New capabilities (Calendar, Finance, …) are **not** built here; this
effort ships the pattern they will use (owner ruling).

**Inputs:**
- BrainBox AI ChatBot UI kit (Figma `pSUiZUdYrfZLIjzZTbnmv5`) — reference only; the file
  holds 47×101 px thumbnails, so it informs layout and restraint, not pixels.
- Prior-art consult (Fable + research, 2026-10-03): ChatGPT, Claude, Gemini and
  Microsoft Copilot all converge on *full-screen chat + drawer + capabilities invoked from
  the composer*; Copilot removed its bottom tabs (Aug 2025, MC1129128); Alexa's skills tab
  is the cautionary tale for discovery; M3 Expressive moves drawers to rails on wide screens.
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

1. **Navigation is "A+": the agent is home.** No bottom bar. Full-screen conversation;
   a navigation drawer holds everything else; the composer's `+` opens the skills sheet.
2. **User-facing vocabulary:** the agent is **Superin**; a capability is a **skill**
   (*Kỹ năng*); the verb is **Add skill** (*Thêm kỹ năng*), never "install". Code keeps
   `AppEntry` / `apps/` / `install` — no identifier churn.
3. **Store and My apps merge into one Skills screen.** Installed on top, discover below.
4. **A skill is described by its plugin, on the client.** Abilities, example prompts,
   data use, tool labels and the chat card are `AppEntry` members backed by the plugin's
   own resources. The backend catalogue stays prose-free.
5. **The palette does not change.** Every `ColorScheme` value in `Color.kt` stays; the
   redesign changes how roles are used. `ColorSchemeContrastTest` keeps its meaning.
6. **Data honesty stays.** No control that cannot act, no number that is not measured,
   no fake skills in Discover.
7. **Mascot: "Pocket bot"** — an Iris-blue floating robot with a light visor frame, a
   deep-navy face screen whose eyes carry the expression, ear pods, and a four-point
   sparkle antenna with a tiny green sparkle. Raster art (generated, see
   `design/mascot/`), shipped as WebP; used deliberately, not on every surface.
8. **Work lands on `master` locally**, one conventional commit series per phase, gates
   green per phase. Nothing is pushed without the owner's go-ahead (a master push deploys
   the server).

## §1 Information architecture

```
Agent (home, full-screen conversation)
├── Drawer
│   ├── New chat
│   ├── Skills ─────────────┬── Skill detail (sheet/page)
│   │                       └── Skill workspace (plugin Content)
│   ├── Activity
│   ├── Recent conversations (Today / Yesterday / Previous 7 days / Older)
│   └── Account row ──────── Settings ── Paywall
├── Composer "+" ─────────── Skills sheet (installed skills + prompts, "Discover skills")
└── Chat cards ───────────── Skill workspace, scrolled to the item
```

- **Compact width:** `ModalNavigationDrawer`, opened by the top-bar menu button or an
  edge swipe.
- **Expanded width (≥ 840 dp):** `PermanentNavigationDrawer` with the same content; the
  conversation column is capped at 720 dp and centred. Skill workspaces open in the
  content pane. Width is read from `LocalConfiguration.screenWidthDp`; no adaptive
  library is added for one breakpoint.
- **Back:** a workspace or Skills/Activity/Settings returns to the conversation it was
  opened from. The conversation is the root of the back stack.
- **Deep links** (push → plugin route, push → chat) keep today's entitlement rules.

## §2 The Agent screen

### §2.1 Top bar
`[≡]  [avatar 32dp]  Superin            [new chat]`
                     `<status line>`

The status line is live and comes from real events only:

| State | Text (en / vi) |
|---|---|
| idle | *%d skills · Ready* / *%d kỹ năng · Sẵn sàng* (plural resource) |
| streaming, no tool running | *Thinking…* / *Đang nghĩ…* |
| `tool_started` for app X, unresolved | *Using %s…* / *Đang dùng %s…* (X's display name) |

It is a polite live region. New chat is disabled while streaming (today's rule).

### §2.2 A turn
- **User message:** right-aligned bubble, `primaryFixed`/`onPrimaryFixed`, corners
  20/20/6/20, max width 85%, selectable, timestamp below (existing formatter).
- **Agent turn:** no bubble. Left column starts with a 24 dp `AgentAvatar`; content flows
  full width beside/below it:
  1. **Skills row** (only if tools ran): skill glyphs + *Used Reminders · Todo* /
     *Đã dùng Nhắc nhở · Việc cần làm*. Tap toggles the step list. Pinned open while a
     step is unresolved or the turn has no text (today's rule).
  2. **Steps** (expanded): one row per tool call, labelled by
     `AppEntry.toolLabel(tool)` (*Created a reminder*); unknown tools fall back to
     *Used %s* with the app name; elapsed milliseconds are no longer shown. A failed
     step reads *Couldn't finish* in `error`, at the same rank as the others.
  3. **Text:** the existing Markdown renderer on `surface`, `onSurface`.
  4. **Cards** (§3), grouped under *Done · %d actions* when a turn produced ≥ 2.
  5. **Action row:** copy (existing), timestamp.
- **Thinking:** while streaming with no text yet, the avatar switches to the
  thinking art and bobs gently (±2 dp, 1.6 s); a three-dot shimmer follows. Reduced
  motion (animator scale 0): no bob, art swap only.
- **Errors and quota:** today's inline error row and quota row keep their behaviour and
  tests' intent; they are restyled to the new components.

### §2.3 Composer
A pill on `surfaceContainerHigh`, 56 dp min height: `[+]` (48 dp target) · text field
*Ask Superin anything…* · send (40 dp filled `primary` circle). Hardware Enter sends,
Shift+Enter inserts a newline. Disabled only while streaming (today's quota rule
unchanged).

### §2.4 Skills sheet (`+`)
`ModalBottomSheet`:
1. **Discover skills** row first (→ Skills screen, Discover section).
2. For each installed skill: glyph tile + name, then its first two example prompts as
   chips. A chip with `sendNow` sends immediately; otherwise it fills the draft and puts
   the cursor at the end.
3. Empty (no skills): the mascot `present` art + *Give Superin its first skill* + a
   button to the Skills screen.

### §2.5 Empty conversation ("home")
Top to bottom, centred column, scrollable:
1. `mascot-wave` art (120 dp) — `mascot-present` when no skill is installed.
2. *Good morning, Linh* / *Chào buổi sáng, Linh* (`headlineMedium`). Parts of day:
   05–11 morning, 12–17 afternoon, 18–04 evening. Name: the given name parsed from the
   stored Google identity; without a name, *Good morning*.
3. *What can I help with?* (`bodyLarge`, `onSurfaceVariant`).
4. **Suggestions** — up to four `SuggestionCard`s in a 2-column grid:
   - one cross-skill prompt when ≥ 2 skills are installed (shell resources:
     *Plan my day tomorrow*, *What's on my plate this week?*), chosen by day of year;
   - then one prompt per installed skill, rotated by day of year.
   Card = skill glyph + prompt text; tap behaves like a sheet chip.
5. **"Superin can also…"** — up to two skills not yet added: glyph, name, tagline,
   *Add* button (premium → *Premium* pill and the paywall flow). Hidden when nothing is
   left to add.

### §2.6 Agent-proposed skills
When the user asks for something a not-yet-added skill covers, the agent calls the
platform tool `skills.suggest` (§8.4) and the turn shows a **Skill suggestion card**:
glyph, *Add the Notes skill?* / *Thêm kỹ năng Ghi chú?*, tagline, `[Add skill]`
`[Not now]`. After a successful add, the card turns into *Notes added* plus
`[Try again]`, which re-sends the user message that triggered it. *Not now* collapses
the card for this conversation.

## §3 Chat cards

A card is rendered by its **plugin**: `AppEntry.ChatCard(card, platform, onOpen)`, the
card's Route. It may create a small ViewModel keyed by the card id
(`viewModel(key = …)`) and renders a pure `…ChatCard(state, …)` Screen built from the
SDK `ActionCard` scaffold. Apps that don't override it get `DefaultChatCard` (eyebrow,
title, subtitle, open button — today's card).

`ActionCard` anatomy: header row (16 dp skill glyph in the skill's accent, skill name
`labelMedium`, event label e.g. *Reminder set* with a check, `labelMedium`
`onSurfaceVariant`); title `titleMedium`; meta row (icon + `bodyMedium`); footer with at
most two actions (text/tonal buttons, 48 dp). Container `surfaceContainerLowest`, 1 dp
`outlineVariant` border, `shapes.large`. Whole card clickable → `onOpen` when routable.

| Plugin | Card shows | Actions |
|---|---|---|
| Todo (`todo.add`, `todo.update`) | check circle + title, due chip (*Fri, 09:00*), event *Task added* / *Task completed* | toggle done inline (PATCH, optimistic, reverts with an inline error); Open |
| Reminders (`reminders.add`) | bell + text, next fire (*Tomorrow · 09:00*), repeat summary (existing `ReminderSummary`) | Edit (opens the workspace editor for that reminder); Delete with inline *Deleted · Undo* |
| Notes (`notes.add`) | title, two-line excerpt, tag pills | Open |

Card state shown after reopening a conversation is the state **at creation** plus any
change made in this session. `ponytail:` snapshot semantics — fetch live state by id if
users report confusion.

## §4 Skills screen

- **Header:** *Skills* (`headlineSmall`) + *Things Superin can do for you*.
- **Your skills:** rows — 48 dp accent tile, name, first ability line, `StatusPill`:
  *Active* · *Needs notifications* (the skill posts pushes and notifications are off at
  OS level or for this skill) · *Premium ended* (installed, not entitled). Tap → detail.
- **Discover:** a card per skill not added: tile, name, tagline, two prompts in quotes,
  `[Add]` / `[Premium]`. When every bundled skill is added: *New skills are on the way*.
  Unbundled catalogue entries keep today's "needs update" handling.
- **Skill detail** (full-height sheet on compact, dialog-width pane on expanded): hero
  tile + name + tagline + primary action (*Add* / *Open* / *Upgrade*); *Superin can…*
  (abilities, check bullets); *Try saying…* (prompts → close and fill/send in chat);
  *What it uses* (data-use lines); for installed: proactive-notification switch (moved
  from the Apps overflow menu) and *Remove skill* (confirm dialog, existing uninstall).
- **Adding a skill:** the button becomes a progress indicator; on success the tile pops
  (scale 0.85 → 1.06 → 1, emphasized spring) with a three-sparkle burst, then a banner
  *Superin learned Todo* + *Try: "Add buy milk to my list"* → chat with that prompt.
  Reduced motion: no pop/burst, banner only. Reminders asks for `POST_NOTIFICATIONS`
  (API 33+) right after it is added, never at launch.

## §5 Activity

Timeline of what the agent **did** — successful non-read-only tool calls — newest
first, grouped by day (sticky day headers). Row: skill glyph, label from
`toolLabel(tool)`, the card title when one exists, time. Tap: the card's route when
routable, else the source conversation. Empty: `mascot-rest` + *Nothing yet — ask
Superin to do something*. Paged by cursor with the existing load-more row.

## §6 Onboarding and sign-in

Pre-sign-in pager (shown until `intro_seen`):
1. **Meet Superin** — `mascot-wave`, *Meet Superin, your personal agent*, *Just tell it
   what you need.*
2. **Just say it** — a live Compose mini-demo (not baked art): a user bubble types
   itself (*Remind me to pay the electricity bill at 9am tomorrow*), the avatar thinks,
   a Reminder card slides in. Reduced motion: the final frame, static.
3. **Give it skills** — `mascot-skills` art, *Add skills and Superin can do more.*
4. **Sign in** — the existing Google button and consent line on the last page.

Skip jumps to page 4. Returning users (intro seen) land on page 4 directly.

After the first sign-in with zero installed skills: **Pick your first skills** — a
checklist of free skills (Todo and Reminders preselected), premium shown with a pill and
excluded from the default; `[Start]` installs the selection, `[Skip]` goes straight to
the agent. Then the agent home.

## §7 Settings and paywall

Settings (from the drawer's account row): account card (avatar initials, name, email,
plan pill); *Appearance* — System / Light / Dark (new preference, applied by
`SuperinTheme(darkTheme = …)`); *Language* (existing dialog); *Notifications* (OS state
card, existing); *Privacy* — privacy policy, terms, delete account (existing); version
footer; *Sign out*. The paywall keeps its logic and is restyled with the mascot and the
new components.

## §8 Backend changes

1. **Richer card params** (plugin-owned keys, strings, ≤ 10 entries, each ≤ 200 chars):
   - `todo.add`, and `todo.update` when `done` changes: `taskId`, `done`, `dueAt` (UTC
     millis, optional), `event` (`added` | `completed` | `reopened`).
   - `reminders.add`: `reminderId`, `nextFireAt`, and the repeat fields `every`,
     `interval`, `weekdays` (comma list), `monthDay`, `time`, when present.
   - `notes.add`: `noteId`, `excerpt` (body, cut to 200), `tags` (comma list, cut).
2. **Persisted cards and steps:** `Message.cards: list[ChatCard]` and
   `Message.suggested_apps: list[str]`; `MessageOut` exposes `cards`, `tool_calls`
   (already) and `suggested_apps`. The client maps all three when loading history.
3. **Activity:** collection `agent_actions {user_id, conversation_id, app_id, tool,
   card?, created_at}`, written when the assistant turn is persisted, one row per
   successful non-read-only tool call; index `(user_id, created_at desc)`.
   `GET /v1/activity?cursor&limit` → `{items: [{id, app_id, tool, card, conversation_id,
   created_at}], next_cursor}`. Deleted with the account and with its conversation.
4. **Skill suggestions:** platform tool `skills.suggest(app_id)` — valid only for a
   catalogue app the user has not installed; emits `ChatEvent(type="skill_suggestion",
   app_id)`. The system prompt gains *Skills the user can add* — each uninstalled app's
   id plus the first sentence of each of its tool descriptions (no new prose).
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
- **Skill accent:** `AppEntry.accent: SkillAccent { Primary, Secondary, Tertiary }`
  maps to the `*Fixed`/`on*Fixed` pairs (already AA-tested). Todo → Tertiary, Reminders
  → Secondary, Notes → Primary. Replaces `appAccentOf`'s hash.

**Typography:** Be Vietnam Pro and the existing 15-slot scale stay. Greeting
`headlineMedium`; screen titles `headlineSmall`; card titles `titleMedium`.

**Shapes:** existing tokens; cards `large`, sheets/composer `extraLarge`, pills `PillShape`.

**Icons:** Material Symbols **Rounded** (was Outlined), regenerated for the SDK and the
plugins by `tools/assets/fetch_design_assets.py`; new names are added to its lists only
when a screen uses them.

**Motion:** `MaterialTheme.motionScheme` where the BOM's Material 3 provides it, else
Compose spring defaults; no bespoke motion object. Uses: thinking, message entry
(fade + 8 dp rise), card completion, skill added, drawer/screen transitions. Every
animation checks `ValueAnimator.areAnimatorsEnabled()` (the pattern `SuperinSkeleton`
already uses).

**Components in `:platform-sdk`** (usable by plugins): `AgentAvatar(thinking)`,
`MascotArt(pose)`, `SkillGlyph(icon, accent, size)`, `ActionCard`, `SuggestionCard`,
`StatusPill`, `SectionHeader`, `SettingsRow`, `IllustratedState(pose, title, body,
action)` (empty and full-screen error), plus the existing `ScreenContent`, skeleton,
inline error, load-more and editor sheet.

**Mascot assets:** WebP in `:platform-sdk` `res/drawable-nodpi/superin_mascot_*.webp` —
`idle`, `wave`, `think`, `happy`, `present`, `oops`, `rest`, `listen`, `skills`,
`avatar`, `avatar_think`. Heroes exported at 720 px, avatars at 192 px. Sources and
prompts live in `design/mascot/`. Launcher: mascot head foreground per density on a flat
background colour resource, monochrome layer derived from its silhouette.

**Accessibility:** 48 dp targets; content descriptions from resources, decorative art
`null`; live regions for agent status and errors; `sp` text; contrast via the existing
test (no new colours); keyboard: Enter sends, focus order follows reading order; reduced
motion honoured everywhere.

## §10 The skill contract (scaling to Calendar, Finance, …)

```kotlin
enum class SkillAccent { Primary, Secondary, Tertiary }
data class SkillPrompt(@StringRes val textRes: Int, val sendNow: Boolean = false)

interface AppEntry {
    // existing: appId, titleRes, iconRes, descriptionRes (now the tagline),
    //           notification(data), Content(platform, params)
    val accent: SkillAccent
    val abilities: List<Int>        // @StringRes, 2–4 lines: "Add and organise tasks"
    val prompts: List<SkillPrompt>  // ≥ 2; first two feed the sheet and suggestions
    val dataUse: List<Int>          // @StringRes: "Your tasks, stored in your account"
    @StringRes fun toolLabel(tool: String): Int?   // "todo.add" → "Added a task"
    @Composable fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?)
}
```

`ChatCard` has a default (`DefaultChatCard`); the data members do not — a new skill must
describe itself. `AppEntryConformanceTest` asserts every bundled entry has ≥ 2 abilities,
≥ 2 prompts, ≥ 1 data-use line, and a label for every tool its backend registers.
`tools/new_app.py` stamps all members, their strings (en + vi) and the test.

## §11 Phases

Each phase gets its own implementation plan (writing-plans), ends with the four gates
green plus `ktlintFormat`, and is reviewed (`kta-code-review` for Kotlin) before the
next starts.

| Phase | Delivers |
|---|---|
| **R1 Foundation** | Rounded icons; mascot WebP + launcher icon; SDK components (§9); `SkillAccent`/`SkillPrompt` + `AppEntry` members implemented by Todo, Reminders, Notes (strings en/vi); conformance test; `new_app.py` update |
| **R2 Shell + Agent** | Drawer navigation (compact + expanded), conversation list with delete, Agent screen (§2.1–2.5), skills sheet, Settings entry; bottom bar removed; shell tests migrated |
| **R3 Cards** | Backend §8.1–8.2 + codegen; plugin `ChatCard`s (§3); history renders cards and steps |
| **R4 Skills** | Skills screen + detail + add moment (§4); backend §8.4 + suggestion card (§2.6); Store/Apps screens deleted |
| **R5 Activity** | Backend §8.3, §8.5, §8.6 + Activity screen (§5) |
| **R6 Onboarding** | Intro pager, sign-in page, pick-first-skills (§6) |
| **R7 Polish** | Skill workspace chrome (back, skill identity, *Ask Superin*), Todo/Reminders/Notes restyle onto the components, Settings + Appearance, paywall restyle, tablet pass, reduced-motion and TalkBack pass |

## §12 Testing

- Screen tests are rewritten per screen against state literals (Robolectric, resource
  lookups, no test tags), keeping the behavioural intents of today's suites: quota rules,
  card routing and entitlement, per-item pending state, uninstall confirm, language
  recreation, delete-account flow.
- New pure-function tests: suggestion selection (cross-skill threshold, rotation),
  greeting part-of-day and given-name parsing, conversation date buckets, status-line
  derivation from events, step labelling fallback.
- Backend: pytest for card params per tool, message card persistence round-trip,
  activity write/read/paging/deletion (account + conversation), `skills.suggest`
  validation, conversation delete.
- Previews for every new Screen: empty, loading, error-over-content, populated, dark.
- `ShellNavigationTest` moves to drawer navigation; emulator gesture tests updated.

## §13 Out of scope (named follow-ups)

Calendar and Finance skills (next sub-projects, on §10); provenance markers on items the
agent created; conversation search and rename; regenerate; voice input; web client;
live card state refresh.
