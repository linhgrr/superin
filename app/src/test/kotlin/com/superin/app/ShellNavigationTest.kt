package com.superin.app

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.superin.app.activity.ActivityViewModel
import com.superin.app.auth.UserIdentityStore
import com.superin.app.billing.BillingViewModel
import com.superin.app.chat.CHAT_SCREEN_TAG
import com.superin.app.chat.ChatApi
import com.superin.app.chat.ChatViewModel
import com.superin.app.store.NotificationsViewModel
import com.superin.app.store.STORE_FEATURED_TAG
import com.superin.app.store.StoreViewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.InMemoryTokenStore
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.generated.ChatAnswer
import com.superin.platform.sdk.generated.ChatEvent
import com.superin.platform.sdk.generated.ConversationPage
import com.superin.platform.sdk.generated.MessagePage
import com.superin.platform.sdk.generated.ReportRequest
import com.superin.platform.sdk.generated.TokenPair
import com.superin.platform.sdk.ui.SCROLL_EDGE_TAG
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The catalogue the Store renders. Todo is installed, so its card offers *Open*; Notes is a
 * premium app this user has not bought, so its card offers *Install*, which the server
 * refuses until a purchase verifies.
 */
// The plan's message allowance, which every entitlement body now carries.
private const val ALLOWANCE_JSON =
    """"messages_used":0,"messages_limit":100,"messages_reset_at":"2026-10-04T00:00:00Z""""
private const val CATALOGUE = """
    [{"id":"todo","name":"Viec can lam","description":"d","icon":"x","premium":false,"installed":true,"entitled":true},
     {"id":"notes","name":"Ghi chu","description":"d","icon":"x","premium":true,"installed":false,"entitled":false}]
"""

/** One row whose card opens the bundled plugin, and one with no card, so only its conversation is left. */
private const val ACTIVITY = """
    {"items":[
      {"id":"a1","app_id":"todo","tool":"todo.add","conversation_id":"c1","created_at":"2026-10-04T08:00:00Z",
       "card":{"app_id":"todo","title":"Buy milk","params":{}}},
      {"id":"a2","app_id":"todo","tool":"todo.done","conversation_id":"c9","created_at":"2026-10-04T07:00:00Z","card":null}
    ],"next_cursor":null}
"""

/** What `server/entitlements.py`'s `require_app_entitlement` answers an unentitled install with. */
private const val PREMIUM_REQUIRED = """{"error":{"code":"premium_required"}}"""

/** `POST /v1/billing/verify` accepting the purchase -- the same body BillingViewModelTest uses. */
private const val ENTITLEMENT_BODY = """{"premium_active":true,"premium_until":null,$ALLOWANCE_JSON}"""

/**
 * A user bubble, not the assistant's reply: the reply goes through the Markdown
 * renderer, which publishes no text semantics under Robolectric (verified -- the
 * bubble is in the tree, its text is not). Either bubble proves the same thing here,
 * which is that the transcript outlived the destination.
 */
private const val SENT = "them viec"

/** A Notes entry that offers one prompt, which is what the install banner suggests. */
private class PromptingEntry(id: String) : AppEntry by TestAppEntry(id) {
    override val prompts = listOf(AppPrompt(R.string.billing_hero_title, sendNow = false))
}

/**
 * Shows the `taskId` its route carries and a count kept in the screen's own saved state, as a plugin that takes a
 * link's params once would: a fresh visit reads 0 again.
 */
private class VisitEntry(id: String) : AppEntry by TestAppEntry(id) {
    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        var seen by rememberSaveable { mutableIntStateOf(0) }
        Text("${params["taskId"]} seen $seen", Modifier.clickable { seen++ })
    }
}

/** Gives `todo.add` a label that exists, so an Activity row's text is knowable. */
private class LabelledEntry(id: String) : AppEntry by TestAppEntry(id) {
    override fun toolLabel(tool: String): Int? = when (tool) {
        "todo.add" -> R.string.store_installed_try
        "todo.done" -> R.string.action_install
        else -> null
    }
}

