package com.superin.app.chat

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.speech.RecognizerIntent
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.core.app.ActivityOptionsCompat
import com.superin.app.R
import com.superin.app.TestAppEntry
import com.superin.platform.sdk.ApiError
import com.superin.platform.sdk.ApiException
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.InMemoryTokenStore
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.ChatAnswer
import com.superin.platform.sdk.generated.ChatAsk
import com.superin.platform.sdk.generated.ChatAskOption
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.ChatEvent
import com.superin.platform.sdk.generated.ConversationPage
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.generated.MessageOut
import com.superin.platform.sdk.generated.MessagePage
import com.superin.platform.sdk.generated.ReportRequest
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.LocalChromeInsets
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalTime
import java.util.Date
import com.superin.platform.sdk.R as SdkR

/**
 * A copy of ChatViewModelTest's fake rather than a shared one: that file's scripts whole
 * turns, this one only ever needs a couple of events and a way to hold the stream open.
 * Sharing it would mean one fake carrying the union of both tests' needs.
 *
 * Named apart from that one because both files are now in `com.superin.app.chat`, and two
 * top-level `FakeChatApi` classes in one package are a redeclaration even when both are
 * `private` -- the divergence is deliberate, so the name says which is which.
 */
private class ScriptedChatApi(
    private val script: List<ChatEvent> = emptyList(),
    // Never completed. "The tool is still running" is then a fact about the
    // stream, not an artefact of a scheduler the test declines to advance, so
    // waitForIdle() can settle the UI and the spinner is still legitimately up.
    // Same idiom as StoreScreenTest.installNeverAnswers.
    private val hang: CompletableDeferred<Unit>? = null,
    private val page: ConversationPage? = null,
    private val transcripts: Map<String, List<MessageOut>> = emptyMap(),
    private val messagesFail: Throwable? = null,
    // Holds a transcript load in flight, so a test can look at the screen while it is slow.
    private val messagesGate: CompletableDeferred<Unit>? = null,
) : ChatApi {
    val deleted = mutableListOf<String>()
    val loaded = mutableListOf<String>()

    override fun send(
        message: String,
        conversationId: String?,
        clientMessageId: String?,
        answer: ChatAnswer?,
    ): Flow<ChatEvent> = flow {
        script.forEach { emit(it) }
        hang?.await()
    }

    // One page is all a screen test needs: the load-more row's *presence* is what it
    // checks, and the paging behind the row is ChatViewModelTest's business.
    override suspend fun conversations(cursor: String?, limit: Int?) =
        page ?: throw NotImplementedError("no history scripted")

    override suspend fun messages(conversationId: String, cursor: String?, limit: Int?): MessagePage {
        loaded += conversationId
        messagesGate?.await()
        messagesFail?.let { throw it }
        return MessagePage(transcripts.getValue(conversationId))
    }

    override suspend fun deleteConversation(conversationId: String) {
        deleted += conversationId
    }

    override suspend fun report(messageId: String, reason: ReportRequest.Reason, note: String?) = Unit
}

private val testPlatform =
    PlatformContext(
        PlatformHttp(
            "http://localhost",
            InMemoryTokenStore(),
            MockEngine {
                respondError(HttpStatusCode.NotFound)
            },
        ),
    )

/** A plugin that labels `todo.add`, with any string that exists. */
private object LabelledEntry : AppEntry {
    override val appId = "todo"
    override val titleRes = R.string.test_app_todo
    override val iconRes = SdkR.drawable.superin_ic_extension
    override val descriptionRes = R.string.chat_apps_empty_body

    override fun toolLabel(tool: String): Int? = if (tool == "todo.add") R.string.action_open else null

    @androidx.compose.runtime.Composable
    override fun Content(platform: com.superin.platform.sdk.PlatformContext, params: Map<String, String>) = Unit
}

/** An installed app with one prompt, any string that exists. */
private class PromptedEntry(
    override val appId: String,
    sendNow: Boolean,
    more: List<AppPrompt> = emptyList(),
) : AppEntry {
    override val titleRes = R.string.app_name
    override val iconRes = SdkR.drawable.superin_ic_extension
    override val descriptionRes = R.string.chat_apps_empty_body
    override val prompts = listOf(AppPrompt(R.string.action_open, sendNow)) + more

    @androidx.compose.runtime.Composable
    override fun Content(platform: com.superin.platform.sdk.PlatformContext, params: Map<String, String>) = Unit
}

/** The catalogue entry the trace header derives "Viec can lam" from, via the `todo_` tool prefix. */
private val todoApp = StoreAppOut(
    id = "todo",
    name = "Viec can lam",
    icon = "",
    premium = false,
    installed = true,
)

