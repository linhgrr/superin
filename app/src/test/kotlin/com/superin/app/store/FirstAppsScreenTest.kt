package com.superin.app.store

import android.Manifest
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.superin.app.JSON_HEADERS
import com.superin.app.R
import com.superin.app.SignedOutMaxWidth
import com.superin.app.TestAppEntry
import com.superin.app.platformHttp
import com.superin.app.storeViewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private fun app(id: String, premium: Boolean = false) =
    StoreAppOut(id = id, name = id.replaceFirstChar { it.uppercase() }, icon = "", premium = premium, installed = false)

class FirstAppsLogicTest {
    @Test fun `todo and reminders are preselected, a premium notes is not`() {
        val apps = listOf(app("todo"), app("reminders"), app("notes", premium = true))
        assertEquals(setOf("todo", "reminders"), firstAppsDefaults(apps, setOf("todo", "reminders", "notes")))
    }

    @Test fun `an app the build does not bundle is not preselected`() {
        val apps = listOf(app("todo"), app("reminders"))
        assertEquals(setOf("todo"), firstAppsDefaults(apps, setOf("todo")))
    }

    @Test fun `a premium todo is excluded`() {
        val apps = listOf(app("todo", premium = true), app("reminders"))
        assertEquals(setOf("reminders"), firstAppsDefaults(apps, setOf("todo", "reminders")))
    }

    @Test fun `a premium app is selectable only when entitled`() {
        assertTrue(selectable(app("notes", premium = true).copy(entitled = true)))
        assertFalse(selectable(app("notes", premium = true)))
    }

    @Test fun `only a false-to-true edge is a fresh sign-in`() {
        assertTrue(isFreshSignIn(false, true))
        assertFalse(isFreshSignIn(null, true))
        assertFalse(isFreshSignIn(true, true))
        assertFalse(isFreshSignIn(true, false))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class FirstAppsScreenTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun string(@StringRes id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private val bundled: Map<String, AppEntry> =
        listOf("todo", "reminders", "notes").associateWith { TestAppEntry(it) }

    private val apps = listOf(app("todo"), app("reminders"), app("notes", premium = true))

    private val requested = mutableListOf<String>()

    private fun showScreen(selected: Set<String> = setOf("todo", "reminders"), onToggle: (String) -> Unit = {}) =
        compose.setContent {
            SuperinTheme { FirstAppsScreen(apps, bundled, selected, onToggle, onStart = {}, onSkip = {}) }
        }

    private fun row(name: String) = compose.onNode(isToggleable() and hasText(name), useUnmergedTree = false)

    @Test fun `each catalogue app has a row, only the free ones on, premium disabled with its pill`() {
        showScreen()
        row("Todo").assertIsOn()
        row("Reminders").assertIsOn()
        row("Notes").assertIsOff().assertIsNotEnabled()
        compose.onNode(isToggleable() and hasText("Notes") and hasText(string(R.string.store_badge_premium)))
            .assertExists()
    }

    @Test
    @Config(application = android.app.Application::class, qualifiers = "w1000dp-h800dp")
    fun `on a tablet the picker is a centred column of at most 600 dp`() {
        showScreen()

        val row = row("Todo").fetchSemanticsNode().boundsInRoot
        val density = Density(RuntimeEnvironment.getApplication())
        val cap = with(density) { SignedOutMaxWidth.toPx() }
        val window = with(density) { 1000.dp.toPx() }
        assertTrue("row is ${row.width}px wide, cap $cap", row.width <= cap)
        assertTrue(row.left >= (window - cap) / 2 - 1f && row.right <= (window + cap) / 2 + 1f)
    }

    @Test fun `tapping a row reports its id`() {
        val toggled = mutableListOf<String>()
        showScreen(onToggle = { toggled += it })
        row("Todo").performClick()
        assertEquals(listOf("todo"), toggled)
    }

    @Test fun `Start is a full-width button above a full-width Skip`() {
        showScreen()

        val start = compose.onNodeWithText(string(R.string.first_apps_start)).getUnclippedBoundsInRoot()
        val skip = compose.onNodeWithText(string(R.string.first_apps_skip)).getUnclippedBoundsInRoot()
        assertTrue("Start ${start.bottom} above Skip ${skip.top}", start.bottom <= skip.top)
        assertEquals(start.width.value, skip.width.value, 1f)
    }

    @Test fun `start is disabled with nothing selected`() {
        showScreen(selected = emptySet())
        compose.onNodeWithText(string(R.string.first_apps_start)).assertIsNotEnabled()
    }

    @Test fun `an entitled premium app has an enabled row`() {
        compose.setContent {
            SuperinTheme {
                FirstAppsScreen(
                    listOf(app("notes", premium = true).copy(entitled = true)),
                    bundled,
                    emptySet(),
                    {},
                    {},
                    {},
                )
            }
        }
        row("Notes").assertIsEnabled()
    }

    private fun gateVm(catalogue: String, status: HttpStatusCode = HttpStatusCode.OK) = storeViewModel(
        platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) {
                requested += "POST ${request.url.encodedPath}"
                respond("", HttpStatusCode.NoContent)
            } else {
                respond(catalogue, status, JSON_HEADERS)
            }
        },
    )