/**
 * Answers one turn and nothing else: this test needs a bubble in the transcript, not a
 * chat feature. The history endpoints are unreachable from what it drives.
 *
 * @param history answers `messages`, which Activity's "open the conversation" reaches.
 * @param beforeReply suspends the reply, so a test can look at a turn still in flight.
 */
private class OneReplyChatApi(private val history: ChatApi, private val beforeReply: suspend () -> Unit) : ChatApi {
    override fun send(
        message: String,
        conversationId: String?,
        clientMessageId: String?,
        answer: ChatAnswer?,
    ): Flow<ChatEvent> = flow {
        beforeReply()
        emit(ChatEvent(type = ChatEvent.Type.text, text = "da them"))
        emit(ChatEvent(type = ChatEvent.Type.done))
    }

    override suspend fun conversations(cursor: String?, limit: Int?): ConversationPage =
        throw NotImplementedError("history is not part of this test")

    // Real, so a test can see the request on the mock engine; the other history endpoints stay unreachable.
    override suspend fun messages(conversationId: String, cursor: String?, limit: Int?): MessagePage =
        history.messages(conversationId, cursor, limit)

    override suspend fun deleteConversation(conversationId: String) = Unit

    override suspend fun report(messageId: String, reason: ReportRequest.Reason, note: String?) = Unit
}

