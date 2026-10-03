package com.superin.app.store

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.superin.app.JSON_HEADERS
import com.superin.app.R
import com.superin.app.TestAppEntry
import com.superin.app.notificationsViewModel
import com.superin.app.platformHttp
import com.superin.app.storeViewModel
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

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun string(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    // Both installed server-side. Only "todo" is bundled below, which is ordinary
    // deployment skew: the server's registry and this build's plugin set are
    // discovered independently (server/loader.py vs settings.gradle.kts).
    private fun viewModel(): StoreViewModel {
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":true,"entitled":true},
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
    private fun show(
        vm: StoreViewModel,
        prefsBody: String = """{"prefs":[{"app_id":"todo","enabled":true}]}""",
        bundled: Map<String, com.superin.platform.sdk.AppEntry> = mapOf("todo" to TestAppEntry("todo")),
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
                AppsRoute(
                    vm,
                    notifications,
                    bundled = bundled,
                    onOpenApp = { opened += it },
                    onBrowseStore = {},
                )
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

    // Scoped to the dialog: its confirm button reads "Remove", the same as the menu item.
    private fun dialogButton(id: Int) = compose.onNode(hasText(string(id)) and hasAnyAncestor(isDialog()))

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

    @Test
    fun `a lapsed premium install is still listed and still uninstallable`() {
        // Before: the list was filtered to installed AND entitled, so the day a
        // subscription lapsed the row vanished from the one screen that owns Uninstall --
        // and the Store offered only Install, which the backend refuses. The app became
        // unmanageable without being gone.
        show(lockedViewModel(), prefsBody = """{"prefs":[]}""", bundled = mapOf("notes" to TestAppEntry("notes")))

        compose.onNodeWithText("Notes").assertIsDisplayed()
        removeFromMenu("Notes")
        dialogButton(R.string.action_uninstall).performClick()
        compose.waitForIdle()

        assertEquals("/v1/store/apps/notes/install", deleted)
    }

    @Test
    fun `a lapsed premium install cannot be opened and offers the upgrade instead`() {
        // The routing half. `entitled` is the server's answer and this only agrees with
        // it -- the Open affordance is dropped rather than disabled, and the row says what
        // to do instead. Bundled deliberately, so the missing button is about entitlement
        // and not about the build having no code for the app.
        show(lockedViewModel(), prefsBody = """{"prefs":[]}""", bundled = mapOf("notes" to TestAppEntry("notes")))

        compose.onAllNodesWithText(string(R.string.apps_action_open)).assertCountEquals(0)
        compose.onNodeWithText(string(R.string.action_upgrade)).performClick()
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

        dialogButton(R.string.action_uninstall).performClick()
        compose.waitForIdle()

        assertEquals(1, deleteCount)
        assertEquals("/v1/store/apps/todo/install", deleted)
    }

    @Test
    fun `cancelling the dialog uninstalls nothing`() {
        show(viewModel())
        removeFromMenu("Todo")

        dialogButton(R.string.action_cancel).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(R.string.apps_uninstall_title, "Todo")).assertDoesNotExist()
        assertEquals(0, deleteCount)
    }

    @Test
    fun `tapping a bundled app opens it`() {
        show(viewModel())

        compose.onNodeWithText(string(R.string.apps_action_open)).performClick()

        assertEquals(listOf("todo"), opened)
    }

    @Test
    fun `an installed app this build does not bundle has nothing to open`() {
        // Master asserted this by tapping the row, because every row was tappable then.
        // The redesign puts the affordance on a button, so the row *losing* the button
        // is what "the tap does not navigate" now means -- a stronger statement, and one
        // that still fails loudly if the gate goes: two rows would then offer two
        // buttons. Which app keeps its button is the previous test's business.
        show(viewModel())

        compose.onAllNodesWithText(string(R.string.apps_action_open)).assertCountEquals(1)
    }

    @Test
    fun `an app this build does not bundle says so instead of describing itself`() {
        show(viewModel())

        compose.onNodeWithText(string(R.string.chat_apps_empty_body)).assertExists()
        compose.onNodeWithText(string(R.string.store_needs_update)).assertExists()
    }

    /**
     * The first touch-target assertion on this branch, and it is here because a
     * `.height(48.dp).padding(top = ...)` ordering measured the button at 32dp --
     * a clipped label and a target under the 48dp minimum, with every other test
     * on the screen still green because the button was still there and still
     * clickable.
     */
    @Test
    fun `the open button is a 48dp touch target`() {
        show(viewModel())

        // The Button merges its label's semantics, so the text matcher lands on
        // the button node itself -- which is the node whose height matters.
        compose.onNodeWithText(string(R.string.apps_action_open)).assertHeightIsAtLeast(48.dp)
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
        compose.onNodeWithText(string(SdkR.string.superin_error_prefix, string(SdkR.string.superin_error_server, 500)))
            .assertIsDisplayed()
        // The WCAG 2.5.1 requirement this call site exists for: a single-pointer way to
        // repeat the failed load, not just the pull gesture. This pins the Screen's own
        // half of the wiring -- `onRetry = onRefresh` at the `SuperinInlineError` call
        // site, whose `onRetry` is optional, so dropping it renders no button and fails
        // here. It says nothing about the Route's `onRefresh = vm::refresh`: measured,
        // `onRefresh = {}` in the Route leaves this green. The test below is that half.
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertIsDisplayed()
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
        compose.onNode(hasScrollAction().and(hasAnyDescendant(hasText(string(R.string.apps_empty)))))
            .assertExists()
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
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // see StoreScreenTest's badge tests
    @Config(qualifiers = "vi-w393dp-h851dp")
    fun `a locked row too long to share its line puts the badge on the next one, whole`() {
        // F-B2 and F-Q2, the Store row's twin: the same badge on a locked row, the same fix. A
        // long name, because this row has no wide button: "Notes" and the badge fit its ~200dp
        // column however the two are laid out, so a short name could never fail here.
        val name = "Ghi chu cuoc hop cua nhom thiet ke"
        show(lockedViewModel(name), prefsBody = """{"prefs":[]}""", bundled = mapOf("notes" to TestAppEntry("notes")))

        val badge = compose.onNodeWithText(string(R.string.store_badge_premium))
        badge.assertOneWholeLine()
        assertTrue(
            "the badge is squeezed in beside the name",
            badge.getUnclippedBoundsInRoot().top >= compose.onNodeWithText(name).getUnclippedBoundsInRoot().bottom,
        )
    }
}