    private val nothingInstalled = """
        [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":false},
         {"id":"reminders","name":"Reminders","icon":"x","premium":false,"installed":false},
         {"id":"notes","name":"Notes","icon":"x","premium":true,"installed":false}]
    """.trimIndent()

    private fun showGate(vm: StoreViewModel, onDone: () -> Unit) = compose.setContent {
        var open by remember { mutableStateOf(true) }
        SuperinTheme {
            if (open) {
                FirstAppsGate(vm, bundled) {
                    open = false
                    onDone()
                }
            }
        }
    }

    @Test fun `start installs the selected apps and hands over`() {
        var done = 0
        showGate(gateVm(nothingInstalled)) { done++ }
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.first_apps_start)).performClick()
        compose.waitForIdle()
        assertEquals(1, done)
        assertEquals(
            setOf("POST /v1/store/apps/todo/install", "POST /v1/store/apps/reminders/install"),
            requested.toSet(),
        )
    }

    private val notifyingCatalogue = nothingInstalled.replace(
        "\"installed\":false",
        "\"notifications\":true,\"installed\":false",
    )

    private fun permission(granted: Boolean) {
        val app = shadowOf(RuntimeEnvironment.getApplication())
        if (granted) {
            app.grantPermissions(
                Manifest.permission.POST_NOTIFICATIONS,
            )
        } else {
            app.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @Test fun `a notifying pick waits for the permission dialog before handing over`() {
        permission(granted = false)
        var done = 0
        showGate(gateVm(notifyingCatalogue)) { done++ }
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.first_apps_start)).performClick()
        compose.waitForIdle()
        assertEquals(0, done)
        compose.onNodeWithText(string(R.string.first_apps_start)).assertExists()
        assertEquals(2, requested.size)
    }

    @Test fun `a notifying pick with the permission granted hands over at once`() {
        permission(granted = true)
        var done = 0
        showGate(gateVm(notifyingCatalogue)) { done++ }
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.first_apps_start)).performClick()
        compose.waitForIdle()
        assertEquals(1, done)
    }

    @Test fun `a non-notifying pick hands over at once even without the permission`() {
        permission(granted = false)
        var done = 0
        showGate(gateVm(nothingInstalled)) { done++ }
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.first_apps_start)).performClick()
        compose.waitForIdle()
        assertEquals(1, done)
    }

    @Test fun `skip hands over without installing`() {
        var done = 0
        showGate(gateVm(nothingInstalled)) { done++ }
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.first_apps_skip)).performClick()
        compose.waitForIdle()
        assertEquals(1, done)
        assertTrue(requested.isEmpty())
    }

    @Test fun `an account with something installed goes straight on`() {
        var done = 0
        showGate(
            gateVm("""[{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":true,"entitled":true}]"""),
        ) { done++ }
        compose.waitForIdle()
        assertEquals(1, done)
        compose.onNodeWithText(string(R.string.first_apps_start)).assertDoesNotExist()
    }

    @Test fun `a failed catalogue goes straight on`() {
        var done = 0
        showGate(gateVm("{}", HttpStatusCode.InternalServerError)) { done++ }
        compose.waitForIdle()
        assertEquals(1, done)
    }

    @Test fun `a catalogue listing nothing the build bundles goes straight on`() {
        var done = 0
        showGate(gateVm("""[{"id":"chess","name":"Chess","icon":"x","premium":false,"installed":false}]""")) { done++ }
        compose.waitForIdle()
        assertEquals(1, done)
        compose.onNodeWithText(string(R.string.first_apps_start)).assertDoesNotExist()
    }
}