/**
 * The shell's bottom bar, driven the way a thumb drives it.
 *
 * It exists for one shipped bug: with the stack `[chat, store, apps/todo]`, tapping the
 * *Store* tab left the user on `apps/todo`. The old `saveState`/`restoreState` idiom
 * saved the plugin route into Store's own back stack on the way out and restored it on
 * the way in, so the tab tap returned the user to the screen they were leaving. That is
 * navigation between whole destinations — no unit test over a pure function can reach
 * it, and the two functions involved (`openTab`, and the selection derived from the
 * back stack) are correct in isolation either way. So the test drives the real `Shell`
 * over a real `NavHost`, and the graph is built from fakes rather than booted, which is
 * what [AppGraph]'s parameters are for.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// Not the real SuperinApp: its onCreate builds the production EncryptedTokenStore,
// and this test's whole point is a graph made of fakes. The real one would start here
// -- `create` falls back to memory where AndroidKeyStore is unshadowed -- which is
// exactly why the reason has to be stated as the fakes and not as a crash.
@Config(application = android.app.Application::class, qualifiers = "w360dp-h800dp")
class ShellNavigationTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule val compose = createComposeRule(dispatcher)

    /** The server's side of a purchase: false until `/v1/billing/verify` has accepted one. */
    private var premium = false

    /** Every status the Notes install endpoint answered, in order. */
    private val notesInstalls = mutableListOf<HttpStatusCode>()

    /** Every path the engine was asked for, in order. */
    private val requested = mutableListOf<String>()

    /** How many times the shell has asked for the plan. */
    private var entitlementReads = 0

    private val graph = AppGraph(
        tokenStore = InMemoryTokenStore(TokenPair("test-access", "test-refresh")),
        http = platformHttp(dispatcher) { request ->
            requested += request.url.encodedPath
            when (request.url.encodedPath) {
                "/v1/store/apps" -> respond(CATALOGUE, HttpStatusCode.OK, JSON_HEADERS)
                // The test plugin's own first request. Nothing here asserts on its data.
                "/v1/activity" -> respond(ACTIVITY, HttpStatusCode.OK, JSON_HEADERS)
                "/v1/conversations/c9/messages" ->
                    respond("""{"items":[],"next_cursor":null}""", HttpStatusCode.OK, JSON_HEADERS)
                "/test-app/items" -> respond("", HttpStatusCode.OK, JSON_HEADERS)
                "/v1/store/apps/notes/install" -> if (premium) {
                    notesInstalls += HttpStatusCode.NoContent
                    respond("", HttpStatusCode.NoContent)
                } else {
                    notesInstalls += HttpStatusCode.Forbidden
                    respond(PREMIUM_REQUIRED, HttpStatusCode.Forbidden, JSON_HEADERS)
                }
                "/v1/billing/verify" -> {
                    premium = true
                    respond(ENTITLEMENT_BODY, HttpStatusCode.OK, JSON_HEADERS)
                }
                "/v1/billing/entitlement" -> {
                    entitlementReads++
                    respond(
                        """{"premium_active":$premium,"premium_until":null,$ALLOWANCE_JSON}""",
                        HttpStatusCode.OK,
                        JSON_HEADERS,
                    )
                }
                else -> respond("""{"error":{"code":"not_found"}}""", HttpStatusCode.NotFound, JSON_HEADERS)
            }
        },
        deviceId = "test-device",
        // Never reaches PlayBillingClient: BuildConfig.DEBUG is true for a unit test,
        // so AppGraph picks the stub and never dereferences this Context.
        context = RuntimeEnvironment.getApplication(),
    )

    /** Set to hold the next reply back; null answers at once. */
    private var replyGate: CompletableDeferred<Unit>? = null

    private val chatViewModel = ChatViewModel(OneReplyChatApi(graph.chatApi) { replyGate?.await() })

    private val storeViewModel = StoreViewModel(graph.storeApi, graph.http.entitlementRejected)

    private val notificationsViewModel = NotificationsViewModel(graph.notificationApi)

    // Built the same way MainActivity builds it. Its client is the StubBillingClient (see
    // `context` above), whose launchPurchase answers Success at once, so a Subscribe tap here
    // goes straight to the real verify call.
    private val billingViewModel = BillingViewModel(
        billing = graph.billingClient,
        api = graph.billingApi,
        planStale = storeViewModel.planStale,
        onEntitlementChanged = { storeViewModel.refresh() },
    )
    private val profileViewModel = ProfileViewModel(deleteAccountRequest = {})
    private val activityViewModel = ActivityViewModel(graph.activityApi)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    // Resolved, not hard-coded: res/values-vi translates these and a hermetic test must
    // not depend on the JVM's default locale.
    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    /** [link], when given, is read as the deep link instead of [deepLinkRoute], so a test can send a second one. */
    private fun start(
        deepLinkRoute: String? = null,
        onDeepLinkHandled: () -> Unit = {},
        link: State<String?>? = null,
        entries: List<AppEntry> = listOf(LabelledEntry("todo"), PromptingEntry("notes")),
    ) {
        compose.setContent {
            SuperinTheme {
                Shell(
                    graph,
                    chatViewModel,
                    storeViewModel,
                    billingViewModel,
                    notificationsViewModel,
                    profileViewModel,
                    activityViewModel,
                    entries = entries,
                    identityStore = UserIdentityStore(RuntimeEnvironment.getApplication()),
                    deepLinkRoute = if (link != null) link.value else deepLinkRoute,
                    onDeepLinkHandled = onDeepLinkHandled,
                )
            }
        }
        compose.waitForIdle()
    }

    private val inFeatured = hasTestTag(STORE_FEATURED_TAG) or hasAnyAncestor(hasTestTag(STORE_FEATURED_TAG))

    /** Notes is the catalogue's one uninstalled bundled app, so the Featured card's Install is Notes'. */
    private fun tapFeaturedInstall() {
        compose.onNode(hasText(string(R.string.action_install)) and inFeatured).performClick()
        compose.waitForIdle()
    }

    private fun tap(labelRes: Int) {
        compose.onNodeWithText(string(labelRes)).performClick()
        compose.waitForIdle()
    }

    private fun barTop() = compose.onNodeWithTag(TAB_BAR_TAG).getUnclippedBoundsInRoot().top

    /** The reported repro, up to the point of the bug: Store tab, then *Open* on the card. */
    private fun openTodoFromTheStore() {
        tap(R.string.tab_store)
        tap(R.string.action_open)
        // The plugin's large title, the app's own name -- proof the plugin route is
        // on top before the tab is tapped, so a passing assertion below cannot mean
        // "never left the Store".
        compose.onNodeWithText(string(R.string.test_app_todo)).assertIsDisplayed()
    }

    @Test
    fun `a tab tap from a plugin screen lands on that tab`() {
        start()
        openTodoFromTheStore()

        tap(R.string.tab_store)

        // The Store's large title, a heading: the tab's own label is the same word but no heading.
        compose.onNode(hasText(string(R.string.store_title)) and isHeading()).assertIsDisplayed()
    }

    @Test
    @Config(application = android.app.Application::class, qualifiers = "w360dp-h360dp")
    fun `the Store draws under the bar and its last row scrolls clear of it`() {
        // LocalChromeInsets reaching a migrated screen: short enough that the catalogue must scroll.
        start()
        tap(R.string.tab_store)
        val list = compose.onNode(hasScrollAction())
        assertTrue("the Store stops above the bar", list.getUnclippedBoundsInRoot().bottom > barTop())

        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val last = list.onChildren().onLast().getUnclippedBoundsInRoot()
        assertTrue("last row ends at ${last.bottom}, bar starts at ${barTop()}", last.bottom <= barTop())
    }

    @Test
    @Config(application = android.app.Application::class, qualifiers = "w360dp-h360dp")
    fun `My apps draws under the bar and its last row scrolls clear of it`() {
        // The store shoot's report: the last tile ended under the tab bar. Same contract as the
        // Store's above, through the same scaffold.
        start()
        tap(R.string.tab_apps)
        val list = compose.onNode(hasScrollAction())
        assertTrue("My apps stops above the bar", list.getUnclippedBoundsInRoot().bottom > barTop())

        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val last = list.onChildren().onLast().getUnclippedBoundsInRoot()
        assertTrue("last row ends at ${last.bottom}, bar starts at ${barTop()}", last.bottom <= barTop())
    }

    @Test
    @Config(application = android.app.Application::class, qualifiers = "w360dp-h360dp")
    fun `once My apps scrolls, its plus circle sits inside the scroll edge, not over bare tiles`() {
        // The store shoot's report: scrolled tiles slid under the "+" unfaded, and a tile's own
        // "..." sat under it. At rest the edge stops above the circle so the large title beside it
        // reads; scrolled, it covers the circle's whole row.
        start()
        tap(R.string.tab_apps)
        val plus = compose.onNodeWithContentDescription(string(R.string.apps_action_browse_store))
            .getUnclippedBoundsInRoot()
        fun edgeBottom() = compose.onNodeWithTag(SCROLL_EDGE_TAG).getUnclippedBoundsInRoot().bottom
        assertTrue(
            "at rest the edge ends at ${edgeBottom()}, the circle starts at ${plus.top}",
            edgeBottom() <= plus.top,
        )

        compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100f) }
        compose.waitForIdle()

        assertTrue(
            "scrolled, the edge ends at ${edgeBottom()}, the circle at ${plus.bottom}",
            edgeBottom() >= plus.bottom,
        )
    }

    @Test
    fun `a tab tap from a plugin screen lands on a tab the plugin was not opened from`() {
        // The other half of the rule: not "the tab you came from wins" but "the tab you
        // tapped wins", whichever one that is.
        start()
        openTodoFromTheStore()

        tap(R.string.tab_apps)

        // The installed app's card, not apps_title: the tab's own label is the same string.
        compose.onNodeWithText(string(R.string.test_app_todo)).assertIsDisplayed()
    }

    @Test
    fun `a plugin screen keeps the tab it was opened from selected`() {
        // A plugin route is a detail pushed over a tab, not a fifth tab. It used to
        // match no tab at all, which left the whole bar unselected.
        start()
        openTodoFromTheStore()

        compose.onNodeWithText(string(R.string.tab_store)).assertIsSelected()
    }

    @Test
    fun `a plugin opened from another tab keeps that tab selected`() {
        // "The tab it was opened from", not "the Store": the same plugin route reached
        // from My apps must light My apps, which is the whole claim.
        start()
        tap(R.string.tab_apps)
        compose.onNodeWithText(string(R.string.test_app_todo)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.test_app_todo)).assertIsDisplayed()

        compose.onNodeWithText(string(R.string.tab_apps)).assertIsSelected()
    }

    @Test
    fun `Ask Superin on a plugin screen switches to the Chat tab`() {
        start()
        tap(R.string.tab_apps)
        compose.onNodeWithText(string(R.string.test_app_todo)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.test_app_todo)).assertIsDisplayed()

        compose.onNodeWithContentDescription(string(R.string.cd_ask_superin)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.tab_chat)).assertIsSelected()
        compose.onNodeWithText(string(R.string.chat_input_placeholder)).assertIsDisplayed()
        // The chat screen consumed the request, so a later return to Chat stays quiet.
        assertFalse(chatViewModel.state.value.focusComposer)
        // And the flag was not vacuous: the field really holds the focus.
        compose.onNode(hasSetTextAction()).assertIsFocused()
    }

    /** My apps, then the Recent activity row -- never a direct `navigate("activity")`. */
    private fun openActivityFromMyApps() {
        tap(R.string.tab_apps)
        tap(R.string.apps_recent_activity)
        compose.onNodeWithText(string(R.string.activity_title)).assertIsDisplayed()
    }

    @Test
    fun `Activity keeps the My apps tab selected`() {
        start()

        openActivityFromMyApps()

        compose.onNodeWithText(string(R.string.tab_apps)).assertIsSelected()
    }

    @Test
    fun `a plugin opened from an Activity row keeps My apps lit and backs out to Activity`() {
        start()
        openActivityFromMyApps()

        // The Activity screen's own row, not the strip's: the strip is behind it.
        compose.onNodeWithText("Buy milk", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.test_app_todo)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.tab_apps)).assertIsSelected()

        compose.onNodeWithContentDescription(string(com.superin.platform.sdk.R.string.superin_cd_back)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.activity_title)).assertIsDisplayed()
    }

    @Test
    fun `a row with no routable card selects Chat and loads its conversation`() {
        start()
        openActivityFromMyApps()

        // The card-less row has its own tool label, so no row order is assumed.
        compose.onNodeWithText(string(R.string.action_install), useUnmergedTree = true).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.tab_chat)).assertIsSelected()
        assertTrue("/v1/conversations/c9/messages" in requested)
    }

    @Test
    @Config(application = android.app.Application::class, qualifiers = "w700dp-h600dp")
    fun `at 600 dp and wider the capsule bar is centred, capped, and still switches tabs`() {
        // The rail is gone (spec §2): one floating bar serves every width.
        start()

        val bar = compose.onNodeWithTag(TAB_BAR_TAG).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val cap = with(Density(RuntimeEnvironment.getApplication())) { TabBarMaxWidth.toPx() }
        assertTrue("bar is ${bar.width}px, cap $cap", bar.width <= cap + 1f)
        assertEquals(root.center.x, bar.center.x, 1f)
        listOf(R.string.tab_chat, R.string.tab_store, R.string.tab_apps, R.string.tab_profile).forEach {
            compose.onNode(hasText(string(it)) and isSelectable() and hasAnyAncestor(hasTestTag(TAB_BAR_TAG)))
                .assertIsDisplayed()
        }

        compose.onNode(hasText(string(R.string.tab_store)) and isSelectable()).performClick()
        compose.waitForIdle()

        compose.onNode(hasText(string(R.string.tab_store)) and isSelectable()).assertIsSelected()
    }

    @Test
    @Config(application = android.app.Application::class, qualifiers = "w1000dp-h800dp")
    fun `on a tablet the signed-in content is a column of at most 840 dp`() {
        start()
        tap(R.string.tab_profile)

        val content = compose.onNodeWithTag(SHELL_CONTENT_TAG).fetchSemanticsNode().boundsInRoot
        val max = with(Density(RuntimeEnvironment.getApplication())) { SignedInMaxWidth.toPx() }
        assertTrue("content is ${content.width}px, cap $max", content.width <= max + 1f)
        // Not just narrower than the window: the cap is what set it, so the column is really there.
        assertTrue(content.width >= max - 1f)
    }

    @Test
    fun `Chat draws under the floating bar and keeps its composer above it`() {
        // Every route draws under the floating bar and pads by `LocalChromeInsets` (spec §2), so Chat's
        // frame runs to the window's bottom.
        start()

        val chat = compose.onNodeWithTag(CHAT_SCREEN_TAG).getUnclippedBoundsInRoot()
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        assertEquals(root.bottom.value, chat.bottom.value, 0.5f)
        val field = compose.onNode(hasSetTextAction()).getUnclippedBoundsInRoot()
        assertTrue("composer ends at ${field.bottom}, bar starts at ${barTop()}", field.bottom <= barTop())
    }

    @Test
    fun `a plugin route has Back and Ask Superin circles, no app bar, and its title below them`() {
        start()
        openTodoFromTheStore()

        val back = compose.onNodeWithContentDescription(string(com.superin.platform.sdk.R.string.superin_cd_back))
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val ask = compose.onNodeWithContentDescription(string(R.string.cd_ask_superin))
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        // The circles' box sits at the shell's top (status bar + 8 dp; Robolectric's status bar is 0),
        // so the 44 dp circle inside the 48 dp box shows at status + 10 (spec §2).
        assertEquals(8f, back.top.value, 0.5f)
        assertEquals("one row", back.top.value, ask.top.value, 0.5f)
        assertTrue("Back ${back.right} runs into Ask ${ask.left}", back.right < ask.left)
        // The app's name is said once, by the plugin's own large title: no app bar repeats it.
        compose.onAllNodesWithText(string(R.string.test_app_todo)).assertCountEquals(1)
        val title = compose.onNode(hasText(string(R.string.test_app_todo)) and isHeading()).getUnclippedBoundsInRoot()
        assertTrue("title starts at ${title.top}, circles end at ${back.bottom}", title.top >= back.bottom)
    }

    @Test
    fun `a double tap on Back pops the plugin once, not the tab under it too`() {
        start()
        openTodoFromTheStore()

        // Both taps land while the route is still fading out: a frozen clock keeps the circle on screen.
        compose.mainClock.autoAdvance = false
        val back = compose.onNodeWithContentDescription(string(com.superin.platform.sdk.R.string.superin_cd_back))
        back.performClick()
        back.performClick()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        compose.onNode(hasText(string(R.string.store_title)) and isHeading()).assertIsDisplayed()
    }

    @Test
    fun `TalkBack reads a plugin route's Back and Ask circles before the plugin`() {
        start()
        openTodoFromTheStore()

        val back = hasContentDescription(string(com.superin.platform.sdk.R.string.superin_cd_back))
        compose.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true) and
                SemanticsMatcher.expectValue(SemanticsProperties.TraversalIndex, -1f) and
                hasAnyDescendant(back) and
                hasAnyDescendant(hasContentDescription(string(R.string.cd_ask_superin))),
        ).assertExists()
    }

    @Test
    fun `a plugin route draws under the floating bar and keeps its content above it`() {
        // Every route draws under the floating bar and pads by `LocalChromeInsets` (spec §2), so the
        // plugin runs to the window's bottom.
        start()
        openTodoFromTheStore()

        val empty = hasText(string(R.string.apps_empty_title))
        val body = compose.onNode(hasScrollAction() and hasAnyDescendant(empty)).getUnclippedBoundsInRoot()
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        assertEquals(root.bottom.value, body.bottom.value, 0.5f)
        val line = compose.onNodeWithText(string(R.string.apps_empty_title)).getUnclippedBoundsInRoot()
        assertTrue("content ends at ${line.bottom}, bar starts at ${barTop()}", line.bottom <= barTop())
    }

    @Test
    fun `Activity draws under the floating bar and keeps its rows above it`() {
        // Every route draws under the floating bar and pads by `LocalChromeInsets` (spec §4), so
        // Activity's list runs to the window's bottom.
        start()
        openActivityFromMyApps()

        val list = compose.onNode(
            hasScrollAction() and hasAnyDescendant(hasText("Buy milk")),
        ).getUnclippedBoundsInRoot()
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

    @Test
    fun `the paywall's last row scrolls clear of the floating bar`() {
        start()
        tap(R.string.tab_profile)
        compose.onNodeWithText(string(R.string.profile_upgrade)).performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val restore = compose.onNodeWithText(string(R.string.billing_restore)).getUnclippedBoundsInRoot()
        assertTrue("Restore ends at ${restore.bottom}, bar starts at ${barTop()}", restore.bottom <= barTop())
    }

    @Test
    fun `Profile's last line scrolls clear of the floating bar`() {
        start()
        tap(R.string.tab_profile)

        compose.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val version = RuntimeEnvironment.getApplication().getString(R.string.profile_version, BuildConfig.VERSION_NAME)
        val line = compose.onNodeWithText(version).getUnclippedBoundsInRoot()
        assertTrue("version ends at ${line.bottom}, bar starts at ${barTop()}", line.bottom <= barTop())
    }

    @Test
    fun `a plugin screen's large title names the app`() {
        start()
        openTodoFromTheStore()

        compose.onNode(hasText(string(R.string.test_app_todo)) and isHeading()).assertIsDisplayed()
    }

    @Test
    fun `the chat transcript survives a tab switch`() {
        // What the dropped restoreState used to protect. The chat destination is now
        // recreated on every switch, so only the hoisted ViewModel can carry this.
        start()
        chatViewModel.send(SENT)
        compose.waitForIdle()
        compose.onNodeWithText(SENT).assertIsDisplayed()

        tap(R.string.tab_store)
        tap(R.string.tab_chat)

        compose.onNodeWithText(SENT).assertIsDisplayed()
    }

    @Test
    fun `a deep link opens its plugin destination and is consumed`() {
        var handled = 0

        start(
            deepLinkRoute = AppRegistry.routeOf("todo", mapOf("taskId" to "t1")),
            onDeepLinkHandled = { handled++ },
        )

        // The app's own title is rendered only by the plugin destination, proving the
        // parameterized route was accepted by the real NavHost rather than merely consumed.
        compose.onNodeWithText(string(R.string.test_app_todo)).assertIsDisplayed()
        assertEquals(1, handled)
    }

    @Test
    fun `a deep link to the plugin already on top opens it afresh, and one Back still leaves it`() {
        val route = AppRegistry.routeOf("todo", mapOf("taskId" to "t1"))
        val link = mutableStateOf<String?>(route)
        start(link = link, onDeepLinkHandled = { link.value = null }, entries = listOf(VisitEntry("todo")))
        compose.onNodeWithText("t1 seen 0").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("t1 seen 1").assertIsDisplayed()

        // The same push tapped again while its app is open: launchSingleTop kept the screen that had already
        // taken these params, so the second tap did nothing.
        link.value = route
        compose.waitForIdle()

        compose.onNodeWithText("t1 seen 0").assertIsDisplayed()
        // Replaced, not stacked: one Back leaves the plugin.
        compose.onNodeWithContentDescription(string(com.superin.platform.sdk.R.string.superin_cd_back)).performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("t1", substring = true).assertCountEquals(0)
    }

    @Test
    fun `a premium Install finishes itself once the purchase verifies`() {
        start()
        tap(R.string.tab_store)
        tapFeaturedInstall()
        // The refusal opened the paywall rather than an error on the Store.
        compose.onNodeWithText(string(R.string.billing_hero_title)).assertIsDisplayed()

        tap(R.string.billing_subscribe)

        // The second install is the paywall's, fired off the verify -- the user never went
        // back to the Store to tap Install again.
        assertEquals(listOf(HttpStatusCode.Forbidden, HttpStatusCode.NoContent), notesInstalls)
        compose.onNodeWithText(string(R.string.billing_success_title)).assertIsDisplayed()
    }

    @Test
    fun `installing an app offers to try it, and Try it fills the chat composer`() {
        premium = true // the fake server accepts Notes' install
        start()
        tap(R.string.tab_store)
        tapFeaturedInstall()
        val prompt = string(R.string.billing_hero_title)
        compose.onNodeWithText(
            string(R.string.store_installed_banner).format(string(R.string.test_app_notes), prompt),
        ).assertIsDisplayed()
        // The shell's host is lifted above the floating bar, not drawn behind it. The capsule itself
        // (the Snackbar's PillShape Surface), not its action: the action sits inside its padding.
        val capsule = SemanticsMatcher.expectValue(SemanticsProperties.Shape, PillShape) and
            hasAnyDescendant(hasText(string(R.string.store_installed_try)))
        val banner = compose.onNode(capsule).getUnclippedBoundsInRoot()
        assertTrue("banner ends at ${banner.bottom}, bar starts at ${barTop()}", banner.bottom <= barTop())

        tap(R.string.store_installed_try)

        compose.onNode(hasSetTextAction() and hasText(prompt)).assertIsDisplayed()
    }

    @Test
    fun `installing from the detail sheet shows no banner behind its scrim`() {
        // The sheet is its own window, so the Shell's snackbar would draw under it and time out unseen;
        // the sheet's own Try saying chips do the banner's job.
        premium = true
        start()
        tap(R.string.tab_store)
        compose.onNode(hasText(string(R.string.test_app_notes)) and !inFeatured).performScrollTo().performClick()
        compose.waitForIdle()
        val abilities = hasText(string(R.string.store_detail_abilities), ignoreCase = true)
        compose.onNode(abilities).assertIsDisplayed()

        compose.onNode(hasText(string(R.string.action_install)) and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()

        // The install ran, so the missing banner is the rule and not an install that never happened.
        assertEquals(listOf(HttpStatusCode.NoContent), notesInstalls)
        compose.onNodeWithText(string(R.string.store_installed_try)).assertDoesNotExist()
    }

    @Test
    fun `switching to Chat takes the install banner with it`() {
        premium = true
        start()
        tap(R.string.tab_store)
        tapFeaturedInstall()
        compose.onNodeWithText(string(R.string.store_installed_try)).assertIsDisplayed()

        tap(R.string.tab_chat)

        compose.onNodeWithText(string(R.string.store_installed_try)).assertDoesNotExist()
    }

    @Test
    fun `a banner still queued behind another does not surface on Chat`() {
        premium = true
        start()
        tap(R.string.tab_store)
        tapFeaturedInstall()
        compose.onNodeWithText(string(R.string.store_installed_try)).assertIsDisplayed()
        // A second install lands while the first banner is still up, so its banner is queued.
        storeViewModel.install("notes")
        compose.waitForIdle()

        tap(R.string.tab_chat)

        compose.onNodeWithText(string(R.string.store_installed_try)).assertDoesNotExist()
    }

    @Test
    fun `a paywall opened from Profile installs nothing`() {
        // Plain "billing", with no installAppId: it must still resolve to the paywall, and a
        // purchase made there installs nothing.
        start()
        tap(R.string.tab_profile)
        compose.onNodeWithText(string(R.string.profile_upgrade)).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.billing_hero_title)).assertIsDisplayed()

        tap(R.string.billing_subscribe)

        compose.onNodeWithText(string(R.string.billing_success_title)).assertIsDisplayed()
        assertEquals(emptyList<HttpStatusCode>(), notesInstalls)
    }

    @Test
    fun `leaving the paywall drops the Install that opened it`() {
        // The install belongs to that paywall visit: back out, buy later from Profile, and
        // Notes must not be installed behind the user's back.
        start()
        tap(R.string.tab_store)
        tapFeaturedInstall()
        compose.onNodeWithContentDescription(string(R.string.billing_cd_close)).performClick()
        compose.waitForIdle()
        tap(R.string.tab_profile)
        compose.onNodeWithText(string(R.string.profile_upgrade)).performScrollTo().performClick()
        compose.waitForIdle()

        tap(R.string.billing_subscribe)

        compose.onNodeWithText(string(R.string.billing_success_title)).assertIsDisplayed()
        assertEquals(listOf(HttpStatusCode.Forbidden), notesInstalls)
    }

    @Test
    fun `the paywall closes from its Close circle, which has no Ask Superin beside it`() {
        start()
        tap(R.string.tab_profile)
        compose.onNodeWithText(string(R.string.profile_upgrade)).performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithContentDescription(string(R.string.cd_ask_superin)).assertDoesNotExist()
        compose.onNodeWithContentDescription(string(R.string.billing_cd_close))
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.waitForIdle()
        compose.onNode(hasText(string(R.string.profile_title)) and isHeading()).assertIsDisplayed()
    }

    @Test
    fun `a settled chat turn re-reads the plan once`() {
        // A turn is what spends the allowance Chat and Profile show, so each one that settles
        // asks again -- once, not once per delta.
        start()
        val before = entitlementReads
        val gate = CompletableDeferred<Unit>().also { replyGate = it }

        chatViewModel.send(SENT)
        compose.waitForIdle()
        // Settled, not started: the read has to come after the turn has spent its message.
        assertEquals("read while the turn was in flight", before, entitlementReads)

        gate.complete(Unit)
        compose.waitForIdle()
        assertEquals(before + 1, entitlementReads)
    }
}
