package com.superin.app.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.app.JSON_HEADERS
import com.superin.app.R
import com.superin.app.StoreApi
import com.superin.app.StoreViewModel
import com.superin.app.platformHttp
import com.superin.app.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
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
import com.superin.apps.todo.R as TodoR

/**
 * Guards the crash `routeForApp` was extracted for: this screen used to call
 * `navigate(AppRegistry.routeOf(id))` for anything the *server* reported installed,
 * and `MainActivity` registers a destination only for the plugins this build bundles.
 * Ship a plugin to the backend before users update and tapping that row throws.
 *
 * Only a UI test reaches it -- `routeForApp` can be unit-tested, but not the question
 * of whether the composable actually consults it before wiring `onOpenApp`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// See StoreScreenTest: the real SuperinApp needs AndroidKeyStore, which Robolectric
// does not shadow, so a screen test constructs the one ViewModel it needs by hand.
@Config(application = android.app.Application::class)
class AppsScreenTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    // Both installed server-side. Only "todo" is bundled below, which is ordinary
    // deployment skew: the server's registry and this build's plugin set are
    // discovered independently (server/loader.py vs settings.gradle.kts).
    private fun viewModel(): StoreViewModel {
        val apps = """
            [{"id":"todo","name":"Todo","icon":"x","premium":false,"installed":true},
             {"id":"notes","name":"Notes","icon":"y","premium":false,"installed":true}]
        """.trimIndent()
        val http = platformHttp(dispatcher) { respond(apps, HttpStatusCode.OK, JSON_HEADERS) }
        return StoreViewModel(StoreApi(http))
    }

    private val opened = mutableListOf<String>()

    private fun show(vm: StoreViewModel) {
        compose.setContent {
            SuperinTheme {
                AppsScreen(vm, mapOf("todo" to TodoR.string.todo_store_description)) { opened += it }
            }
        }
        vm.refresh()
        compose.waitForIdle()
    }

    @Test
    fun `tapping a bundled app opens it`() {
        show(viewModel())

        compose.onNodeWithText("Todo").performClick()

        assertEquals(listOf("todo"), opened)
    }

    @Test
    fun `tapping an installed app this build does not bundle does nothing`() {
        // Asserted by tapping rather than by inspecting semantics: the failure mode is
        // "the tap navigates", and only a real click proves the row does not.
        show(viewModel())

        compose.onNodeWithText("Notes").performClick()

        assertEquals(emptyList<String>(), opened)
    }

    @Test
    fun `an app this build does not bundle says so instead of describing itself`() {
        show(viewModel())

        val app = RuntimeEnvironment.getApplication()
        compose.onNodeWithText(app.getString(TodoR.string.todo_store_description)).assertExists()
        compose.onNodeWithText(app.getString(R.string.store_needs_update)).assertExists()
    }
}
