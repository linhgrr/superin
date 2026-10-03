# R4 Store + My apps Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make each app read as one of Superin's abilities wherever it appears:
- the Store sells what Superin can do, through an app detail sheet and a satisfying install moment;
- My apps becomes a one-tap grid with honest status;
- the agent can propose installing an app it would need.

**Architecture:**
- **Backend:**
  - A per-request platform tool `apps.suggest`. It is valid only for catalogue apps the user hasn't installed. A successful call becomes an `app_suggestion` chat event.
  - The assistant `Message` persists the suggested ids.
  - The system prompt lists the installable apps.
  - `StoreAppOut` gains the manifest's `notifications` flag.
- **Client:**
  - The SDK gains a `StatusPill`.
  - The Store tab and My apps tab are rebuilt on SDK `AppTile`/`StatusPill` and share one `AppDetailSheet`.
  - A chat-prompt hook lets Store and My apps hand a prompt to the Chat tab.
  - The Chat turn renders an app suggestion card built on `ActionCard`.

**Tech Stack:**
- Backend: FastAPI, Beanie/Mongo, pydantic-ai, pytest.
- Codegen: `tools/codegen/generate.py`.
- Android: Kotlin 2.4, Jetpack Compose Material 3 (BOM 2026.08.00), Ktor `MockEngine` in tests, Robolectric.

**Spec:** `docs/superpowers/specs/2026-10-03-agent-superapp-redesign-design.md` (§2.7, §4, §8.2, §8.4, §9, §11 R4 row, §12)

## Global Constraints

- **`AGENTS.md` binds every task:**
  - Fixed toolchain, version catalog only.
  - Tokens come from `:platform-sdk` `ui.theme`: no raw `Color(0x…)`, no bare gap `dp`. Component sizes such as 24.dp, 48.dp and 52.dp are fine.
  - Every user-visible string is a resource: `values/` English, `values-vi/` Vietnamese, prefixed `superin_` in the SDK. Shell strings use the shell's existing prefixes (`store_`, `apps_`, `chat_`, `action_`).
  - Model-facing text is English ASCII literals.
  - The backend never emits prose.
  - Errors use `AppError` envelopes.
  - Plugin isolation: `uv run python tools/lint/check_isolation.py`.
  - Route/Screen split, with previews built from state literals (light and dark).
  - Ponytail ladder.
- **Vocabulary (spec binding decision 2):**
  - *Store* / *Cửa hàng*, *My apps* / *App của tôi*, *Install* / *Cài đặt*.
  - The agent is *Superin*.
  - Copy frames every app as an ability of Superin.
- **Data honesty:** no control that cannot act, no number that is not measured.
- **Palette unchanged:** colour roles only, no new colours.
- **Generated files are never hand-edited.** That covers `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/generated/*` and `apps/*/ui/src/main/kotlin/generated/*`. Change them only with `uv run python tools/codegen/generate.py`, which needs the JDK below.
- **Reduced motion:** every animation checks `ValueAnimator.areAnimatorsEnabled()`, the pattern `SuperinSkeleton` uses. With it off, the animation is skipped and the end state shows.
- **Robolectric:**
  - Never assert on assistant reply prose, which is Markdown with no text semantics.
  - A clickable `Card` merges its descendants' text, so assert inner text with `useUnmergedTree = true`.
  - Resolve strings by id, never by English literal.
- **Environment:**
  - Gradle and codegen need `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"`.
  - pytest needs a private Mongo:
    1. `docker rm -f superin-r4-mongo 2>/dev/null; docker run -d --rm --name superin-r4-mongo -p 27019:27017 mongo:7`
    2. `SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest …`
    3. Always finish with `docker stop superin-r4-mongo`.
  - Mass Robolectric "Unknown type of test metadata" means: delete that module's `build/test-results` and rerun once.
- **Gates per task:**
  - The task's tests.
  - `./gradlew ktlintFormat` and `uv run python tools/lint/check_composable_strings.py` for Kotlin.
  - `uv run ruff check && uv run ruff format --check` for Python.
- **Commits:**
  - Conventional message, ending with the line `Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>`.
  - Stage explicit paths and check `git diff --cached --stat`.
  - Local `master` only. Never push; the controller pushes.
