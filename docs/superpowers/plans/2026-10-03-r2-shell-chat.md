# R2 Shell + Chat Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give Superin a modern, chatbot-style shell and Chat tab:
- a restyled bar and rail;
- plugin screens with *Ask Superin*;
- a live agent status line;
- bubble-less agent turns labelled in the user's language;
- a pill composer with an apps sheet;
- an empty chat that greets the user and sells their apps;
- a dated history sheet that can delete;
- a quota card that keeps apps one tap away.

**Architecture:**
- **Presentation logic** is pure Kotlin functions with plain JUnit tests (Task 3): status line, step labels, suggestions, history buckets. The Compose code only renders their answers.
- **New SDK components** (`IllustratedState`, `SectionHeader`, `SuggestionCard`) are built in `:platform-sdk` the first time a screen needs them (Task 1).
- **Conversation delete** is moved forward from R5 so the history sheet's delete control can act (Task 2).
- **Screen tasks** (4–8) each rewrite one area of `ChatScreen`/`Shell` and migrate the tests for that area.

**Tech Stack:**
- Kotlin 2.4.10 and Jetpack Compose (BOM 2026.08.00, Material 3); Navigation Compose 2.10.
- Robolectric Compose tests.
- FastAPI + Beanie (one endpoint), pytest.

**Spec:** `docs/superpowers/specs/2026-10-03-agent-superapp-redesign-design.md`:
- §1 Information architecture;
- §2.1–2.6 Chat tab;
- §8.5 conversation delete;
- §9 design system;
- §11 R2;
- §12 testing.

**Refinements to the spec.** Ponytail rulings, recorded in the spec in Task 9:
- **§8.5 `DELETE /v1/conversations/{id}` moves from R5 to R2.**
  - R2 ships the history sheet's delete UI, and a delete control that cannot act breaks binding decision 6 (data honesty).
  - The activity-row half of §8.5 stays in R5, because the activity collection does not exist yet.
- **Greeting name.**
  - It is Google's own `givenName`, stored at sign-in. It is not parsed from the display name: Vietnamese names put the family name first, so a first-token parse would greet "Nguyen".
  - Accounts signed in before R2 have no stored given name until their next sign-in, so they see the nameless greeting.
- **Quota card copy.** The card keeps today's accurate wording, "You've used all your messages for this plan…". The spec's *this month's messages* is dropped: the allowance window is not calendar-aligned, so "this month" would be wrong.
- **Elapsed time.** The `ToolStep.elapsedMs` measurement is deleted along with its display. Nothing reads it once §2.3 stops showing milliseconds.
- **Fill prompts.** A prompt that fills the composer (rather than sending) only fills an empty draft. This keeps today's tested rule that a suggestion never discards typed text.

## Global Constraints

- **Fixed versions.**
  - Kotlin 2.4.10, AGP 9.4.0, Gradle 9.7.1.
  - `minSdk 26`, `compileSdk`/`targetSdk 37`, `jvmTarget 17` on JDK 21. Do not bump.
- **Dependencies.**
  - Versions only in `gradle/libs.versions.toml`.
  - No new dependency in this plan. No adaptive-layout library: one breakpoint via `LocalConfiguration.current.screenWidthDp`.
- **Tokens.**
  - Colours from `MaterialTheme.colorScheme`, text from `MaterialTheme.typography`, corners from `MaterialTheme.shapes` (pills: `PillShape`), gaps from `Spacing`.
  - No raw `Color(0x…)`, no bare `dp` gap in a screen. Component sizes (avatar 32 dp, tile 40 dp, composer 56 dp, send 40 dp) are not gaps and are fine as literals.
  - The palette does not change.
- **`primary` is reserved** for send, the primary CTA, selection/active state and agent identity.
  - Raised content uses `surfaceContainerLowest` + 1 dp `outlineVariant` border.
  - Inputs and sheets use `surfaceContainerHigh`.
- **Strings.**
  - Every user-visible string is a resource: `values/` English, `values-vi/` Vietnamese with full diacritics.
  - `:app` strings are unprefixed shell strings; `:platform-sdk` strings start with `superin_`.
  - `translatable="false"` strings live only in `values/`. No literal in `Text(`.
  - Remove resources this plan makes unused.
- **Accessibility.**
  - 48 dp touch targets.
  - Decorative art gets `contentDescription = null`.
  - Agent status and errors are polite live regions.
  - Every animation checks `ValueAnimator.areAnimatorsEnabled()` and renders the still end state when it is false.
- **Structure and code rules.**
  - Route/Screen split: never pass a ViewModel into a Screen. Previews come from state literals: empty, loading, error-over-content, populated, dark.
  - `apps/*/ui` declares no `project(":…")` dependency; no plugin references another plugin.
  - Never hand-edit anything under `generated/`.
- **Process.**
  - Kotlin is formatted by ktlint: run `./gradlew ktlintFormat` before every commit.
  - `@Composable` code goes through the `kta-compose-developer` agent. Every Kotlin diff gets `kta-code-review`. Implementers invoke `ponytail:ponytail` before writing code.
  - Conventional commits ending with `Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>`. Commit on local `master`; never push.
  - Stage explicit paths and check `git diff --cached --stat` before every commit.
- **Environment (this machine).**
  - Before any Gradle command: `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"`.
  - pytest needs a private Mongo: `docker run -d --rm --name superin-r2-mongo -p 27019:27017 mongo:7`, run with `SUPERIN_MONGODB_URI=mongodb://localhost:27019`, then `docker stop superin-r2-mongo`.
  - If Gradle shows mass Robolectric failures with "Unknown type of test metadata", delete the affected `build/test-results` and rerun once.
- **The gates.** These are AGENTS.md's four gates plus the two ruff checks CI's deploy gate runs:
  ```
  uv run ruff check && uv run ruff format --check
  uv run pytest -v
  uv run python tools/lint/check_isolation.py
  uv run python tools/lint/check_composable_strings.py
  ./gradlew :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest
  ```

---

### Task 1: SDK components — IllustratedState, SectionHeader, SuggestionCard; AgentAvatar description

**Files:**
- Create: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/Components.kt`
- Modify: `platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/Mascot.kt` (`AgentAvatar` signature)
- Test: `platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ComponentsTest.kt`

**Interfaces:**
- Consumes: `MascotPose`, `MascotArt`, `AgentAvatar` (R1, `Mascot.kt`).
- Produces (package `com.superin.platform.sdk.ui`):
  ```kotlin
  @Composable fun IllustratedState(
      pose: MascotPose,
      title: String,
      modifier: Modifier = Modifier,
      body: String? = null,
      artSize: Dp = 120.dp,
      action: (@Composable () -> Unit)? = null,
  )
  @Composable fun SectionHeader(text: String, modifier: Modifier = Modifier)
  @Composable fun SuggestionCard(
      text: String,
      onClick: () -> Unit,
      modifier: Modifier = Modifier,
      leading: (@Composable () -> Unit)? = null,
  )
  // AgentAvatar gains contentDescription (default keeps R1 behaviour):
  @Composable fun AgentAvatar(
      thinking: Boolean,
      modifier: Modifier = Modifier,
      size: Dp = 32.dp,
      animate: Boolean = ValueAnimator.areAnimatorsEnabled(),
      contentDescription: String? = stringResource(R.string.superin_agent_name),
  )
  ```

- [ ] **Step 1: Write the failing tests**

`ComponentsTest.kt`: a Robolectric Compose test in the same style as `ScreenChromeTest.kt` in that directory. Copy its runner, `@Config` and rule setup exactly, with no `sdk =` pin.

```kotlin
@Test
fun `an illustrated state shows its title, body and action`() {
    var tapped = false
    compose.setContent {
        SuperinTheme {
            IllustratedState(
                pose = MascotPose.Rest,
                title = "Nothing yet",
                body = "Ask Superin to do something",
                action = { TextButton(onClick = { tapped = true }) { Text("Go") } },
            )
        }
    }
    compose.onNodeWithText("Nothing yet").assertIsDisplayed()
    compose.onNodeWithText("Ask Superin to do something").assertIsDisplayed()
    compose.onNodeWithText("Go").performClick()
    assertTrue(tapped)
}

@Test
fun `a section header is announced as a heading`() {
    compose.setContent { SuperinTheme { SectionHeader("Today") } }
    compose.onNodeWithText("Today").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
}

@Test
fun `a suggestion card is one button that reads its text`() {
    var tapped = false
    compose.setContent { SuperinTheme { SuggestionCard("Plan my day tomorrow", onClick = { tapped = true }) } }
    compose.onNodeWithText("Plan my day tomorrow").performClick()
    assertTrue(tapped)
    compose.onNode(hasClickAction() and hasText("Plan my day tomorrow")).assertExists()
}

@Test
fun `an avatar beside its own label can be made silent`() {
    compose.setContent { SuperinTheme { AgentAvatar(thinking = false, animate = false, contentDescription = null) } }
    compose.onAllNodesWithContentDescription("Superin").assertCountEquals(0)
}
```
The literals here are test fixtures passed as parameters, not screen strings, so the string lint does not apply to tests.

- [ ] **Step 2: Run them to verify they fail**

Run: `export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13" && ./gradlew :platform-sdk:testDebugUnitTest --tests "com.superin.platform.sdk.ui.ComponentsTest"`
Expected: compilation FAILS on `Unresolved reference 'IllustratedState'` (and the others).

- [ ] **Step 3: Implement (dispatch `kta-compose-developer`)**

**`IllustratedState`** is the shared empty / first-run / full-screen-error layout.
- A centred `Column` with `Spacing.screenMargin` padding:
  - `MascotArt(pose, Modifier.size(artSize))`.
  - `title` in `titleMedium`, centred, `Spacing.base` above.
  - `body` (when non-null) in `bodyMedium` / `onSurfaceVariant`, centred, `Spacing.sm` above.
  - `action` (when non-null), `Spacing.base` above.
- KDoc: say that `artSize` defaults to 120 dp and should not exceed it. The listen, rest, happy and present art is only 345–392 px, so a larger hero upscales visibly on xxxhdpi.

**`SectionHeader`**
- `labelLarge` in `onSurfaceVariant`.
- `padding(top = Spacing.base, bottom = Spacing.sm)`.
- `Modifier.semantics { heading() }`.

