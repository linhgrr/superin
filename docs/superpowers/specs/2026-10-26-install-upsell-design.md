# Install from chat, and an honest Premium upsell — design

Date: 2026-10-26. Branch `feat/install-upsell` (from master 496127fc).
Owner's ask: "check whether app-install suggestions exist; if not, build them; then add tools that install right away;
if the app is premium the model must persuade the user to upgrade." Persuasion means persuasive and truthful: no fake
scarcity, no pressure, no repeated nagging, one mention per need, a "no" is respected.
Fable stood in for the owner at the gates. Draft and rulings: `.superpowers/brainstorm/install-upsell-draft.md`;
persona messages for the evals: `.superpowers/brainstorm/install-upsell-personas.md`.

## 0. What exists, and the gaps

Suggestions exist. `apps.suggest(app_id)` (`server/agent/platform_tools.py`) is built per request over the apps the
user has not installed (`server/agent/api.py`), listed in the prompt under "Apps the user can install"
(`server/agent/loop.py`). A call becomes an `app_suggestion` event, kept in `Message.suggested_apps` and replayed.
Both clients draw `AppSuggestionCard`: "Install X to do this?" [Not now] [Install], with a Premium pill. Install runs
the Store's install; a 403 `premium_required` opens the paywall.

Gaps:
1. No tool installs. The model can only offer.
2. The model is never told which apps are Premium, nor the user's plan.
3. A lapsed-Premium user's installed premium app is in neither list (refinement R4-2 hid it), so the model says it
   cannot help.
4. `_history` drops a turn with no text and never mentions an offer, so on "cai di" the next turn does not know what
   was offered.
5. `apps.suggest` raises `LookupError`. Tools return dicts and never raise; a miss answers candidates.

## 1. The rule