- **Existing behaviour to keep (from today's tests):**
  - Per-app pending state.
  - Install / Open / Upgrade chosen by state.
  - A locked app's Upgrade goes through `StoreViewModel.install` → `premium_required` → `openBilling`.
  - An unbundled app says `store_needs_update` and offers no action.
  - Uninstall asks first.
  - Pull-to-refresh and retry.
  - The notification switch appears only for an app present in the prefs map.
  - The premium badge wraps onto its own line under a long name.

## Refinements to the spec (recorded in the spec by Task 7)

- **R4-1 The Recent activity strip on My apps stays in R5.** It needs §8.3's activity log, and the §11 R5 row already owns it.
- **R4-2 `apps.suggest` is built per request.** It closes over the user's installable app ids, computed in `chat()` from the raw `UserApp` set. The tool raises for any other id (`ok = false`, so no event).
  - The loop turns a successful `apps.suggest` call into the `app_suggestion` event in `_tool_finished`, by tool name. No new side channel through `dispatch`.
  - A lapsed-premium app the user still has installed counts as installed, so it is neither named as installed (today's rule) nor offered as installable.
- **R4-3 `StoreAppOut.notifications` (manifest flag, default false).** It tells the client which apps post pushes. That drives My apps' *Notifications off* status and the post-install `POST_NOTIFICATIONS` ask.
- **R4-4 `POST_NOTIFICATIONS` is asked in exactly two places:**
  - right after installing an app whose `notifications` is true;
  - when the user turns an app's notification switch on.
  It is never asked at launch, so the launch-time request in `MainActivity` goes. This applies the spec's "Reminders asks right after install" to every app that notifies, since Todo posts due pushes too.
- **R4-5 The install banner is a Shell `Snackbar`** (M3's banner-like transient):
  - Message: *Superin can now use Todo* on line one, *Try: "…"* (the app's first prompt) on line two.
  - Action: *Try it* → Chat with that prompt, honouring `sendNow`.
  - It is not shown while the Chat tab is current, because the chat suggestion card already says *Notes installed* and offers *Try again*.
- **R4-6 The App detail sheet is one `ModalBottomSheet(skipPartiallyExpanded = true)`.** M3 already caps a sheet's width on wide windows, which is the spec's "dialog-width on wide". The Store (card tap) and My apps (⋮ → *Details*) share it.
- **R4-7 "Not now" on a suggestion card hides that app's card for the rest of the conversation.** The hidden set lives in `ChatUiState` and clears on conversation switch or new chat. A suggestion for an app this build doesn't bundle shows no card at all (it would be the needs-update dead end).
- **R4-8 `StatusPill` tones:**
  - `Neutral` uses `surfaceContainerHigh` / `onSurfaceVariant`.
  - `Positive` uses `tertiaryFixed` / `onTertiaryFixed`, today's Premium badge colours.
  - `Attention` uses `errorContainer` / `onErrorContainer`.
  - *Active* = Positive, *Notifications off* = Neutral, *Premium ended* = Attention.
  - `PremiumPill` becomes a `StatusPill(Positive)` wrapper. It looks identical.

---

### Task 1: Backend — `apps.suggest`, `suggested_apps`, installable apps in the prompt, `StoreAppOut.notifications`; codegen; client event and history mapping

**Files:**
- Create: `server/agent/platform_tools.py`
- Modify: `server/agent/protocol.py`, `server/agent/models.py`, `server/agent/loop.py`, `server/agent/api.py`, `server/store.py`
- Regenerate: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/generated/{ChatEvent,MessageOut,StoreAppOut}.kt`
- Modify (plain Kotlin, no UI): `app/src/main/kotlin/com/superin/app/chat/ChatViewModel.kt`
- Test: `server/tests/test_agent_loop.py`, `server/tests/test_chat_api.py`, `server/tests/test_agent_protocol.py`, `server/tests/test_agent_models.py`, the store tests (`server/tests/test_store*.py`; find the file that tests `GET /v1/store/apps`), `app/src/test/kotlin/com/superin/app/chat/ChatViewModelTest.kt`

**Interfaces:**
- **Python:**
  - `SUGGEST_TOOL = "apps.suggest"`.
  - `def suggest_tool(installable: Collection[str]) -> ToolDef`.
  - `def first_sentence(text: str) -> str`.
  - `ChatEvent.app_id: str | None`, plus `ChatEvent.app_suggestion(app_id)`, with `"app_suggestion"` in `EventType`.
  - `Message.suggested_apps: list[str]` and `MessageOut.suggested_apps: list[str]`.
  - `run_turn(..., installable_apps: Mapping[str, Sequence[str]] = {}, ...)`, mapping app id to the first sentence of each of its tools.
  - `StoreAppOut.notifications: bool = False`.
- **Generated Kotlin:**
  - `ChatEvent.appId: String?`, `ChatEvent.Type.app_suggestion`.
  - `MessageOut.suggestedApps: List<String>?`.
  - `StoreAppOut.notifications: Boolean? = false`.
- **Kotlin:**
  - `ChatMessage.suggestedApps: List<String> = emptyList()`.
  - `ChatViewModel` appends on `app_suggestion`, without duplicates.
  - `MessageOut.toChatMessage()` maps `suggestedApps.orEmpty()`.

- [ ] **Step 1: Write the failing tests**

`server/tests/test_agent_loop.py`. Reuse `agent_db`, `_replies`, `_collect`, `CTX`, `capture_system_prompt` and `wire_name`:

```python
async def test_a_suggestion_becomes_an_event_and_is_kept_with_the_turn(agent_db):
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("apps.suggest"), {"app_id": "notes"})]),
        ModelResponse(parts=[TextPart("Notes can do that.")]),
    )
    events = await _collect(
        run_turn(CTX, ChatRequest(message="save this idea"), [suggest_tool({"notes"})], Settings(), NoopMemory(), model=model)
    )

    assert [e.app_id for e in events if e.type == "app_suggestion"] == ["notes"]
    assistant = await CTX.repo(Message).find(Message.role == "assistant").first_or_none()
    assert assistant.suggested_apps == ["notes"]


async def test_a_suggestion_for_an_app_that_is_not_installable_is_refused(agent_db):
    model = _replies(
        ModelResponse(parts=[ToolCallPart(wire_name("apps.suggest"), {"app_id": "todo"})]),
        ModelResponse(parts=[TextPart("ok")]),
    )
    events = await _collect(
        run_turn(CTX, ChatRequest(message="x"), [suggest_tool({"notes"})], Settings(), NoopMemory(), model=model)
    )

    assert not [e for e in events if e.type == "app_suggestion"]
    assert [(e.tool, e.ok) for e in events if e.type == "tool_finished"] == [("apps.suggest", False)]


async def test_the_prompt_lists_the_apps_the_user_can_install(agent_db):
    seen: dict = {}
    await _collect(
        run_turn(
            CTX, ChatRequest(message="x"), [], Settings(), NoopMemory(),
            installable_apps={"notes": ["Save a new note.", "Search the user's notes."]},
            model=capture_system_prompt(seen),
        )
    )
    assert "Apps the user can install" in seen["prompt"]
    assert "- notes: Save a new note. Search the user's notes." in seen["prompt"]
    assert seen["prompt"].isascii()


async def test_with_nothing_left_to_install_the_prompt_has_no_such_section(agent_db):
    seen: dict = {}
    await _collect(run_turn(CTX, ChatRequest(message="x"), [], Settings(), NoopMemory(), model=capture_system_prompt(seen)))
    assert "Apps the user can install" not in seen["prompt"]


def test_first_sentence_keeps_its_full_stop_and_drops_the_rest():
    assert first_sentence("Add a new task to the user's to-do list. Due dates are local.") == "Add a new task to the user's to-do list."
    assert first_sentence("No full stop here") == "No full stop here"