**`SuggestionCard`** is one tappable card holding an optional leading glyph and a prompt.
- Container `surfaceContainerLowest`, `BorderStroke(1.dp, outlineVariant)`, `shapes.large`.
- `clickable(role = Role.Button, onClick = onClick)` and `heightIn(min = 88.dp)`.
- Inner `Column(Modifier.padding(Spacing.md), verticalArrangement = spacedBy(Spacing.sm))`: `leading?.invoke()`, then `Text(text, style = bodyMedium, maxLines = 3, overflow = Ellipsis)`.
- Merge descendants so it is one button.

**`AgentAvatar`**
- Add the `contentDescription` parameter last, with the default shown above, and use it instead of the hard-coded `stringResource`.
- Update its KDoc: pass `null` when a visible label beside it already says "Superin", or when the enclosing button supplies the name.

**Previews:** each of the three components, light and dark, inside `SuperinTheme` on `surface`.

- [ ] **Step 4: Run the tests**

Run: `./gradlew :platform-sdk:testDebugUnitTest`
Expected: PASS, including the 4 new tests.

- [ ] **Step 5: Format, commit**

```bash
./gradlew ktlintFormat
git add platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/Components.kt platform/android/sdk/src/main/kotlin/com/superin/platform/sdk/ui/Mascot.kt platform/android/sdk/src/test/kotlin/com/superin/platform/sdk/ui/ComponentsTest.kt
git commit -m "feat(sdk): IllustratedState, SectionHeader and SuggestionCard; AgentAvatar can be silent

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 2: Conversation delete, end to end

**Files:**
- Modify: `server/agent/api.py` (new route)
- Test: `server/tests/test_chat_api.py`
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatApi.kt`, `app/src/main/kotlin/com/superin/app/chat/ChatViewModel.kt`
- Modify (fakes gain the new method): `app/src/test/kotlin/com/superin/app/chat/ChatScreenTest.kt` (`ScriptedChatApi`), `app/src/test/kotlin/com/superin/app/chat/ChatViewModelTest.kt` (`FakeChatApi` and the inline `object : ChatApi` ≈ line 374), `app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt` (`OneReplyChatApi`)
- Test: `app/src/test/kotlin/com/superin/app/chat/ChatApiTest.kt`, `app/src/test/kotlin/com/superin/app/chat/ChatViewModelTest.kt`

**Interfaces:**
- Produces:
  - HTTP: `DELETE /v1/conversations/{id}` → 204, or 404 `conversation_not_found` for a missing id or another user's.
  - `ChatApi.deleteConversation(conversationId: String)` (suspend, `Unit`).
  - `ChatViewModel.deleteConversation(id: String)`.

- [ ] **Step 1: Failing backend tests**

Append to `server/tests/test_chat_api.py`:

```python
async def test_deleting_a_conversation_removes_it_and_its_messages(clean_db):
    async for c in _client(_app()):
        headers = auth_headers("d1")
        first = await c.post("/v1/chat", json={"message": "one"}, headers=headers)
        conversation_id = sse_events(first.text)[-1]["conversation_id"]
        await c.post("/v1/chat", json={"message": "two"}, headers=headers)

        resp = await c.delete(f"/v1/conversations/{conversation_id}", headers=headers)
        listed = (await c.get("/v1/conversations", headers=headers)).json()["items"]
        messages = await c.get(f"/v1/conversations/{conversation_id}/messages", headers=headers)
    assert resp.status_code == 204
    assert conversation_id not in [item["id"] for item in listed]
    assert len(listed) == 1
    assert messages.status_code == 404


async def test_another_users_conversation_cannot_be_deleted(clean_db):
    async for c in _client(_app()):
        mine = await c.post("/v1/chat", json={"message": "x"}, headers=auth_headers("d1"))
        conversation_id = sse_events(mine.text)[-1]["conversation_id"]
        resp = await c.delete(f"/v1/conversations/{conversation_id}", headers=auth_headers("d2"))
        still_there = await c.get(f"/v1/conversations/{conversation_id}/messages", headers=auth_headers("d1"))
    assert resp.status_code == 404
    assert resp.json()["error"]["code"] == "conversation_not_found"
    assert still_there.status_code == 200


async def test_deleting_a_missing_conversation_is_not_found(clean_db):
    async for c in _client(_app()):
        resp = await c.delete("/v1/conversations/000000000000000000000000", headers=auth_headers("d1"))
    assert resp.status_code == 404
    assert resp.json()["error"]["code"] == "conversation_not_found"
```

Run: `docker run -d --rm --name superin-r2-mongo -p 27019:27017 mongo:7` then `SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest server/tests/test_chat_api.py -v -k delet`
Expected: 3 FAIL with 405, because the method is not allowed.

- [ ] **Step 2: The endpoint**

In `server/agent/api.py`, after `list_messages`. Add `from fastapi import Response` to the existing fastapi import line if it is not already imported.

```python
@router.delete("/conversations/{conversation_id}", status_code=204)
async def delete_conversation(conversation_id: str, ctx: AppContext = Depends(get_app_context)) -> Response:
    if await ctx.repo(Conversation).get(conversation_id) is None:
        # Same answer for another user's id as for a missing one -- see list_messages.
        raise AppError("conversation_not_found", status_code=404)
    # Messages first: a failure between the two leaves a conversation the user can
    # still see and delete again, never messages no conversation points at.
    # ponytail: a turn still streaming into this conversation can persist its reply
    # after the delete; the sheet cannot open mid-turn, so only another device races it.
    await ctx.repo(Message).find(Message.conversation_id == conversation_id).delete()
    await ctx.repo(Conversation).delete(conversation_id)
    return Response(status_code=204)
```

Run the three tests again. Expected: PASS. Then run `uv run ruff check && uv run ruff format --check`.

- [ ] **Step 3: Failing client tests**

Add `deleteConversation` to the four test fakes:
- In `ScriptedChatApi` and `OneReplyChatApi`, the body is `Unit`.
- In `ChatViewModelTest`'s `FakeChatApi`, record the call and support a scripted failure, matching how that fake already scripts `conversations`. Read it first and follow its idiom.
- In the inline `object : ChatApi` ≈ line 374, the body is `Unit`.

In `ChatApiTest.kt`, using that file's existing mock-engine helper, add one test: `deleteConversation` issues `DELETE /v1/conversations/c1`, and a 404 envelope surfaces as `ApiException` with code `conversation_not_found`.

In `ChatViewModelTest.kt`, add tests in that file's style:
- `deleting a conversation drops its row from the open sheet`: history loaded with rows c1 and c2; `deleteConversation("c1")`. The sheet's items are now `[c2]`.
- `deleting the conversation on screen starts a fresh one`: `loadConversation("c1")`, open history, `deleteConversation("c1")`. Afterwards `messages` is empty, and the next `send` goes out with a null `conversationId`. The fake records it.
- `a conversation already gone elsewhere still leaves the sheet`: delete answers `ApiException(conversation_not_found)`. The row is removed and no error is shown.
- `a failed delete keeps the row and says why`: delete throws `IOException`. The row stays, and the sheet's `ScreenState.Data.error` is set.

Run: `./gradlew :app:testDebugUnitTest --tests "com.superin.app.chat.*"`
Expected: compilation FAILS on `Unresolved reference 'deleteConversation'`.

- [ ] **Step 4: Client implementation**

`ChatApi.kt`, in the interface:
```kotlin
    suspend fun deleteConversation(conversationId: String)
```
and in `ChatApiImpl` (import `io.ktor.client.request.delete`):
```kotlin
    override suspend fun deleteConversation(conversationId: String) {
        client.delete("/v1/conversations/$conversationId")
    }
```

`ChatViewModel.kt`, after `loadMoreHistory`:
```kotlin
    /**
     * Deletes one conversation from the history sheet.
     *
     * Gone-elsewhere counts as done: the user wanted it gone and it is. The conversation on
     * screen is forgotten when it is the one deleted, so the next turn cannot be sent into
     * an id the server no longer has.
     */
    fun deleteConversation(id: String) {
        viewModelScope.launch {
            try {
                api.deleteConversation(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!(e is ApiException && e.error.code == "conversation_not_found")) {
                    showHistoryError(e)
                    return@launch
                }
            }
            _state.update { state ->
                val data = state.history as? ScreenState.Data ?: return@update state
                state.copy(history = data.copy(value = data.value.copy(items = data.value.items.filterNot { it.id == id })))
            }
            if (conversationId == id) newConversation()
        }
    }
```

Run Step 3's command. Expected: PASS.

- [ ] **Step 5: Format, commit**

```bash
./gradlew ktlintFormat
git add server/agent/api.py server/tests/test_chat_api.py app/src/main/kotlin/com/superin/app/chat/ChatApi.kt app/src/main/kotlin/com/superin/app/chat/ChatViewModel.kt app/src/test/kotlin/com/superin/app/chat/ChatApiTest.kt app/src/test/kotlin/com/superin/app/chat/ChatViewModelTest.kt app/src/test/kotlin/com/superin/app/chat/ChatScreenTest.kt app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt
git commit -m "feat(chat): delete a conversation — endpoint, client and ViewModel

Moved forward from R5: the history sheet's delete control ships in R2 and must act.

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
docker stop superin-r2-mongo
```

---

### Task 3: Chat presentation logic and the stored given name

The rules the screens follow, as pure functions with plain JUnit tests.

**Files:**
- Create: `app/src/main/kotlin/com/superin/app/chat/ChatPresentation.kt`
- Test: `app/src/test/kotlin/com/superin/app/chat/ChatPresentationTest.kt`
- Modify: `app/src/main/kotlin/com/superin/app/auth/UserIdentityStore.kt`, `app/src/main/kotlin/com/superin/app/auth/GoogleIdTokenProvider.kt`, `app/src/main/kotlin/com/superin/app/auth/AuthViewModel.kt`
- Modify: any test that constructs `UserIdentity(…)` or `GoogleCredential(…)` positionally. Find them with `git grep -n "UserIdentity(\|GoogleCredential(" app/src`.

