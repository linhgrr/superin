package com.superin.app.store

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.JSON_HEADERS
import com.superin.app.R
import com.superin.app.TestAppEntry
import com.superin.app.activity.ActivityApi
import com.superin.app.activity.ActivityViewModel
import com.superin.app.activity.latest
import com.superin.app.notificationsViewModel
import com.superin.app.platformHttp
import com.superin.app.storeViewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.ActivityOut
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.LocalChromeInsets
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import com.superin.platform.sdk.R as SdkR

/**
 * Guards the crash `routeForApp` was extracted for: this screen used to offer Open for
 * anything the *server* reported installed, and `MainActivity` registers a destination
 * only for the plugins this build bundles. Ship a plugin to the backend before users
 * update and opening that row throws.
 *
 * Only a UI test reaches it -- `routeForApp` can be unit-tested, but not the question
 * of whether the composable actually consults it before wiring `onOpenApp`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// See StoreScreenTest: a screen test constructs the one ViewModel it needs by hand
// rather than booting SuperinApp. The real application does start now even where
// AndroidKeyStore is unshadowed, but it would bring an HTTP client and a device id
// this test never uses.
@Config(application = android.app.Application::class)
class AppsScreenTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    private var deleted: String? = null

    private var deleteCount = 0

    private var posted: String? = null

    private val opened = mutableListOf<String>()

    private var notificationUpdate: Pair<String, Boolean>? = null

    private var browseCount = 0

    private var seeAllCount = 0

    private val activityRequests = mutableListOf<String>()

    private fun activityRow(n: Int) = ActivityOut(
        id = "a$n",
        appId = "todo",
        tool = "todo.add",
        card = ChatCard(appId = "todo", title = "Task $n", params = mapOf("taskId" to "t$n")),
        conversationId = "c$n",
        createdAt = "2026-10-04T0$n:00:00Z",
    )

    private fun activityPage(rows: List<ActivityOut>) = """{"items":${Json.encodeToString(rows)},"next_cursor":null}"""

    private fun activityViewModel(
        body: String = activityPage(emptyList()),
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = ActivityViewModel(
        ActivityApi(
            platformHttp(dispatcher) { request ->
                activityRequests += request.url.encodedPath
                respond(body, status, JSON_HEADERS)
            },
        ),
    )

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun string(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    // Both installed server-side. Only "todo" is bundled below, which is ordinary
    // deployment skew: the server's registry and this build's plugin set are
    // discovered independently (server/loader.py vs settings.gradle.kts).
    private fun viewModel(): StoreViewModel {
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":true,"entitled":true,"notifications":true},
             {"id":"notes","name":"Notes","icon":"y","premium":false,"installed":true,"entitled":true}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Delete) {
                deleted = request.url.encodedPath
                deleteCount++
            }
            respond(apps, HttpStatusCode.OK, JSON_HEADERS)
        }
        return storeViewModel(http)
    }

    // What MainActivity hands the screen: one AppEntry per plugin this build bundles.
    // The shell-owned entry has real shell/SDK resources, so the row exercises resource
    // resolution without coupling this suite to whichever plugins the build bundles.
    private val snackbarHost = SnackbarHostState()

    private fun show(
        vm: StoreViewModel,
        prefsBody: String = """{"prefs":[{"app_id":"todo","enabled":true}]}""",
        bundled: Map<String, com.superin.platform.sdk.AppEntry> = mapOf("todo" to TestAppEntry("todo")),
        activity: ActivityViewModel = activityViewModel(),
        chrome: WindowInsets = WindowInsets(0),
    ) {
        val notifications = notificationsViewModel(
            platformHttp(dispatcher) { request ->
                if (request.method == HttpMethod.Put) {
                    val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    notificationUpdate = request.url.encodedPath to body.getValue("enabled").jsonPrimitive.boolean
                    respond("", HttpStatusCode.NoContent)
                } else {
                    respond(prefsBody, HttpStatusCode.OK, JSON_HEADERS)
                }
            },
        )
        compose.setContent {
            SuperinTheme {
                CompositionLocalProvider(LocalChromeInsets provides chrome) {
                    Box {
                        val activityState by activity.state.collectAsStateWithLifecycle()
                        AppsRoute(
                            vm,
                            notifications,
                            latestActivity = activityState.latest,
                            onRefreshActivity = activity::refresh,
                            bundled = bundled,
                            snackbarHostState = snackbarHost,
                            onOpenApp = { opened += it },
                            onBrowseStore = { browseCount++ },
                            onPrompt = { _, _ -> },
                            onToggleNotifications = notifications::setEnabled,
                            onOpenActivity = { seeAllCount++ },
                        )
                        SnackbarHost(snackbarHost, Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }
        vm.refresh()
        compose.waitForIdle()
    }

    private fun openOptions(appName: String) {
        compose.onNodeWithContentDescription(string(R.string.cd_app_options, appName)).performClick()
        compose.waitForIdle()
    }

    private fun removeFromMenu(appName: String) {
        openOptions(appName)
        compose.onNodeWithText(string(R.string.action_uninstall)).performClick()
        compose.waitForIdle()
    }

    // Scoped to the AlertDialog by its Cancel sibling: its confirm button reads "Remove", the
    // same as the menu item, and isDialog() would also match a ModalBottomSheet.
    private fun confirmButton() = compose.onNode(
        hasText(string(R.string.action_uninstall)) and hasAnySibling(hasText(string(R.string.action_cancel))),
    )

    // Installed, premium, entitlement expired -- the `UserApp` row is still there and the
    // server says it may not be used. The one state that used to disappear from this tab
    // entirely, which is also the only tab that can uninstall it.
    private fun lockedViewModel(name: String = "Notes"): StoreViewModel {
        val apps = """
            [{"id":"notes","name":"$name","icon":"y","premium":true,"installed":true,"entitled":false}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { request ->
            when (request.method) {
                HttpMethod.Delete -> {
                    deleted = request.url.encodedPath
                    deleteCount++
                    respond("", HttpStatusCode.NoContent)
                }
                HttpMethod.Post -> {
                    posted = request.url.encodedPath
                    respond(
                        """{"error":{"code":"premium_required"}}""",
                        HttpStatusCode.Forbidden,
                        JSON_HEADERS,
                    )
                }
                else -> respond(apps, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        return storeViewModel(http)
    }

    private val fourRows = (1..4).map(::activityRow)

    @Test
    fun `the Recent activity row shows the newest event only, and opens Activity`() {
        show(viewModel(), activity = activityViewModel(activityPage(fourRows)))

        compose.onNodeWithText("Task 1", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Task 2", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.apps_recent_activity)).performClick()

        assertEquals(1, seeAllCount)
    }

    @Test
    fun `the Recent activity row sits above the tiles`() {
        show(viewModel(), activity = activityViewModel(activityPage(fourRows)))

        val row = compose.onNodeWithText(string(R.string.apps_recent_activity)).getUnclippedBoundsInRoot()
        val tile = compose.onNodeWithText("Todo", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(row.bottom <= tile.top)
    }

    // Todo installed, Notes offered: what Suggested is for.
    private fun suggestingViewModel(): StoreViewModel {
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":true,"entitled":true},
             {"id":"notes","name":"Notes","icon":"y","premium":false,"installed":false}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) posted = request.url.encodedPath
            respond(apps, HttpStatusCode.OK, JSON_HEADERS)
        }
        return storeViewModel(http)
    }

    private val bothBundled = mapOf("todo" to TestAppEntry("todo"), "notes" to TestAppEntry("notes"))

    @Test
    @Config(qualifiers = "w400dp-h900dp") // tall enough that the list composes the Suggested group
    fun `an app not yet installed is suggested, and its Install installs it`() {
        show(suggestingViewModel(), bundled = bothBundled)

        compose.onNode(hasText(string(R.string.apps_suggested)) and isHeading()).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.action_install)).performClick()
        compose.waitForIdle()

        assertEquals("/v1/store/apps/notes/install", posted)
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun `a suggested row opens its detail sheet`() {
        show(suggestingViewModel(), bundled = bothBundled)

        compose.onNode(hasText(string(R.string.test_app_notes)) and hasClickAction()).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.store_detail_abilities)).assertIsDisplayed()
    }

    @Test
    fun `nothing to suggest shows no Suggested group`() {
        show(viewModel()) // both installed

        compose.onNodeWithText(string(R.string.apps_suggested)).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun `an incomplete last row keeps its tile as wide as a full row's`() {
        // Todo + Notes + Add more = three cells at two columns: the last row holds one tile.
        show(viewModel())

        val full = compose.onNode(hasText("Todo") and hasClickAction()).getUnclippedBoundsInRoot()
        val last = compose.onNode(
            hasText(string(R.string.apps_add_more)) and hasClickAction(),
        ).getUnclippedBoundsInRoot()
        assertEquals(full.width, last.width)
    }

    @Test
    fun `pulling the grid refreshes the activity too`() {
        show(viewModel(), activity = activityViewModel(activityPage(fourRows)))
        val before = activityRequests.size

        compose.onNode(hasScrollAction()).performTouchInput { swipeDown() }
        compose.waitForIdle()

        assertEquals(before + 1, activityRequests.size)
    }

    @Test
    fun `the empty state never shows the strip`() {
        val vm = storeViewModel(platformHttp(dispatcher) { respond("[]", HttpStatusCode.OK, JSON_HEADERS) })
        show(vm, activity = activityViewModel(activityPage(fourRows)))

        compose.onNodeWithText(string(R.string.apps_empty_title)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.apps_recent_activity)).assertDoesNotExist()
    }

    @Test
    fun `no activity means no strip`() {
        show(viewModel())

        compose.onNodeWithText(string(R.string.apps_recent_activity)).assertDoesNotExist()
        compose.onNodeWithText("Todo").assertIsDisplayed()
    }

    @Test
    fun `a failing activity feed shows no strip and no error`() {
        show(viewModel(), activity = activityViewModel("not json", HttpStatusCode.InternalServerError))

        compose.onNodeWithText(string(R.string.apps_recent_activity)).assertDoesNotExist()
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertDoesNotExist()
        compose.onNodeWithText("Todo").assertIsDisplayed()
    }

    @Test
    fun `entering My apps loads the activity`() {
        // The pull gesture is not driven in this suite, so pull-to-refresh's `activity.refresh()`
        // is covered by reading, not by a request count.
        show(viewModel())

        assertEquals(listOf("/v1/activity"), activityRequests)
    }

    @Test
    fun `a lapsed premium install is still listed and still uninstallable`() {
        // Before: the list was filtered to installed AND entitled, so the day a
        // subscription lapsed the row vanished from the one screen that owns Uninstall --
        // and the Store offered only Install, which the backend refuses. The app became
        // unmanageable without being gone.
        show(lockedViewModel(), prefsBody = """{"prefs":[]}""", bundled = mapOf("notes" to TestAppEntry("notes")))

        compose.onNodeWithText("Notes").assertIsDisplayed()
        removeFromMenu("Notes")
        confirmButton().performClick()
        compose.waitForIdle()

        assertEquals("/v1/store/apps/notes/install", deleted)
    }

    @Test
    fun `tapping a lapsed premium card goes to the paywall and never opens the app`() {
        // The routing half. `entitled` is the server's answer and this only agrees with
        // it. Bundled deliberately, so the paywall is about entitlement and not about the
        // build having no code for the app.
        show(lockedViewModel(), prefsBody = """{"prefs":[]}""", bundled = mapOf("notes" to TestAppEntry("notes")))

        compose.onNodeWithText("Notes").performClick()
        compose.waitForIdle()

        // The same call Install makes, so the backend stays the only authority on
        // entitlement; its `premium_required` is what the shell turns into billing.
        assertEquals("/v1/store/apps/notes/install", posted)
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun `Remove in the menu asks first and uninstalls nothing yet`() {
        show(viewModel())

        removeFromMenu("Todo")

        compose.onNodeWithText(string(R.string.apps_uninstall_title, "Todo")).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.apps_uninstall_body)).assertIsDisplayed()
        assertEquals(0, deleteCount)
    }

    @Test
    fun `confirming the dialog uninstalls the app it belongs to, once`() {
        show(viewModel())
        removeFromMenu("Todo")

        confirmButton().performClick()
        compose.waitForIdle()

        assertEquals(1, deleteCount)
        assertEquals("/v1/store/apps/todo/install", deleted)
    }

    @Test
    fun `a failed uninstall is a snackbar with no retry, and the grid stays`() {
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":true,"entitled":true}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Delete) {
                respond("""{"error":{"code":"unknown_app","params":{}}}""", HttpStatusCode.NotFound, JSON_HEADERS)
            } else {
                respond(apps, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        show(storeViewModel(http))
        removeFromMenu("Todo")

        confirmButton().performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(SdkR.string.superin_error_unknown_app)).assertIsDisplayed()
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertDoesNotExist()
        compose.onNodeWithContentDescription(string(SdkR.string.superin_cd_error), useUnmergedTree = true)
            .assertDoesNotExist()
        compose.onNodeWithText("Todo").assertIsDisplayed()
    }

    @Test
    fun `cancelling the dialog uninstalls nothing`() {
        show(viewModel())
        removeFromMenu("Todo")

        compose.onNodeWithText(string(R.string.action_cancel)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.apps_uninstall_title, "Todo")).assertDoesNotExist()
        assertEquals(0, deleteCount)
    }

    @Test
    fun `tapping a bundled app opens it`() {
        show(viewModel())

        compose.onNodeWithText("Todo").performClick()

        assertEquals(listOf("todo"), opened)
    }

    @Test
    fun `an installed app this build does not bundle is inert and says so`() {
        show(viewModel())

        compose.onNodeWithText("Notes").assertHasNoClickAction()
        compose.onNodeWithText(string(R.string.store_needs_update), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `tapping the options button opens the menu and does not open the app`() {
        show(viewModel())

        openOptions("Todo")

        compose.onNodeWithText(string(R.string.action_uninstall)).assertIsDisplayed()
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun `the menu of an unbundled app has no Details item`() {
        show(viewModel())

        openOptions("Notes")

        compose.onNodeWithText(string(R.string.apps_action_details)).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.action_uninstall)).assertIsDisplayed()
    }

    @Test
    fun `a lapsed app this build does not bundle stays inert and says it needs an update`() {
        // Data honesty: an upgrade would unlock an app this build cannot open, a control that
        // cannot deliver. So no paywall tap -- only the update line, and Remove in the menu.
        show(lockedViewModel(), prefsBody = """{"prefs":[]}""", bundled = emptyMap())

        compose.onNodeWithText("Notes").assertHasNoClickAction()
        compose.onNodeWithText(string(R.string.store_needs_update), useUnmergedTree = true).assertExists()
        assertEquals(null, posted)
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun `two cards share a row on a 360dp phone`() {
        // The grid was one column on most phones: a second side margin on top of the grid's own
        // left 328dp, which 160dp cells cannot halve.
        show(viewModel())

        // The names, unmerged: Notes is inert, so its text is not folded into its card node.
        val todo = compose.onNodeWithText("Todo", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val notes = compose.onNodeWithText("Notes", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(todo.top, notes.top)
        assertTrue("the cards are stacked, not side by side", todo.left != notes.left)
    }

    @Test
    fun `the large title names the screen, with no count`() {
        show(viewModel())

        compose.onNode(hasText(string(R.string.apps_title)) and isHeading()).assertIsDisplayed()
    }

    @Test
    fun `the plus circle opens the Store`() {
        show(viewModel())

        compose.onNodeWithContentDescription(string(R.string.apps_action_browse_store)).performClick()

        assertEquals(1, browseCount)
    }

    @Test
    fun `the large title starts below the top chrome`() {
        show(viewModel(), chrome = WindowInsets(top = 40.dp))

        val title = compose.onNode(hasText(string(R.string.apps_title)) and isHeading()).getUnclippedBoundsInRoot()
        assertTrue("title starts at ${title.top}", title.top >= 40.dp)
    }

    @Test
    fun `the last tile scrolls clear of the bottom chrome`() {
        val apps = (1..12).joinToString(",", "[", "]") {
            """{"id":"a$it","name":"App $it","icon":"x","premium":false,"installed":true,"entitled":true}"""
        }
        val vm = storeViewModel(platformHttp(dispatcher) { respond(apps, HttpStatusCode.OK, JSON_HEADERS) })
        show(vm, prefsBody = """{"prefs":[]}""", chrome = WindowInsets(bottom = 80.dp))
        val list = compose.onNode(hasScrollAction())

        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val last = list.onChildren().onLast().getUnclippedBoundsInRoot()
        val chromeTop = compose.onRoot().getUnclippedBoundsInRoot().bottom - 80.dp
        assertTrue("last tile ends at ${last.bottom}, chrome starts at $chromeTop", last.bottom <= chromeTop)
    }

    @Test
    fun `two tile columns on any phone, more when wide`() {
        assertEquals(2, tileColumns(320.dp))
        assertEquals(2, tileColumns(411.dp))
        assertEquals(3, tileColumns(600.dp))
        assertEquals(5, tileColumns(840.dp))
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp") // tall enough that the lazy grid composes all three cards
    fun `each card shows the status it is in`() {
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":true,"entitled":true,"notifications":true},
             {"id":"wallet","name":"Wallet","icon":"x","premium":false,"installed":true,"entitled":true},
             {"id":"notes","name":"Notes","icon":"y","premium":true,"installed":true,"entitled":false}]
        """.trimIndent()
        val vm = storeViewModel(platformHttp(dispatcher) { respond(apps, HttpStatusCode.OK, JSON_HEADERS) })
        show(
            vm,
            prefsBody = """{"prefs":[{"app_id":"todo","enabled":false}]}""",
            bundled = listOf("todo", "wallet", "notes").associateWith { TestAppEntry(it) },
        )

        // Unmerged: each card merges its texts into one node, so name and pill share it.
        for (status in listOf(
            R.string.apps_status_notifications_off,
            R.string.apps_status_active,
            R.string.apps_status_premium_ended,
        )) {
            compose.onNodeWithText(string(status), useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    fun `Details in the menu opens the detail sheet`() {
        show(viewModel())

        openOptions("Todo")
        compose.onNodeWithText(string(R.string.apps_action_details)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.store_detail_abilities), ignoreCase = true).assertIsDisplayed()
    }

    /**
     * The 48dp minimum, asserted because a `.height(48.dp).padding(top = ...)` ordering once
     * measured a button at 32dp -- every other test stayed green because it was still there
     * and still clickable. The menu button is the one hand-sized target left on the card; its
     * 40dp glyph is padded out to 48dp of touch bounds, which is what is asserted.
     */
    @Test
    fun `the options button is a 48dp touch target`() {
        show(viewModel())

        compose.onNodeWithContentDescription(string(R.string.cd_app_options, "Todo"))
            .assertTouchHeightIsEqualTo(48.dp)
            .assertTouchWidthIsEqualTo(48.dp)
    }

    @Test
    fun `a refresh over a standing list shows the pull indicator`() {
        // The flag StoreViewModel.refresh() sets has to reach the screen, or the gesture
        // gives no feedback and the user pulls again on top of the load already running.
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":true,"entitled":true}]
        """.trimIndent()
        var loadCount = 0
        val refreshHangs = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) {
            loadCount++
            if (loadCount > 1) refreshHangs.await()
            respond(apps, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = storeViewModel(http)
        show(vm)

        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
    }

    @Test
    fun `a failed refresh leaves no indicator spinning`() {
        // The one bug this design is most likely to ship: a `copy` that preserved
        // `refreshing` through failing() leaves the screen claiming to be busy for the
        // rest of the session. Asserted here, at the screen, and not only on the
        // transition function -- that is what makes it a regression net.
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":true,"entitled":true}]
        """.trimIndent()
        var loadCount = 0
        val http = platformHttp(dispatcher) {
            loadCount++
            if (loadCount > 1) {
                respond("not json", HttpStatusCode.InternalServerError, JSON_HEADERS)
            } else {
                respond(apps, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)
        show(vm)

        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()
        // The positive half: absence alone also passes for a blank screen.
        compose.onNodeWithText(string(SdkR.string.superin_error_server, 500)).assertIsDisplayed()
        // A failed reload over standing content is the one outcome that offers Retry, in the snackbar.
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertIsDisplayed()
        compose.onNodeWithContentDescription(string(SdkR.string.superin_cd_error), useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun `an empty list is scrollable, so the pull can reach it`() {
        // PullToRefreshBox only sees nested-scroll events, so a non-scrollable empty
        // state swallows the gesture -- and an empty Apps tab is exactly where a user
        // pulls to check whether an install landed.
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":false}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { respond(apps, HttpStatusCode.OK, JSON_HEADERS) }
        val vm = storeViewModel(http)
        show(vm)

        // Scoped to the empty state's own node (by its descendant text) rather than any
        // scrollable node in the tree, so a coincidental scroll action elsewhere in the
        // composition -- e.g. inside a text field -- can't make this pass for the wrong
        // reason.
        compose.onNode(hasScrollAction().and(hasAnyDescendant(hasText(string(R.string.apps_empty_title)))))
            .assertExists()
    }

    @Test
    fun `an empty list offers the Store`() {
        val http = platformHttp(dispatcher) { respond("[]", HttpStatusCode.OK, JSON_HEADERS) }
        show(storeViewModel(http))

        compose.onNodeWithText(string(R.string.apps_empty_body)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.apps_action_browse_store)).performClick()

        assertEquals(1, browseCount)
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp") // tall enough that the lazy grid composes the last cell
    fun `the grid ends with an Add more tile that opens the Store`() {
        show(viewModel())

        compose.onNodeWithText(string(R.string.apps_add_more)).performClick()

        assertEquals(1, browseCount)
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp")
    fun `the Add more tile is one clickable node at least 48dp tall`() {
        show(viewModel())

        compose.onNode(hasText(string(R.string.apps_add_more)) and hasClickAction())
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `an empty list has no Add more tile`() {
        show(storeViewModel(platformHttp(dispatcher) { respond("[]", HttpStatusCode.OK, JSON_HEADERS) }))

        compose.onNodeWithText(string(R.string.apps_add_more)).assertDoesNotExist()
    }

    @Test
    fun `tapping retry after a failed refresh asks the server again`() {
        // The half of the affordance the test above cannot see. Rendering the button proves
        // the Screen passed a retry lambda down; only clicking it proves the lambda the
        // Route passed in reaches the ViewModel. Two links, two tests.
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":true,"entitled":true}]
        """.trimIndent()
        var loadCount = 0
        val http = platformHttp(dispatcher) {
            loadCount++
            // Only the second load fails, so the retry's own request has something to
            // succeed with and the count can tell a third request from a second.
            if (loadCount == 2) {
                respond("not json", HttpStatusCode.InternalServerError, JSON_HEADERS)
            } else {
                respond(apps, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)
        show(vm)

        vm.refresh()
        compose.waitForIdle()

        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).performClick()
        compose.waitForIdle()

        assertEquals(3, loadCount)
    }

    @Test
    fun `an enabled proactive app shows an on switch in its menu`() {
        show(viewModel())

        openOptions("Todo")

        compose.onNodeWithText(string(R.string.apps_proactive_notifications)).assertIsDisplayed()
        compose.onNode(isToggleable()).assertIsOn()
    }

    @Test
    fun `a disabled proactive app shows an off switch in its menu`() {
        show(viewModel(), prefsBody = """{"prefs":[{"app_id":"todo","enabled":false}]}""")

        openOptions("Todo")

        compose.onNode(isToggleable()).assertIsOff()
    }

    @Test
    fun `an app absent from notification preferences has no proactive menu item`() {
        show(viewModel())

        openOptions("Notes")

        compose.onNodeWithText(string(R.string.apps_proactive_notifications)).assertDoesNotExist()
    }

    @Test
    fun `tapping the proactive menu item sends the flipped value`() {
        show(viewModel())

        openOptions("Todo")
        compose.onNodeWithText(string(R.string.apps_proactive_notifications)).performClick()
        compose.waitForIdle()

        assertEquals("/v1/notifications/prefs/todo" to false, notificationUpdate)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text layout, see StoreScreenTest's badge tests
    @Config(qualifiers = "vi-w360dp-h900dp")
    fun `at 360dp every Vietnamese status pill is whole on one line`() {
        // The smallest phone the grid keeps two columns on: the half-width card offers a pill's text
        // about 110px. The copy is written to fit it -- the ellipsis is a backstop, not the design.
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":true,"entitled":true,"notifications":true},
             {"id":"wallet","name":"Wallet","icon":"x","premium":false,"installed":true,"entitled":true},
             {"id":"notes","name":"Notes","icon":"y","premium":true,"installed":true,"entitled":false}]
        """.trimIndent()
        val vm = storeViewModel(platformHttp(dispatcher) { respond(apps, HttpStatusCode.OK, JSON_HEADERS) })
        show(
            vm,
            prefsBody = """{"prefs":[{"app_id":"todo","enabled":false}]}""",
            bundled = listOf("todo", "wallet", "notes").associateWith { TestAppEntry(it) },
        )

        for (status in listOf(
            R.string.apps_status_notifications_off,
            R.string.apps_status_active,
            R.string.apps_status_premium_ended,
        )) {
            compose.onNodeWithText(string(status), useUnmergedTree = true).assertOneWholeLine()
        }
    }

    @Test
    fun `Open in the detail sheet opens the app and the sheet goes`() {
        show(viewModel())
        openOptions("Todo")
        compose.onNodeWithText(string(R.string.apps_action_details)).performClick()
        compose.waitForIdle()
        val abilities = hasText(string(R.string.store_detail_abilities), ignoreCase = true)
        compose.onNode(abilities).assertIsDisplayed()

        // Scoped to the sheet's window.
        compose.onNode(hasText(string(R.string.action_open)) and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()

        assertEquals(listOf("todo"), opened)
        compose.onNode(abilities).assertDoesNotExist()
    }

    @Test
    fun `a card's tap is named Open for TalkBack`() {
        show(viewModel())
        assertEquals(string(R.string.action_open), clickLabelOf("Todo"))
    }

    @Test
    fun `a locked card's tap is named Upgrade for TalkBack`() {
        show(lockedViewModel(), prefsBody = """{"prefs":[]}""", bundled = mapOf("notes" to TestAppEntry("notes")))
        assertEquals(string(R.string.action_upgrade), clickLabelOf("Notes"))
    }

    @Test
    fun `a busy card advertises no click`() {
        val apps = """[{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":true,"entitled":true}]"""
        val gate = CompletableDeferred<Unit>()
        val vm = storeViewModel(
            platformHttp(dispatcher) { request ->
                if (request.method == HttpMethod.Delete) gate.await()
                respond(apps, HttpStatusCode.OK, JSON_HEADERS)
            },
        )
        show(vm)
        vm.uninstall("todo")
        compose.waitForIdle()

        // A disabled clickable still carries an OnClick, so "no click" is: disabled, and no label offered.
        compose.onNode(hasText("Todo") and hasClickAction()).assertIsNotEnabled()
        assertEquals(null, clickLabelOf("Todo"))
    }

    private fun clickLabelOf(name: String) = compose.onNode(hasText(name) and hasClickAction())
        .fetchSemanticsNode().config[SemanticsActions.OnClick].label

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text layout, see StoreScreenTest's badge tests
    @Config(qualifiers = "vi-w393dp-h851dp")
    fun `a name too long for its card wraps and leaves the status pill whole below it`() {
        // F-B2 and F-Q2's successor: the badge that squeezed beside the name is gone, but a
        // long name must still wrap rather than crush the one thing the card tells the user.
        // The card shows the plugin's title, so the long one is the plugin's.
        val longTitled = object : AppEntry by TestAppEntry("notes") {
            override val titleRes = R.string.billing_renewal_terms
        }
        val name = string(longTitled.titleRes)
        show(lockedViewModel(name), prefsBody = """{"prefs":[]}""", bundled = mapOf("notes" to longTitled))

        val pill = compose.onNodeWithText(string(R.string.apps_status_premium_ended), useUnmergedTree = true)
        pill.assertOneWholeLine()
        assertTrue(
            "the pill is squeezed in beside the name",
            pill.getUnclippedBoundsInRoot().top >=
                compose.onNodeWithText(name, useUnmergedTree = true).getUnclippedBoundsInRoot().bottom,
        )
    }
}