```

`server/tests/test_chat_api.py`. Adjust the tests the new tool and section contradict, keeping their intent:
- `test_only_installed_apps_tools_are_offered` asserts that **no plugin tool** is offered with nothing installed. Filter out `apps__suggest` before comparing, and add the assertion that `apps__suggest` IS offered while an uninstalled app exists.
- The "Minimal not in prompt" assertion now checks only the `Mini-apps installed:` line, the way the test at ~line 429 already partitions it. Minimal legitimately appears under *Apps the user can install*.
- Add `test_with_every_app_installed_nothing_is_suggested`: install every registry app for the user. Then `apps__suggest` is not among the offered tools, and the prompt has no *Apps the user can install*.

`server/tests/test_agent_protocol.py`: `to_message_out` carries `suggested_apps`.

`server/tests/test_agent_models.py`: extend the legacy-document test (`…reads_with_no_cards`) so a stored message also reads `suggested_apps == []`.

Store test: `GET /v1/store/apps` reports `notifications` from the manifest. Use a registry app whose `app.toml` sets `notifications = true` (Reminders or Todo; check `apps/*/app.toml`) and one that doesn't.

`ChatViewModelTest.kt`, with the file's scripted-stream fake:
- An `app_suggestion` event (`ChatEvent(type = ChatEvent.Type.app_suggestion, appId = "notes")`) adds `"notes"` to the reply's `suggestedApps`. A repeated one doesn't duplicate.
- A reopened conversation's `MessageOut(suggestedApps = listOf("notes"))` maps onto the message.

- [ ] **Step 2: Run them to see them fail**

Start the private Mongo, then run `SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest server -q -k "suggest or install or prompt or message_out or legacy or store"`.
Expected: FAIL, because the import, field and parameter are missing.

- [ ] **Step 3: Implement**

`server/agent/platform_tools.py`:

```python
"""Platform tools: offered by Superin itself, not by a plugin."""

from collections.abc import Collection

from server.sdk import AppContext, tool
from server.sdk.tools import ToolDef

SUGGEST_TOOL = "apps.suggest"


def first_sentence(text: str) -> str:
    head, dot, _ = text.partition(". ")
    return head + "." if dot else text


def suggest_tool(installable: Collection[str]) -> ToolDef:
    """`apps.suggest`, valid only for the apps this user could install right now.

    Built per request because validity is per user. The loop turns a successful call into
    an `app_suggestion` event (loop.py `_tool_finished`); installing stays the user's call.
    """

    @tool(
        SUGGEST_TOOL,
        "Offer the user an app from the Store that would let you do what they asked. "
        "Only for an app listed under 'Apps the user can install'; the user decides whether to install it.",
        read_only=True,
    )
    async def apps_suggest(ctx: AppContext, app_id: str) -> dict:
        if app_id not in installable:
            raise LookupError(f"not an installable app: {app_id}")
        return {"suggested": app_id}

    return apps_suggest.__tool__
```

Import `ToolDef` from wherever it is exported (`server/sdk/tools.py` defines it).

`protocol.py`:
- Add `"app_suggestion"` to `EventType`.
- Add `app_id: str | None = None` to `ChatEvent`, with a one-line comment: "set only on `app_suggestion`".
- Add:

```python
    @classmethod
    def app_suggestion(cls, app_id: str) -> "ChatEvent":
        return cls(type="app_suggestion", app_id=app_id)
```

- Add `suggested_apps: list[str] = Field(default_factory=list)` to `MessageOut`, and `suggested_apps=message.suggested_apps` to `to_message_out`.

`models.py`, on `Message` after `cards`:

```python
    # Apps the agent proposed installing in this turn (spec §2.7, §8.2): reopening a
    # conversation shows the suggestion card again.
    suggested_apps: list[str] = Field(default_factory=list)
```

`loop.py`:
- `run_turn` gains `installable_apps: Mapping[str, Sequence[str]] = {}`. Use a `MappingProxyType({})` or `None`-then-`{}` default; don't use a mutable default.
- After the "Mini-apps installed" part, add:

```python
    if installable_apps:
        lines = "\n".join(f"- {app_id}: {' '.join(sentences)}" for app_id, sentences in installable_apps.items())
        prompt_parts.append(
            "Apps the user can install (not installed yet). When the user asks for something one of "
            f"these does, call {SUGGEST_TOOL} with its id instead of saying you cannot:\n{lines}"
        )
```

- In the stream loop, beside `cards`, collect `suggested: list[str] = []`:

```python
                elif event.type == "app_suggestion" and event.app_id and event.app_id not in suggested:
                    suggested.append(event.app_id)
```

  Then pass `suggested_apps=suggested` to the assistant insert.
- In `_tool_finished`, after the card yield and before `tool_finished`:

```python
    app_id = args.get("app_id")
    if ok and name == SUGGEST_TOOL and isinstance(app_id, str):
        yield ChatEvent.app_suggestion(app_id)
```

`api.py` `chat()`:

```python
    registry = request.app.state.registry
    # The raw install set, not `apps`: a lapsed-premium app is installed, so it is never
    # offered for install (refinement R4-2).
    # ponytail: a second UserApp read beside entitled_apps'; fold them if chat latency matters.
    installed_ids = {row.app_id for row in await UserApp.find(UserApp.user_id == ctx.user_id).to_list()}
    installable = {
        app_id: [first_sentence(t.description) for t in loaded.tools]
        for app_id, loaded in registry.apps.items()
        if app_id not in installed_ids
    }
    tool_defs = [tool_def for loaded in apps for tool_def in loaded.tools]
    if installable:
        tool_defs.append(suggest_tool(installable.keys()))
```

Pass `tool_defs` and `installable_apps=installable` to `run_turn`.

`store.py`: add `notifications: bool = False` to `StoreAppOut`, with the comment "the app posts pushes (manifest); the client keys its notification status and permission ask on it". Fill it from `manifest.notifications` where the rows are built.

Codegen: run `export JAVA_HOME=…; uv run python tools/codegen/generate.py`, then `git status --porcelain`. Expect `ChatEvent.kt`, `MessageOut.kt` and `StoreAppOut.kt` changed under the SDK's `generated/`, and nothing else. Inspect anything else before staging.

`ChatViewModel.kt`:
- `ChatMessage` gains `val suggestedApps: List<String> = emptyList()`. Place it beside `cards`/`steps`, with a KDoc line: "apps the agent proposed installing in this turn (§2.7)".
- The exhaustive `when (event.type)` gains:

```kotlin
ChatEvent.Type.app_suggestion -> event.appId?.let { id ->
    updateReply { m -> if (id in m.suggestedApps) m else m.copy(suggestedApps = m.suggestedApps + id) }
}
```

  Mirror exactly how the `card` branch reaches the reply bubble. If it calls `ensureReplyBubble` first, do the same.
- `toChatMessage()` adds `suggestedApps = suggestedApps.orEmpty()`.

- [ ] **Step 4: Run the tests to see them pass**

`SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest -q` (the whole suite), then `./gradlew :app:testDebugUnitTest --tests "com.superin.app.chat.*"` and `./gradlew :app:assembleDebug`.
Expected: PASS.

- [ ] **Step 5: Lint and commit**

```bash
uv run ruff check && uv run ruff format --check
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_utc_millis.py
./gradlew ktlintFormat
docker stop superin-r4-mongo
git add server/agent/platform_tools.py server/agent/protocol.py server/agent/models.py server/agent/loop.py server/agent/api.py server/store.py server/tests platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/generated app/src/main/kotlin/com/superin/app/chat/ChatViewModel.kt app/src/test/kotlin/com/superin/app/chat/ChatViewModelTest.kt
git commit -m "feat(agent): Superin can suggest installing an app it would need, and the turn keeps the suggestion

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 2: SDK `StatusPill`, the shared `AppDetailSheet`, and the store action rule

**Files:**
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/Components.kt` (`StatusPill`, `StatusTone`)
- Modify: `app/src/main/kotlin/com/superin/app/store/PremiumPill.kt` (becomes a `StatusPill` wrapper)
- Create: `app/src/main/kotlin/com/superin/app/store/StoreAction.kt` (pure rule)
- Create: `app/src/main/kotlin/com/superin/app/store/AppDetailSheet.kt`
- Create: `app/src/main/kotlin/com/superin/app/store/UninstallConfirmDialog.kt` (moved out of `AppsScreen.kt`; `AppsScreen` calls it)
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ComponentsTest.kt`, `app/src/test/kotlin/com/superin/app/store/StoreActionTest.kt` (create), `app/src/test/kotlin/com/superin/app/store/AppDetailSheetTest.kt` (create)

**Interfaces:**

```kotlin
// SDK, com.superin.platform.sdk.ui
enum class StatusTone { Neutral, Positive, Attention }
@Composable fun StatusPill(text: String, tone: StatusTone, modifier: Modifier = Modifier)

// app, com.superin.app.store
internal enum class StoreAction { Install, Open, Upgrade }
/** null = nothing to offer (the app is not bundled in this build: it needs an update). */
internal fun storeAction(app: StoreAppOut, bundled: Boolean): StoreAction?