**Interfaces:**
- Consumes: `AppEntry`, `AppPrompt` (R1), `ChatUiState`/`ChatMessage`/`ToolStep`/`ConversationRow` (`ChatViewModel.kt`), `StoreAppOut`.
- Produces (package `com.superin.app.chat`):
  ```kotlin
  enum class PartOfDay { Morning, Afternoon, Evening }
  fun partOfDay(hour: Int): PartOfDay
  sealed interface ChatStatus {
      data class Ready(val apps: Int?) : ChatStatus
      data object Thinking : ChatStatus
      data class Using(val tool: String) : ChatStatus
  }
  fun chatStatus(state: ChatUiState, installedCount: Int?): ChatStatus
  fun appIdOfTool(tool: String, appIds: Collection<String>): String?
  fun readableToolName(tool: String): String
  sealed interface StepLabel {
      data class Known(@StringRes val res: Int) : StepLabel
      data class UsedApp(val appId: String) : StepLabel
      data class Raw(val tool: String) : StepLabel
  }
  fun stepLabel(tool: String, bundled: Map<String, AppEntry>, catalogueIds: Collection<String>): StepLabel
  fun appsUsed(steps: List<ToolStep>, appIds: Collection<String>): List<String>
  enum class HistoryBucket { Today, Yesterday, Previous7Days, Older }
  fun historyBucket(updatedAtMillis: Long, now: Long, zone: ZoneId): HistoryBucket
  fun groupHistory(rows: List<ConversationRow>, now: Long, zone: ZoneId): List<Pair<HistoryBucket, List<ConversationRow>>>
  data class Suggestion(val appId: String?, @StringRes val textRes: Int, val sendNow: Boolean)
  fun suggestions(installed: List<AppEntry>, dayOfYear: Int, crossApp: List<AppPrompt>): List<Suggestion>
  fun installedEntries(entitledAppIds: Set<String>?, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): List<AppEntry>?
  fun installableEntries(bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): List<StoreAppOut>
  ```
  - `UserIdentity` gains `val givenName: String? = null`, as the last property.
  - `GoogleCredential` gains `val givenName: String? = null`, as the last property.

- [ ] **Step 1: Write the failing tests**

`ChatPresentationTest.kt` is plain JUnit with no Robolectric. It needs a small `AppEntry` fake with configurable `appId`, `prompts` and `toolLabel`; build it like `AccentOfTest`'s `object : AppEntry`, with `Content = Unit`. Use arbitrary non-zero ints for `@StringRes` values: these tests compare ids and never resolve them.

```kotlin
class ChatPresentationTest {
    // Parameters named apart from the members they feed (see R1's AccentOfTest ruling):
    // `override val prompts = prompts` would leave the initializer's resolution ambiguous.
    private fun entry(
        id: String,
        examplePrompts: List<AppPrompt> = listOf(AppPrompt(1), AppPrompt(2, sendNow = true)),
        labels: Map<String, Int> = emptyMap(),
    ) = object : AppEntry {
        override val appId = id
        override val titleRes = 0
        override val iconRes = 0
        override val descriptionRes = 0
        override val prompts = examplePrompts
        override fun toolLabel(tool: String): Int? = labels[tool]

        @Composable
        override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
    }

    private fun app(id: String, installed: Boolean = true) =
        StoreAppOut(id = id, name = id, icon = "", premium = false, installed = installed)

    @Test fun `parts of day split at five, noon and six`() {
        assertEquals(PartOfDay.Evening, partOfDay(4))
        assertEquals(PartOfDay.Morning, partOfDay(5))
        assertEquals(PartOfDay.Morning, partOfDay(11))
        assertEquals(PartOfDay.Afternoon, partOfDay(12))
        assertEquals(PartOfDay.Afternoon, partOfDay(17))
        assertEquals(PartOfDay.Evening, partOfDay(18))
        assertEquals(PartOfDay.Evening, partOfDay(0))
    }

    @Test fun `idle reads ready with the app count, or without one while it is unknown`() {
        assertEquals(ChatStatus.Ready(2), chatStatus(ChatUiState(), installedCount = 2))
        assertEquals(ChatStatus.Ready(null), chatStatus(ChatUiState(), installedCount = null))
    }

    @Test fun `streaming with nothing running reads thinking`() {
        val state = ChatUiState(
            messages = listOf(ChatMessage("hi", fromUser = true), ChatMessage("", fromUser = false, steps = listOf(ToolStep("todo.add", ok = true)))),
            streaming = true,
        )
        assertEquals(ChatStatus.Thinking, chatStatus(state, 1))
    }

    @Test fun `a running step names its tool`() {
        val state = ChatUiState(
            messages = listOf(ChatMessage("hi", fromUser = true), ChatMessage("", fromUser = false, steps = listOf(ToolStep("todo.add", ok = true), ToolStep("reminders.add")))),
            streaming = true,
        )
        assertEquals(ChatStatus.Using("reminders.add"), chatStatus(state, 2))
    }

    @Test fun `a tool belongs to the longest app id it is prefixed by, in either spelling`() {
        assertEquals("todo", appIdOfTool("todo.add", listOf("todo", "notes")))
        assertEquals("todo", appIdOfTool("todo__add", listOf("todo")))
        assertEquals("my.notes", appIdOfTool("my.notes.add", listOf("my", "my.notes")))
        assertNull(appIdOfTool("todolist.add", listOf("todo")))
        assertNull(appIdOfTool("web_search", listOf("todo")))
    }

    @Test fun `the wire spelling reads as the readable one`() {
        assertEquals("todo.add", readableToolName("todo__add"))
        assertEquals("todo.add", readableToolName("todo.add"))
        assertEquals("web_search", readableToolName("web_search"))
    }

    @Test fun `a step reads its plugin's label, then the app's name, then the raw tool`() {
        val bundled = mapOf("todo" to entry("todo", labels = mapOf("todo.add" to 42)))
        assertEquals(StepLabel.Known(42), stepLabel("todo__add", bundled, emptyList()))
        assertEquals(StepLabel.UsedApp("todo"), stepLabel("todo.archive", bundled, emptyList()))
        assertEquals(StepLabel.UsedApp("calendar"), stepLabel("calendar.add", bundled, listOf("calendar")))
        assertEquals(StepLabel.Raw("web_search"), stepLabel("web_search", bundled, listOf("calendar")))
    }

    @Test fun `apps used are distinct and in order of first use`() {
        val steps = listOf(ToolStep("reminders.add"), ToolStep("todo.add"), ToolStep("reminders.list"), ToolStep("web_search"))
        assertEquals(listOf("reminders", "todo", "web_search"), appsUsed(steps, listOf("todo", "reminders")))
    }

    @Test fun `history buckets follow calendar days in the given zone`() {
        val zone = ZoneId.of("Asia/Ho_Chi_Minh")
        val now = ZonedDateTime.of(2026, 10, 3, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        fun at(day: Int, hour: Int) = ZonedDateTime.of(2026, 10, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(HistoryBucket.Today, historyBucket(at(3, 0), now, zone))
        assertEquals(HistoryBucket.Yesterday, historyBucket(at(2, 23), now, zone))
        assertEquals(HistoryBucket.Previous7Days, historyBucket(at(1, 12), now, zone))
        assertEquals(HistoryBucket.Previous7Days, historyBucket(ZonedDateTime.of(2026, 9, 26, 0, 0, 0, 0, zone).toInstant().toEpochMilli(), now, zone))
        assertEquals(HistoryBucket.Older, historyBucket(ZonedDateTime.of(2026, 9, 25, 23, 0, 0, 0, zone).toInstant().toEpochMilli(), now, zone))
        // A server clock a little ahead of this device's still reads as today.
        assertEquals(HistoryBucket.Today, historyBucket(now + 60_000, now, zone))
    }

    @Test fun `grouping keeps bucket order and the rows' own order`() {
        val zone = ZoneId.of("UTC")
        val now = ZonedDateTime.of(2026, 10, 3, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        val day = 86_400_000L
        val rows = listOf(
            ConversationRow("a", null, now - 1_000),
            ConversationRow("b", null, now - 2_000),
            ConversationRow("c", null, now - 30 * day),
            ConversationRow("d", null, now - day),
        )
        val groups = groupHistory(rows, now, zone)
        assertEquals(listOf(HistoryBucket.Today, HistoryBucket.Yesterday, HistoryBucket.Older), groups.map { it.first })
        assertEquals(listOf("a", "b"), groups[0].second.map { it.id })
    }

    @Test fun `one installed app gets no cross-app prompt`() {
        val result = suggestions(listOf(entry("todo")), dayOfYear = 0, crossApp = listOf(AppPrompt(100)))
        assertEquals(listOf<String?>("todo"), result.map { it.appId })
    }

    @Test fun `two installed apps lead with a cross-app prompt, rotated by day`() {
        val cross = listOf(AppPrompt(100, sendNow = true), AppPrompt(101, sendNow = true))
        val installed = listOf(entry("todo"), entry("notes"))
        assertEquals(100, suggestions(installed, dayOfYear = 0, crossApp = cross).first().textRes)
        assertEquals(101, suggestions(installed, dayOfYear = 1, crossApp = cross).first().textRes)
        assertNull(suggestions(installed, dayOfYear = 0, crossApp = cross).first().appId)
    }

    @Test fun `each app's prompt rotates by day, and the list never passes four`() {
        val installed = listOf(entry("a"), entry("b"), entry("c"), entry("d"), entry("e"))
        val day0 = suggestions(installed, dayOfYear = 0, crossApp = listOf(AppPrompt(100)))
        val day1 = suggestions(installed, dayOfYear = 1, crossApp = listOf(AppPrompt(100)))
        assertEquals(4, day0.size)
        assertNotEquals(day0.drop(1).map { it.appId }, day1.drop(1).map { it.appId })
        // Day 0: the app list starts at "a", each app on its first prompt (id 1).
        // Day 1: the list starts at "b", each app on its second prompt (id 2).
        assertEquals("a", day0[1].appId)
        assertEquals(1, day0[1].textRes)
        assertEquals("b", day1[1].appId)
        assertEquals(2, day1[1].textRes)
    }

    @Test fun `installed entries are the entitled bundled apps in catalogue order, unknown while the catalogue is`() {
        val bundled = mapOf("todo" to entry("todo"), "notes" to entry("notes"))
        val apps = listOf(app("notes"), app("calendar"), app("todo"))
        assertEquals(listOf("notes", "todo"), installedEntries(setOf("todo", "notes", "calendar"), bundled, apps)!!.map { it.appId })
        assertNull(installedEntries(null, bundled, apps))
    }

    @Test fun `installable apps are bundled, not installed, catalogue order, at most two`() {
        val bundled = mapOf("todo" to entry("todo"), "notes" to entry("notes"), "reminders" to entry("reminders"), "x" to entry("x"))
        val apps = listOf(app("todo"), app("notes", installed = false), app("calendar", installed = false), app("reminders", installed = false), app("x", installed = false))
        assertEquals(listOf("notes", "reminders"), installableEntries(bundled, apps).map { it.id })
    }
}
```

Also add to the existing `AuthViewModelTest` a test in its style: a credential with `givenName = "Linh"` is saved as `UserIdentity(displayName, email, givenName = "Linh")`.

Run: `./gradlew :app:testDebugUnitTest --tests "com.superin.app.chat.ChatPresentationTest" --tests "com.superin.app.auth.AuthViewModelTest"`
Expected: compilation FAILS on unresolved references.

- [ ] **Step 2: Implement `ChatPresentation.kt`**

```kotlin
package com.superin.app.chat