/**
 * The tool trace is the one part of a turn that exists to be *looked* at while it
 * happens, and it is reachable by no unit test: `ChatViewModelTest` proves the
 * steps land in `ChatUiState`, and the screen then decided on its own which
 * messages to draw. A steps-only bubble (which is every bubble, for the whole
 * duration of a first-round tool call) was dropped by that filter, so the spinner
 * the trace exists to show was never on screen. Hence a screen test.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ChatScreenTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule val compose = createComposeRule(dispatcher)

    private val toolNeverFinishes = CompletableDeferred<Unit>()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    // Resolved, not hard-coded: res/values-vi translates these and a hermetic
    // test must not depend on the JVM's default locale.
    private fun string(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    // Two numbers, not one by accident: `quantity` only picks the form, and a plural whose
    // visible number is not its count is ordinary, so getQuantityString keeps them apart.
    private fun pluralString(id: Int, quantity: Int, vararg args: Any) =
        RuntimeEnvironment.getApplication().resources.getQuantityString(id, quantity, *args)

    private fun render(
        vm: ChatViewModel,
        apps: List<StoreAppOut> = emptyList(),
        bundled: Map<String, AppEntry> = emptyMap(),
        givenName: String? = null,
        entitledAppIds: Set<String>? = bundled.keys,
    ) {
        compose.setContent {
            SuperinTheme {
                ChatRoute(
                    vm,
                    platform = testPlatform,
                    entitledAppIds = entitledAppIds,
                    bundled = bundled,
                    apps = apps,
                    pendingInstalls = emptySet(),
                    entitlement = null,
                    givenName = givenName,
                    onUpgrade = {},
                    onOpen = {},
                    onInstall = {},
                    onBrowseStore = {},
                )
            }
        }
    }

    /**
     * Renders and sends one turn, so every assertion below has a transcript to look at.
     *
     * **Assert on the user's side of it, never on a reply's prose.** An assistant reply
     * goes through the Markdown renderer, which publishes no text semantics under
     * Robolectric: the bubble is in the tree and its text is not (verified by dumping
     * the semantics tree). A positive assertion on rendered reply text therefore fails
     * for the wrong reason, and — the real trap — a *negative* one (`assertDoesNotExist`,
     * "the empty state is gone", "nothing leaked between accounts") passes vacuously
     * whatever the screen actually shows. The user bubble, the trace rows and every
     * `stringResource` are plain `Text` and assert normally.
     */
    private fun show(
        vm: ChatViewModel,
        apps: List<StoreAppOut> = emptyList(),
        bundled: Map<String, AppEntry> = emptyMap(),
        entitledAppIds: Set<String>? = bundled.keys,
    ) {
        render(vm, apps, bundled, entitledAppIds = entitledAppIds)
        vm.send("thêm việc")
        compose.waitForIdle()
    }

    private fun notesApp(installed: Boolean) = StoreAppOut(
        id = "notes",
        name = "Notes",
        icon = "",
        premium = false,
        installed = installed,
        entitled = installed,
    )

    private fun suggestion(vararg ids: String) = ChatUiState(
        messages = listOf(
            ChatMessage("take a note", fromUser = true, id = "u1"),
            ChatMessage("", fromUser = false, id = "a1", suggestedApps = ids.toList()),
        ),
    )

    @Test
    fun `a suggested app that can be installed shows its card, and not now hides it`() {
        val state = mutableStateOf(suggestion("notes"))
        renderScreen(
            state,
            mutableStateOf(plan()),
            bundled = mapOf("notes" to TestAppEntry("notes")),
            apps = listOf(notesApp(installed = false)),
            onDismissSuggestion = { state.value = state.value.copy(dismissedSuggestions = setOf(it)) },
        )
        compose.onNodeWithText(string(R.string.chat_suggest_question, "Notes"), useUnmergedTree = true).assertExists()

        compose.onNodeWithText(string(R.string.chat_suggest_not_now)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.chat_suggest_question, "Notes"), useUnmergedTree = true)
            .assertDoesNotExist()
    }

    // The agent's turn is stamped a few hours after the user's so its time text is its own.
    private val agentAt = 1_800_000_000_000L
    private fun suggestionAt(vararg ids: String) = suggestion(*ids).let { s ->
        s.copy(messages = listOf(s.messages[0].copy(at = agentAt - 5 * 3_600_000L), s.messages[1].copy(at = agentAt)))
    }

    @Test
    fun `a suggestion-only turn for an app this build does not bundle draws no row at all`() {
        renderScreen(suggestionAt("notes"), null, apps = listOf(notesApp(installed = false)))
        compose.onNodeWithText(string(R.string.chat_suggest_question, "Notes"), useUnmergedTree = true)
            .assertDoesNotExist()
        compose.onAllNodesWithText(timeText(agentAt)).assertCountEquals(0)
    }

    @Test
    fun `waving off a suggestion-only turn removes its whole row`() {
        val state = mutableStateOf(suggestionAt("notes"))
        renderScreen(
            state,
            mutableStateOf(plan()),
            bundled = mapOf("notes" to TestAppEntry("notes")),
            apps = listOf(notesApp(installed = false)),
            onDismissSuggestion = { state.value = state.value.copy(dismissedSuggestions = setOf(it)) },
        )
        compose.onAllNodesWithText(timeText(agentAt)).assertCountEquals(1)

        compose.onNodeWithText(string(R.string.chat_suggest_not_now)).performClick()
        compose.waitForIdle()

        compose.onAllNodesWithText(timeText(agentAt)).assertCountEquals(0)
    }

    @Test
    fun `once the suggested app is installed, try again re-sends the message before it`() {
        val sent = mutableListOf<String>()
        val apps = mutableStateOf(listOf(notesApp(installed = false)))
        compose.setContent {
            SuperinTheme {
                ChatScreen(
                    state = suggestion("notes"),
                    platform = testPlatform,
                    entitledAppIds = setOf("notes"),
                    bundled = mapOf("notes" to TestAppEntry("notes")),
                    apps = apps.value,
                    pendingInstalls = emptySet(),
                    entitlement = null,
                    givenName = null,
                    onOpen = {},
                    onUpgrade = {},
                    onInstall = {},
                    onBrowseStore = {},
                    onSend = { sent += it },
                    onOpenHistory = {},
                    onCloseHistory = {},
                    onSelectConversation = {},
                    onDeleteConversation = {},
                    onLoadMoreHistory = {},
                    onLoadOlderMessages = {},
                    onNewConversation = {},
                    onComposerFocused = {},
                    onPrefillConsumed = {},
                    onDismissSuggestion = {},
                    onReport = { _, _, _ -> },
                    onNoticeShown = {},
                )
            }
        }
        apps.value = listOf(notesApp(installed = true))
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.chat_suggest_installed, "Notes"), useUnmergedTree = true).assertExists()
        compose.onNodeWithText(string(R.string.chat_suggest_try_again)).performClick()
        assertEquals(listOf("take a note"), sent)
    }

    @Test
    fun `only a stored reply offers the report button`() {
        val state = ChatUiState(
            messages = listOf(
                ChatMessage("stored", fromUser = false, id = "a1"),
                ChatMessage("still live", fromUser = false),
            ),
        )
        renderScreen(state, entitlement = null)

        compose.onAllNodesWithContentDescription(string(R.string.cd_copy_reply)).assertCountEquals(2)
        compose.onAllNodesWithContentDescription(string(R.string.cd_report_reply)).assertCountEquals(1)
    }

    @Test
    fun `reporting a reply needs a reason, then sends it with that reply's id`() {
        val reports = mutableListOf<Pair<String, ReportRequest.Reason>>()
        renderScreen(
            mutableStateOf(ChatUiState(messages = listOf(ChatMessage("stored", fromUser = false, id = "a1")))),
            mutableStateOf(null),
            onReport = { id, reason, _ -> reports += id to reason },
        )

        compose.onNodeWithContentDescription(string(R.string.cd_report_reply)).performClick()
        compose.onNodeWithText(string(R.string.chat_report_title)).assertIsDisplayed()
        val send = compose.onNodeWithText(string(R.string.chat_report_send))
        send.assertIsNotEnabled()

        compose.onNodeWithText(string(R.string.chat_report_reason_misleading)).performClick()
        send.assertIsEnabled().performClick()
        compose.waitForIdle()

        assertEquals(listOf("a1" to ReportRequest.Reason.misleading), reports)
    }

    @Test
    fun `a page of older messages leaves the reader where they were`() {
        val page = (0 until 30).map { ChatMessage("m$it", fromUser = true, id = "m$it") }
        val state = mutableStateOf(ChatUiState(messages = page, messageCursor = "c1"))
        renderScreen(state, mutableStateOf(null))
        // Rows: load-more, date divider, then the messages -- index 5 is "m3".
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(5)
        compose.onNodeWithText("m3").assertIsDisplayed()

        val older = (0 until 10).map { ChatMessage("o$it", fromUser = true, id = "o$it") }
        state.value = state.value.copy(messages = older + page, messageCursor = "c2")
        compose.waitForIdle()

        // Scrolling to the newest message here would carry "m3" off screen.
        compose.onNodeWithText("m3").assertIsDisplayed()
    }

    /** The Screen from a state literal: the quota row is a pure function of state and plan. */
    private fun renderScreen(
        state: ChatUiState,
        entitlement: EntitlementOut?,
        onUpgrade: () -> Unit = {},
        bundled: Map<String, AppEntry> = emptyMap(),
        apps: List<StoreAppOut> = emptyList(),
        entitledAppIds: Set<String>? = emptySet(),
        onOpen: (String) -> Unit = {},
        onInstall: (String) -> Unit = {},
        onBrowseStore: () -> Unit = {},
        onPrefillConsumed: () -> Unit = {},
        onSend: (String) -> Unit = {},
        onDismissSuggestion: (String) -> Unit = {},
        onDictate: (() -> Unit)? = null,
        chrome: WindowInsets = WindowInsets(0, 0, 0, 0),
    ) = renderScreen(
        mutableStateOf(state),
        mutableStateOf(entitlement),
        onUpgrade,
        bundled,
        apps,
        entitledAppIds,
        onOpen,
        onInstall,
        onBrowseStore,
        onPrefillConsumed,
        onSend,
        onDismissSuggestion,
        onDictate = onDictate,
        chrome = chrome,
    )

    /** The same, with the state, the plan and the dictation held where a test can change them. */
    private fun renderScreen(
        state: State<ChatUiState>,
        entitlement: State<EntitlementOut?>,
        onUpgrade: () -> Unit = {},
        bundled: Map<String, AppEntry> = emptyMap(),
        apps: List<StoreAppOut> = emptyList(),
        entitledAppIds: Set<String>? = emptySet(),
        onOpen: (String) -> Unit = {},
        onInstall: (String) -> Unit = {},
        onBrowseStore: () -> Unit = {},
        onPrefillConsumed: () -> Unit = {},
        onSend: (String) -> Unit = {},
        onDismissSuggestion: (String) -> Unit = {},
        onDictate: (() -> Unit)? = null,
        dictated: State<String?> = mutableStateOf(null),
        onDictationConsumed: () -> Unit = {},
        chrome: WindowInsets = WindowInsets(0, 0, 0, 0),
        onReport: (String, ReportRequest.Reason, String) -> Unit = { _, _, _ -> },
        inputMode: InputMode? = null,
        onAnswer: (to: String, labels: List<String>, values: List<String>) -> Unit = { _, _, _ -> },
    ) {
        compose.setContent {
            val inputModes = inputMode?.let { FixedInputMode(it) } ?: LocalInputModeManager.current
            CompositionLocalProvider(LocalChromeInsets provides chrome, LocalInputModeManager provides inputModes) {
                SuperinTheme {
                    ChatScreen(
                        state = state.value,
                        platform = testPlatform,
                        entitledAppIds = entitledAppIds,
                        bundled = bundled,
                        apps = apps,
                        pendingInstalls = emptySet(),
                        entitlement = entitlement.value,
                        givenName = null,
                        onOpen = onOpen,
                        onInstall = onInstall,
                        onBrowseStore = onBrowseStore,
                        onUpgrade = onUpgrade,
                        onSend = onSend,
                        onOpenHistory = {},
                        onCloseHistory = {},
                        onSelectConversation = {},
                        onDeleteConversation = {},
                        onLoadMoreHistory = {},
                        onLoadOlderMessages = {},
                        onNewConversation = {},
                        onComposerFocused = {},
                        onPrefillConsumed = onPrefillConsumed,
                        onDismissSuggestion = onDismissSuggestion,
                        onReport = onReport,
                        onNoticeShown = {},
                        onDictate = onDictate,
                        dictated = dictated.value,
                        onDictationConsumed = onDictationConsumed,
                        onAnswer = onAnswer,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    /**
     * What a reset at [at] must render, built here from DateUtils itself rather than through
     * the screen's own helper. The fixtures sit more than a week out, so this pins the
     * week transition and the absolute date-with-time format -- not the day resolution, which
     * a now-relative fixture would pin at the cost of flaking across midnight.
     */
    private fun resetText(at: Long): String = DateUtils.getRelativeDateTimeString(
        RuntimeEnvironment.getApplication(),
        at,
        DateUtils.DAY_IN_MILLIS,
        DateUtils.WEEK_IN_MILLIS,
        0,
    ).toString()

    private fun openHistory(vm: ChatViewModel) {
        render(vm)
        vm.openHistory()
        compose.waitForIdle()
    }

    /** The system-formatted time a bubble stamped [at] must render. */
    private fun timeText(at: Long): String =
        DateFormat.getTimeFormat(RuntimeEnvironment.getApplication()).format(Date(at))

    private fun runningToolViewModel() = ChatViewModel(
        ScriptedChatApi(
            listOf(ChatEvent(type = ChatEvent.Type.tool_started, tool = "todo.add")),
            hang = toolNeverFinishes,
        ),
    )

    private val notesApp = todoApp.copy(id = "notes", name = "Ghi chu")

    @Test
    fun `at rest the pill says Superin, politely live, and opens the apps sheet`() {
        val (bundled, apps) = promptApp(sendNow = false)
        renderScreen(ChatUiState(), entitlement = null, bundled = bundled, apps = apps, entitledAppIds = setOf("todo"))

        compose.onNodeWithText(string(SdkR.string.superin_agent_name))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            // The ripple's bounds are the visible 32 dp pill; the 48 dp is the touch target around it.
            .assertHeightIsEqualTo(32.dp)
            .assertTouchHeightIsEqualTo(48.dp)
            .performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.chat_apps_sheet_title)).assertIsDisplayed()
    }

    private val asking = listOf(
        ChatMessage("xoa luong", fromUser = true, id = "u1"),
        ChatMessage(
            "Xoa Luong?",
            fromUser = false,
            id = "m2",
            ask = ChatAsk(
                question = "Xoa Luong?",
                options = listOf(ChatAskOption("Xoa", "tok", destructive = true), ChatAskOption("Thoi", "keep")),
            ),
        ),
    )

    @Test
    fun `a keyboard user's answer moves focus on to the composer`() {
        val answers = mutableListOf<String>()
        renderScreen(
            mutableStateOf(ChatUiState(messages = asking)),
            mutableStateOf(null),
            inputMode = InputMode.Keyboard,
            onAnswer = { to, _, values -> answers += "$to=${values.single()}" },
        )

        compose.onNodeWithText("Thoi").performClick()
        compose.waitForIdle()

        assertEquals(listOf("m2=keep"), answers)
        compose.onNode(hasSetTextAction()).assertIsFocused()
    }

    @Test
    fun `a touch answer leaves the composer alone`() {
        renderScreen(mutableStateOf(ChatUiState(messages = asking)), mutableStateOf(null), inputMode = InputMode.Touch)

        compose.onNodeWithText("Thoi").performClick()
        compose.waitForIdle()

        compose.onNode(hasSetTextAction()).assertIsNotFocused()
    }

    @Test
    fun `through the pill's crossfade its one live region speaks one status, the new one`() {
        val asked = listOf(ChatMessage("hi", fromUser = true, id = "u1"))
        val state = mutableStateOf(ChatUiState(messages = asked))
        renderScreen(state, mutableStateOf(null))
        val live = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        val thinking = string(R.string.chat_thinking)
        fun spoken() = compose.onNode(live).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
            ?.map { it.text }

        // The old words still fade on screen, but a merged "Superin Thinking…" would be read twice:
        // from the first frame on the new state to the end of the fade the node says only the new status.
        compose.mainClock.autoAdvance = false
        state.value = ChatUiState(messages = asked, streaming = true)
        compose.waitForIdle()
        repeat(FADE_FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            assertEquals(listOf(thinking), spoken())
        }
    }

    @Test
    fun `mid-turn the sheet's send-now chips wait while its draft chips stay live`() {
        val entry = PromptedEntry("todo", sendNow = true, more = listOf(AppPrompt(R.string.action_upgrade)))
        val streaming = ChatUiState(messages = listOf(ChatMessage("hi", fromUser = true, id = "u1")), streaming = true)
        renderScreen(
            streaming,
            entitlement = null,
            bundled = mapOf("todo" to entry),
            apps = listOf(todoApp),
            entitledAppIds = setOf("todo"),
        )

        // The pill's text is the live status mid-turn, so it is found by its live region.
        compose.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        ).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.action_open)).assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.action_upgrade)).assertIsEnabled()
    }

    private val shellChrome = WindowInsets(top = 24.dp, bottom = 100.dp)

    @Test
    fun `the transcript starts below the avatar and the pill`() {
        val messages =
            listOf(ChatMessage("m0", fromUser = true, id = "m0"), ChatMessage("m1", fromUser = true, id = "m1"))
        renderScreen(ChatUiState(messages = messages), entitlement = null, chrome = shellChrome)
        // Robolectric's 470 dp screen is short enough for two bubbles to overflow and follow the
        // newest; at the top of the scroll the first row must still clear the controls.
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.waitForIdle()

        val pill = compose.onNodeWithText(string(SdkR.string.superin_agent_name)).getUnclippedBoundsInRoot()
        val first = compose.onNodeWithText("m0").getUnclippedBoundsInRoot()
        assertTrue("first message starts at ${first.top}, pill ends at ${pill.bottom}", first.top >= pill.bottom)
    }

    @Test
    fun `the composer rides above the floating bar and the last message scrolls clear of it`() {
        // Carry 7: Chat draws under the bar now, so the clearance is its own content padding.
        val messages = (0 until 30).map { ChatMessage("m$it", fromUser = true, id = "m$it") }
        renderScreen(ChatUiState(messages = messages), entitlement = null, chrome = shellChrome)
        // Rows: the timestamp, then the messages -- index 30 is "m29".
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        compose.waitForIdle()

        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val field = compose.onNode(hasSetTextAction()).getUnclippedBoundsInRoot()
        val last = compose.onNodeWithText("m29").getUnclippedBoundsInRoot()
        assertTrue(
            "composer ends at ${field.bottom}, bar zone starts at ${root.bottom - 100.dp}",
            field.bottom <= root.bottom - 100.dp,
        )
        assertTrue("last message ends at ${last.bottom}, composer starts at ${field.top}", last.bottom <= field.top)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text layout: legacy text is too narrow to ever collide
    @Test
    @Config(application = android.app.Application::class, qualifiers = "vi-w360dp-h640dp")
    fun `a long status ellipsizes inside the pill, which stays between the two circles`() {
        val longName = todoApp.copy(name = "Danh sách việc cần làm của cả gia đình tuần này")
        val running = ChatUiState(
            messages = listOf(
                ChatMessage("thêm việc", fromUser = true, id = "u1"),
                ChatMessage("", fromUser = false, id = "a1", steps = listOf(ToolStep("todo.add"))),
            ),
            streaming = true,
        )
        renderScreen(running, entitlement = null, apps = listOf(longName), entitledAppIds = setOf("todo"))

        val pill = compose.onNode(
            hasText(string(R.string.chat_status_using, longName.name)) and
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
            // Tappable mid-turn (accepted): the Apps sheet is only a list, it strands nothing.
            .assertIsEnabled()
            .getUnclippedBoundsInRoot()
        val history = compose.onNodeWithContentDescription(
            string(R.string.chat_history_title),
        ).getUnclippedBoundsInRoot()
        val newChat = compose.onNodeWithContentDescription(
            string(R.string.cd_new_conversation),
        ).getUnclippedBoundsInRoot()
        assertTrue("pill starts at ${pill.left}, History ends at ${history.right}", pill.left >= history.right)
        assertTrue("pill ends at ${pill.right}, New chat starts at ${newChat.left}", pill.right <= newChat.left)
    }

    @Test
    fun `a running tool shows which app Superin is using`() {
        val vm = runningToolViewModel()
        show(vm, apps = listOf(todoApp))

        compose.onNode(
            hasText(string(R.string.chat_status_using, "Viec can lam")) and
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        ).assertIsDisplayed()
    }

    @Test
    fun `hardware Enter sends the draft`() {
        render(ChatViewModel(ScriptedChatApi()))
        compose.waitForIdle()

        compose.onNode(hasSetTextAction()).performTextInput("hi")
        compose.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()

        compose.onNodeWithText("hi").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.chat_empty_prompt)).assertDoesNotExist()
    }

    @Test
    fun `an exhausted plan keeps the installed apps one tap away`() {
        val resetsAt = Instant.parse("2099-10-25T12:00:00Z").toEpochMilli()
        val opened = mutableListOf<String>()
        renderScreen(
            ChatUiState(quotaExhausted = true, quotaResetsAt = resetsAt),
            entitlement = plan(),
            bundled = mapOf("todo" to TestAppEntry("todo")),
            apps = listOf(todoApp),
            entitledAppIds = setOf("todo"),
            onOpen = { opened += it },
        )

        compose.onNodeWithText(string(R.string.chat_quota_apps_still_work)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.test_app_todo)).performClick()
        assertEquals(listOf(AppRegistry.routeOf("todo")), opened)
    }

    @Test
    fun `an exhausted plan with no installed apps shows no apps line`() {
        renderScreen(ChatUiState(quotaExhausted = true), entitlement = plan())

        compose.onNodeWithText(string(R.string.chat_quota_apps_still_work)).assertDoesNotExist()
    }

    private fun greetingRes(plain: Boolean) = when (partOfDay(LocalTime.now().hour)) {
        PartOfDay.Morning -> if (plain) R.string.chat_greeting_morning_plain else R.string.chat_greeting_morning
        PartOfDay.Afternoon -> if (plain) R.string.chat_greeting_afternoon_plain else R.string.chat_greeting_afternoon
        PartOfDay.Evening -> if (plain) R.string.chat_greeting_evening_plain else R.string.chat_greeting_evening
    }

    private fun promptApp(sendNow: Boolean) = mapOf("todo" to PromptedEntry("todo", sendNow)) to listOf(todoApp)

    @Test
    fun `an empty chat greets the user by name`() {
        render(ChatViewModel(ScriptedChatApi()), givenName = "Linh")
        compose.waitForIdle()

        compose.onNodeWithText(string(greetingRes(plain = false), "Linh")).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.chat_empty_prompt)).assertIsDisplayed()
    }

    @Test
    fun `with no name the greeting stands alone`() {
        render(ChatViewModel(ScriptedChatApi()), givenName = null)
        compose.waitForIdle()

        compose.onNodeWithText(string(greetingRes(plain = true))).assertIsDisplayed()
    }

    @Test
    fun `a prefill handed over from another tab fills the empty composer once`() {
        var consumed = 0
        renderScreen(ChatUiState(prefill = "Plan my day"), entitlement = null, onPrefillConsumed = { consumed++ })

        compose.onNode(hasSetTextAction() and hasText("Plan my day")).assertIsDisplayed()
        assertEquals(1, consumed)
    }

    @Test
    fun `a prefill never replaces what the user already typed`() {
        var consumed = 0
        val state = mutableStateOf(ChatUiState())
        renderScreen(state, mutableStateOf(null), onPrefillConsumed = { consumed++ })
        compose.onNode(hasSetTextAction()).performTextInput("typed")

        state.value = ChatUiState(prefill = "Plan my day")
        compose.waitForIdle()

        compose.onNode(hasSetTextAction() and hasText("typed")).assertIsDisplayed()
        assertEquals(1, consumed)
    }

    @Test
    fun `a fill prompt fills an empty composer and does not send`() {
        val (bundled, apps) = promptApp(sendNow = false)
        render(ChatViewModel(ScriptedChatApi()), apps, bundled, givenName = "Linh")
        compose.waitForIdle()

        val prompt = string(R.string.action_open)
        compose.onNodeWithText(prompt).performClick()
        compose.waitForIdle()

        compose.onNode(hasSetTextAction() and hasText(prompt)).assertIsDisplayed()
        compose.onNodeWithText(string(greetingRes(plain = false), "Linh")).assertIsDisplayed()
    }

    @Test
    fun `a send-now prompt starts a turn`() {
        val (bundled, apps) = promptApp(sendNow = true)
        render(ChatViewModel(ScriptedChatApi()), apps, bundled)
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.action_open)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.action_open)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.chat_empty_prompt)).assertDoesNotExist()
    }

    @Test
    fun `one message is enough to retire the empty state`() {
        // The user's own bubble, before any reply -- the first moment the transcript
        // stops being empty, and the one an `isEmpty` written over the wrong list
        // would get wrong.
        show(ChatViewModel(ScriptedChatApi()))

        compose.onNodeWithText(string(R.string.chat_empty_prompt)).assertDoesNotExist()
        // The user's bubble, not the reply -- see show(): a reply's Markdown has no text
        // semantics here, so asserting on one would prove nothing either way.
        compose.onNodeWithText("thêm việc").assertIsDisplayed()
    }

    private val notesToInstall =
        StoreAppOut(id = "notes", name = "Ghi chu", icon = "", premium = false, installed = false)

    @Test
    fun `Superin can also offers an app that is not installed, and Install asks for it`() {
        val installs = mutableListOf<String>()
        renderScreen(
            ChatUiState(),
            entitlement = null,
            bundled = mapOf("todo" to PromptedEntry("todo", false), "notes" to TestAppEntry("notes")),
            apps = listOf(todoApp, notesToInstall),
            entitledAppIds = setOf("todo"),
            onInstall = { installs += it },
        )

        // Below the fold on a small screen: the empty state scrolls, so bring the row up first --
        // to the end, since it scrolls under the composer and a minimal scroll leaves it there.
        compose.onNodeWithText(string(R.string.chat_can_also), ignoreCase = true).assertExists()
        val install = compose.onNodeWithText(string(R.string.action_install))
        compose.onNode(hasScrollAction() and hasAnyDescendant(hasText(string(R.string.action_install))))
            .performTouchInput { swipeUp() }
        compose.waitForIdle()
        val field = compose.onNode(hasSetTextAction()).getUnclippedBoundsInRoot()
        val button = install.getUnclippedBoundsInRoot()
        assertTrue("Install ends at ${button.bottom}, composer starts at ${field.top}", button.bottom <= field.top)
        install.performClick()
        assertEquals(listOf("notes"), installs)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text layout: legacy mode measures bodyLarge 36 dp tall, not 22
    @Test
    fun `a one-line composer centres the plus, the field and send on one midline`() {
        renderScreen(ChatUiState(), entitlement = null, entitledAppIds = setOf("todo"))

        fun centreY(node: androidx.compose.ui.test.SemanticsNodeInteraction) =
            node.getBoundsInRoot().let { (it.top + it.bottom).value / 2 }
        val field = centreY(compose.onNode(hasSetTextAction()))
        assertEquals(field, centreY(compose.onNodeWithContentDescription(string(R.string.cd_send))), 1f)
        assertEquals(field, centreY(compose.onNodeWithContentDescription(string(R.string.cd_open_apps))), 1f)
    }

    /** A recognizer this device resolves, so `rememberSpeechInput` offers the mic. */
    private fun registerRecognizer() {
        shadowOf(RuntimeEnvironment.getApplication().packageManager).addResolveInfoForIntent(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH),
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = "com.example.speech"
                    name = "Recognizer"
                }
            },
        )
    }

    /** Answers every launch at once with [heard] (null: the user backed out), as the system recognizer would. */
    private class HeardRegistry(private val heard: String?) : ActivityResultRegistryOwner {
        val launched = mutableListOf<Intent>()
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                launched += input as Intent
                if (heard == null) {
                    dispatchResult(requestCode, Activity.RESULT_CANCELED, null)
                } else {
                    val data = Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf(heard))
                    dispatchResult(requestCode, Activity.RESULT_OK, data)
                }
            }
        }
    }

    private fun renderRoute(vm: ChatViewModel, registry: HeardRegistry) {
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry) {
                SuperinTheme {
                    ChatRoute(
                        vm,
                        platform = testPlatform,
                        entitledAppIds = emptySet(),
                        bundled = emptyMap(),
                        apps = emptyList(),
                        pendingInstalls = emptySet(),
                        entitlement = null,
                        givenName = null,
                        onUpgrade = {},
                        onOpen = {},
                        onInstall = {},
                        onBrowseStore = {},
                    )
                }
            }
        }
    }

    @Test
    fun `the mic asks the system for free-form speech in the app's language, and the words wait in the draft`() {
        registerRecognizer()
        val registry = HeardRegistry("mua sữa")
        val vm = ChatViewModel(ScriptedChatApi())
        renderRoute(vm, registry)

        compose.onNodeWithContentDescription(string(R.string.cd_dictate)).performClick()
        compose.waitForIdle()

        val asked = registry.launched.single()
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, asked.action)
        assertEquals(
            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            asked.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL),
        )
        val appLocale = RuntimeEnvironment.getApplication().resources.configuration.locales[0]
        assertEquals(appLocale.toLanguageTag(), asked.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        compose.onNode(hasSetTextAction() and hasText("mua sữa")).assertIsDisplayed()
        // Never auto-sent (spec §3 Mic).
        assertTrue(vm.state.value.messages.isEmpty())
    }

    @Test
    fun `backing out of the recognizer leaves the draft as it was and sends nothing`() {
        registerRecognizer()
        val registry = HeardRegistry(null)
        val vm = ChatViewModel(ScriptedChatApi())
        renderRoute(vm, registry)
        // Blank still offers the mic, so a draft of spaces can be told apart from one the dictation rewrote.
        compose.onNode(hasSetTextAction()).performTextInput("  ")

        compose.onNodeWithContentDescription(string(R.string.cd_dictate)).performClick()
        compose.waitForIdle()

        assertEquals(1, registry.launched.size)
        compose.onNode(hasSetTextAction()).assert(
            SemanticsMatcher("draft is still two spaces") {
                it.config.getOrNull(SemanticsProperties.EditableText)?.text == "  "
            },
        )
        assertTrue(vm.state.value.messages.isEmpty())
    }

    @Test
    fun `a device with no recognizer shows no mic, only a disabled send`() {
        render(ChatViewModel(ScriptedChatApi()))

        compose.onNodeWithContentDescription(string(R.string.cd_dictate)).assertDoesNotExist()
        compose.onNodeWithContentDescription(string(R.string.cd_send)).assertIsNotEnabled()
    }

    @Test
    fun `an empty draft offers the mic, and typing swaps it for send`() {
        var dictations = 0
        renderScreen(ChatUiState(), entitlement = null, onDictate = { dictations++ })

        compose.onNodeWithContentDescription(string(R.string.cd_send)).assertDoesNotExist()
        compose.onNodeWithContentDescription(string(R.string.cd_dictate)).performClick()
        assertEquals(1, dictations)

        compose.onNode(hasSetTextAction()).performTextInput("hi")
        compose.onNodeWithContentDescription(string(R.string.cd_dictate)).assertDoesNotExist()
        compose.onNodeWithContentDescription(string(R.string.cd_send)).assertIsEnabled()
    }

    @Test
    fun `dictated words join what is typed, once, and are never sent`() {
        val sent = mutableListOf<String>()
        val dictated = mutableStateOf<String?>(null)
        var consumed = 0
        renderScreen(
            mutableStateOf(ChatUiState()),
            mutableStateOf(null),
            onSend = { sent += it },
            dictated = dictated,
            onDictationConsumed = {
                consumed++
                dictated.value = null
            },
        )
        compose.onNode(hasSetTextAction()).performTextInput("thêm")

        dictated.value = "mua sữa"
        compose.waitForIdle()

        compose.onNode(hasSetTextAction() and hasText("thêm mua sữa")).assertIsDisplayed()
        assertEquals(1, consumed)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `dictated words put the caret in the composer`() {
        // Typing focuses the field itself, so only an unfocused field can show the dictation's own requestFocus.
        val dictated = mutableStateOf<String?>(null)
        renderScreen(
            mutableStateOf(ChatUiState()),
            mutableStateOf(null),
            dictated = dictated,
            onDictationConsumed = { dictated.value = null },
        )
        compose.onNode(hasSetTextAction()).assertIsNotFocused()

        dictated.value = "mua sữa"
        compose.waitForIdle()

        compose.onNode(hasSetTextAction()).assertIsFocused()
    }

    @Test
    fun `the plus button opens the apps sheet with each app's prompts`() {
        var browsed = 0
        val (bundled, apps) = promptApp(sendNow = false)
        renderScreen(
            ChatUiState(),
            entitlement = null,
            bundled = bundled,
            apps = apps,
            entitledAppIds = setOf("todo"),
            onBrowseStore = { browsed++ },
        )

        compose.onNodeWithContentDescription(string(R.string.cd_open_apps)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.chat_apps_sheet_title)).assertIsDisplayed()
        // The suggestion card and the sheet's chip both carry the prompt.
        compose.onAllNodesWithText(string(R.string.action_open)).assertCountEquals(2)
        compose.onNodeWithText(string(R.string.chat_browse_store)).performClick()
        compose.waitForIdle()
        assertEquals(1, browsed)
    }

    @Test
    fun `an apps sheet chip fills an empty draft and the sheet closes`() {
        val (bundled, apps) = promptApp(sendNow = false)
        renderScreen(ChatUiState(), entitlement = null, bundled = bundled, apps = apps, entitledAppIds = setOf("todo"))
        compose.onNodeWithContentDescription(string(R.string.cd_open_apps)).performClick()
        compose.waitForIdle()

        // Both the suggestion card and the sheet's chip carry the prompt; the sheet is on top.
        compose.onAllNodesWithText(string(R.string.action_open))[1].performClick()
        compose.waitForIdle()

        compose.onNode(hasSetTextAction() and hasText(string(R.string.action_open))).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.chat_apps_sheet_title)).assertDoesNotExist()
    }

    @Test
    fun `an unanswered catalogue is not read as no apps`() {
        // entitledAppIds == null: the Store has not answered (or failed), which is not "nothing installed".
        renderScreen(ChatUiState(), entitlement = null, entitledAppIds = null)

        compose.onNodeWithText(string(greetingRes(plain = true))).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.chat_can_also), ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithContentDescription(string(R.string.cd_open_apps)).assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.chat_apps_empty_title)).assertDoesNotExist()
        // The pill opens the same sheet, so it waits for the catalogue too.
        compose.onNodeWithText(string(SdkR.string.superin_agent_name)).assertIsNotEnabled()
    }

    @Test
    fun `with no apps the sheet invites the first one`() {
        renderScreen(ChatUiState(), entitlement = null)

        compose.onNodeWithContentDescription(string(R.string.cd_open_apps)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.chat_apps_empty_title)).assertIsDisplayed()
    }

    @Test
    fun `a running tool call is on screen while it runs`() {
        val vm = runningToolViewModel()
        show(vm)

        // The reply bubble holds a step and nothing else -- the backend emits a
        // round's text after that round's tool events, so a first-round tool call
        // has no text to carry the bubble. Two nodes read the same: the top bar's
        // status and the running step.
        compose.onAllNodesWithText(string(R.string.chat_status_using, "todo.add")).assertCountEquals(2)
        // The agent turn's thinking dots: nothing to say yet, so it is still working.
        compose.onNodeWithContentDescription(string(R.string.cd_superin_thinking)).assertIsDisplayed()
    }

    @Test
    fun `the apps row names the app, not the tool`() {
        // `todo.add` is an identifier the server chose, "Viec can lam" is what the user
        // installed, and the catalogue this screen receives is the only place the second
        // name exists.
        val vm = runningToolViewModel()
        show(vm, apps = listOf(todoApp))

        compose.onNodeWithText(string(R.string.chat_apps_used, "Viec can lam")).assertIsDisplayed()
    }

    @Test
    fun `the apps row falls back to the tool name when no app claims it`() {
        // Same screen, empty catalogue -- the state a first composition is genuinely
        // in while the Store request is still in flight.
        val vm = runningToolViewModel()
        show(vm)

        compose.onNodeWithText(string(R.string.chat_apps_used, "todo.add")).assertIsDisplayed()
    }

    /** A turn that calls one tool, gets an answer, and replies -- the only shape where the steps collapse. */
    private fun finishedTraceViewModel() = ChatViewModel(
        ScriptedChatApi(
            listOf(
                ChatEvent(type = ChatEvent.Type.tool_started, tool = "todo.add"),
                ChatEvent(type = ChatEvent.Type.tool_finished, tool = "todo.add", ok = true),
                ChatEvent(type = ChatEvent.Type.text, text = "Đã thêm."),
                ChatEvent(type = ChatEvent.Type.done),
            ),
        ),
        now = { 0L },
    )

    private val finishedRow: String
        get() = string(R.string.chat_apps_used, "todo.add")

    @Test
    fun `a finished turn collapses its steps behind the apps row`() {
        val vm = finishedTraceViewModel()
        show(vm)

        // One node: the apps row. The step (labelled the same, with no plugin label)
        // is hidden.
        compose.onAllNodesWithText(finishedRow).assertCountEquals(1)
    }

    @Test
    fun `a turn that used an app opens with one row, Superin's avatar inside it`() {
        show(finishedTraceViewModel(), apps = listOf(todoApp))

        // The collapsible row merges its children, so the avatar's name is the row's.
        compose.onNode(
            hasText(string(R.string.chat_apps_used, "Viec can lam")) and
                hasContentDescription(string(SdkR.string.superin_agent_name)),
        ).assertIsDisplayed()
    }

    @Test
    fun `a turn's done header lines up with its cards' text`() {
        val vm = ChatViewModel(
            ScriptedChatApi(
                listOf(
                    ChatEvent(type = ChatEvent.Type.card, card = ChatCard(appId = "todo", title = "Một")),
                    ChatEvent(type = ChatEvent.Type.card, card = ChatCard(appId = "todo", title = "Hai")),
                    ChatEvent(type = ChatEvent.Type.done),
                ),
            ),
        )
        show(vm, apps = listOf(todoApp), bundled = mapOf("todo" to TestAppEntry("todo")))

        val header = compose.onNodeWithText(pluralString(R.plurals.chat_cards_done, 2, 2)).getUnclippedBoundsInRoot()
        val title = compose.onNodeWithText("Một", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(title.left.value, header.left.value, 0.5f)
    }

    @Test
    fun `tapping the apps row brings the steps back`() {
        val vm = finishedTraceViewModel()
        show(vm)

        compose.onNodeWithText(finishedRow).performClick()
        compose.waitForIdle()

        compose.onAllNodesWithText(finishedRow).assertCountEquals(2)
    }

    @Test
    fun `a failure a later call recovered does not shout`() {
        // complete failed, list succeeded, complete succeeded: the second complete adopts the
        // first one's row (tool contract v2 §1.3), so the turn shows two rows that worked.
        val vm = ChatViewModel(
            ScriptedChatApi(
                listOf(
                    ChatEvent(type = ChatEvent.Type.tool_started, tool = "todo.complete"),
                    ChatEvent(type = ChatEvent.Type.tool_finished, tool = "todo.complete", ok = false),
                    ChatEvent(type = ChatEvent.Type.tool_started, tool = "todo.list"),
                    ChatEvent(type = ChatEvent.Type.tool_finished, tool = "todo.list", ok = true),
                    ChatEvent(type = ChatEvent.Type.tool_started, tool = "todo.complete"),
                    ChatEvent(type = ChatEvent.Type.tool_finished, tool = "todo.complete", ok = true),
                    ChatEvent(type = ChatEvent.Type.text, text = "Xong rồi nhé."),
                    ChatEvent(type = ChatEvent.Type.done),
                ),
            ),
            now = { 0L },
        )
        show(vm, apps = listOf(todoApp))

        val row = string(R.string.chat_apps_used, "Viec can lam")
        compose.onNodeWithText(row).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.chat_step_failed, "Viec can lam")).assertDoesNotExist()

        compose.onNodeWithText(row).performClick()
        compose.waitForIdle()

        // The miss and its correction are one row: no failed row is left to show.
        compose.onNodeWithText(string(R.string.chat_step_failed, "Viec can lam")).assertDoesNotExist()
    }

    @Test
    fun `a tool call the stream abandons is shown as failed`() {
        val vm = ChatViewModel(
            ScriptedChatApi(
                listOf(
                    ChatEvent(type = ChatEvent.Type.tool_started, tool = "todo.add"),
                    // No text and no card: the turn dies with the call still open,
                    // which is the case failUnresolvedSteps exists for.
                    ChatEvent(type = ChatEvent.Type.error, errorCode = "llm_unavailable"),
                ),
            ),
        )
        show(vm)

        // No tap needed: the bubble carries no prose, so the steps are the only account
        // of the turn there is and stay open. Named, not anonymous.
        compose.onNodeWithText(string(R.string.chat_step_failed, "todo.add")).assertIsDisplayed()
    }

    @Test
    fun `a step reads the plugin's own label once its call succeeds`() {
        val vm = finishedTraceViewModel()
        show(vm, apps = listOf(todoApp), bundled = mapOf("todo" to LabelledEntry))

        compose.onNodeWithText(string(R.string.chat_apps_used, string(R.string.test_app_todo))).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.action_open)).assertIsDisplayed()
    }

    @Test
    fun `a turn with two cards groups them under done`() {
        val vm = ChatViewModel(
            ScriptedChatApi(
                listOf(
                    ChatEvent(type = ChatEvent.Type.card, card = ChatCard(appId = "todo", title = "Một")),
                    ChatEvent(type = ChatEvent.Type.card, card = ChatCard(appId = "todo", title = "Hai")),
                    ChatEvent(type = ChatEvent.Type.done),
                ),
            ),
        )
        show(vm, apps = listOf(todoApp), bundled = mapOf("todo" to TestAppEntry("todo")))

        compose.onNodeWithText(pluralString(R.plurals.chat_cards_done, 2, 2), ignoreCase = true).assertIsDisplayed()
    }

    @Test
    fun `before the first reply event, Superin is shown thinking`() {
        val vm = ChatViewModel(ScriptedChatApi(hang = toolNeverFinishes))
        show(vm)

        compose.onNodeWithContentDescription(string(R.string.cd_superin_thinking)).assertIsDisplayed()
    }

    @Test
    fun `both floating circles are disabled while a turn is in flight`() {
        // Not decoration standing in for a message: switching or discarding the
        // conversation mid-turn would strand the stream this fake is holding open.
        val vm = runningToolViewModel()
        show(vm)

        compose.onNodeWithContentDescription(string(R.string.chat_history_title)).assertIsNotEnabled()
        compose.onNodeWithContentDescription(string(R.string.cd_new_conversation)).assertIsNotEnabled()
    }

    @Test
    fun `history rows sit under their day`() {
        val now = Instant.now()
        val vm = ChatViewModel(
            ScriptedChatApi(
                page = ConversationPage(
                    items = listOf(
                        conversation("c1", "Hôm nay", updatedAt = now.toString()),
                        conversation("c2", "Cũ", updatedAt = now.minusSeconds(30 * 86_400L).toString()),
                    ),
                    nextCursor = null,
                ),
            ),
        )
        openHistory(vm)

        compose.onNodeWithText(string(R.string.chat_history_today), ignoreCase = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.chat_history_older), ignoreCase = true).assertIsDisplayed()
    }

    private fun longPressedRow(api: ScriptedChatApi): ChatViewModel {
        val vm = ChatViewModel(api)
        openHistory(vm)
        compose.onNodeWithText("Danh sách").performTouchInput { longClick() }
        compose.waitForIdle()
        return vm
    }

    private fun oneRowApi() = ScriptedChatApi(
        page = ConversationPage(
            items = listOf(conversation("c1", "Danh sách", updatedAt = Instant.now().toString())),
            nextCursor = null,
        ),
    )

    @Test
    fun `long-press asks before deleting, and confirming deletes`() {
        val api = oneRowApi()
        longPressedRow(api)

        compose.onNodeWithText(string(R.string.chat_history_delete_title)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.chat_history_delete)).performClick()
        compose.waitForIdle()

        assertEquals(listOf("c1"), api.deleted)
        compose.onNodeWithText("Danh sách").assertDoesNotExist()
    }

    @Test
    fun `cancelling the dialog keeps the conversation`() {
        val api = oneRowApi()
        longPressedRow(api)

        compose.onNodeWithText(string(R.string.action_cancel)).performClick()
        compose.waitForIdle()

        assertTrue(api.deleted.isEmpty())
        compose.onNodeWithText("Danh sách").assertIsDisplayed()
    }

    @Test
    fun `a history day header lines up with its rows' titles`() {
        // The sheet used to pad its column and SectionHeader padded again, so the header sat 16 dp in.
        openHistory(ChatViewModel(oneRowApi()))

        val header = compose.onNodeWithText(string(R.string.chat_history_today)).getUnclippedBoundsInRoot()
        val title = compose.onNodeWithText("Danh sách", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(title.left.value, header.left.value, 0.5f)
    }

    @Test
    fun `the delete action is reachable without a long-press`() {
        openHistory(ChatViewModel(oneRowApi()))

        compose.onNode(
            SemanticsMatcher("long-click labelled delete") {
                it.config.getOrNull(SemanticsActions.OnLongClick)?.label == string(R.string.chat_history_delete)
            },
        ).assertExists()
    }

    @Test
    fun `an untitled conversation gets the placeholder, never a blank row`() {
        // ConversationOut.title is nullable and a conversation that never got a first
        // turn has none, so this is a row a real account can have.
        val vm = ChatViewModel(
            ScriptedChatApi(
                page = ConversationPage(items = listOf(conversation("c1", title = null)), nextCursor = null),
            ),
        )
        openHistory(vm)

        compose.onNodeWithText(string(R.string.chat_history_untitled)).assertIsDisplayed()
    }

    @Test
    fun `the load-more row is absent when the server has no next page`() {
        val vm = ChatViewModel(
            ScriptedChatApi(
                page = ConversationPage(items = listOf(conversation("c1", "Danh sách")), nextCursor = null),
            ),
        )
        openHistory(vm)

        compose.onNodeWithText(string(SdkR.string.superin_action_load_more)).assertDoesNotExist()
    }

    @Test
    fun `the load-more row is present when the server has a next page`() {
        val vm = ChatViewModel(
            ScriptedChatApi(
                page = ConversationPage(items = listOf(conversation("c1", "Danh sách")), nextCursor = "cur1"),
            ),
        )
        openHistory(vm)

        compose.onNodeWithText(string(SdkR.string.superin_action_load_more)).assertIsDisplayed()
    }

    @Test
    fun `a loaded bubble shows the server's time, not this session's`() {
        val vm = ChatViewModel(
            ScriptedChatApi(
                page = ConversationPage(items = listOf(conversation("c1", "Danh sách")), nextCursor = null),
                transcripts = mapOf(
                    "c1" to listOf(
                        MessageOut(
                            id = "m1",
                            role = "user",
                            content = "thêm việc",
                            createdAt = "2026-01-05T02:15:00+00:00",
                        ),
                        MessageOut(
                            id = "m2",
                            role = "assistant",
                            content = "đã thêm",
                            createdAt = "2026-01-05T09:40:00+00:00",
                        ),
                    ),
                ),
            ),
        )
        openHistory(vm)
        compose.onNodeWithText("Danh sách").performClick()
        compose.waitForIdle()

        // Two stamps 7h25m apart, so a client re-stamp -- which would give both bubbles
        // the same "now" -- cannot render either of these.
        val sent = timeText(1767579300000L)
        val replied = timeText(1767606000000L)
        assertNotEquals(sent, replied)
        compose.onNodeWithText(sent).assertIsDisplayed()
        compose.onNodeWithText(replied).assertIsDisplayed()
    }

    @Test
    fun `a failed turn is announced, not merely shown`() {
        // The one outcome on this screen with nothing else to report it: the status line
        // goes back to "ready" without a word and the typing indicator simply stops, so
        // to a screen reader a failed turn and a delivered one sound identical. Nothing
        // visible changes when the modifier is dropped, which is why it needs asserting.
        val vm = ChatViewModel(
            ScriptedChatApi(listOf(ChatEvent(type = ChatEvent.Type.error, errorCode = "llm_unavailable"))),
            now = { 0L },
        )
        render(vm)
        vm.send("thêm việc")
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.chat_error_llm_unavailable))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun `leaving the screen takes a failed turn's message with it, but not the transcript`() {
        // Both halves matter, and they pull in opposite directions. This ViewModel is
        // Activity-scoped so a transcript survives a tab switch -- but a failed turn is not
        // the conversation, it is one visit's outcome, and left standing it greets the next
        // visit as though it had just happened. Out loud, since that row is a live region.
        val vm = ChatViewModel(
            ScriptedChatApi(listOf(ChatEvent(type = ChatEvent.Type.error, errorCode = "llm_unavailable"))),
            now = { 0L },
        )
        // Its own setContent rather than `render`: the property is what happens when the
        // screen goes away, so the composition needs a switch that can take it out the way
        // navigating to another tab does.
        var onScreen by mutableStateOf(true)
        compose.setContent {
            SuperinTheme {
                if (onScreen) {
                    ChatRoute(
                        vm,
                        platform = testPlatform,
                        entitledAppIds = emptySet(),
                        bundled = emptyMap(),
                        apps = emptyList(),
                        pendingInstalls = emptySet(),
                        entitlement = null,
                        givenName = null,
                        onUpgrade = {},
                        onOpen = {},
                        onInstall = {},
                        onBrowseStore = {},
                    )
                }
            }
        }
        vm.send("thêm việc")
        compose.waitForIdle()
        assertNotNull(vm.state.value.error)

        onScreen = false
        compose.waitForIdle()

        assertNull(vm.state.value.error)
        assertTrue(vm.state.value.messages.isNotEmpty())
    }

    @Test
    fun `a conversation deleted elsewhere leaves the transcript on screen`() {
        val gate = CompletableDeferred<Unit>()
        val vm = ChatViewModel(
            ScriptedChatApi(
                script = listOf(ChatEvent(type = ChatEvent.Type.done)),
                page = ConversationPage(items = listOf(conversation("c1", "Danh sách")), nextCursor = null),
                messagesFail = ApiException(ApiError("conversation_not_found"), 404),
                messagesGate = gate,
            ),
        )
        render(vm)
        vm.send("thêm việc")
        compose.waitForIdle()
        vm.openHistory()
        compose.waitForIdle()

        compose.onNodeWithText("Danh sách").performClick()
        compose.waitForIdle()
        // Slow load: the sheet is gone, not hidden over the screen eating taps.
        compose.onNodeWithText("Danh sách").assertDoesNotExist()
        gate.complete(Unit)
        compose.waitForIdle()

        // 404 is a normal outcome here -- the conversation was deleted from another
        // device -- so the sheet says so and the transcript underneath is untouched.
        compose.onNodeWithText("thêm việc").assertIsDisplayed()
        compose.onNodeWithText(string(R.string.chat_error_conversation_gone)).assertIsDisplayed()
    }

    private fun twoFinishedTurns() = ChatViewModel(
        ScriptedChatApi(
            listOf(
                ChatEvent(type = ChatEvent.Type.text, text = "Đã thêm."),
                ChatEvent(type = ChatEvent.Type.done),
            ),
        ),
    )

    @Test
    fun `each finished agent turn opens with Superin's avatar, named for TalkBack`() {
        val vm = twoFinishedTurns()
        show(vm)
        vm.send("thêm nữa")
        compose.waitForIdle()

        compose.onAllNodesWithContentDescription(string(SdkR.string.superin_agent_name)).assertCountEquals(2)
    }

    @Test
    fun `a pending turn shows the avatar beside its dots`() {
        show(ChatViewModel(ScriptedChatApi(hang = toolNeverFinishes)))

        compose.onAllNodesWithContentDescription(string(SdkR.string.superin_agent_name)).assertCountEquals(1)
    }

    @Test
    fun `the user's bubble is announced as You, with the visible text unchanged`() {
        show(twoFinishedTurns())

        compose.onNodeWithContentDescription(string(R.string.chat_cd_user_said, "thêm việc")).assertIsDisplayed()
        compose.onNodeWithText("thêm việc").assertIsDisplayed()
    }

    @Test
    fun `choosing a conversation opens it once, after the sheet has slid shut`() {
        val api = ScriptedChatApi(
            page = ConversationPage(items = listOf(conversation("c1", "Danh sách")), nextCursor = null),
            transcripts = mapOf(
                "c1" to listOf(
                    MessageOut(id = "m1", role = "user", content = "xin chào", createdAt = "2026-01-05T02:15:00+00:00"),
                ),
            ),
        )
        openHistory(ChatViewModel(api))

        compose.onNodeWithText("Danh sách").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("xin chào").assertIsDisplayed()
        compose.onNodeWithText("Danh sách").assertDoesNotExist()
        assertEquals(listOf("c1"), api.loaded)
    }

    // The result card's layout rule (its Open button under the title, never beside it) lives in the SDK's ActionCardTest.

    /** A bundled app that draws its own card, where the others take the default one. */
    private object CustomCardEntry : AppEntry {
        override val appId = "todo"
        override val titleRes = R.string.app_name
        override val iconRes = SdkR.drawable.superin_ic_extension
        override val descriptionRes = R.string.chat_apps_empty_body

        @androidx.compose.runtime.Composable
        override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit

        @androidx.compose.runtime.Composable
        override fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
            Text(if (onOpen == null) "custom ${card.title} no-open" else "custom ${card.title} open")
        }
    }

    private fun showCustomCard(entitledAppIds: Set<String>?) {
        val vm = ChatViewModel(
            ScriptedChatApi(
                listOf(ChatEvent(type = ChatEvent.Type.card, card = ChatCard(appId = "todo", title = "Một"))),
            ),
        )
        show(vm, apps = listOf(todoApp), bundled = mapOf("todo" to CustomCardEntry), entitledAppIds = entitledAppIds)
    }

    @Test
    fun `a bundled app draws its own card and is handed an open when entitled`() {
        showCustomCard(entitledAppIds = setOf("todo"))

        compose.onNodeWithText("custom Một open").assertIsDisplayed()
    }

    @Test
    fun `a bundled app's card is handed no open when the user is not entitled`() {
        showCustomCard(entitledAppIds = emptySet())

        compose.onNodeWithText("custom Một no-open").assertIsDisplayed()
    }

    @Test
    fun `a card from an app this build does not bundle is the default card, with no Open`() {
        val vm = ChatViewModel(
            ScriptedChatApi(
                listOf(ChatEvent(type = ChatEvent.Type.card, card = ChatCard(appId = "weather", title = "Nắng"))),
            ),
        )
        show(vm, apps = listOf(todoApp.copy(id = "weather", name = "Weather")))

        compose.onNodeWithText("Nắng", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(SdkR.string.superin_action_open)).assertDoesNotExist()
    }

    @Test
    fun `an exhausted plan says when it comes back, and Upgrade opens the way past it`() {
        // Not a dead end: the date the allowance returns, and the button to not wait for it.
        val resetsAt = Instant.parse("2099-10-25T12:00:00Z").toEpochMilli()
        var upgrades = 0
        renderScreen(
            ChatUiState(quotaExhausted = true, quotaResetsAt = resetsAt),
            entitlement = plan(),
            onUpgrade = { upgrades++ },
        )

        compose.onNodeWithText(string(R.string.chat_quota_exhausted_until, resetText(resetsAt))).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.action_upgrade)).performClick()
        assertEquals(1, upgrades)
    }

    @Test
    fun `a Premium user at the cap gets the message and no Upgrade button`() {
        // There is nothing above Premium to sell, so the button would be a lie.
        val resetsAt = Instant.parse("2099-10-25T12:00:00Z").toEpochMilli()
        renderScreen(ChatUiState(quotaExhausted = true, quotaResetsAt = resetsAt), entitlement = plan(premium = true))

        compose.onNodeWithText(string(R.string.chat_quota_exhausted_until, resetText(resetsAt))).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.action_upgrade)).assertDoesNotExist()
    }

    @Test
    fun `an exhausted plan with no reset time falls back to the plain message`() {
        // The refusal may not say when, or say it in a shape that does not parse: the
        // paywall still shows, just without a date.
        renderScreen(ChatUiState(quotaExhausted = true), entitlement = plan())

        compose.onNodeWithText(string(R.string.chat_quota_exhausted)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.action_upgrade)).assertIsDisplayed()
    }

    @Test
    fun `a reset that has already passed hides the row`() {
        // The app sat in the background across the reset: the allowance is back, and
        // "available again: yesterday" would contradict itself.
        renderScreen(ChatUiState(quotaExhausted = true, quotaResetsAt = 0L), entitlement = plan())

        compose.onNodeWithText(string(R.string.action_upgrade)).assertDoesNotExist()
    }

    @Test
    fun `eleven percent left is not low yet`() {
        renderScreen(ChatUiState(), entitlement = plan(used = 89, limit = 100))

        compose.onNodeWithText(lowText(11)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.action_upgrade)).assertDoesNotExist()
    }

    @Test
    fun `a tenth left warns with the count and when it resets, politely`() {
        renderScreen(ChatUiState(), entitlement = plan(used = 90, limit = 100))

        compose.onNodeWithText(lowText(10))
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun `none left says so before any send is refused, and the composer stays open`() {
        // The plan's own count, no 429 yet: the refusal's words, ahead of the refusal.
        renderScreen(ChatUiState(), entitlement = plan(used = 100, limit = 100))

        compose.onNodeWithText(string(R.string.chat_quota_exhausted_until, resetText(FAR_RESET_MILLIS)))
            .assertIsDisplayed()
        // The server is the authority: the count is a hint, never a lock.
        compose.onNode(hasSetTextAction()).assertIsEnabled()
    }

    @Test
    fun `used past the limit after a downgrade reads as none left, not as a negative count`() {
        renderScreen(ChatUiState(), entitlement = plan(used = 150, limit = 100))

        compose.onNodeWithText(string(R.string.chat_quota_exhausted_until, resetText(FAR_RESET_MILLIS)))
            .assertIsDisplayed()
    }

    @Test
    fun `the low row offers Upgrade to a free plan`() {
        var upgrades = 0
        renderScreen(ChatUiState(), entitlement = plan(used = 90, limit = 100), onUpgrade = { upgrades++ })

        compose.onNodeWithText(string(R.string.action_upgrade)).performClick()
        assertEquals(1, upgrades)
    }

    @Test
    fun `the low row offers Premium nothing to upgrade to`() {
        // Premium's 2,000 warns from 200 left.
        renderScreen(ChatUiState(), entitlement = plan(premium = true, used = 1800, limit = 2000))

        compose.onNodeWithText(lowText(200)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.action_upgrade)).assertDoesNotExist()
    }

    @Test
    fun `the low row is gone once its window has reset`() {
        // The app sat in the background across the reset: the count it shows is stale.
        val past = "2000-01-01T00:00:00Z"
        renderScreen(ChatUiState(), entitlement = plan(used = 90, limit = 100, resetAt = past))

        val stale = pluralString(R.plurals.chat_quota_low, 10, "10", resetText(Instant.parse(past).toEpochMilli()))
        compose.onNodeWithText(stale).assertDoesNotExist()
        // The positive half of "no row": Upgrade lives only on these rows.
        compose.onNodeWithText(string(R.string.action_upgrade)).assertDoesNotExist()
    }

    @Test
    fun `a refused send's row outranks the plan's count`() {
        // The 429 names its own reset; the count was read after the last turn.
        val refusedUntil = Instant.parse("2099-11-30T08:00:00Z").toEpochMilli()
        renderScreen(
            ChatUiState(quotaExhausted = true, quotaResetsAt = refusedUntil),
            entitlement = plan(used = 90, limit = 100),
        )

        compose.onNodeWithText(string(R.string.chat_quota_exhausted_until, resetText(refusedUntil)))
            .assertIsDisplayed()
        compose.onNodeWithText(lowText(10)).assertDoesNotExist()
        // One row, so one Upgrade.
        compose.onAllNodesWithText(string(R.string.action_upgrade)).assertCountEquals(1)
    }

    @Test
    fun `a refusal at the cap does not swap the row for its twin`() {
        // At none left the count and the 429 say the same sentence. As two rows, every retry at
        // the cap cross-faded it into itself and a screen reader heard it twice.
        val state = mutableStateOf(ChatUiState())
        renderScreen(state, mutableStateOf(plan(used = 100, limit = 100)))
        val out = string(R.string.chat_quota_exhausted_until, resetText(FAR_RESET_MILLIS))
        compose.onNodeWithText(out).assertIsDisplayed()

        // The clock held, so the assertion lands inside any cross-fade rather than after it.
        compose.mainClock.autoAdvance = false
        state.value = ChatUiState(quotaExhausted = true, quotaResetsAt = FAR_RESET_MILLIS)
        fadeHalfway()

        compose.onAllNodesWithText(out).assertCountEquals(1)
    }

    @Test
    fun `the row keeps its words while it fades out`() {
        // A fresh read of the plan clears the warning: the row fades with its text still in
        // it, not as an empty box collapsing.
        val entitlement = mutableStateOf<EntitlementOut?>(plan(used = 90, limit = 100))
        renderScreen(mutableStateOf(ChatUiState()), entitlement)
        compose.onNodeWithText(lowText(10)).assertIsDisplayed()

        compose.mainClock.autoAdvance = false
        entitlement.value = plan(used = 0, limit = 100)
        fadeHalfway()
        // Still drawn with its words, but no longer spoken: the merged tree has dropped it.
        compose.onNodeWithText(lowText(10), useUnmergedTree = true).assertExists()
        compose.onNodeWithText(lowText(10)).assertDoesNotExist()

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText(lowText(10)).assertDoesNotExist()
    }

    @Test
    fun `a count going down updates the low row in place`() {
        // Same kind, new text: 10 left becoming 9 is not a new row, so nothing cross-fades --
        // no frame holds the old line beside the new one.
        val entitlement = mutableStateOf<EntitlementOut?>(plan(used = 90, limit = 100))
        renderScreen(mutableStateOf(ChatUiState()), entitlement)
        compose.onNodeWithText(lowText(10)).assertIsDisplayed()

        compose.mainClock.autoAdvance = false
        entitlement.value = plan(used = 91, limit = 100)
        compose.waitForIdle()
        repeat(FADE_FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodes(hasText(lowText(10)) or hasText(lowText(9))).assertCountEquals(1)
        }
        compose.onNodeWithText(lowText(9)).assertIsDisplayed()
    }

    @Test
    fun `the row grows in height only, not in from a corner`() {
        // With nothing to show the slot keeps the row's width, so an appearing row only
        // expands downward. At 0x0 it wiped in from the top-left, the Upgrade button at the
        // right edge last of all -- clipped, which is what these bounds compare.
        val entitlement = mutableStateOf<EntitlementOut?>(null)
        renderScreen(mutableStateOf(ChatUiState()), entitlement)

        compose.mainClock.autoAdvance = false
        entitlement.value = plan(used = 90, limit = 100)
        fadeHalfway()

        val upgrade = compose.onNodeWithText(string(R.string.action_upgrade))
        assertEquals(upgrade.getUnclippedBoundsInRoot().width, upgrade.getBoundsInRoot().width)
    }

    /**
     * With the clock held: recompose on the change, then stop inside the fade it starts. Idle
     * first, or the change is not composed until the clock stops and the fade has not begun.
     */
    private fun fadeHalfway() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(MID_FADE_MS)
    }

    private fun lowText(remaining: Int) =
        pluralString(R.plurals.chat_quota_low, remaining, remaining.toString(), resetText(FAR_RESET_MILLIS))

    private fun plan(
        premium: Boolean = false,
        used: Int = 0,
        limit: Int = if (premium) 2000 else 100,
        resetAt: String = FAR_RESET,
    ) = EntitlementOut(
        premiumActive = premium,
        premiumUntil = null,
        messagesUsed = used,
        messagesLimit = limit,
        messagesResetAt = resetAt,
    )
}

/** Inside the default fade: measured, the old two rows overlapped for ~370ms. */
private const val MID_FADE_MS = 100L

/** Frames enough to outlast the default fade (~370ms) at 16ms each. */
private const val FADE_FRAMES = 30

/** More than a week out, so [ChatScreenTest.resetText] renders it as an absolute date. */
private const val FAR_RESET = "2099-10-25T12:00:00Z"
private val FAR_RESET_MILLIS = Instant.parse(FAR_RESET).toEpochMilli()

/** An input mode a test picks: the composer's focus hand-off after an answer differs by it. */
private class FixedInputMode(override val inputMode: InputMode) : InputModeManager {
    override fun requestInputMode(inputMode: InputMode): Boolean = false
}