@Composable internal fun AppDetailSheet(
    app: StoreAppOut,
    entry: AppEntry,
    busy: Boolean,
    notificationsEnabled: Boolean?,          // null = this app has no switch
    onAction: (StoreAction) -> Unit,
    onPrompt: (text: String, sendNow: Boolean) -> Unit,
    onToggleNotifications: (Boolean) -> Unit,
    onUninstall: () -> Unit,
    onDismiss: () -> Unit,
)

@Composable internal fun UninstallConfirmDialog(appName: String, onConfirm: () -> Unit, onDismiss: () -> Unit)
```

The `storeAction` rule is exactly today's `StoreAppCard` `when`:
- not bundled → `null`;
- installed and `entitled == true` → `Open`;
- installed → `Upgrade`;
- otherwise → `Install`.

Strings (en / vi):

| id | en | vi |
|---|---|---|
| `store_detail_abilities` | With this app, Superin can… | Với app này, Superin có thể… |
| `store_detail_prompts` | Try saying… | Thử nói… |
| `store_detail_data` | What it uses | App này dùng gì |
| `store_prompt_quoted` | “%1$s” (`values/` only, `translatable="false"`) | — |

- [ ] **Step 1: Write the failing tests**

`StoreActionTest.kt` (plain JUnit):

```kotlin
class StoreActionTest {
    private fun app(installed: Boolean, entitled: Boolean, premium: Boolean = false) =
        StoreAppOut(id = "todo", name = "Todo", icon = "✅", premium = premium, installed = installed, entitled = entitled)

    @Test fun `an app this build does not bundle offers nothing`() = assertNull(storeAction(app(false, false), bundled = false))
    @Test fun `an uninstalled app offers install`() = assertEquals(StoreAction.Install, storeAction(app(false, false), true))
    @Test fun `an installed entitled app offers open`() = assertEquals(StoreAction.Open, storeAction(app(true, true), true))
    @Test fun `an installed app whose premium lapsed offers upgrade`() =
        assertEquals(StoreAction.Upgrade, storeAction(app(true, false, premium = true), true))
}
```

`ComponentsTest.kt`: a `StatusPill("Active", StatusTone.Positive)` shows its text.

`AppDetailSheetTest.kt` (Robolectric, `createComposeRule()`, `SuperinTheme`, with `TestAppEntry` or a small `AppEntry` fake carrying two abilities, two prompts and one data-use line from the shell's own string resources):
- The sheet shows the app name, every ability, every prompt (quoted with `store_prompt_quoted`) and the data-use line.
- Tapping a prompt calls `onPrompt(text, sendNow)` with that prompt's text and flag.
- The primary button reads `action_install` for an uninstalled app and `action_open` for an installed entitled one. Tapping it calls `onAction` with that action.
- With `busy = true` the primary button shows a progress indicator and no label, and taps do nothing.
- For an installed app the notification row shows only when `notificationsEnabled != null`. Toggling it calls `onToggleNotifications(!current)`.
- *Remove* asks first: the confirm dialog appears and `onUninstall` is not yet called. Confirming calls it once.
- For an uninstalled app there is neither a notification row nor *Remove*.

- [ ] **Step 2: Run them to see them fail**

`./gradlew :platform-sdk:testDebugUnitTest :app:testDebugUnitTest --tests "*StoreActionTest*" --tests "*AppDetailSheetTest*" --tests "*ComponentsTest*"`
Expected: compile FAIL.

- [ ] **Step 3: Implement (`kta-compose-developer`)**

1. **`StatusPill`.** Use `labelSmall` on `PillShape`, padding `Spacing.sm` horizontal and `Spacing.xs` vertical, with tone colours per refinement R4-8 from `MaterialTheme.colorScheme`. Add a KDoc naming the three uses. Add a preview row of the three tones, light and dark.
2. **`PremiumPill`.** Change it to `StatusPill(stringResource(R.string.store_badge_premium), StatusTone.Positive, modifier)`. The look must be unchanged.
3. **`StoreAction.kt`.** The enum and `storeAction` as above, with a KDoc saying it is the one rule the Store card, the detail sheet and the chat suggestion card share.
4. **`UninstallConfirmDialog`.** Move the `AlertDialog` out of `AppsScreen.kt`'s `InstalledAppCard` unchanged: title `apps_uninstall_title` with the name, body `apps_uninstall_body`, confirm `action_uninstall` in `error` colour, dismiss `action_cancel`. `AppsScreen` calls it. `AppsScreenTest` must stay green.
5. **`AppDetailSheet`.** Use `ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true))`. Inside goes a `Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.base))` holding:
   - **Hero.** `AppTile(appIconOf(app.id, mapOf(app.id to entry), app.icon), entry.accent, 72.dp)`. Beside it a column with the name in `titleLarge` and `PremiumPill()` in a `FlowRow` when `app.premium`, then `stringResource(entry.descriptionRes)` in `bodyMedium`/`onSurfaceVariant`.
   - **Primary action.** A full-width 48 dp `Button` for `storeAction(app, true)`:
     - label `action_install` / `action_open` / `action_upgrade`;
     - `Open` uses `FilledTonalButton`, as the Store card does today;
     - when `busy`, it shows a `CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)` in place of the label and is disabled.
   - **Abilities.** `SectionHeader(stringResource(R.string.store_detail_abilities))`, then for each ability a `Row` holding `Icon(painterResource(SdkR.drawable.superin_ic_check_circle), null, Modifier.size(20.dp), tint = onSurfaceVariant)` and the text in `bodyMedium`.
   - **Prompts.** `SectionHeader(stringResource(R.string.store_detail_prompts))`, then a `FlowRow` of `SuggestionChip(onClick = { onPrompt(text, prompt.sendNow) }, label = { Text(stringResource(R.string.store_prompt_quoted, text)) })`, one per `entry.prompts`.
   - **Data use.** `SectionHeader(stringResource(R.string.store_detail_data))`, then each `dataUse` line in `bodyMedium`/`onSurfaceVariant`.
   - **When `app.installed`:**
     - If `notificationsEnabled != null`, a row that is `Modifier.toggleable(value, role = Role.Switch)`, at least 48 dp tall, holding `apps_proactive_notifications` and a `Switch(checked, onCheckedChange = null)`.
     - A `TextButton` labelled `action_uninstall` in `error` colour that opens `UninstallConfirmDialog`; confirming calls `onUninstall()`.
   - A bottom spacer of `Spacing.xl` plus the navigation-bar inset.
6. **Strings and previews.** Add the strings in both locales. Add previews from literals: uninstalled premium, installed with the switch, and busy, each in light and dark.

- [ ] **Step 4: Run the tests to see them pass**

`./gradlew :platform-sdk:testDebugUnitTest :app:testDebugUnitTest`
Expected: PASS, including today's `AppsScreenTest` and `StoreScreenTest`.

- [ ] **Step 5: Format and commit**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_composable_strings.py
git add platform/android/sdk/src app/src/main/kotlin/com/superin/app/store app/src/main/res app/src/test/kotlin/com/superin/app/store
git commit -m "feat(store): an app detail sheet that says what Superin gains, on a shared store action rule and status pill

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 3: The Store tab rebuilt, and the chat prompt hook

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/store/StoreScreen.kt`
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatViewModel.kt` (`requestPrompt`, `prefill`, `consumePrefill`)
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatScreen.kt` (consume `prefill`)
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt` (wire `StoreRoute`'s new parameters)
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/store/StoreScreenTest.kt`, `app/src/test/kotlin/com/superin/app/chat/ChatViewModelTest.kt`, `app/src/test/kotlin/com/superin/app/chat/ChatScreenTest.kt`