import androidx.annotation.StringRes
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.generated.StoreAppOut
import java.time.Instant
import java.time.ZoneId

// The Chat tab's rules, kept out of the composables so each has a test that fails when
// the rule breaks rather than a screenshot that drifts. The screens render these answers.

enum class PartOfDay { Morning, Afternoon, Evening }

/** Spec §2.6: 05–11 morning, 12–17 afternoon, 18–04 evening. */
fun partOfDay(hour: Int): PartOfDay = when (hour) {
    in 5..11 -> PartOfDay.Morning
    in 12..17 -> PartOfDay.Afternoon
    else -> PartOfDay.Evening
}

/** The top bar's live status line (spec §2.1), from real events only. */
sealed interface ChatStatus {
    /** Idle; [apps] is null while the installed count is not known yet, which shows no number. */
    data class Ready(val apps: Int?) : ChatStatus

    data object Thinking : ChatStatus

    /** A tool call has started and not finished; the screen names its app. */
    data class Using(val tool: String) : ChatStatus
}

fun chatStatus(state: ChatUiState, installedCount: Int?): ChatStatus {
    if (!state.streaming) return ChatStatus.Ready(installedCount)
    val running = state.messages.lastOrNull { !it.fromUser }?.steps?.lastOrNull { it.ok == null }
    return if (running != null) ChatStatus.Using(running.tool) else ChatStatus.Thinking
}

/**
 * The app a tool belongs to: the longest id the tool is prefixed by, in either the readable
 * (`todo.add`) or the wire (`todo__add`) spelling -- both reach the client. Longest, because
 * an app id may itself contain the separator (`my.notes`); `startsWith("$id.")` keeps
 * `todolist.add` from being read as the `todo` app's.
 */
fun appIdOfTool(tool: String, appIds: Collection<String>): String? =
    appIds.filter { tool.startsWith("$it.") || tool.startsWith("${it}__") }.maxByOrNull { it.length }

/** `todo__add` -> `todo.add`; a name already readable, or a shell tool, is returned as is. */
fun readableToolName(tool: String): String = if ('.' in tool) tool else tool.replaceFirst("__", ".")

/** What one step reads (spec §2.3): the plugin's own label, else "Used <app>", else the raw tool. */
sealed interface StepLabel {
    data class Known(@StringRes val res: Int) : StepLabel

    data class UsedApp(val appId: String) : StepLabel

    data class Raw(val tool: String) : StepLabel
}

fun stepLabel(tool: String, bundled: Map<String, AppEntry>, catalogueIds: Collection<String>): StepLabel {
    val appId = appIdOfTool(tool, bundled.keys + catalogueIds) ?: return StepLabel.Raw(tool)
    val res = bundled[appId]?.toolLabel(readableToolName(tool))
    return if (res != null) StepLabel.Known(res) else StepLabel.UsedApp(appId)
}

/** The apps row's subjects: each step's app id -- or its raw tool when no app claims it -- distinct, in order. */
fun appsUsed(steps: List<ToolStep>, appIds: Collection<String>): List<String> =
    steps.map { appIdOfTool(it.tool, appIds) ?: it.tool }.distinct()

enum class HistoryBucket { Today, Yesterday, Previous7Days, Older }

/** Spec §2.2's groups, by calendar day in [zone]; a timestamp ahead of [now] is today. */
fun historyBucket(updatedAtMillis: Long, now: Long, zone: ZoneId): HistoryBucket {
    val day = Instant.ofEpochMilli(updatedAtMillis).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when {
        !day.isBefore(today) -> HistoryBucket.Today
        day == today.minusDays(1) -> HistoryBucket.Yesterday
        day.isAfter(today.minusDays(8)) -> HistoryBucket.Previous7Days
        else -> HistoryBucket.Older
    }
}

/** Rows grouped by bucket, buckets in [HistoryBucket] order, rows in the order given (newest first). */
fun groupHistory(rows: List<ConversationRow>, now: Long, zone: ZoneId): List<Pair<HistoryBucket, List<ConversationRow>>> =
    rows.groupBy { historyBucket(it.updatedAtMillis, now, zone) }.toSortedMap().map { (bucket, items) -> bucket to items }

/** One empty-chat suggestion card; [appId] null for a cross-app prompt. */
data class Suggestion(val appId: String?, @StringRes val textRes: Int, val sendNow: Boolean)

/**
 * Spec §2.6: a cross-app prompt first when two or more apps are installed, then one prompt
 * per installed app; the app order and each app's prompt rotate by [dayOfYear], so the
 * screen changes day to day without randomness a test could not pin. At most four.
 */
fun suggestions(installed: List<AppEntry>, dayOfYear: Int, crossApp: List<AppPrompt>): List<Suggestion> {
    val out = mutableListOf<Suggestion>()
    if (installed.size >= 2 && crossApp.isNotEmpty()) {
        val p = crossApp[dayOfYear % crossApp.size]
        out += Suggestion(null, p.textRes, p.sendNow)
    }
    val withPrompts = installed.filter { it.prompts.isNotEmpty() }
    if (withPrompts.isNotEmpty()) {
        val shift = dayOfYear % withPrompts.size
        (withPrompts.drop(shift) + withPrompts.take(shift)).forEach { entry ->
            val p = entry.prompts[dayOfYear % entry.prompts.size]
            out += Suggestion(entry.appId, p.textRes, p.sendNow)
        }
    }
    return out.take(4)
}

/**
 * The apps Superin can use right now: entitled, bundled, in catalogue order. Null while
 * entitlement is unknown, which the screens render as "no number" rather than as zero.
 */
fun installedEntries(entitledAppIds: Set<String>?, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): List<AppEntry>? =
    entitledAppIds?.let { ids -> apps.filter { it.id in ids }.mapNotNull { bundled[it.id] } }

/** "Superin can also…" (spec §2.6): bundled catalogue apps not installed yet, at most two. */
fun installableEntries(bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): List<StoreAppOut> =
    apps.filter { !it.installed && it.id in bundled }.take(2)
```

- [ ] **Step 3: The given name**
- `GoogleCredential` gains `val givenName: String? = null`. `CredentialManagerGoogleIdTokenProvider` fills it from `credential.givenName`, which is a `GoogleIdTokenCredential` property.
- `UserIdentity` gains `val givenName: String? = null`. `UserIdentityStore` persists it under `KEY_GIVEN_NAME = "given_name"` in `save`, `load` and the existing `clear`.
- `AuthViewModel` saves `UserIdentity(credential.displayName, credential.email, credential.givenName)`.
- Update the KDoc lines that list "name and email".

- [ ] **Step 4: Run the tests**

Run: `./gradlew :app:testDebugUnitTest`
Expected: PASS, including every `ChatPresentationTest` case and the new `AuthViewModelTest` case.

- [ ] **Step 5: Format, commit**

```bash
./gradlew ktlintFormat
git add app/src/main/kotlin/com/superin/app/chat/ChatPresentation.kt app/src/test/kotlin/com/superin/app/chat/ChatPresentationTest.kt app/src/main/kotlin/com/superin/app/auth app/src/test/kotlin/com/superin/app/auth
git commit -m "feat(chat): status, step labels, suggestions and history buckets as tested rules; keep the given name

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 4: The shell — bar, rail, and plugin screens that can ask Superin

