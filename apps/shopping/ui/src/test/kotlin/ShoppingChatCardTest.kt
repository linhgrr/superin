package com.superin.apps.shopping

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import com.superin.platform.sdk.R as SdkR

private const val EGGS = "0123456789abcdef01234567"
private const val MILK = "0123456789abcdef01234568"
private const val BREAD = "0123456789abcdef01234569"
private const val TITLE = "Eggs, Milk, Bread"
private val THREE = listOf(EGGS to "Eggs", MILK to "Milk", BREAD to "Bread")

/** What PATCH /items/{id} answers: the row with the [checked] the request asked for. */
private fun rowJson(id: String, checked: Boolean) =
    """{"id":"$id","name":"Eggs","quantity":null,"aisle":"dairy_eggs",""" +
        """"checked":$checked,"created_at":"2026-10-05T09:00:00Z"}"""

/** The `checked` a PATCH body asks for. */
private fun asksChecked(body: String) = """"checked":true""" in body

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// Tall enough for eight rows and the +N line without scrolling.
@Config(application = android.app.Application::class, qualifiers = "h1000dp")
class ShoppingChatCardTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private val resources get() = RuntimeEnvironment.getApplication().resources

    private fun string(id: Int) = resources.getString(id)

    private fun plural(id: Int, count: Int) = resources.getQuantityString(id, count, count)

    /** What shopping.add puts in `params` (apps/shopping/service/tools.py `_card`). */
    private fun cardParams(count: Int = 3, rows: List<Pair<String, String>> = THREE) =
        mapOf("event" to "added", "count" to "$count") + rows.mapIndexed { n, (id, name) -> "i$n" to "$id:$name" }

    private fun chatCard(params: Map<String, String>) = ChatCard(appId = "shopping", title = TITLE, params = params)

    private fun card(params: Map<String, String> = cardParams()) = checkNotNull(shoppingCardOf(chatCard(params)))

    private fun row(name: String) = compose.onNode(hasText(name) and isToggleable())

    private fun show(card: ShoppingCard, onOpen: (() -> Unit)? = {}) {
        compose.setContent {
            SuperinTheme { ShoppingChatCard(card, ShoppingCardUi(), onToggle = {}, onOpen = onOpen) }
        }
    }

    @Test
    fun `params become the card, a colon or comma in a name survives, and anything malformed is not Shopping's`() {
        assertEquals(
            ShoppingCard(3, THREE.map { (id, name) -> ShoppingCardRow(id, name) }),
            shoppingCardOf(chatCard(cardParams())),
        )
        assertEquals("c1", shoppingCardOf(chatCard(cardParams()).copy(id = "c1"))?.cardId)
        assertEquals(
            ShoppingCardRow(EGGS, "Milk: 2%, organic"),
            shoppingCardOf(chatCard(cardParams(1, listOf(EGGS to "Milk: 2%, organic"))))?.rows?.single(),
        )
        listOf(
            cardParams() - "event",
            cardParams() + ("event" to "checked"),
            cardParams() + ("count" to "many"),
            cardParams() + ("count" to "-1"),
            cardParams(0, emptyList()),
            cardParams() + ("i1" to "not-an-id:Milk"),
            cardParams() + ("i1" to EGGS),
            cardParams() + ("i1" to "$EGGS:"),
        ).forEach { assertNull(it.toString(), shoppingCardOf(chatCard(it))) }
    }

    @Test
    fun `an added card counts what is new, heads its rows Shopping list, and Open opens the app`() {
        var opened = 0
        show(card(), onOpen = { opened++ })

        compose.onNodeWithText(plural(R.plurals.shopping_card_added, 3), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.shopping_list_title), useUnmergedTree = true).assertIsDisplayed()
        listOf("Eggs", "Milk", "Bread").forEach { row(it).assertIsOff() }
        compose.onNodeWithText(string(SdkR.string.superin_action_open)).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `eleven added show eight rows and +3 more`() {
        val rows = (0 until 8).map { "0123456789abcdef0123450$it" to "thing $it" }
        show(card(cardParams(11, rows)))

        row("thing 7").assertIsDisplayed()
        compose.onNodeWithText(plural(R.plurals.shopping_card_more, 3), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a card that added nothing says it was already on the list and still shows the row`() {
        show(card(cardParams(0, listOf(MILK to "Milk"))))

        compose.onNodeWithText(string(R.string.shopping_card_already), useUnmergedTree = true).assertIsDisplayed()
        row("Milk").assertIsDisplayed()
        compose.onNodeWithText(plural(R.plurals.shopping_card_more, 1), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `ticking a row PATCHes only checked on that item, and ticking it again unticks it`() = runTest(dispatcher) {
        val requests = mutableListOf<String>()
        val http = platformHttp(dispatcher) { request ->
            val body = request.body.toByteArray().decodeToString()
            requests += "${request.method.value} ${request.url.encodedPath} $body"
            respond(rowJson(EGGS, asksChecked(body)), HttpStatusCode.OK, JSON_HEADERS)
        }
        val vm = ShoppingCardViewModel(ShoppingApi(http))

        vm.toggle(EGGS)
        assertEquals(setOf(EGGS), vm.state.value.checked)
        advanceUntilIdle()
        vm.toggle(EGGS)
        advanceUntilIdle()

        assertEquals(
            listOf(
                "PATCH /v1/apps/shopping/items/$EGGS {\"checked\":true}",
                "PATCH /v1/apps/shopping/items/$EGGS {\"checked\":false}",
            ),
            requests,
        )
        assertEquals(ShoppingCardUi(), vm.state.value)
    }

    @Test
    fun `a failed tick puts the row back and says why`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) {
            respond(
                """{"error":{"code":"shopping_not_found","params":{},"request_id":"r"}}""",
                HttpStatusCode.NotFound,
                JSON_HEADERS,
            )
        }
        val vm = ShoppingCardViewModel(ShoppingApi(http))

        vm.toggle(EGGS)
        advanceUntilIdle()

        assertEquals(ShoppingCardUi(error = UserMessage(R.string.shopping_not_found)), vm.state.value)
    }

    @Test
    fun `a row tapped while its PATCH is in flight sends nothing more and is disabled, while another row still goes`() =
        runTest(dispatcher) {
            val requests = mutableListOf<String>()
            val gate = CompletableDeferred<Unit>()
            val http = platformHttp(dispatcher) { request ->
                requests += request.url.encodedPath.substringAfterLast('/')
                val asked = asksChecked(request.body.toByteArray().decodeToString())
                gate.await()
                respond(rowJson(EGGS, asked), HttpStatusCode.OK, JSON_HEADERS)
            }
            val card = card()
            val vm = ShoppingCardViewModel(ShoppingApi(http))
            compose.setContent {
                SuperinTheme {
                    ShoppingChatCard(card, vm.state.collectAsState().value, onToggle = vm::toggle, onOpen = {})
                }
            }

            vm.toggle(EGGS)
            vm.toggle(EGGS)
            vm.toggle(MILK)
            advanceUntilIdle()
            compose.waitForIdle()

            row("Eggs").assertIsNotEnabled()
            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(listOf(EGGS, MILK), requests)
            assertEquals(setOf(EGGS, MILK), vm.state.value.checked)
        }

    @Test
    fun `a tick is the server's answer, not the request - a row the server leaves unticked ends unticked`() =
        runTest(dispatcher) {
            val http = platformHttp(dispatcher) { respond(rowJson(EGGS, false), HttpStatusCode.OK, JSON_HEADERS) }
            val vm = ShoppingCardViewModel(ShoppingApi(http))

            vm.toggle(EGGS)
            assertEquals(setOf(EGGS), vm.state.value.checked)
            advanceUntilIdle()

            assertEquals(ShoppingCardUi(), vm.state.value)
        }

    @Test
    fun `two cards listing the same first item keep their own ticks`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) { request ->
            respond(
                rowJson(EGGS, asksChecked(request.body.toByteArray().decodeToString())),
                HttpStatusCode.OK,
                JSON_HEADERS,
            )
        }
        val first = checkNotNull(shoppingCardOf(chatCard(cardParams()).copy(id = "card-1")))
        val second = checkNotNull(shoppingCardOf(chatCard(cardParams()).copy(id = "card-2")))
        compose.setContent {
            SuperinTheme {
                Column {
                    ShoppingChatCardRoute(first, PlatformContext(http), onOpen = null)
                    ShoppingChatCardRoute(second, PlatformContext(http), onOpen = null)
                }
            }
        }
        val eggs = hasText("Eggs") and isToggleable()

        compose.onAllNodes(eggs)[0].performClick()
        advanceUntilIdle()
        compose.waitForIdle()

        compose.onAllNodes(eggs)[0].assertIsOn()
        compose.onAllNodes(eggs)[1].assertIsOff()
    }

    @Test
    fun `AppEntry ChatCard falls back to DefaultChatCard for params it cannot parse`() {
        val http = platformHttp(dispatcher) { respond("", HttpStatusCode.NoContent) }
        val card = chatCard(mapOf("event" to "added"))
        compose.setContent { SuperinTheme { ShoppingAppEntry().ChatCard(card, PlatformContext(http), null) } }

        compose.onNodeWithText(TITLE, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.shopping_list_title), useUnmergedTree = true).assertDoesNotExist()
    }
}