**Interfaces:**
- **Consumes** from Task 2: `StoreAction`, `storeAction`, `AppDetailSheet`, `PremiumPill`, and SDK `AppTile`.
- **Produces:**

```kotlin
// ChatViewModel
fun requestPrompt(text: String, sendNow: Boolean)   // sendNow → send(text) unless a turn is streaming; else ChatUiState.prefill = text
fun consumePrefill()
// ChatUiState: val prefill: String? = null

// StoreRoute gains:
fun StoreRoute(
    vm: StoreViewModel,
    notifications: NotificationsViewModel,
    bundled: Map<String, AppEntry>,
    onOpenApp: (appId: String) -> Unit,
    onPrompt: (text: String, sendNow: Boolean) -> Unit,
)
```

Strings:

| id | en | vi |
|---|---|---|
| `store_title` (exists, change text) | Store | Cửa hàng |
| `store_subtitle` | Each app gives Superin a new ability | Mỗi app cho Superin thêm một khả năng |

Delete `store_intro_title` and `store_intro_body` in both locales.

- [ ] **Step 1: Write the failing tests**

`ChatViewModelTest.kt`:
- `requestPrompt("Plan my day", sendNow = false)` sets `state.prefill` and sends nothing. `consumePrefill()` clears it.
- `requestPrompt("Plan my day", sendNow = true)` sends one turn with that text.

`ChatScreenTest.kt`: rendering `ChatScreen` with `state.prefill = "Plan my day"` and an empty draft puts that text in the composer (`hasSetTextAction() and hasText("Plan my day")`) and calls `onPrefillConsumed` once. With text already typed, the typed text stays.

`StoreScreenTest.kt`:
- **Rewrite** the expectations that change:
  - The header shows `store_title` and `store_subtitle`. There is no intro row.
  - Each card shows the app's first two prompts, quoted with `store_prompt_quoted`.
  - Tapping a card's body opens the detail sheet (`store_detail_abilities` becomes displayed). Tapping the card's Install button installs without opening the sheet.
  - An unbundled card is not clickable and shows `store_needs_update`.
  - A pending install shows a progress indicator on that card's button, and that card only.
- **Keep** the tests that still describe the screen, adjusting only how they find nodes: per-item pending, Open/Install/Upgrade by state, the paywall on Upgrade, refresh/retry, and the premium badge wrapping.

- [ ] **Step 2: Run them to see them fail**

`./gradlew :app:testDebugUnitTest --tests "com.superin.app.store.StoreScreenTest" --tests "com.superin.app.chat.*"`
Expected: FAIL.

- [ ] **Step 3: Implement (`kta-compose-developer`)**

1. **`ChatViewModel` / `ChatScreen`.**
   - `requestPrompt` and `consumePrefill` as in the interface. `ChatUiState.prefill: String? = null`, with KDoc: "a prompt another tab handed over, filled into an empty composer once (spec §4.1 *Try saying…*)".
   - `ChatScreen` gains `onPrefillConsumed: () -> Unit` beside `onComposerFocused`. It adds:

     ```kotlin
     LaunchedEffect(state.prefill) { state.prefill?.let { fillDraft(it); onPrefillConsumed() } }
     ```

     This reuses the existing `fillDraft`, so text the user already typed is never discarded. `ChatRoute` wires `onPrefillConsumed = vm::consumePrefill`.
2. **`StoreScreen`.**
   - Replace the `TopAppBar` and intro `Row` with a header `Column`, padded `Spacing.base`: `store_title` in `headlineSmall`, then `store_subtitle` in `bodyMedium`/`onSurfaceVariant`.
   - Keep the filter chips, `PullToRefreshBox`, `ScreenContent` and the inline error.
3. **The card.** It is an `OutlinedCard` with `surfaceContainerLowest` and a 1 dp `outlineVariant` border on `shapes.large`.
   - Clickable (`onClick = { onOpenDetails(app.id) }`) only when the app is bundled.
   - **Row:** `AppTile(icon, accent, 52.dp)`, then a column with:
     - name (`titleMedium`) and `PremiumPill` in a `FlowRow`, keeping today's wrap behaviour;
     - tagline (`bodyMedium`/`onSurfaceVariant`), or `store_needs_update` when unbundled;
     - the first two `entry.prompts`, each `stringResource(R.string.store_prompt_quoted, stringResource(it.textRes))` in `bodyMedium`, `onSurfaceVariant`, `FontStyle.Italic`, `maxLines = 1`, Ellipsis.
   - **Footer:** a `Row(Modifier.fillMaxWidth(), Arrangement.End)` with the action button for `storeAction(app, bundled)`. `Open` → `FilledTonalButton`; `Install`/`Upgrade` → `Button`; `PillShape`, 48 dp. When `busy`, it shows the 20 dp progress indicator in place of the label and is disabled.
   - Delete the hand-rolled 52 dp tile `Box`.
4. **Sheet state.** `StoreRoute` holds `var detailsFor by rememberSaveable { mutableStateOf<String?>(null) }`. When it names an app present in `state.apps` and `bundled`, show `AppDetailSheet` for it. Its inputs:
   - `busy = id in pending`;
   - `notificationsEnabled = prefs[id]`;
   - `onAction`: `Open → onOpenApp(id)`; `Install`/`Upgrade` → `vm.install(id)`;
   - `onPrompt`: dismiss, then `onPrompt(text, sendNow)`;
   - `onToggleNotifications = { notifications.setEnabled(id, it) }`;
   - `onUninstall = { vm.uninstall(id); detailsFor = null }`;
   - `onDismiss = { detailsFor = null }`.

   Collect `notifications.prefs` and `LaunchedEffect(Unit) { notifications.refreshIfUnloaded() }`, as `AppsRoute` does.
5. **`MainActivity`.** Pass `notifications = notificationsViewModel` and:

   ```kotlin
   onPrompt = { text, sendNow -> navController.openTab("chat"); chatViewModel.requestPrompt(text, sendNow) }
   ```

   `openTab` is the private extension already there.
6. **Strings and previews.** Update strings in both locales, and delete the unused ones. Add previews: catalogue with a pending install, an unbundled app, light and dark.

- [ ] **Step 4: Run the tests to see them pass**

`./gradlew :app:testDebugUnitTest`
Expected: PASS.