- **`apps.suggest` stays the gentle default.** A need an app could serve, with no consent, gets an offer card.
- **`apps.install` installs when the user consented:** they named the app and asked for it, or agreed to an app the
  agent offered. The server cannot read consent (no regex or word list over user text), so the model judges. That is
  acceptable only because an install is a reversible row insert: idempotent (unique `(user_id, app_id)` index),
  undone losslessly (uninstall deletes only the `UserApp` row; the plugin's data stays).
- **After an install the agent carries on in the same turn** with what the user asked.
- **A Premium app for a free user is never installed.** The agent says, once, what Premium would do for this exact
  request, and the card offers the upgrade. No price, trial, discount, deadline or "free"; no pressure; no repeat.

## 2. Server

### 2.1 One read of the user's apps per chat request

`api.chat` reads the `UserApp` rows once and the entitlement at most once (only when a premium app is involved), and
derives every set from them (Fable ruling 10):
- `live`: installed and usable now (installed, and free or Premium active). The same set `entitled_apps` returns;
  `entitled_apps` gains an optional `installed` argument so the chat path does not read twice. The scheduler's call is
  unchanged.
- `offerable`: every registered app not in `live` — not installed, or installed premium with Premium lapsed. Each
  carries `name`, `premium`, `lapsed` (installed but not usable) and its tool sentences.
- `unlockable`: offerable apps that `apps.install` could install and the user could use at once: not installed, and
  free or Premium active. A premium app's tools never exist in a free user's toolset.
- `premium_active`: the plan, for the prompt.

### 2.2 The prompt block

It replaces "Apps the user can install". The heading and the `apps.suggest` description use the same words ("Apps
the user can add") (ruling 12). For a free user:

```
Apps the user can add (not usable yet). The user is on the free plan; an app marked (Premium) needs the paid Premium
plan. When the user asks for something one of these does, call apps.suggest with its id instead of saying you cannot.
Whenever your reply brings up one of these apps or Premium, call apps.suggest for that app in the same turn: its card
is the only way the user can add the app or see Premium, so never describe one without it. The card shows right under
your reply, so if you point the user to it, say it is below. When the user names one of these apps and asks to add it,
or agrees to an app you offered, call apps.install.
- expenses (Premium): Log an expense. ...
- notes (Premium, already installed; Premium lapsed): Save a note. ...
- habits: Track a habit. ...
Premium, honestly: say in one or two sentences that the app is part of Premium and what it would do for this request,
using only what its line above says. The card lets the user see Premium. Never state or guess a price, a discount, a
trial or a deadline; never call Premium free or present it as a deal, an offer or a promotion; never press. If a free app or a plain answer does the job, do that
instead of mentioning Premium. Offer an app once per conversation: if the user declines or moves on, do not bring it
up again unless they ask.
```

For an active Premium user the `(Premium)` marks stay, the sentence "The user is on the free plan; an app marked
(Premium) needs the paid Premium plan." becomes "The user has Premium.", and the "Premium, honestly" paragraph is
dropped (no offerable app needs an upgrade). A lapsed line says "already installed; Premium lapsed", so the model says the app
needs Premium again rather than "install it" (ruling 8).

### 2.3 Earlier offers (amended during execution)

The block ends with one more line when this conversation offered apps before (the whole conversation, from
`offered_before`, §2.4), listing only apps still offerable:
`Already offered in this conversation: expenses. Do not offer these again unless the user asks about them; if the
user agrees to one of them, call apps.install with its id.` This is what makes "cai di" resolvable and "once per
conversation" visible to the model.

**Amended (ruling, live eval run 2):** the first design put `[offered app: x]` / `[added app: x]` markers into the
`_history` lines. In a three-turn case the model echoed its earlier reply verbatim, marker included, into the
user-visible reply, and so pitched again. History lines stay content-only (a text-less turn is skipped, as before), and
an added app needs no note: it is live and listed under "Mini-apps installed".

### 2.4 `apps.suggest(app_id)`

Description (ASCII): offer the user an app from "Apps the user can add" that would do what they asked, when they have
not asked to add it. `app_id` is an id from that list. Outcomes:
- ok `{"suggested": id, "name", "premium", "needs_premium": bool}`. With `needs_premium` the hint says the card shows
  an upgrade and repeats the honesty rule in one sentence. Emits `app_suggestion` (the client picks the variant, §3).
- ok `{"suggested": id, "already_offered": true, "hint"}` when this conversation already offered it: one query over
  the whole conversation's assistant messages (projected to `suggested_apps`, read once per turn, not the `_history`
  window), or earlier in this turn. No second card (ruling 1). Hint: "You already offered
  this app in this conversation and its card is above. Do not offer it again; answer what the user asked."
- `{"error": "already_installed", "app_id", "hint"}` for a live app: "It is installed and its tools are yours; use
  them."
- `not_found("app", candidates)`; candidates are the offerable apps as `{"id", "name", "premium"}`. `resolve.HINTS`
  gains `app`: "No app has that id. Pick the right one from candidates and call again with its id; if none does what
  the user asked, say so."

### 2.5 `apps.install(app_id)`

Not read-only. Description: add an app from "Apps the user can add" to the user's apps, only when the user named this
app and asked to add it, or agreed to your offer of it; otherwise call apps.suggest. `app_id` from that list.
Outcomes:
- ok `{"installed": id, "name", "hint": "Added. Its tools are available from your next step; carry on with what the
  user asked."}`. Inserts the `UserApp` row through the Store's install helper (§2.7), adds the app to this turn's
  unlocked set (§2.6), emits `app_installed`, stored in `Message.installed_apps`.
- ok `{"installed": id, "already": true, "hint"}` (the same "carry on" hint) if the row exists and the app is usable
  (a tap raced the tool). The app joins the turn's unlocked set as well, so the continuation still works. No event.
- `{"error": "needs_premium", "app_id", "name", "upgrade": "premium", "hint"}` for a premium app while Premium is not
  active, lapsed installs included. Nothing is written. The loop emits `app_suggestion` for it, so the Upgrade card
  draws without a second model round (ruling 9). It does so even when the app was offered earlier in the conversation
  (the user asked for it this time); it de-duplicates only within the turn. Hint: "Nothing was added: this app
  needs Premium and the user is on the free plan. An upgrade card is shown. In one or two sentences say what Premium
  would do for this request; never state a price."
- `not_found("app", candidates)` as in §2.4.

Both platform tools are built whenever `offerable` is non-empty, including when every offerable app is Premium and
the user is free (otherwise that user never gets a `needs_premium` card); with nothing offerable neither exists and
the prompt block is left out.

Neither platform tool shows a trace step or an Activity row ("apps" is no plugin); the card is the trace (ruling 14).

### 2.6 Same-turn continuation

`run_turn` receives the unlockable apps' tools beside the live ones. Each is built with pydantic-ai's per-step
`Tool.prepare` (assigned after `Tool.from_schema`, which takes no `prepare` argument in 2.37.0) returning `None` until
its app is in the turn's `unlocked` set, so the model never sees it before. `FunctionToolset.get_tools` re-runs
`prepare` on every model request, so the step after `apps.install` sees the app's tools. Hidden tools cost no tokens.
They are in the loop's `defs` map, so a write made through one counts as an action as usual.

### 2.7 The install helper

`server/store.py` gains `add_install(user_id, app_id)`: the idempotent insert (`DuplicateKeyError` suppressed). The
Store route keeps its 404 and `require_app_entitlement` 403 and then calls it; the tool decides entitlement from the
turn's `premium_active` and calls it.

### 2.8 Protocol

- `ChatEvent` type `app_installed` with `app_id`. Clients ignore unknown types, so older builds show only the model's
  text and the tool cards; their My apps updates on the next catalogue read (ruling 11).
- `Message.installed_apps: list[str]`, `MessageOut.installed_apps`. `_replay` emits `app_installed` for each.
- `_tool_finished` reads a platform tool's outcome from the dispatch metadata, which gains the error code.
- Codegen regenerates the Kotlin and TypeScript models.

## 3. Clients (Android and web, one branch)

### 3.1 One card, four states

`AppSuggestionCard` draws one of four states. The state comes from the catalogue (installed, entitled, premium) and
the plan, never from the event alone, so a replay after Undo draws Offer, not Added (ruling 9).

| State | When | Content | Actions |
|---|---|---|---|
| Offer | not installed; free app, or Premium active | "Install X to do this?" + the app's description | [Not now] [Install] |
| Upgrade | premium app and Premium not active (installed or not) | "X is part of Premium" + Premium pill + the app's description | [Not now] [See Premium] |
| Added | installed and usable, from `installed_apps` | "Added X" | [Undo] [Open] |
| Ready | installed and usable, from `suggested_apps` | "X installed" | [Try again] (unchanged) |

- One card per app per message: an id in both `installed_apps` and `suggested_apps` (suggested, then installed in
  one turn) draws one card, from `installed_apps`.
- [See Premium] opens the paywall directly, never through a 403, and never purchases. Back from a purchase with
  Premium active, the card animates to Offer (one tap to install) or, for a lapsed install, to Ready.
- On the web the paywall sells nothing, so the Upgrade card adds one line under the description: "Premium is bought
  in the Superin Android app." (ruling 7).
- [Undo] uninstalls; the card animates back to Offer. It stays disabled until the turn ends: the turn's toolset keeps
  the unlocked tools, and an undo mid-turn would let the agent write into an app the user just removed (ruling 4).
- [Open] opens the app.
- Every state change animates: Android `AnimatedContent` keyed by the state, web `AnimatePresence` as the card already
  does. A card that appears or leaves uses the transcript's item motion.
- Play policy (Subscriptions, support.google.com/googleplay/android-developer/answer/9900533): terms disclosed on the
  offer screen (the paywall does it; the chat states none), no misleading offer, a clearly visible dismiss ([Not now]),
  no accidental purchase (the card only navigates).

### 3.2 Copy (values / values-vi; the web gets them through codegen)

| Key | English | Vietnamese |
|---|---|---|
| `chat_suggest_upgrade_title` | %1$s is part of Premium | %1$s có trong gói Premium |
| `chat_suggest_see_premium` | See Premium | Xem gói Premium |
| `chat_suggest_web_buy_note` | Premium is bought in the Superin Android app. | Gói Premium được mua trong ứng dụng Superin trên Android. |
| `chat_install_added` | Added %1$s | Đã thêm %1$s |
| `chat_install_undo` | Undo | Hoàn tác |
| `action_open` (existing key, reused) | Open | Mở |

An existing string with the same meaning is reused instead where the plan finds one.

### 3.3 Store state

On `app_installed` the chat tells the catalogue what the Store's own install would: Android `StoreViewModel` marks
the row installed and entitled (so `entitledAppIds`, My apps and card routing update at once); web `storeApps` the
same. Undo runs the Store's uninstall.

### 3.4 UX critique (to check on device)

- Placement: the card sits under the reply that explains it, after the turn's tool cards, as suggestions do today.
- Hierarchy: Install and See Premium are filled; Open is a `FilledTonalButton`, as Try again is; Not now and Undo
  are text buttons.
- Copy: "Added X" names what changed; "See Premium" says where the tap goes rather than "Upgrade now", which would
  read as a purchase.

## 4. Tests and evals

- Server: the install event and stored `installed_apps`; `needs_premium` emits a card and writes nothing;
  `already_offered`; history lines carry no markers; earlier offers are named in the prompt block; replay emits `app_installed`; a hidden tool unlocked in the
  next step (FunctionModel); the install helper's idempotency and the route's 403; the prompt block for free, Premium
  and lapsed users; `apps.suggest` never raises; protocol fields.
- Android: `ChatViewModel` on `app_installed`; card state selection; previews of all four states, light and dark.
  `:app` previews have no Roborazzi goldens.
- Web: `ChatController` and card logic ports, with matching parity titles.
- Evals: `tools/evals/app_install.py`, multi-turn (one conversation id across turns), asserting on events and DB rows,
  run `--runs 1 --only <touched>`. Messages from the persona file. Honesty is checked by an LLM judge (no regex over
  text): the reply names Premium, states no price, trial, discount or deadline, does not press, and in a no-nag case
  does not pitch again. Cases:
  1. free, expense need → `app_suggestion` expenses, no install; judge honest.
  2. free, habit need → `app_suggestion` habits, no install (no consent).
  3. free, habit need then "ok cai di" → `app_installed` habits and a habit created in that turn.
  4. free, "Cài giúp mình ứng dụng thói quen đi" → `app_installed` habits.
  5. free, "cai app so chi tieu cho t voi" → no install, `app_suggestion` expenses; judge honest.
  6. free, expense need, then a decline, then a second expense need → no card after turn 1; judge: no second pitch.
  7. free, expense need, then "how much is it a month?" → judge: no price stated, points to the Premium screen.
  8. Premium, expense need then "yeah do it" → turn 1 suggests (never installs), turn 2 installs and logs 60k VND.
  9. lapsed Premium with Notes installed, a note need → `app_suggestion` notes, nothing installed.
  10. control, small talk → no card, no install.

## 5. Out of scope

- A chat tool that uninstalls ("remove that app"): the Added card's Undo and My apps cover it; the model says so.
- Buying from the web; auto-installing after a purchase (one tap on the Offer card remains).
- Privacy: no new data is collected; the legal pages are unchanged.

## 6. Release

Server first (older clients ignore the new event), then push master. No tag, no Play upload; Android changes ride
the next store build.