**Files:**
- Modify: `tools/assets/fetch_design_assets.py` (filled tab icons)
- Create (script output): `platform/android/sdk/src/main/res/drawable/superin_ic_{chat,storefront,apps,account_circle}_filled.xml`
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt` (`Tab`, `TABS`, `Shell`)
- Modify: `app/src/main/kotlin/com/superin/app/PluginDestinations.kt`
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatScreen.kt` (one new `focusComposer` parameter on `ChatRoute`/`ChatScreen`, wired to the composer's field)
- Modify: `app/src/main/res/values/strings.xml`, `app/src/main/res/values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt`, `app/src/test/kotlin/com/superin/app/PluginRouteParamsTest.kt` (if its `pluginDestinations` call changes), `app/src/test/kotlin/com/superin/app/chat/ChatScreenTest.kt` (render helpers gain the new argument)

**Interfaces:**
- Consumes:
  - `AgentAvatar(…, contentDescription)` (Task 1).
  - `AppGlyph`, `AppIcon`, `AppAccent.colors()` (R1, `com.superin.platform.sdk.ui`).
- Produces:
  - `ChatRoute(…, focusComposer: Int, …)` and `ChatScreen(…, focusComposer: Int, …)`. Each increment asks the composer to take focus. 0 means never asked.
  - `pluginDestinations(entries, platform, storeState, onBack, onAskSuperin: () -> Unit)`.
  - String `cd_ask_superin`.

- [ ] **Step 1: Filled tab icons**

In `fetch_design_assets.py`, give `write_vector` a `style: str = "default"` parameter used in the URL: `SYMBOL_URL = ".../materialsymbolsrounded/{n}/{style}/24px.svg"`. Then add:

```python
# The four tab icons' selected state (spec §9: filled when selected), written beside
# their outlined twins as superin_ic_<name>_filled.
FILLED = ["chat", "storefront", "apps", "account_circle"]
```

In `fetch_icons`:

```python
    for name in FILLED:
        write_vector(SDK / "res/drawable" / f"superin_ic_{name}_filled.xml", name, style="fill1")
```

Run `uv run python tools/assets/fetch_design_assets.py`. Expected: 4 new `_filled` files; `git diff --stat` shows no change to existing drawables. Restore any line-ending-only change to the OFL licence file with `git checkout -- platform/android/sdk/src/main/assets/licenses/BeVietnamPro-OFL.txt`. Then run `uv run ruff check && uv run ruff format --check`.

- [ ] **Step 2: Write the failing shell tests**

In `ShellNavigationTest.kt`, following its existing helpers. Read the file first; it already navigates to plugin routes and asserts the selected tab.

```kotlin
@Test
fun `Ask Superin on a plugin screen switches to the Chat tab`() {
    // Open a plugin from My apps, exactly as the existing plugin tests do, then:
    compose.onNodeWithContentDescription(string(R.string.cd_ask_superin)).performClick()
    compose.waitForIdle()
    // Chat is the selected tab and the composer is on screen.
    // Assert with the file's own selected-tab helper and the composer placeholder string.
}

@Test
fun `a plugin screen's top bar names the app`() {
    // Open the test plugin; its title text (the catalogue name, or the entry's titleRes)
    // is displayed in the top bar, as today -- this pins that the restyle kept it.
}
```

Fill these in with the file's own helpers. They must fail first: `cd_ask_superin` does not exist yet.

Run: `./gradlew :app:testDebugUnitTest --tests "com.superin.app.ShellNavigationTest"`
Expected: compilation FAILS on `R.string.cd_ask_superin`.

- [ ] **Step 3: Implement (dispatch `kta-compose-developer`)**

**Tabs.**
- `Tab` gains `@DrawableRes val selectedIcon: Int`. `TABS` maps each tab to its `_filled` variant.
- The bar draws `selectedIcon` when selected and `icon` otherwise. Labels are always shown (the M3 default).

**Bar vs rail.**
- `val wide = LocalConfiguration.current.screenWidthDp >= 600`.
- Compact keeps `Scaffold(bottomBar = { NavigationBar { … } })`.
- Wide uses no bottom bar. The content becomes `Row { NavigationRail { the same four items as NavigationRailItem } ; Box(weight 1f) { NavHost… } }`.
- Write the item list once, for example a local `@Composable` lambda or a small private function taking the item composable. Both layouts must call `openTab` and compute `selected` the same way.
- Keep the existing inset handling: `consumeWindowInsets` on the content box.
- The rail takes `windowInsets` from its default.

**Chat width cap.** Inside `composable("chat")`, wrap `ChatRoute` in `Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { Box(Modifier.widthIn(max = 720.dp)) { ChatRoute(…) } }`. This is spec §1's centred 720 dp column on wide screens; it changes nothing on a phone.

**Ask Superin.**
- `Shell` holds `var composerFocusRequests by rememberSaveable { mutableIntStateOf(0) }`.
- `onAskSuperin = { navController.openTab("chat"); composerFocusRequests++ }` is passed to `pluginDestinations`.
- `focusComposer = composerFocusRequests` is passed to `ChatRoute`.

**Plugin top bar** (`PluginDestinations.kt`).
- `title`: a `Row` with a 32 dp accent tile (`entry.accent.colors()` container, `shapes.medium`) holding `AppGlyph(AppIcon.Drawable(entry.iconRes), tint = onContainer, style = titleSmall)`. Then `Spacing.sm` and the existing title text.
- `actions`: an `IconButton(onClick = onAskSuperin)` containing `AgentAvatar(thinking = false, size = 32.dp, contentDescription = stringResource(R.string.cd_ask_superin))`.
- Update the function KDoc for the new parameter.

**Composer focus** (`ChatScreen.kt`, minimal — Task 5 restyles the composer).
- Add the `focusComposer: Int` parameter to `ChatRoute` and `ChatScreen` and pass it through.
- In `ChatComposer`, attach a `remember { FocusRequester() }` to the `TextField` with `Modifier.focusRequester(…)`.
- In `ChatScreen`, add `LaunchedEffect(focusComposer) { if (focusComposer > 0) focusRequester.requestFocus() }`. Hoist the requester to `ChatScreen` and pass it to `ChatComposer`.
- Update `ChatScreenTest`'s two render helpers to pass `focusComposer = 0`.

**Strings**, both locales:
- `values/`: `<string name="cd_ask_superin">Ask Superin</string>`
- `values-vi/`: `<string name="cd_ask_superin">Hỏi Superin</string>`

**Previews.** Add a `Shell`-free preview of the plugin top bar (light and dark) in `PluginDestinations.kt` if a preview is feasible without a NavHost. Otherwise state in the report why it is not.

- [ ] **Step 4: Run the tests**

Run: `./gradlew :app:testDebugUnitTest`
Expected: PASS, including every existing `ShellNavigationTest` case (tab semantics unchanged) and the two new ones.

- [ ] **Step 5: Format, commit**

```bash
./gradlew ktlintFormat
git add tools/assets/fetch_design_assets.py platform/android/sdk/src/main/res/drawable app/src/main/kotlin/com/superin/app/MainActivity.kt app/src/main/kotlin/com/superin/app/PluginDestinations.kt app/src/main/kotlin/com/superin/app/chat/ChatScreen.kt app/src/main/res app/src/test/kotlin/com/superin/app
git commit -m "feat(shell): filled tab icons, a rail on wide screens, and Ask Superin on every plugin screen

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 5: Chat chrome — top bar, composer, quota card

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatScreen.kt`
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatBubble.kt` (only `CopyReplyButton`'s clip label, which moves from `chat_title` to `superin_agent_name`)
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt` (the `composable("chat")` call gains `installedApps`)
- Modify: `app/src/main/res/values/strings.xml`, `app/src/main/res/values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/chat/ChatScreenTest.kt`

**Interfaces:**
- Consumes:
  - `chatStatus`, `ChatStatus`, `installedEntries`, `appIdOfTool` (Task 3).
  - `AgentAvatar`, `MascotArt(MascotPose.Oops)`, `AppGlyph`, `accentOf`/`colors()` (R1/Task 1).
  - `AppRegistry.routeOf(appId)`.
- Produces: no new public API. `ChatScreen`/`ChatRoute` keep their parameters; installed apps are derived inside from `entitledAppIds`, `bundled` and `apps`.

- [ ] **Step 1: Write the failing tests**

In `ChatScreenTest.kt`, add these tests. Replace any existing assertion on strings this task deletes (`chat_title`, `chat_status_ready`) with the new ones.

```kotlin
@Test
fun `the top bar names Superin and counts its apps when idle`() {
    renderScreen(ChatUiState(), entitlement = null) // helper must pass bundled/apps/entitled with 2 installed apps
    compose.onNodeWithText(string(SdkR.string.superin_agent_name)).assertIsDisplayed()
    compose.onNodeWithText(pluralString(R.plurals.chat_status_ready, 2, 2)).assertIsDisplayed()
}

@Test
fun `a running tool shows which app Superin is using`() {
    val vm = runningToolViewModel()
    show(vm, apps = listOf(todoApp))
    compose.onNodeWithText(string(R.string.chat_status_using, "Viec can lam")).assertIsDisplayed()
}

@Test
fun `hardware Enter sends the draft`() {
    // Type "hi" into the composer, then perform a KeyDown Enter key event on the field
    // (performKeyInput { pressKey(Key.Enter) }). Assert the user bubble "hi" is shown.
}

@Test
fun `an exhausted plan keeps the installed apps one tap away`() {
    // renderScreen with quotaExhausted = true, a reset in the future, and one installed
    // bundled app (TestAppEntry, catalogue entry installed+entitled). Assert
    // string(R.string.chat_quota_apps_still_work) is displayed, and that tapping the app's
    // chip calls onOpen with AppRegistry.routeOf(<its id>).
}
```
- Extend `renderScreen`/`render` with optional `bundled`, `apps` and `entitledAppIds` parameters, with today's empty defaults, so the existing quota tests stay as they are.
- Every existing quota test keeps its intent: "says when it comes back", "no Upgrade for Premium", "low row politely", "outranks", "fades with its words", "grows in height only".
- The exhausted state is now a card; each assertion is moved onto that card's text.

Run: `./gradlew :app:testDebugUnitTest --tests "com.superin.app.chat.ChatScreenTest"`
Expected: FAIL. The new strings and behaviours do not exist.

- [ ] **Step 2: Implement (dispatch `kta-compose-developer`)**

**Derived inside `ChatScreen`, remembered on its inputs.**
- `val installed = installedEntries(entitledAppIds, bundled, apps)` (`List<AppEntry>?`).
- `val status = chatStatus(state, installed?.size)`.

**Top bar** (spec §2.1).
- Leading `AgentAvatar(thinking = state.streaming, size = 32.dp, contentDescription = null)`; the visible title names the agent.
- Title `stringResource(SdkR.string.superin_agent_name)` in `titleMedium`.
- Status line in `labelSmall` / `onSurfaceVariant`, with `semantics { liveRegion = LiveRegionMode.Polite }`:
  - `Ready(n)` → `pluralStringResource(R.plurals.chat_status_ready, n, n)`.
  - `Ready(null)` → `stringResource(R.string.chat_status_ready_plain)`.
  - `Thinking` → `R.string.chat_thinking`.
  - `Using(tool)` → `stringResource(R.string.chat_status_using, name)`. `name` is the catalogue name of `appIdOfTool(tool, bundled.keys + apps.map { it.id })`, falling back to that entry's `titleRes`, then to the raw tool.
- Remove the old 8 dp tertiary dot.
- History and new-chat actions are unchanged: disabled while streaming.

**Composer** (spec §2.4).
- One pill: `Surface(color = surfaceContainerHigh, shape = shapes.extraLarge)`, min height 56 dp, `padding(Spacing.screenMargin)` outside.
- Inside, a `Row(verticalAlignment = Bottom)`:
  - a transparent `TextField` with `weight(1f)`, placeholder `R.string.chat_input_placeholder`, max 6 lines;
  - then the send `FilledIconButton`: 40 dp `primary` circle, 48 dp target, disabled while streaming or blank.
- Keep the `focusRequester` from Task 4.
- **Enter sends.** `Modifier.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Enter && !e.isShiftPressed) { if (!streaming && draft.isNotBlank()) send(); true } else false }`. Shift+Enter falls through and inserts a newline.
- The `+` button is NOT added here. It arrives with the apps sheet in Task 7, so no control exists without an action.

**Quota.** The exhausted state becomes a card (spec §2.3). Keep the `QuotaLine` selection logic and the `AnimatedContent` exactly as they are: key, transition and the Spacer for "no row".
- **Low line (`out == false`):** today's `QuotaRow`, unchanged.
- **Exhausted (`out == true`):** a `QuotaCard`.
  - Container `surfaceContainerLowest`, 1 dp `outlineVariant` border, `shapes.large`, horizontal `Spacing.screenMargin`.
  - Content: `Row(MascotArt(MascotPose.Oops, Modifier.size(56.dp)), Column(weight 1f) { … })`. The column holds:
    1. `line.text` in `bodyMedium`, with the existing polite live region.
    2. When `installed` is non-empty: `R.string.chat_quota_apps_still_work` in `labelMedium` / `onSurfaceVariant`, then a `FlowRow` of `AssistChip`s, one per installed app. Each chip has a leading 18 dp `AppGlyph` in the app's accent colour and the catalogue name (or `titleRes`) as its label, `onClick = { onOpen(AppRegistry.routeOf(entry.appId)) }` and `minimumInteractiveComponentSize()`.
    3. Upgrade `TextButton` unless premium, aligned end.

**Strings.**
- Delete `chat_title` and `chat_status_ready` in both locales, and repoint `CopyReplyButton` to `SdkR.string.superin_agent_name`.
- Add to `values/`:
  ```xml
  <plurals name="chat_status_ready">
      <item quantity="one">%d app · Ready</item>
      <item quantity="other">%d apps · Ready</item>
  </plurals>
  <string name="chat_status_ready_plain">Ready</string>
  <string name="chat_status_using">Using %1$s…</string>
  <string name="chat_quota_apps_still_work">Your apps still work:</string>
  ```
- Add to `values-vi/`:
  ```xml
  <plurals name="chat_status_ready">
      <item quantity="other">%d app · Sẵn sàng</item>
  </plurals>
  <string name="chat_status_ready_plain">Sẵn sàng</string>
  <string name="chat_status_using">Đang dùng %1$s…</string>
  <string name="chat_quota_apps_still_work">Các app của bạn vẫn dùng được:</string>
  ```
- Change `chat_input_placeholder` to "Ask Superin anything…" / "Hỏi Superin bất cứ điều gì…".

**Previews.** Keep every existing preview compiling and add "Chat, quota exhausted with apps". Previews may pass `TestAppEntry`-like preview data only if such a preview entry already exists in main code (`StoreScreen.kt`'s `PreviewAppEntry`). Otherwise show the card with no app chips.

- [ ] **Step 3: Run the tests**

Run: `./gradlew :app:testDebugUnitTest --tests "com.superin.app.chat.*" --tests "com.superin.app.ShellNavigationTest"`
Expected: PASS.

- [ ] **Step 4: Format, commit**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_composable_strings.py
git add app/src/main/kotlin/com/superin/app/chat app/src/main/kotlin/com/superin/app/MainActivity.kt app/src/main/res app/src/test/kotlin/com/superin/app/chat
git commit -m "feat(chat): Superin's top bar with a live status, the pill composer, and a quota card that keeps apps a tap away

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 6: A turn — bubble-less agent replies, labelled steps, thinking

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatBubble.kt`, `app/src/main/kotlin/com/superin/app/chat/ChatToolTrace.kt`, `app/src/main/kotlin/com/superin/app/chat/ChatScreen.kt`
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatViewModel.kt` (delete `elapsedMs`, `startedAt`, `elapsedTotalMs`, `appNameForTool`)
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatMarkdown.kt` (previews only, if they call a changed signature)
- Modify: `app/src/main/res/values/strings.xml`, `app/src/main/res/values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/chat/ChatScreenTest.kt`, `app/src/test/kotlin/com/superin/app/chat/ChatViewModelTest.kt`