- [ ] **Step 5: Format and commit**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_composable_strings.py
git add app/src/main/kotlin/com/superin/app app/src/main/res app/src/test/kotlin/com/superin/app
git commit -m "feat(store): the Store sells what each app lets Superin do, with a detail sheet and prompts that go straight to chat

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 4: My apps — a one-tap grid with honest status

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/store/AppsScreen.kt`
- Create: `app/src/main/kotlin/com/superin/app/store/AppStatus.kt` (pure rule)
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt` (wire `AppsRoute.onPrompt`)
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/store/AppStatusTest.kt` (create), `app/src/test/kotlin/com/superin/app/store/AppsScreenTest.kt`

**Interfaces:**

```kotlin
internal enum class AppStatus { Active, NotificationsOff, PremiumEnded }
/**
 * @param notificationsEnabled this app's server pref, null when unknown or absent.
 * @param osNotificationsAllowed the OS-level switch for Superin.
 */
internal fun appStatus(app: StoreAppOut, notificationsEnabled: Boolean?, osNotificationsAllowed: Boolean): AppStatus
// PremiumEnded if installed && entitled != true; else NotificationsOff if app.notifications == true &&
// (notificationsEnabled == false || !osNotificationsAllowed); else Active.

// AppsRoute gains onPrompt: (text: String, sendNow: Boolean) -> Unit
```

Strings:

| id | en | vi |
|---|---|---|
| `apps_count` (plurals) | one: %d app · other: %d apps | other: %d app |
| `apps_status_active` | Active | Đang dùng |
| `apps_status_notifications_off` | Notifications off | Thông báo đang tắt |
| `apps_status_premium_ended` | Premium ended | Premium đã hết hạn |
| `apps_action_details` | Details | Chi tiết |
| `apps_empty_title` | No apps yet | Chưa có app nào |
| `apps_empty_body` | Each app you install gives Superin a new ability | Mỗi app bạn cài cho Superin thêm một khả năng |

Delete the strings the rewrite leaves unused in both locales: `apps_section_active`, `apps_action_open`, `apps_empty`.

- [ ] **Step 1: Write the failing tests**

`AppStatusTest.kt`. Plain JUnit, one test per row:
- installed + entitled + notifies + pref on + OS on → `Active`;
- pref `false` → `NotificationsOff`;
- OS off → `NotificationsOff`;
- pref `null` + OS on → `Active`;
- an app that doesn't notify with OS off → `Active`;
- installed + `entitled = false` → `PremiumEnded`, which wins over notifications.

`AppsScreenTest.kt`. Rewrite against the grid, keeping every intent of today's file:
- **Header:** `apps_title` and the `apps_count` plural for two apps.
- **Status:** each card shows its status pill text. A lapsed premium app shows `apps_status_premium_ended`.
- **Tap:**
  - tapping a bundled, entitled card calls `onOpenApp(id)`;
  - tapping a lapsed card goes to the paywall: it calls `onUpgrade(id)`, never `onOpenApp`;
  - an unbundled card is not clickable and shows `store_needs_update`.
- **⋮ menu:**
  - *Details* opens the detail sheet (`store_detail_abilities` displayed).
  - *Remove* asks first. Confirming uninstalls the right app once; cancelling uninstalls nothing. Keep `deleteCount`.
  - The notification switch shows only for an app in the prefs map, and a tap sends the flipped value.
- **Empty:** `apps_empty_title` plus *Browse the Store*, which calls `onBrowseStore`. The list is scrollable (pull-to-refresh still works).
- **Refresh and retry:** keep today's cases.

- [ ] **Step 2: Run them to see them fail**

`./gradlew :app:testDebugUnitTest --tests "com.superin.app.store.AppStatusTest" --tests "com.superin.app.store.AppsScreenTest"`
Expected: FAIL.

- [ ] **Step 3: Implement (`kta-compose-developer`)**

1. **`AppStatus.kt`.** The enum and `appStatus` as specified, with a KDoc pointing at spec §4.2.
2. **`AppsRoute`.**
   - Read the OS switch:

     ```kotlin
     var osAllowed by remember { mutableStateOf(true) }
     LifecycleResumeEffect(Unit) { osAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled(); onPauseOrDispose {} }
     ```

     Re-reading on resume catches a change the user made in Settings.
   - Hold `detailsFor` and show `AppDetailSheet` exactly as `StoreRoute` does (Task 3).
   - The new `onPrompt` is wired by `MainActivity` the same way as the Store's.
3. **`AppsScreen`.**
   - **Header:** `apps_title` in `headlineSmall`, then `pluralStringResource(R.plurals.apps_count, n, n)` in `bodyMedium`/`onSurfaceVariant`.
   - **Grid:** `LazyVerticalGrid(GridCells.Adaptive(minSize = 160.dp), contentPadding = PaddingValues(Spacing.base), horizontalArrangement = spacedBy(Spacing.md), verticalArrangement = spacedBy(Spacing.md))` inside the `PullToRefreshBox`. 160 dp gives two columns on phones and three or more on wide windows. The header goes in as a full-span item (`GridItemSpan(maxLineSpan)`).
   - **Card:** an `OutlinedCard`, `surfaceContainerLowest`, 1 dp `outlineVariant`, `shapes.large`.
     - **Whole-card click:**
       - entitled and bundled → `onOpenApp(id)`;
       - locked → `onUpgrade(id)`;
       - unbundled → not clickable.
     - **Content:**
       - a `Row` of `AppTile(icon, accent, 48.dp)` and, pushed to the end, the ⋮ `IconButton` (`superin_ic_more_vert`, content description `cd_app_options` with the name);
       - the name in `titleMedium`, at most 2 lines, Ellipsis;
       - `StatusPill` for `appStatus(...)` (Active → Positive, NotificationsOff → Neutral, PremiumEnded → Attention), or `store_needs_update` text when unbundled.
     - **The ⋮ `DropdownMenu`:**
       - *Details* (`apps_action_details`) → `onDetails(id)`;
       - the existing notification switch item when `prefs[id] != null`;
       - *Remove* (`action_uninstall`) → `UninstallConfirmDialog`.
     - Delete the hand-rolled tile `Box`, the inline Premium `Text` badge, the section-header `Row` and the full-width Open/Upgrade buttons.
   - **Empty:** inside the `PullToRefreshBox`, a scrollable `Column` holding `IllustratedState(pose = MascotPose.Present, title = stringResource(R.string.apps_empty_title), body = stringResource(R.string.apps_empty_body), action = { Button(onClick = onBrowseStore) { Text(stringResource(R.string.apps_action_browse_store)) } })`.
4. **Strings and previews.** Update strings in both locales. Add previews: three apps covering each status, empty, light and dark.

- [ ] **Step 4: Run the tests to see them pass**

`./gradlew :app:testDebugUnitTest`
Expected: PASS.

- [ ] **Step 5: Format and commit**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_composable_strings.py
git add app/src/main/kotlin/com/superin/app app/src/main/res app/src/test/kotlin/com/superin/app/store
git commit -m "feat(apps): My apps is a one-tap grid whose cards say whether each app is active, muted or locked

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 5: The install moment, and notification permission at the right time

**Files:**
- Create: `app/src/main/kotlin/com/superin/app/store/InstallMoment.kt` (`PoppingAppTile`)
- Modify: `app/src/main/kotlin/com/superin/app/store/StoreViewModel.kt` (`installed: SharedFlow<String>`)
- Modify: `app/src/main/kotlin/com/superin/app/store/StoreScreen.kt`, `AppDetailSheet.kt` (pop the tile)
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt`:
  - snackbar banner;
  - permission ask after install and on switch-on;
  - remove the launch-time ask.
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/store/StoreViewModelTest.kt`, `app/src/test/kotlin/com/superin/app/store/InstallMomentTest.kt` (create), `app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt`

**Interfaces:**

```kotlin
// StoreViewModel
val installed: SharedFlow<String>     // the app id, once per successful install (never for uninstall or a refused upgrade)

