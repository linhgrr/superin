package com.superin.apps.expenses

import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.superin.platform.sdk.ui.theme.SuperinTheme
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
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class, qualifiers = "en-rUS-h1000dp")
class ExpensesRouteTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a card's month is applied once, not again when the Activity is recreated`() {
        val months = mutableListOf<String?>()
        val http = platformHttp(dispatcher) { request ->
            months += request.url.parameters["month"]
            respond(
                """{"items":[],"totals":[],"previous_totals":[],"categories":[],"custom_categories":false,"budgets":[]}""",
                HttpStatusCode.OK,
                JSON_HEADERS,
            )
        }
        val vm = ExpensesViewModel(ExpensesApi(http)) { LocalDate.of(2026, 10, 5) }
        // Over the same transport: the screen stays on Spending, so it sends nothing.
        val assetsVm = AssetsViewModel(ExpensesApi(http)) { LocalDate.of(2026, 10, 5) }
        val fundsVm = FundsViewModel(ExpensesApi(http)) { LocalDate.of(2026, 10, 5) }
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            SuperinTheme {
                ExpensesRoute(
                    vm,
                    assetsVm,
                    fundsVm,
                    editExpenseId = null,
                    editMonth = YearMonth.of(2026, 9),
                    openBudget = null,
                )
            }
        }
        compose.waitForIdle()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf<String?>("2026-09"), months)

        // The user leaves the card's month; a rotation must not snap them back to it.
        compose.runOnIdle { vm.nextMonth() }
        dispatcher.scheduler.advanceUntilIdle()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        dispatcher.scheduler.advanceUntilIdle()

        // The recreated Spending view asks for a quiet reload of the month the user is on (plan 2), the second 2026-10.
        assertEquals(listOf<String?>("2026-09", "2026-10", "2026-10"), months)
    }
}
