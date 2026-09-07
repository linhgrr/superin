package com.superin.app.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.superin.app.JSON_HEADERS
import com.superin.app.R
import com.superin.app.StoreApi
import com.superin.app.StoreViewModel
import com.superin.app.platformHttp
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AppsScreenTest {

    private val dispatcher = StandardTestDispatcher()

    @get:Rule val compose = createComposeRule(dispatcher)

    private var deleted: String? = null

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun string(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun viewModel(): StoreViewModel {
        val apps = """[{"id":"todo","name":"Todo","description":"d","icon":"x","premium":false,"installed":true}]"""
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Delete) deleted = request.url.encodedPath
            respond(apps, HttpStatusCode.OK, JSON_HEADERS)
        }
        return StoreViewModel(StoreApi(http))
    }

    @Test
    fun `the overflow menu uninstalls the app it belongs to`() {
        val vm = viewModel()
        compose.setContent { SuperinTheme { AppsScreen(vm, bundled = emptyMap(), onOpenApp = {}, onBrowseStore = {}) } }
        vm.refresh()
        compose.waitForIdle()

        compose.onNodeWithContentDescription(string(R.string.cd_app_options, "Todo")).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.action_uninstall)).performClick()
        compose.waitForIdle()

        assertEquals("/v1/store/apps/todo/install", deleted)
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
        val vm = viewModel()
        compose.setContent { SuperinTheme { AppsScreen(vm, bundled = emptyMap(), onOpenApp = {}, onBrowseStore = {}) } }
        vm.refresh()
        compose.waitForIdle()

        // The Button merges its label's semantics, so the text matcher lands on
        // the button node itself -- which is the node whose height matters.
        compose.onNodeWithText(string(R.string.apps_action_open)).assertHeightIsAtLeast(48.dp)
    }
}