@Composable internal fun PoppingAppTile(icon: AppIcon, accent: AppAccent, size: Dp, popKey: Any?, modifier: Modifier = Modifier)
// popKey changes to non-null → scale 0.85 → 1.06 → 1 plus a three-sparkle burst; with animators off, a plain AppTile.
```

Strings:

| id | en | vi |
|---|---|---|
| `store_installed_banner` | Superin can now use %1$s\nTry: “%2$s” | Superin giờ đã dùng được %1$s\nThử: “%2$s” |
| `store_installed_try` | Try it | Thử ngay |

- [ ] **Step 1: Write the failing tests**

`StoreViewModelTest.kt`:
- `install` succeeding emits its id once on `installed`.
- A `premium_required` refusal emits nothing on `installed`; it emits on `openBilling`, as today.
- `uninstall` emits nothing.

`InstallMomentTest.kt`: with `popKey = null` the tile renders like `AppTile`. Then with animators disabled, so `ValueAnimator.areAnimatorsEnabled()` is false under Robolectric's `ShadowValueAnimator.setDurationScale(0f)`, a `popKey` change leaves no sparkle nodes. The sparkles are decorative with `contentDescription = null`, so assert by the tile's unchanged bounds and the absence of extra `Icon` nodes, using a test tag only if there is no other way. If disabling animators under Robolectric proves impossible, test the pure `shouldPlay(animatorsEnabled, popKey)` helper instead.

`ShellNavigationTest.kt`:
- Installing an app from the Store tab shows the snackbar with `store_installed_banner` (that app's name and its first prompt).
- Tapping *Try it* switches to the Chat tab with that prompt in the composer.
- Use the file's existing fakes for the Store API, and make install return 204.

- [ ] **Step 2: Run them to see them fail**

`./gradlew :app:testDebugUnitTest --tests "*StoreViewModelTest*" --tests "*InstallMomentTest*" --tests "*ShellNavigationTest*"`
Expected: FAIL.

- [ ] **Step 3: Implement (`kta-compose-developer`)**

1. **`StoreViewModel`.** Add `private val _installed = MutableSharedFlow<String>(extraBufferCapacity = 1)` and expose `installed`. In `mutate`'s success path, emit when `installed == true`, after `withInstalled`. Put the emit beside the existing `openBilling` emission so both events read alike.
2. **`PoppingAppTile`.** The tile is an `AppTile` with `Modifier.graphicsLayer { scaleX = s; scaleY = s }` from an `Animatable(1f)`.

   ```kotlin
   LaunchedEffect(popKey) {
       if (popKey == null || !ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
       scale.snapTo(0.85f)
       scale.animateTo(1.06f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
       scale.animateTo(1f, spring(stiffness = Spring.StiffnessMedium))
   }
   ```

   If the BOM's Material 3 exposes `MaterialTheme.motionScheme`, use its spatial spring in place of the hand-picked `spring(...)` (spec §9).

   The burst is three `Icon(painterResource(SdkR.drawable.superin_ic_auto_awesome), null, tint = accent.colors().onContainer)` at size × 0.3, placed at -90°, 30° and 150° around the tile centre. Driven by a second `Animatable(0f)` running `0 → 1` with `tween(500)`, each sparkle's offset moves `0 → size × 0.6` outward and its alpha goes `1 → 0`. They are drawn in a `Box` that doesn't change layout size, with `Modifier.wrapContentSize(unbounded = true)`. The burst runs only while the animation runs, and nothing is drawn at rest.
3. **Pop sites.**
   - `StoreRoute` collects `vm.installed` into `var popping by remember { mutableStateOf<String?>(null) }`, set on each emission.
   - The Store card for `popping` uses `PoppingAppTile(…, popKey = popping)` in place of `AppTile`, and so does the detail sheet hero when it shows that app.
   - Keep `popping` until the next install. A recomposition with the same key does not replay.
4. **Shell (`MainActivity.kt`).**
   - Give the Shell `Scaffold` a `snackbarHost = { SnackbarHost(snackbarHostState) }` if it lacks one.
   - Then:

     ```kotlin
     LaunchedEffect(Unit) {
         storeViewModel.installed.collect { id ->
             val app = storeViewModel.state.value.apps.firstOrNull { it.id == id } ?: return@collect
             if (app.notifications == true) askNotificationPermission()
             val entry = bundled[id] ?: return@collect
             if (currentTabIsChat()) return@collect          // the chat card already says it (refinement R4-5)
             val prompt = entry.prompts.firstOrNull() ?: return@collect
             val promptText = context.getString(prompt.textRes)
             val result = snackbarHostState.showSnackbar(
                 message = context.getString(R.string.store_installed_banner, app.name, promptText),
                 actionLabel = context.getString(R.string.store_installed_try),
                 duration = SnackbarDuration.Long,
             )
             if (result == SnackbarResult.ActionPerformed) {
                 navController.openTab("chat"); chatViewModel.requestPrompt(promptText, prompt.sendNow)
             }
         }
     }
     ```

   - `currentTabIsChat()` reads the current back-stack destination route the way the bar's selection already does.
   - `askNotificationPermission()` uses `rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}`. It launches only on API 33+ when `POST_NOTIFICATIONS` isn't granted.
   - Wrap `notifications::setEnabled` for both `AppsRoute` and `StoreRoute` so turning a switch **on** first calls `askNotificationPermission()` (refinement R4-4).
   - Delete `requestNotificationPermissionIfNeeded()`, its `onCreate` call and the Activity's launcher. Keep the manifest permission.
5. **Strings.** Add both locales.

- [ ] **Step 4: Run the tests to see them pass**

`./gradlew :app:testDebugUnitTest`
Expected: PASS.

- [ ] **Step 5: Format and commit**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_composable_strings.py
git add app/src/main/kotlin/com/superin/app app/src/main/res app/src/test/kotlin/com/superin/app
git commit -m "feat(store): installing an app pops its tile and offers to try it, and notification permission is asked when it matters

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 6: The app suggestion card in chat

**Files:**
- Create: `app/src/main/kotlin/com/superin/app/chat/ChatSuggestionCard.kt`
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatBubble.kt` (render suggestions after cards)
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatScreen.kt` (thread install, dismiss and try-again)
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatViewModel.kt` (`dismissedSuggestions`, `dismissSuggestion`)
- Modify: `app/src/main/res/values/strings.xml`, `values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/chat/ChatSuggestionCardTest.kt` (create), `ChatViewModelTest.kt`, `ChatScreenTest.kt`

**Interfaces:**
- **Consumes:**
  - `ChatMessage.suggestedApps` (Task 1);
  - `storeAction`/`StoreAction` (Task 2);
  - SDK `ActionCard`;
  - `ChatRoute`'s existing `pendingInstalls`, `onInstall` and `apps`.
- **Produces:**

```kotlin
// ChatUiState: val dismissedSuggestions: Set<String> = emptySet()   (cleared by loadConversation / newConversation)
fun dismissSuggestion(appId: String)

@Composable internal fun AppSuggestionCard(
    app: StoreAppOut,
    entry: AppEntry,
    installing: Boolean,
    onInstall: () -> Unit,
    onNotNow: () -> Unit,
    onTryAgain: (() -> Unit)?,    // null when there is no earlier user message to re-send
)
```

Strings:

| id | en | vi |
|---|---|---|
| `chat_suggest_question` | Install %1$s to do this? | Cài %1$s để làm việc này? |
| `chat_suggest_installed` | %1$s installed | Đã cài %1$s |
| `chat_suggest_not_now` | Not now | Để sau |
| `chat_suggest_try_again` | Try again | Thử lại |

- [ ] **Step 1: Write the failing tests**

`ChatSuggestionCardTest.kt` (Robolectric):
- Not installed: it shows the `chat_suggest_question` text with the name, plus the tagline. *Install* (`action_install`) calls `onInstall`, and *Not now* calls `onNotNow`.
- A premium app shows the Premium pill.
- `installing = true`: the install button shows a progress indicator and ignores taps.
- Installed and entitled: it shows `chat_suggest_installed`, with no Install and no Not now. *Try again* calls `onTryAgain`, and with `onTryAgain = null` there is no *Try again*.

`ChatViewModelTest.kt`: `dismissSuggestion("notes")` adds the id. `loadConversation` and `newConversation` clear the set.

`ChatScreenTest.kt`:
- A turn with `suggestedApps = listOf("notes")`, where `notes` is bundled and in `apps` uninstalled, shows the card.
- *Not now* hides it, through `dismissedSuggestions`.
- A suggestion for an app not in `bundled` shows no card.
- When `notes` turns installed and entitled in `apps`, *Try again* re-sends the user message before that turn: assert `onSend` receives that text.

- [ ] **Step 2: Run them to see them fail**

`./gradlew :app:testDebugUnitTest --tests "com.superin.app.chat.*"`
Expected: FAIL.

- [ ] **Step 3: Implement (`kta-compose-developer`)**

1. **`AppSuggestionCard`** on `ActionCard`, with:
   - `icon = appIconOf(app.id, mapOf(app.id to entry), app.icon)`, `accent = entry.accent`, `appName = app.name`, `event = null`;
   - `onClick = null`, since the actions are explicit.

   Let `ready = storeAction(app, true) == StoreAction.Open`.
   - **Content when not `ready`:** a `FlowRow` with `chat_suggest_question` (`titleMedium`) and `PremiumPill()` when `app.premium && app.entitled != true`. Then the tagline `stringResource(entry.descriptionRes)` in `bodyMedium`/`onSurfaceVariant`.
   - **Content when `ready`:** `chat_suggest_installed` (`titleMedium`).
   - **Actions when not `ready`:** `TextButton(onNotNow) { chat_suggest_not_now }`, then `Button(onInstall, enabled = !installing)`. That button shows the 20 dp progress indicator when `installing`, else `action_install`.
   - **Actions when `ready`:** `FilledTonalButton(onTryAgain)` labelled `chat_suggest_try_again` when `onTryAgain != null`; otherwise no actions.

   A premium app's Install goes through the existing `onInstall` → `premium_required` → paywall path, so no special case.
2. **`ChatBubble.AgentTurn`.** After the cards, for each `id in message.suggestedApps` render `AppSuggestionCard`, but only if:
   - `id !in dismissed`;
   - `bundled[id]` exists;
   - `apps.firstOrNull { it.id == id }` exists.

   It gets `installing = id in pendingInstalls`, `onInstall = { onInstall(id) }`, `onNotNow = { onDismissSuggestion(id) }` and `onTryAgain = retry`. Thread `dismissed: Set<String>`, `pendingInstalls`, `onInstall`, `onDismissSuggestion` and `retry: (() -> Unit)?` through `ChatBubble` from `ChatScreen`. `ChatScreen` already receives `pendingInstalls` and `onInstall`.
3. **`retry`.** In `ChatScreen`'s list, for an agent message at index `i`, take `visible.subList(0, i).lastOrNull { it.fromUser }?.text`. If that is non-null, `retry = { sendPrompt(text, state.streaming, onSend) }`.
4. **`ChatViewModel`.** Add `dismissSuggestion`, and clear the set wherever `loadConversation`/`newConversation` reset the transcript. `ChatRoute` wires `onDismissSuggestion = vm::dismissSuggestion`.
5. **Strings and previews.** Add both locales. Add previews: not installed (premium), installing, installed, light and dark.

- [ ] **Step 4: Run the tests to see them pass**

`./gradlew :app:testDebugUnitTest`
Expected: PASS.

- [ ] **Step 5: Format and commit**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_composable_strings.py
git add app/src/main/kotlin/com/superin/app/chat app/src/main/res app/src/test/kotlin/com/superin/app/chat
git commit -m "feat(chat): when an app would let Superin help, the turn offers to install it and try again

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 7: Spec bookkeeping and the full gates

**Files:**
- Modify: `docs/superpowers/specs/2026-10-03-agent-superapp-redesign-design.md`

- [ ] **Step 1: Record the refinements**

- **§4.1:** after the install-moment paragraph, add *R4 refinements:* the banner is a Shell snackbar (not on the Chat tab), and the permission ask covers every app whose manifest says it notifies, at install and on switch-on.
- **§4.2:** add a note that the Recent activity strip lands in R5.
- **§8.4:** add the per-request tool, the raw-install rule and the `StoreAppOut.notifications` flag.
- **§9:** add the `StatusPill` tones.

Write each item as a short *R4 refinements:* line, the way R3's are in §3.

- [ ] **Step 2: Run every gate**

```bash
uv run ruff check && uv run ruff format --check
docker rm -f superin-r4-mongo 2>/dev/null; docker run -d --rm --name superin-r4-mongo -p 27019:27017 mongo:7
SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest -q
docker stop superin-r4-mongo
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
uv run python tools/lint/check_utc_millis.py
uv run python tools/codegen/generate.py && git status --porcelain   # expect no change
export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"
./gradlew :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest --continue
```

- [ ] **Step 3: Commit**

```bash
git add docs/superpowers/specs/2026-10-03-agent-superapp-redesign-design.md
git commit -m "docs(design): R4 refinements — install banner and permission timing, per-request apps.suggest, status pill tones

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```
