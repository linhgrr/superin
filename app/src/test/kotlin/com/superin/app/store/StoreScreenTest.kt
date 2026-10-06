package com.superin.app.store

import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasProgressBarRangeInfo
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
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.superin.app.JSON_HEADERS
import com.superin.app.PreviewEntry
import com.superin.app.R
import com.superin.app.TestAppEntry
import com.superin.app.grayCapsuleColors
import com.superin.app.notificationsViewModel
import com.superin.app.platformHttp
import com.superin.app.storeViewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.ui.LocalChromeInsets
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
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
import org.robolectric.annotation.GraphicsMode
import com.superin.platform.sdk.R as SdkR

/**
 * The first Compose UI test in this project, and it exists for a specific reason.
 *
 * `StoreContent.pending` is a `Set<String>` precisely so that installing Todo does
 * not disable Notes, and `StoreViewModelTest` proves the set behaves. What no unit
 * test could reach is whether the *composable* wires `app.id in state.pending` to that
 * app's own button rather than to `pending.isNotEmpty()` — a mistake that leaves the
 * whole pure-logic suite green while every button on the screen greys out together.
 *
 * Three shipped bugs lived in exactly that gap -- a client-side quota lock, an
 * `enabled` no test could reach, and card routing -- which is why the
 * infrastructure is here now.
 *
 * Runs on the JVM under Robolectric — no emulator, no separate `androidTest` source
 * set, and therefore inside the same `./gradlew test` gate as everything else.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// A screen test has no business booting the app graph; it constructs the one
// ViewModel it needs by hand. AppGraph would survive being built here now
// (EncryptedTokenStoreTest covers exactly that -- Robolectric does not shadow
// AndroidKeyStore, so the token store falls back to memory), but it would still
// stand up an HTTP client and a device id this test never uses.
@Config(application = android.app.Application::class, qualifiers = "w360dp-h800dp")
class StoreScreenTest {

    private val dispatcher = StandardTestDispatcher()

    // One scheduler for the whole test: the same dispatcher backs Main (so
    // viewModelScope runs on it) and the rule's effect context (so recomposition runs
    // on it), which is what makes a single waitForIdle() settle both.
    @get:Rule
    val compose = createComposeRule(dispatcher)

    // Never completed. "Install in flight" is therefore a fact about the server, not
    // an artefact of a scheduler the test declines to advance -- so waitForIdle() can
    // run the UI all the way to quiescence and the button is still legitimately busy.
    private val installNeverAnswers = CompletableDeferred<Unit>()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    // Resolved rather than hard-coded: res/values-vi translates these, and the label a
    // hermetic test asserts on must not depend on the JVM's default locale.
    private fun string(@StringRes id: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(id, *args)

    private val installLabel: String
        get() = string(R.string.action_install)

    // What MainActivity hands the screen: one AppEntry per plugin this build bundles.
    // Both fixture apps point at the shell-owned entry because these tests are about
    // which button is disabled, not about which sentence is rendered. The screen looks
    // an entry up by the map key, never by its own appId.
    private val bundled: Map<String, AppEntry> = mapOf(
        "todo" to TestAppEntry("todo"),
        "notes" to TestAppEntry("notes"),
    )

    private val notifications = notificationsViewModel(
        platformHttp(dispatcher) { respond("""{"prefs":[]}""", HttpStatusCode.OK, JSON_HEADERS) },
    )

    private val snackbarHost = SnackbarHostState()

    private var backOwner: OnBackPressedDispatcherOwner? = null

    private fun showStore(
        vm: StoreViewModel,
        entries: Map<String, AppEntry> = bundled,
        chrome: WindowInsets = WindowInsets(0),
        onOpenApp: (String) -> Unit = {},
        onPrompt: (String, Boolean) -> Unit = { _, _ -> },
    ) = compose.setContent {
        backOwner = LocalOnBackPressedDispatcherOwner.current
        SuperinTheme {
            CompositionLocalProvider(LocalChromeInsets provides chrome) {
                // The shell owns the host the Route posts to; the test draws it the way the shell does.
                Box {
                    StoreRoute(vm, notifications, entries, snackbarHost, onOpenApp, onPrompt, notifications::setEnabled)
                    SnackbarHost(snackbarHost, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }

    // A button that is mid-install draws a spinner instead of its label and keeps the label as
    // its description, so both shapes are one button to a test.
    // The Featured card repeats an app's name and Install; a list lookup must skip it.
    private val inFeatured = hasTestTag(STORE_FEATURED_TAG) or hasAnyAncestor(hasTestTag(STORE_FEATURED_TAG))

    private fun inList(matcher: SemanticsMatcher) = matcher and !inFeatured

    private fun installButtons() = compose.onAllNodes(
        inList(
            hasText(installLabel) or hasContentDescription(installLabel),
        ),
    )

    private fun spinners() = compose.onAllNodes(inList(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)))

    private fun viewModel(): StoreViewModel {
        // Two apps, neither installed, so both rows render the same "Install" label and
        // the only thing separating them is which one is pending.
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":false},
             {"id":"notes","name":"Notes","icon":"y","premium":false,"installed":false}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) installNeverAnswers.await()
            respond(apps, HttpStatusCode.OK, JSON_HEADERS)
        }
        return storeViewModel(http)
    }

    private fun mixedViewModel(): StoreViewModel {
        // One installed, one not: the redesign gives them different buttons, and
        // conflating the two states is the mistake this catches.
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":true,"entitled":true},
             {"id":"notes","name":"Notes","icon":"y","premium":false,"installed":false}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { respond(apps, HttpStatusCode.OK, JSON_HEADERS) }
        return storeViewModel(http)
    }

    private val openLabel: String
        get() = RuntimeEnvironment.getApplication().getString(R.string.action_open)

    // Every non-catalogue call the screen made, so a test can assert that the upgrade
    // button asks the server the question it claims to and not some other one.
    private val requested = mutableListOf<String>()

    private fun lockedViewModel(): StoreViewModel {
        // Installed and premium, entitlement expired: `UserApp` still exists server-side,
        // `entitled` is false, and the install endpoint answers `premium_required`.
        val apps = """
            [{"id":"notes","name":"Notes","icon":"y","premium":true,"installed":true,"entitled":false}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                requested += "POST ${request.url.encodedPath}"
                respond(
                    """{"error":{"code":"premium_required"}}""",
                    HttpStatusCode.Forbidden,
                    JSON_HEADERS,
                )
            } else {
                respond(apps, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        return storeViewModel(http)
    }

    /** Collects `openBilling` off the test scheduler, the way `Shell` collects it. */
    private fun backgroundCollect(vm: StoreViewModel, onEach: (String) -> Unit): Job =
        CoroutineScope(dispatcher).launch { vm.openBilling.collect(onEach) }

    @Test
    fun `installing one app disables only that app's button`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        vm.install("todo")
        compose.waitForIdle()

        val buttons = installButtons()
        buttons[0].assertIsNotEnabled() // todo -- in flight
        buttons[1].assertIsEnabled() // notes -- untouched
        spinners().assertCountEquals(1) // and the spinner is todo's alone
    }

    // "todo" carries two prompts and abilities; "notes" says nothing, so what a card shows is its own.
    private val withPrompts: Map<String, AppEntry> = bundled + ("todo" to PreviewEntry)

    private fun quoted(@StringRes id: Int) = string(R.string.store_prompt_quoted, string(id))

    @Test
    fun `the large title names the Store, with no subtitle`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasText(string(R.string.store_title)) and isHeading()).assertIsDisplayed()
    }

    @Test
    fun `a row no longer quotes prompts, which live in the detail sheet`() {
        // Spec §3: the italic example prompts leave the row. Both apps carry prompts, so the first
        // is the Featured card (which quotes one) and both are rows: only the rows are asserted bare.
        val vm = viewModel()
        showStore(vm, withPrompts + ("notes" to PreviewEntry))
        vm.refresh()
        compose.waitForIdle()
        val quote = hasText(quoted(R.string.apps_action_details))

        compose.onAllNodes(quote and inFeatured, useUnmergedTree = true).assertCountEquals(1) // the matcher sees quotes
        compose.onAllNodes(inList(quote), useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `the segmented control filters to installed apps, and each segment is a Tab`() {
        val vm = mixedViewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()
        val all = compose.onNode(hasText(string(R.string.store_filter_all)) and isSelectable())
        val installed = compose.onNode(hasText(string(R.string.store_filter_installed)) and isSelectable())
        all.assertIsSelected()
        all.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        installed.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        compose.onNode(inList(hasText("Notes"))).assertIsDisplayed()

        installed.performClick()
        compose.waitForIdle()

        installed.assertIsSelected()
        compose.onNodeWithText("Todo").assertIsDisplayed()
        compose.onAllNodesWithText("Notes").assertCountEquals(0)
    }

    @Test
    fun `Featured shows the first bundled app not yet installed, with its first prompt`() {
        val vm = viewModel()
        showStore(vm, withPrompts)
        vm.refresh()
        compose.waitForIdle()

        compose.onNode(
            hasText(string(R.string.store_featured)) and inFeatured,
            useUnmergedTree = true,
        ).assertIsDisplayed()
        compose.onNode(
            hasText(string(PreviewEntry.titleRes)) and inFeatured,
            useUnmergedTree = true,
        ).assertIsDisplayed()
        compose.onNode(hasText(quoted(R.string.apps_action_details)) and inFeatured, useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun `Featured skips an installed app`() {
        val vm = mixedViewModel() // todo installed, notes not
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasText("Notes") and inFeatured, useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasText("Todo") and inFeatured, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `no app left to feature hides the card`() {
        val vm = lockedViewModel() // its one app is installed
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasTestTag(STORE_FEATURED_TAG)).assertDoesNotExist()
    }

    @Test
    fun `Featured shows on All only`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasText(string(R.string.store_filter_installed)) and isSelectable()).performClick()
        compose.waitForIdle()

        compose.onNode(hasTestTag(STORE_FEATURED_TAG)).assertDoesNotExist()
    }

    @Test
    fun `Featured's Install installs that app, and its tap opens the detail sheet`() {
        val vm = viewModel()
        showStore(vm, withPrompts)
        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasText(installLabel) and inFeatured).performClick()
        compose.waitForIdle()
        assertEquals(setOf("todo"), (vm.state.value as ScreenState.Data).value.pending)

        compose.onNode(hasTestTag(STORE_FEATURED_TAG)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.store_detail_abilities)).assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text widths
    fun `a long prompt chip takes the width the capsule leaves, not half of it`() {
        // With a Spacer weighing against the chip, the leftover split 50/50 and the chip was
        // ellipsized at about 60 dp on a 360 dp phone.
        val longPrompt = object : AppEntry by TestAppEntry("todo") {
            override val prompts = listOf(AppPrompt(R.string.billing_renewal_terms))
        }
        val vm = viewModel()
        showStore(vm, bundled + ("todo" to longPrompt))
        vm.refresh()
        compose.waitForIdle()

        val chip = compose.onNode(
            hasText(quoted(R.string.billing_renewal_terms)) and inFeatured,
            useUnmergedTree = true,
        )
            .getUnclippedBoundsInRoot()
        val button = compose.onNode(hasText(installLabel) and inFeatured).getUnclippedBoundsInRoot()
        val card = compose.onNode(hasTestTag(STORE_FEATURED_TAG)).getUnclippedBoundsInRoot()
        val free = (card.right - card.left) - Spacing.lg * 2 - (button.right - button.left)
        assertTrue("chip ${chip.right - chip.left} of $free free", chip.right - chip.left > free / 2)
    }

    @Test
    fun `a busy capsule keeps its colours, on the card and in the list`() {
        compose.setContent {
            SuperinTheme {
                for (colors in listOf(grayCapsuleColors(), featuredCapsuleColors())) {
                    assertEquals(colors.containerColor, colors.disabledContainerColor)
                    assertEquals(colors.contentColor, colors.disabledContentColor)
                }
            }
        }
    }

    @Test
    fun `the large title starts below the top chrome`() {
        val vm = viewModel()
        showStore(vm, chrome = WindowInsets(top = 40.dp))
        vm.refresh()
        compose.waitForIdle()

        val title = compose.onNode(hasText(string(R.string.store_title)) and isHeading()).getUnclippedBoundsInRoot()
        assertTrue("title starts at ${title.top}", title.top >= 40.dp)
    }

    @Test
    fun `the last row scrolls clear of the bottom chrome`() {
        val ids = (1..12).map { "a$it" }
        val apps = ids.joinToString(",", "[", "]") {
            """{"id":"$it","name":"$it","icon":"x","premium":false,"installed":false}"""
        }
        val vm = storeViewModel(platformHttp(dispatcher) { respond(apps, HttpStatusCode.OK, JSON_HEADERS) })
        showStore(vm, entries = ids.associateWith { TestAppEntry(it) }, chrome = WindowInsets(bottom = 80.dp))
        vm.refresh()
        compose.waitForIdle()
        val list = compose.onNode(hasScrollAction())

        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()

        val last = list.onChildren().onLast().getUnclippedBoundsInRoot()
        val chromeTop = compose.onRoot().getUnclippedBoundsInRoot().bottom - 80.dp
        assertTrue("last row ends at ${last.bottom}, chrome starts at $chromeTop", last.bottom <= chromeTop)
    }

    @Test
    fun `tapping a card opens its detail sheet but its Install button does not`() {
        val vm = viewModel()
        showStore(vm, withPrompts)
        vm.refresh()
        compose.waitForIdle()

        installButtons()[0].performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText(string(R.string.store_detail_abilities), ignoreCase = true).assertCountEquals(0)

        compose.onNodeWithText("Notes").performClick() // the card, not a button on it
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.store_detail_abilities), ignoreCase = true).assertIsDisplayed()
    }

    @Test
    fun `a prompt tapped in the sheet closes it and goes to chat`() {
        val vm = viewModel()
        val prompts = mutableListOf<Pair<String, Boolean>>()
        showStore(vm, withPrompts) { text, sendNow -> prompts += text to sendNow }
        vm.refresh()
        compose.waitForIdle()
        compose.onNode(inList(hasText(string(PreviewEntry.titleRes)))).performClick()
        compose.waitForIdle()

        compose.onNode(hasText(quoted(R.string.apps_action_details)) and hasAnyAncestor(isDialog()))
            .performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(listOf(string(R.string.apps_action_details) to true), prompts)
        compose.onAllNodesWithText(string(R.string.store_detail_abilities), ignoreCase = true).assertCountEquals(0)
    }

    @Test
    fun `an app this build does not bundle cannot be installed`() {
        // Deployment skew: the server offers "notes", this APK has no code for it.
        // Installing would grant an entitlement for code the user does not have, so
        // the row must lose its button and say why instead.
        val vm = viewModel()
        showStore(vm, bundled - "notes")
        vm.refresh()
        compose.waitForIdle()

        compose.onAllNodes(inList(hasText(installLabel))).assertCountEquals(1)
        compose.onNodeWithText(string(R.string.store_needs_update), useUnmergedTree = true).assertExists()
        // Nothing to open either: its card is not a way into a sheet about code this build lacks.
        compose.onNodeWithText("Notes").assertHasNoClickAction()
    }

    @Test
    fun `no install in flight leaves every button enabled`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        val buttons = installButtons()
        buttons[0].assertIsEnabled()
        buttons[1].assertIsEnabled()
    }

    @Test
    fun `an installed app offers open and an uninstalled one offers install`() {
        val vm = mixedViewModel()
        var opened: String? = null
        showStore(vm, onOpenApp = { appId -> opened = appId })
        vm.refresh()
        compose.waitForIdle()

        compose.onAllNodesWithText(openLabel).assertCountEquals(1)
        compose.onAllNodes(inList(hasText(installLabel))).assertCountEquals(1)

        compose.onNodeWithText(openLabel).performClick()
        assertEquals("todo", opened)
    }

    @Test
    fun `an installed app whose premium lapsed offers upgrade, not install`() {
        // The row the two tabs used to lose between them. It is installed, so Open would
        // be wrong; it is not entitled, so Install is wrong too -- the backend answers
        // that POST with `premium_required` (server/store.py -> require_app_entitlement),
        // which is a place to send the user, not a label to put on a button.
        val vm = lockedViewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        compose.onAllNodesWithText(openLabel).assertCountEquals(0)
        compose.onAllNodesWithText(installLabel).assertCountEquals(0)
        compose.onNodeWithText(string(R.string.action_upgrade)).assertIsEnabled()
    }

    @Test
    fun `tapping upgrade asks the server and is answered with the billing screen`() {
        // The whole route out of being locked, end to end: the same install call, the
        // backend's own refusal, and StoreViewModel turning that into `openBilling`.
        // Nothing client-side decides entitlement, which is what keeps this fix from
        // weakening the gate it is working around.
        val vm = lockedViewModel()
        val billing = mutableListOf<String>()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()
        val collector = backgroundCollect(vm) { billing += it }

        compose.onNodeWithText(string(R.string.action_upgrade)).performClick()
        compose.waitForIdle()

        assertEquals(listOf("POST /v1/store/apps/notes/install"), requested)
        assertEquals(listOf("notes"), billing)
        collector.cancel()
    }

    @Test
    fun `a refresh over a standing catalogue shows the pull indicator`() {
        // The flag StoreViewModel.refresh() sets has to reach the screen, or the gesture
        // gives no feedback and the user pulls again on top of the load already running.
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":false}]
        """.trimIndent()
        var loadCount = 0
        val refreshHangs = CompletableDeferred<Unit>()
        val http = platformHttp(dispatcher) {
            loadCount++
            if (loadCount > 1) refreshHangs.await()
            respond(apps, HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = storeViewModel(http)
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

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
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":false}]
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
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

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
    fun `a failed install is a snackbar with no retry, and the catalogue stays`() {
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":false}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                respond("""{"error":{"code":"unknown_app","params":{}}}""", HttpStatusCode.NotFound, JSON_HEADERS)
            } else {
                respond(apps, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        installButtons().onFirst().performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(SdkR.string.superin_error_unknown_app)).assertIsDisplayed()
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertDoesNotExist()
        compose.onNodeWithContentDescription(string(SdkR.string.superin_cd_error), useUnmergedTree = true)
            .assertDoesNotExist()
        compose.onNode(inList(hasText("Todo"))).assertIsDisplayed()
    }

    @Test
    fun `a failed install replaces an install banner showing on the shared host`() {
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":false}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                respond("""{"error":{"code":"unknown_app","params":{}}}""", HttpStatusCode.NotFound, JSON_HEADERS)
            } else {
                respond(apps, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()
        // What the shell does after an install: a Long banner on the same host.
        CoroutineScope(dispatcher).launch { snackbarHost.showSnackbar("banner", duration = SnackbarDuration.Long) }
        compose.waitForIdle()
        compose.onNodeWithText("banner").assertIsDisplayed()

        installButtons().onFirst().performClick()
        compose.waitForIdle()

        compose.onNodeWithText(string(SdkR.string.superin_error_unknown_app)).assertIsDisplayed()
        compose.onNodeWithText("banner").assertDoesNotExist()
    }

    @Test
    fun `a failed install from the open sheet shows inline in the sheet, and closing it leaves no snackbar`() {
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":false}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                respond("""{"error":{"code":"unknown_app","params":{}}}""", HttpStatusCode.NotFound, JSON_HEADERS)
            } else {
                respond(apps, HttpStatusCode.OK, JSON_HEADERS)
            }
        }
        val vm = storeViewModel(http)
        showStore(vm, withPrompts)
        vm.refresh()
        compose.waitForIdle()
        compose.onNode(inList(hasText(string(PreviewEntry.titleRes)))).performClick()
        compose.waitForIdle()

        compose.onNode(hasText(installLabel) and hasAnyAncestor(isDialog())).performScrollTo().performClick()
        compose.waitForIdle()

        val message = string(SdkR.string.superin_error_unknown_app)
        compose.onNode(hasText(message) and hasAnyAncestor(isDialog())).assertExists()
        compose.onAllNodesWithText(message).assertCountEquals(1) // the sheet's, not also a snackbar
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertDoesNotExist()

        compose.onNode(hasText(quoted(R.string.apps_action_details)) and hasAnyAncestor(isDialog()))
            .performScrollTo().performClick()
        compose.waitForIdle()

        compose.onAllNodesWithText(message).assertCountEquals(0)
    }

    @Test
    fun `tapping retry after a failed refresh asks the server again`() {
        // The half of the affordance the test above cannot see. Rendering the button proves
        // the Screen passed a retry lambda down; only clicking it proves the lambda the
        // Route passed in reaches the ViewModel. Two links, two tests.
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":false}]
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
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()
        vm.refresh()
        compose.waitForIdle()

        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).performClick()
        compose.waitForIdle()

        assertEquals(3, loadCount)
    }

    @Test
    fun `a card's tap is named Details for TalkBack`() {
        val vm = mixedViewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        val card = compose.onNode(inList(hasText("Notes") and hasClickAction())).fetchSemanticsNode()

        assertEquals(string(R.string.apps_action_details), card.config[SemanticsActions.OnClick].label)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text, or the label is narrower than the spinner
    fun `a busy card action keeps the width its label gave it`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()
        val before = installButtons()[0].getUnclippedBoundsInRoot().let { it.right - it.left }

        vm.install("todo")
        compose.waitForIdle()

        assertEquals(before, installButtons()[0].getUnclippedBoundsInRoot().let { it.right - it.left })
    }

    @Test
    // NATIVE, or Robolectric measures text at about a pixel a character and nothing wraps.
    // Vietnamese at a Pixel 4's width, where both were seen: "Cài đặt" is the wide button.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "vi-w393dp-h851dp")
    fun `a premium row shows its whole name and a whole badge beside the Install button`() {
        // F-B2: the badge wrapped to "Premiu" / "m". F-Q2, its first fix: the name gave way
        // instead, to "No…". The name matters more than the badge, and neither may break.
        showPremiumRow("Notes")

        compose.onNode(inList(hasText(string(R.string.test_app_notes))), useUnmergedTree = true).assertOneWholeLine()
        compose.onNodeWithText(string(R.string.store_badge_premium), useUnmergedTree = true).assertOneWholeLine()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "vi-w393dp-h851dp")
    fun `a name too long to share its line puts the badge on the next one, whole`() {
        // The row shows the plugin's title, so the long one is the plugin's.
        val longTitled = object : AppEntry by TestAppEntry("notes") {
            override val titleRes = R.string.billing_renewal_terms
        }
        val name = string(longTitled.titleRes)
        showPremiumRow(name, longTitled)

        val badge = compose.onNodeWithText(string(R.string.store_badge_premium), useUnmergedTree = true)
        badge.assertOneWholeLine()
        assertTrue(
            "the badge is squeezed in beside the name",
            badge.getUnclippedBoundsInRoot().top >=
                compose.onNode(inList(hasText(name)), useUnmergedTree = true).getUnclippedBoundsInRoot().bottom,
        )
    }

    @Test
    @Config(qualifiers = "vi")
    fun `a bundled app shows its plugin's title in the app language, not the catalogue's name`() {
        showPremiumRow("Catalogue name")

        compose.onNode(inList(hasText(string(R.string.test_app_notes))), useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(inList(hasText("Catalogue name")), useUnmergedTree = true).assertDoesNotExist()
    }

    /** One premium, uninstalled, bundled row -- so it carries the Install button. */
    private fun showPremiumRow(name: String, entry: AppEntry = TestAppEntry("notes")) {
        val apps = """
            [{"id":"notes","name":"$name","icon":"y","premium":true,"installed":false}]
        """.trimIndent()
        val vm = storeViewModel(platformHttp(dispatcher) { respond(apps, HttpStatusCode.OK, JSON_HEADERS) })
        showStore(vm, entries = mapOf("notes" to entry))
        vm.refresh()
        compose.waitForIdle()
    }
    private fun pluralString(id: Int, n: Int) =
        RuntimeEnvironment.getApplication().resources.getQuantityString(id, n, n)

    private fun openSearch() {
        compose.onNodeWithContentDescription(string(R.string.store_search)).performClick()
        compose.waitForIdle()
    }

    private fun searchField() = compose.onNode(hasSetTextAction())

    private val politeLiveRegion = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    private val featuredCard = hasTestTag(STORE_FEATURED_TAG)

    @Test
    fun `Featured hides while search is open and comes back on close`() {
        val vm = viewModel()
        showStore(vm, withPrompts)
        vm.refresh()
        compose.waitForIdle()
        compose.onNode(featuredCard).assertExists()

        openSearch()
        compose.onNode(featuredCard).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.store_all_apps)).assertDoesNotExist()

        compose.onNodeWithContentDescription(string(R.string.store_search_close)).performClick()
        compose.waitForIdle()
        compose.onNode(featuredCard).assertExists()
    }

    @Test
    fun `system back closes search, clears the query and restores Featured`() {
        val vm = viewModel()
        showStore(vm, withPrompts)
        vm.refresh()
        compose.waitForIdle()
        openSearch()
        searchField().performTextInput("notes")

        compose.runOnUiThread { backOwner!!.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        searchField().assertDoesNotExist()
        compose.onNode(featuredCard).assertExists()
        openSearch()
        compose.onNodeWithText(string(R.string.store_search)).assertExists() // empty again
    }

    @Test
    fun `search opened while loading does not raise the keyboard when data arrives`() {
        val vm = viewModel()
        showStore(vm) // no refresh yet: still Loading
        compose.waitForIdle()
        openSearch()

        vm.refresh()
        compose.waitForIdle()

        searchField().assertExists()
        searchField().assertIsNotFocused()
    }

    @Test
    fun `the search circle opens a focused field between the title and the segments`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        openSearch()

        searchField().assertIsFocused()
        val title = compose.onNode(hasText(string(R.string.store_title)) and isHeading()).getUnclippedBoundsInRoot()
        val field = searchField().getUnclippedBoundsInRoot()
        val segments = compose.onNode(
            hasText(string(R.string.store_filter_all)) and isSelectable(),
        ).getUnclippedBoundsInRoot()
        assertTrue(title.bottom <= field.top && field.bottom <= segments.top)
        compose.onNodeWithContentDescription(string(R.string.store_search_close)).assertExists()
    }

    @Test
    fun `typing filters by name ignoring case, and the count is announced`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()
        openSearch()

        searchField().performTextInput("NOTES")
        compose.waitForIdle()

        compose.onNodeWithText("Notes").assertIsDisplayed()
        compose.onNodeWithText("Todo").assertDoesNotExist()
        compose.onNode(
            hasText(pluralString(R.plurals.store_search_results, 1)) and politeLiveRegion,
        ).assertIsDisplayed()
    }

    @Test
    fun `a word from the description matches too`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()
        openSearch()

        // Both fixture apps share TestAppEntry's description; its first word finds both.
        val word = string(R.string.chat_apps_empty_body).substringBefore(' ')
        searchField().performTextInput(word)
        compose.waitForIdle()

        compose.onNodeWithText(pluralString(R.plurals.store_search_results, 2)).assertIsDisplayed()
    }

    @Test
    fun `no match says so, inside the current segment`() {
        val vm = mixedViewModel() // notes is not installed
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()
        compose.onNode(hasText(string(R.string.store_filter_installed)) and isSelectable()).performClick()
        openSearch()

        searchField().performTextInput("notes")
        compose.waitForIdle()

        compose.onNode(hasText(string(R.string.store_search_empty)) and politeLiveRegion).assertIsDisplayed()
    }

    @Test
    fun `closing search clears the query and brings every row back`() {
        val vm = viewModel()
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()
        openSearch()
        searchField().performTextInput("notes")

        compose.onNodeWithContentDescription(string(R.string.store_search_close)).performClick()
        compose.waitForIdle()

        searchField().assertDoesNotExist()
        compose.onNode(inList(hasText("Todo"))).assertIsDisplayed()
        openSearch()
        compose.onNodeWithText(string(R.string.store_search)).assertExists() // the placeholder: the field is empty
    }

    @Test
    fun `Installed with nothing installed says so, politely`() {
        val vm = viewModel() // neither app installed
        showStore(vm)
        vm.refresh()
        compose.waitForIdle()

        compose.onNode(hasText(string(R.string.store_filter_installed)) and isSelectable()).performClick()
        compose.waitForIdle()

        compose.onNode(hasText(string(R.string.store_installed_empty)) and politeLiveRegion).assertIsDisplayed()
    }
}

/**
 * Fails unless this Text laid out whole on one line: not wrapped (what F-B2 did to the badge),
 * not ellipsized (what F-Q2 did to the name), and not squeezed and clipped either (what
 * `softWrap = false` alone would do). A bounds check sees none of them -- the node is in the
 * tree and "displayed" every way.
 */
internal fun SemanticsNodeInteraction.assertOneWholeLine() {
    val layouts = mutableListOf<TextLayoutResult>()
    performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
    val layout = layouts.single()
    assertEquals("line count", 1, layout.lineCount)
    assertFalse("ellipsized", layout.isLineEllipsized(0))
    // Not hasVisualOverflow: that compares against the paragraph's max width, so it is true
    // for any text narrower than the space it was offered.
    assertTrue("clipped", layout.size.width >= layout.multiParagraph.intrinsics.maxIntrinsicWidth)
}
