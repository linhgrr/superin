package com.superin.app.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.app.JSON_HEADERS
import com.superin.app.R
import com.superin.app.StoreApi
import com.superin.app.StoreViewModel
import com.superin.app.platformHttp
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The first Compose UI test in this project, and it exists for a specific reason.
 *
 * `StoreUiState.Data.pending` is a `Set<String>` precisely so that installing Todo does
 * not disable Notes, and `StoreViewModelTest` proves the set behaves. What no unit
 * test could reach is whether the *composable* wires `app.id in state.pending` to that
 * app's own button rather than to `pending.isNotEmpty()` — a mistake that leaves the
 * whole pure-logic suite green while every button on the screen greys out together.
 *
 * Three shipped bugs on this branch lived in exactly that gap (Task 9's quota lock,
 * Task 9's untestable `enabled`, Task 10's routing), which is why the infrastructure
 * is here now.
 *
 * Runs on the JVM under Robolectric — no emulator, no separate `androidTest` source
 * set, and therefore inside the same `./gradlew test` gate as everything else.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// The real SuperinApp builds AppGraph in onCreate, which builds
// EncryptedTokenStore, which needs AndroidKeyStore -- a hardware-backed provider
// Robolectric does not shadow. A screen test has no business booting the app graph;
// it constructs the one ViewModel it needs by hand.
@Config(application = android.app.Application::class)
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
    private val installLabel: String
        get() = RuntimeEnvironment.getApplication().getString(R.string.action_install)

    private fun viewModel(): StoreViewModel {
        // Two apps, neither installed, so both rows render the same "Install" label and
        // the only thing separating them is which one is pending.
        val apps = """
            [{"id":"todo","name":"Todo","description":"d","icon":"x","premium":false,"installed":false},
             {"id":"notes","name":"Notes","description":"d","icon":"y","premium":false,"installed":false}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Post) installNeverAnswers.await()
            respond(apps, HttpStatusCode.OK, JSON_HEADERS)
        }
        return StoreViewModel(StoreApi(http))
    }

    private fun mixedViewModel(): StoreViewModel {
        // One installed, one not: the redesign gives them different buttons, and
        // conflating the two states is the mistake this catches.
        val apps = """
            [{"id":"todo","name":"Todo","description":"d","icon":"x","premium":false,"installed":true},
             {"id":"notes","name":"Notes","description":"d","icon":"y","premium":false,"installed":false}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { respond(apps, HttpStatusCode.OK, JSON_HEADERS) }
        return StoreViewModel(StoreApi(http))
    }

    private val openLabel: String
        get() = RuntimeEnvironment.getApplication().getString(R.string.action_open)

    @Test
    fun `installing one app disables only that app's button`() {
        val vm = viewModel()
        compose.setContent { SuperinTheme { StoreScreen(vm, emptyMap()) {} } }
        vm.refresh()
        compose.waitForIdle()

        vm.install("todo")
        compose.waitForIdle()

        val buttons = compose.onAllNodesWithText(installLabel)
        buttons[0].assertIsNotEnabled() // todo -- in flight
        buttons[1].assertIsEnabled() // notes -- untouched
    }

    @Test
    fun `no install in flight leaves every button enabled`() {
        val vm = viewModel()
        compose.setContent { SuperinTheme { StoreScreen(vm, emptyMap()) {} } }
        vm.refresh()
        compose.waitForIdle()

        val buttons = compose.onAllNodesWithText(installLabel)
        buttons[0].assertIsEnabled()
        buttons[1].assertIsEnabled()
    }

    @Test
    fun `an installed app offers open and an uninstalled one offers install`() {
        val vm = mixedViewModel()
        var opened: String? = null
        compose.setContent { SuperinTheme { StoreScreen(vm, emptyMap()) { appId -> opened = appId } } }
        vm.refresh()
        compose.waitForIdle()

        compose.onAllNodesWithText(openLabel).assertCountEquals(1)
        compose.onAllNodesWithText(installLabel).assertCountEquals(1)

        compose.onNodeWithText(openLabel).performClick()
        assertEquals("todo", opened)
    }
}