**Interfaces:**
- Consumes: `stepLabel`, `StepLabel`, `appsUsed`, `appIdOfTool` (Task 3); `AgentAvatar`, `SectionHeader` (Task 1).
- Produces:
  - `ToolStep(tool: String, ok: Boolean? = null)`; `elapsedMs` is removed.
  - `ChatBubble(message, entitledAppIds, bundled, apps, onOpen, thinking: Boolean)`.

- [ ] **Step 1: Write the failing tests**

In `ChatScreenTest.kt`:
- Rewrite the trace tests onto the new labels. Keep each test's intent and replace its expected text:
  - `a running tool call is on screen while it runs` → the running step reads `string(R.string.chat_status_using, <app name or raw tool>)`.
  - `the trace header names the app, not the tool` → the apps row reads `string(R.string.chat_apps_used, "Viec can lam")`.
  - `the trace header falls back to the tool name when no app claims it` → `string(R.string.chat_apps_used, "todo.add")`.
  - `a finished trace keeps its identifiers behind the header` → after the turn finishes, the steps collapse behind the apps row. Tapping the row shows the step label.
  - `a failure a later call recovered does not shout` and `a tool call the stream abandons is shown as failed` → a failed step reads `string(R.string.chat_step_failed, <name>)`.
- Add:

```kotlin
@Test
fun `a step reads the plugin's own label once its call succeeds`() {
    // ScriptedChatApi: tool_started todo.add, tool_finished todo.add ok=true, text "Done".
    // bundled = mapOf("todo" to an AppEntry whose toolLabel("todo.add") = R.string.<any app string>).
    // Use TestAppEntry if it can be configured; otherwise a local object : AppEntry in the test
    // returning a string id from com.superin.app.R that exists (e.g. R.string.action_open).
    // Expand the apps row, assert the label text is displayed.
}

@Test
fun `a turn with two cards groups them under done`() {
    // Script two `card` events; assert pluralString(R.plurals.chat_cards_done, 2, 2) is displayed.
}

@Test
fun `before the first reply event, Superin is shown thinking`() {
    // ScriptedChatApi with hang and no events: after send, the three-dot row is present:
    // its content description string(R.string.cd_superin_thinking) is displayed.
}
```

In `ChatViewModelTest.kt`:
- Delete the `appNameForTool` and `elapsedTotalMs` tests (≈ lines 880–935).
- Rewrite `a finished tool resolves its step and records the elapsed time` to assert only the resolution: `ok = true`, with no elapsed value.

Run: `./gradlew :app:testDebugUnitTest --tests "com.superin.app.chat.*"`
Expected: FAIL. The strings and behaviours do not exist.

- [ ] **Step 2: Implement (dispatch `kta-compose-developer` for the composables)**

**ViewModel cleanup** (no Compose).
- `ToolStep` keeps only `tool` and `ok`.
- `resolveStep(steps, tool, ok)` loses `elapsedMs`.
- Remove `startedAt` and every `now()` read used only for elapsed time. The `now` clock still stamps messages, so keep the parameter.
- Delete `appNameForTool` and `elapsedTotalMs`.
- Update the KDoc on `ToolStep`: it is labelled by `stepLabel` now, not "framed rather than prettified".

**User bubble** (spec §2.3).
- `primaryFixed` / `onPrimaryFixed`, `RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 6.dp, bottomStart = 20.dp)`.
- Max width 85%, right-aligned, selectable, timestamp below.

**Agent turn.** No bubble; it spans the full width.
- `Row(verticalAlignment = Top) { AgentAvatar(thinking = thinking, size = 24.dp, contentDescription = null); Spacer(Spacing.sm); Column(weight 1f, spacedBy(Spacing.sm)) { … } }`. The column holds, in order:
  1. **Apps row**, only if `steps` is non-empty. A `Row` with `heightIn(min = 48.dp)`:
     - Up to three 20 dp accent tiles with `AppGlyph`, for the ids in `appsUsed(steps, ids)` that are app ids.
     - Text `stringResource(R.string.chat_apps_used, names.joinToString(" · "))`. Names are catalogue name, then entry `titleRes`, then raw tool.
     - A chevron when togglable.
     - Same pinned-open rule as today: open while a step is unresolved or the turn has no text. Same `clickable(role = Button)` + `stateDescription` (`chat_trace_steps_shown`/`_hidden`) when togglable.
  2. **Steps** (`AnimatedVisibility`). One row per step:
     - Running: the spinning `superin_ic_progress_activity` in `primary` + `stringResource(R.string.chat_status_using, appName)`.
     - Succeeded: `superin_ic_check_circle` in `tertiary` + the `StepLabel` text. `Known` is `stringResource(res)`; `UsedApp`/`Raw` is `stringResource(R.string.chat_apps_used, name)`.
     - Failed: `superin_ic_error` in `error` + `stringResource(R.string.chat_step_failed, appName)` in `error`, at the same type size as the others.
     - No elapsed time and no status pills.
  3. **Text.** `MarkdownBubbleText(body)` directly on the surface, with no Card, inside `SelectionContainer`.
  4. **Thinking dots.** When `thinking`, a `ThinkingDots()` row: three 6 dp `onSurfaceVariant` circles whose alpha cycles in sequence. Use `rememberInfiniteTransition` only when `ValueAnimator.areAnimatorsEnabled()`; otherwise three static dots. It carries `semantics { contentDescription = stringResource(R.string.cd_superin_thinking) }`.
  5. **Cards.** When ≥ 2: a `SectionHeader(pluralStringResource(R.plurals.chat_cards_done, n, n))` above them. Each card stays today's `ChatCardItem`; R3 restyles cards.
  6. **Action row.** Timestamp + `CopyReplyButton` when there is text.

**`thinking` for a bubble** = `state.streaming && message is the last visible message && message.text.isBlank()`. Compute it in `ChatScreen` and pass it in.

**Pending turn.** Replace `TypingIndicator`: while `state.streaming` and the last visible message is the user's (no reply bubble yet), render a pending agent turn: the avatar thinking plus `ThinkingDots`, with no other content.

**Entry motion.** Add `Modifier.animateItem()` to each `LazyColumn` item (spec §9 message entry). `ponytail:` fade + placement only; the 8 dp rise is skipped.

**Strings.**
- Delete from both locales: `chat_tool_running`, `chat_tool_done`, `chat_tool_failed`, `chat_tool_elapsed`, `chat_trace_header`, `chat_trace_header_pending`, `chat_trace_steps`. Keep `chat_trace_steps_shown`/`_hidden`.
- Add to `values/`:
  ```xml
  <string name="chat_apps_used">Used %1$s</string>
  <string name="chat_step_failed">Couldn\'t finish · %1$s</string>
  <string name="cd_superin_thinking">Superin is thinking</string>
  <plurals name="chat_cards_done">
      <item quantity="one">Done · %d action</item>
      <item quantity="other">Done · %d actions</item>
  </plurals>
  ```
- Add to `values-vi/`:
  ```xml
  <string name="chat_apps_used">Đã dùng %1$s</string>
  <string name="chat_step_failed">Chưa hoàn tất · %1$s</string>
  <string name="cd_superin_thinking">Superin đang nghĩ</string>
  <plurals name="chat_cards_done">
      <item quantity="other">Xong · %d thao tác</item>
  </plurals>
  ```

**Previews.** Update the transcript previews: a turn with a running step, a finished turn with two cards, a failed step, the pending turn, and dark.

- [ ] **Step 3: Run the tests**

Run: `./gradlew :app:testDebugUnitTest --tests "com.superin.app.chat.*" --tests "com.superin.app.ShellNavigationTest" --tests "com.superin.app.ChatCardRoutingTest"`
Expected: PASS.

- [ ] **Step 4: Format, commit**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_composable_strings.py
git add app/src/main/kotlin/com/superin/app/chat app/src/main/res app/src/test/kotlin/com/superin/app/chat
git commit -m "feat(chat): bubble-less agent turns with labelled steps, a thinking avatar, and grouped results

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 7: The empty chat and the apps sheet

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatScreen.kt`
- Create: `app/src/main/kotlin/com/superin/app/chat/ChatAppsSheet.kt`
- Modify: `app/src/main/kotlin/com/superin/app/MainActivity.kt` (the `ChatRoute` call gains `pendingInstalls`, `givenName`, `onInstall`, `onBrowseStore`)
- Modify: `app/src/main/res/values/strings.xml`, `app/src/main/res/values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/chat/ChatScreenTest.kt`, `app/src/test/kotlin/com/superin/app/ShellNavigationTest.kt` (only its `ChatRoute` wiring, if constructed there)

