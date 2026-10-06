package com.superin.apps.shopping

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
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
import org.robolectric.annotation.Config

private const val MILK = """{"id":"i1","name":"Milk","quantity":"2 l","aisle":"dairy_eggs","checked":false,""" +
    """"created_at":"2026-10-05T09:00:00Z"}"""

/**
 * The real [ShoppingRoute] over a real ViewModel and API on a fake transport (HabitsRouteTest's
 * shape). Shopping's Content takes no params to consume, so what recreation must keep is the list,
 * loaded once, and an open editor with what was typed in it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ShoppingRouteTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun settle() {
        compose.waitForIdle()
        dispatcher.scheduler.advanceUntilIdle()
        compose.waitForIdle()
    }

    @Test
    fun `the list loads once, and an open editor keeps what was typed when the Activity is recreated`() {
        var reads = 0
        val http = platformHttp(dispatcher) { request ->
            if (request.method == HttpMethod.Get) reads++
            respond("""{"items":[$MILK]}""", HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = ShoppingViewModel(ShoppingApi(http))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { SuperinTheme { ShoppingRoute(vm) } }
        settle()
        compose.onNodeWithText("Milk").performClick()
        compose.onNode(hasSetTextAction() and hasText("2 l")).performTextReplacement("3 l")
        settle()

        restoration.emulateSavedInstanceStateRestore()
        settle()

        compose.onNode(hasSetTextAction() and hasText("3 l")).assertIsDisplayed()
        assertEquals(1, reads)
    }

    @Test
    fun `the add field keeps its draft when the Activity is recreated`() {
        val http = platformHttp(dispatcher) { respond("""{"items":[$MILK]}""", HttpStatusCode.OK, JSON_HEADERS) }
        val vm = ShoppingViewModel(ShoppingApi(http))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { SuperinTheme { ShoppingRoute(vm) } }
        settle()
        compose.onNode(hasSetTextAction()).performTextInput("eggs, bread")

        restoration.emulateSavedInstanceStateRestore()
        settle()

        compose.onNode(hasSetTextAction() and hasText("eggs, bread")).assertIsDisplayed()
    }
}