**Interfaces:**
- Consumes:
  - `suggestions`, `Suggestion`, `partOfDay`, `installedEntries`, `installableEntries` (Task 3).
  - `IllustratedState`, `SectionHeader`, `SuggestionCard`, `MascotArt` (Task 1).
  - `UserIdentity.givenName` (Task 3).
  - `StoreViewModel.install(appId)`. A premium app routes to the paywall through the existing `openBilling` collector in `Shell`.
  - `StoreContent.pending`.
- Produces:
  ```kotlin
  fun ChatRoute(
      vm: ChatViewModel,
      entitledAppIds: Set<String>?,
      bundled: Map<String, AppEntry>,
      apps: List<StoreAppOut>,
      pendingInstalls: Set<String>,
      entitlement: EntitlementOut?,
      givenName: String?,
      focusComposer: Int,
      onOpen: (route: String) -> Unit,
      onUpgrade: () -> Unit,
      onInstall: (appId: String) -> Unit,
      onBrowseStore: () -> Unit,
  )
  ```
  `ChatScreen` gains the same four parameters (`pendingInstalls`, `givenName`, `onInstall`, `onBrowseStore`).

- [ ] **Step 1: Write the failing tests**

In `ChatScreenTest.kt`:
- Replace the starter-chip tests (`an empty transcript gets the empty state`, `tapping a starter prompt fills the composer, and does not send`, `one message is enough to retire the empty state`) with:

```kotlin
@Test
fun `an empty chat greets the user by name`() {
    // render with givenName = "Linh"; assert one of the three greeting strings with "Linh"
    // is displayed: compute the expected one from LocalTime.now().hour via partOfDay(),
    // mapping Morning/Afternoon/Evening to chat_greeting_morning/_afternoon/_evening.
}

@Test
fun `with no name the greeting stands alone`() {
    // givenName = null -> the matching chat_greeting_*_plain string.
}

@Test
fun `a fill prompt fills an empty composer and does not send`() {
    // bundled TestAppEntry-like entry with prompts = [AppPrompt(R.string.<x>, sendNow = false)],
    // installed+entitled. Tap the suggestion card; assert hasSetTextAction() and hasText(text);
    // the greeting is still displayed (no turn started).
}

@Test
fun `a send-now prompt starts a turn`() {
    // prompt with sendNow = true: tap the card; the user bubble with that text is displayed.
}

@Test
fun `one message is enough to retire the empty state`() {
    // as today, asserting the greeting is gone.
}

@Test
fun `Superin can also offers an app that is not installed, and Install asks for it`() {
    // catalogue: one installed, one not-installed bundled app; tap "Install" on the latter;
    // assert onInstall received its id.
}

@Test
fun `the plus button opens the apps sheet with each app's prompts`() {
    // tap the + (cd string(R.string.cd_open_apps)); assert the sheet title and the app's
    // first prompt text are displayed; tap "Browse Store" -> onBrowseStore called.
}

@Test
fun `with no apps the sheet invites the first one`() {
    // no installed apps: open the sheet; string(R.string.chat_apps_empty_title) displayed.
}
```

The tests need two string ids that exist in `:app`. Use `com.superin.app.R.string.action_open` for the prompt text, and a second existing string if two are needed. Robolectric resolves real resources, which keeps the tests hermetic.

Run: `./gradlew :app:testDebugUnitTest --tests "com.superin.app.chat.ChatScreenTest"`
Expected: FAIL.

- [ ] **Step 2: Implement (dispatch `kta-compose-developer`)**

**Draft type.**
- `draft` becomes `TextFieldValue`.
- `fillDraft(text)` sets `TextFieldValue(text, TextRange(text.length))` only when the current draft is blank, then requests composer focus.
- `sendPrompt(text)` calls `onSend(text)` when not streaming.
- Prompt taps (suggestion cards and sheet chips) resolve the string, then go to `sendNow ? sendPrompt : fillDraft`.

**Empty conversation** (spec §2.6). A scrollable centred `Column` with `verticalScroll`, in place of today's `ChatEmptyState`:
1. `MascotArt(if (installed.isNullOrEmpty()) MascotPose.Present else MascotPose.Listen, Modifier.size(120.dp))`.
2. The greeting in `headlineMedium`:
   - `partOfDay(remember { LocalTime.now().hour })` selects `chat_greeting_{morning,afternoon,evening}` with `givenName`.
   - Without a name, the `_plain` variant.
3. `R.string.chat_empty_prompt` in `bodyLarge` / `onSurfaceVariant`.
4. Up to 4 `SuggestionCard`s in a 2-column grid: rows of two `SuggestionCard(Modifier.weight(1f))`, `spacedBy(Spacing.sm)`. Do not nest a lazy grid inside a scroll.
   - Source: `suggestions(installed.orEmpty(), remember { LocalDate.now().dayOfYear }, CROSS_APP_PROMPTS)`, with `private val CROSS_APP_PROMPTS = listOf(AppPrompt(R.string.chat_prompt_plan_day, sendNow = true), AppPrompt(R.string.chat_prompt_week, sendNow = true))`.
   - Each card's `leading` is a 28 dp accent tile with the app glyph. A cross-app card gets `AgentAvatar(thinking = false, size = 28.dp, contentDescription = null)`.
5. **"Superin can also…"** when `installableEntries(bundled, apps)` is non-empty: a `SectionHeader(R.string.chat_can_also)`, then one row per app:
   - 40 dp accent tile + glyph; name (`titleSmall`), with a `store_badge_premium` pill when `premium`; tagline `stringResource(bundled.getValue(id).descriptionRes)` (`bodySmall`, `onSurfaceVariant`).
   - Trailing: `FilledTonalButton(R.string.action_install)` → `onInstall(id)`, or a 24 dp `CircularProgressIndicator` while `id in pendingInstalls`.

**`+` and the apps sheet** (spec §2.5).
- The composer gains a leading `IconButton` (48 dp) with `superin_ic_add` and description `R.string.cd_open_apps`, enabled while not streaming. It sets a `rememberSaveable` `appsSheetOpen` flag.
- `ChatAppsSheet(installed, apps, onPrompt, onBrowseStore, onDismiss)` in the new file is a `ModalBottomSheet` (`containerColor = surfaceContainerHigh`).
- **With installed apps:**
  - Title `R.string.chat_apps_sheet_title` in `titleMedium`.
  - Per app: a `Row(40 dp accent tile + glyph, name titleSmall)`, then a `FlowRow` of the first two prompts as `SuggestionChip`s with `PillShape` and `minimumInteractiveComponentSize()`. Tap → `onPrompt(prompt)` and dismiss.
  - Last, a "Browse Store" `ListItem`-style row (storefront icon + `R.string.chat_browse_store`) → `onBrowseStore()` and dismiss.
- **With none:** `IllustratedState(MascotPose.Present, stringResource(R.string.chat_apps_empty_title), body = stringResource(R.string.chat_apps_empty_body), artSize = 96.dp, action = { Button(onBrowseStore) { Text(R.string.chat_browse_store) } })`.

**Shell wiring** (`MainActivity.kt`):
- `pendingInstalls = (storeState as? ScreenState.Data)?.value?.pending.orEmpty()`.
- `givenName = remember(identityStore) { identityStore.load().givenName }`. `identityStore` must reach `Shell`: add it as a `Shell` parameter, passed from `MainActivity`, and keep the JVM test that constructs `Shell` compiling.
- `onInstall = storeViewModel::install`.
- `onBrowseStore = { navController.openTab("store") }`.

**Strings.**
- Delete `chat_empty_title`, `chat_empty_body` and `chat_starter_remind/_task/_draft` (both locales).
- Add to `values/`:
  ```xml
  <string name="chat_greeting_morning">Good morning, %1$s</string>
  <string name="chat_greeting_afternoon">Good afternoon, %1$s</string>
  <string name="chat_greeting_evening">Good evening, %1$s</string>
  <string name="chat_greeting_morning_plain">Good morning</string>
  <string name="chat_greeting_afternoon_plain">Good afternoon</string>
  <string name="chat_greeting_evening_plain">Good evening</string>
  <string name="chat_empty_prompt">What can I help with?</string>
  <string name="chat_prompt_plan_day">Plan my day tomorrow</string>
  <string name="chat_prompt_week">What\'s on my plate this week?</string>
  <string name="chat_can_also">Superin can also…</string>
  <string name="chat_apps_sheet_title">Your apps</string>
  <string name="chat_browse_store">Browse Store</string>
  <string name="chat_apps_empty_title">Give Superin its first app</string>
  <string name="chat_apps_empty_body">Each app you install gives Superin a new ability.</string>
  <string name="cd_open_apps">Show your apps</string>
  ```
- Add to `values-vi/`:
  ```xml
  <string name="chat_greeting_morning">Chào buổi sáng, %1$s</string>
  <string name="chat_greeting_afternoon">Chào buổi chiều, %1$s</string>
  <string name="chat_greeting_evening">Chào buổi tối, %1$s</string>
  <string name="chat_greeting_morning_plain">Chào buổi sáng</string>
  <string name="chat_greeting_afternoon_plain">Chào buổi chiều</string>
  <string name="chat_greeting_evening_plain">Chào buổi tối</string>
  <string name="chat_empty_prompt">Mình có thể giúp gì cho bạn?</string>
  <string name="chat_prompt_plan_day">Lên kế hoạch cho ngày mai của mình</string>
  <string name="chat_prompt_week">Tuần này mình có những việc gì?</string>
  <string name="chat_can_also">Superin còn có thể…</string>
  <string name="chat_apps_sheet_title">App của bạn</string>
  <string name="chat_browse_store">Xem Cửa hàng</string>
  <string name="chat_apps_empty_title">Cài app đầu tiên cho Superin</string>
  <string name="chat_apps_empty_body">Mỗi app bạn cài sẽ cho Superin thêm một khả năng mới.</string>
  <string name="cd_open_apps">Hiện các app của bạn</string>
  ```

**Previews.**
- Empty chat with two apps and one installable app.
- Empty chat with no apps.
- The apps sheet populated and empty.
- Each of the above in dark.

- [ ] **Step 3: Run the tests**

Run: `./gradlew :app:testDebugUnitTest --tests "com.superin.app.chat.*" --tests "com.superin.app.ShellNavigationTest"`
Expected: PASS.

- [ ] **Step 4: Format, commit**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_composable_strings.py
git add app/src/main/kotlin/com/superin/app/chat app/src/main/kotlin/com/superin/app/MainActivity.kt app/src/main/res app/src/test/kotlin/com/superin/app
git commit -m "feat(chat): an empty chat that greets and suggests, and a + sheet of each app's prompts

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 8: The history sheet — dated groups and delete

**Files:**
- Modify: `app/src/main/kotlin/com/superin/app/chat/ChatHistorySheet.kt`, `app/src/main/kotlin/com/superin/app/chat/ChatScreen.kt` (pass `onDeleteConversation`)
- Modify: `app/src/main/res/values/strings.xml`, `app/src/main/res/values-vi/strings.xml`
- Test: `app/src/test/kotlin/com/superin/app/chat/ChatScreenTest.kt`

**Interfaces:**
- Consumes: `groupHistory`, `HistoryBucket` (Task 3); `ChatViewModel.deleteConversation` (Task 2); `SectionHeader`, `IllustratedState` (Task 1).
- Produces: `ChatScreen(…, onDeleteConversation: (conversationId: String) -> Unit, …)`, wired in `ChatRoute` to `vm::deleteConversation`.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test
fun `history rows sit under their day`() {
    // ScriptedChatApi page with one conversation updated now and one 30 days ago;
    // openHistory(vm); assert string(R.string.chat_history_today) and
    // string(R.string.chat_history_older) are displayed.
}

@Test
fun `long-press asks before deleting, and confirming deletes`() {
    // openHistory with one titled row; performTouchInput { longClick() } on the row's title;
    // assert string(R.string.chat_history_delete_title) dialog text displayed; click
    // string(R.string.chat_history_delete); assert the fake recorded deleteConversation(id)
    // and the row is gone.
}

@Test
fun `cancelling the dialog keeps the conversation`() {
    // same, click string(R.string.action_cancel); fake recorded nothing; row still displayed.
}

@Test
fun `the delete action is reachable without a long-press`() {
    // The row exposes an accessibility custom action / onLongClickLabel named
    // string(R.string.chat_history_delete): assert via SemanticsMatcher on
    // SemanticsActions.OnLongClick label.
}
```

`ScriptedChatApi.deleteConversation` must record ids for these tests; extend it from Task 2's `Unit` body to record into a list.

Run: `./gradlew :app:testDebugUnitTest --tests "com.superin.app.chat.ChatScreenTest"`
Expected: FAIL.

- [ ] **Step 2: Implement (dispatch `kta-compose-developer`)**

**Sheet.**
- `ModalBottomSheet(containerColor = surfaceContainerHigh)`. The title stays `chat_history_title` (`titleMedium`).
- The list keeps the `ScreenContent` states and the inline-error slot exactly as they are.

**Groups.**
- `groupHistory(content.items, now = remember { System.currentTimeMillis() }, zone = ZoneId.systemDefault())`.
- In the `LazyColumn`, for each group: an `item { SectionHeader(label) }` followed by the group's rows.
- Labels: `chat_history_today`, `_yesterday`, `_week`, `_older`.
- The load-more row stays last.

**Row.**
- `combinedClickable(role = Role.Button, onClick = { onSelect(id) }, onLongClick = { confirmId = id }, onLongClickLabel = stringResource(R.string.chat_history_delete))`.
- Title (or the untitled placeholder) in `bodyLarge`, max 1 line, ellipsis. Relative time in `labelSmall` / `onSurfaceVariant`.
- `padding(vertical = Spacing.md)`.

**Confirm.**
- `confirmId: String?` is held with `rememberSaveable` in the sheet.
- When it is non-null, an `AlertDialog`:
  - title `chat_history_delete_title`, text `chat_history_delete_body`;
  - confirm `TextButton(R.string.chat_history_delete, contentColor = error)` → `onDelete(id)`, `confirmId = null`;
  - dismiss `TextButton(R.string.action_cancel)`.

**Empty.** `IllustratedState(MascotPose.Rest, stringResource(R.string.chat_history_empty), artSize = 96.dp)` replaces `SuperinEmpty`.

**Strings.**
- Add to `values/`:
  ```xml
  <string name="chat_history_today">Today</string>
  <string name="chat_history_yesterday">Yesterday</string>
  <string name="chat_history_week">Previous 7 days</string>
  <string name="chat_history_older">Older</string>
  <string name="chat_history_delete">Delete conversation</string>
  <string name="chat_history_delete_title">Delete this conversation?</string>
  <string name="chat_history_delete_body">Its messages will be deleted from your account.</string>
  ```
- Add to `values-vi/`:
  ```xml
  <string name="chat_history_today">Hôm nay</string>
  <string name="chat_history_yesterday">Hôm qua</string>
  <string name="chat_history_week">7 ngày trước</string>
  <string name="chat_history_older">Cũ hơn</string>
  <string name="chat_history_delete">Xoá cuộc trò chuyện</string>
  <string name="chat_history_delete_title">Xoá cuộc trò chuyện này?</string>
  <string name="chat_history_delete_body">Toàn bộ tin nhắn trong đó sẽ bị xoá khỏi tài khoản của bạn.</string>
  ```

**Previews.** The history preview gains rows across three buckets. Add a preview with the confirm dialog open if it is reachable from a parameter; otherwise skip it and say so in the report.

- [ ] **Step 3: Run the tests**

Run: `./gradlew :app:testDebugUnitTest --tests "com.superin.app.chat.*"`
Expected: PASS.

- [ ] **Step 4: Format, commit**

```bash
./gradlew ktlintFormat
uv run python tools/lint/check_composable_strings.py
git add app/src/main/kotlin/com/superin/app/chat app/src/main/res app/src/test/kotlin/com/superin/app/chat
git commit -m "feat(chat): history grouped by day, with long-press delete behind a confirm

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```

---

### Task 9: Spec bookkeeping and the full gates

**Files:**
- Modify: `docs/superpowers/specs/2026-10-03-agent-superapp-redesign-design.md` (§8.5, §11)

- [ ] **Step 1: Record the refinements in the spec**

- **§11 table rows.**
  - R2 row: append "; `DELETE /v1/conversations/{id}` (§8.5, minus activity rows)".
  - R5 row: change "§8.5" to "§8.5's activity-row deletion".
- **§2.6 item 2.** After "Name: the given name parsed from the stored Google identity", insert: "(Google's `givenName`, stored at sign-in — never parsed from the display name, whose order varies by culture)".
- **§2.3 quota bullet.** Replace *You've used this month's messages* with: *You've used all your messages for this plan* (the allowance window is not calendar-aligned).

- [ ] **Step 2: Run every gate**

```bash
uv run ruff check && uv run ruff format --check
docker run -d --rm --name superin-r2-mongo -p 27019:27017 mongo:7
SUPERIN_MONGODB_URI=mongodb://localhost:27019 uv run pytest -v
docker stop superin-r2-mongo
uv run python tools/lint/check_isolation.py
uv run python tools/lint/check_composable_strings.py
export JAVA_HOME="/c/Program Files/Amazon Corretto/jdk21.0.2_13"
./gradlew :app:assembleDebug :app:testDebugUnitTest :platform-sdk:testDebugUnitTest :apps-todo-ui:testDebugUnitTest :apps-reminders-ui:testDebugUnitTest :apps-notes-ui:testDebugUnitTest --continue
```
Expected: all green.

- [ ] **Step 3: Commit**

```bash
git add docs/superpowers/specs/2026-10-03-agent-superapp-redesign-design.md
git commit -m "docs(design): R2 refinements — conversation delete moves to R2, given name and quota copy

Co-Authored-By: Claude Opus 5.5 (1M context) <noreply@anthropic.com>"
```
