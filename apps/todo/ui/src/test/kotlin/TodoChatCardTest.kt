package com.superin.apps.todo

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.theme.SuperinTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import com.superin.platform.sdk.R as SdkR

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class TodoChatCardTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun card(params: Map<String, String>) = ChatCard(appId = "todo", title = "Mua sữa", params = params)

    @Test
    fun `params become the card, and a card without a task id is not Todo's to draw`() {
        assertEquals(
            TodoCard("t1", "Mua sữa", done = true, dueAt = 1_789_291_800_000, event = TodoCardEvent.Completed),
            todoCardOf(
                card(mapOf("taskId" to "t1", "done" to "true", "dueAt" to "1789291800000", "event" to "completed")),
            ),
        )
        assertEquals(TodoCardEvent.Added, todoCardOf(card(mapOf("taskId" to "t1")))?.event)
        assertNull(todoCardOf(card(emptyMap())))
    }

    @Test
    fun `the card says what happened and shows the task`() {
        compose.setContent {
            SuperinTheme {
                TodoChatCard(TodoCard("t1", "Mua sữa", false, null, TodoCardEvent.Added), TodoCardUi(done = false), {
                }, onOpen = {})
            }
        }
        compose.onNodeWithText(string(R.string.todo_card_added), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Mua sữa", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(SdkR.string.superin_action_open)).assertIsDisplayed()
    }

    @Test
    fun `ticking the box asks to toggle, and an uninstalled app shows no Open`() {
        var toggled = 0
        compose.setContent {
            SuperinTheme {
                TodoChatCard(TodoCard("t1", "Mua sữa", false, null, TodoCardEvent.Added), TodoCardUi(done = false), {
                    toggled++
                }, onOpen = null)
            }
        }
        compose.onNode(isToggleable()).performClick()
        assertEquals(1, toggled)
        compose.onNodeWithText(string(SdkR.string.superin_action_open)).assertDoesNotExist()
    }

    @Test
    fun `tapping the toggle row toggles and does not open`() {
        var toggled = 0
        var opened = 0
        compose.setContent {
            SuperinTheme {
                TodoChatCard(TodoCard("t1", "Mua sữa", false, null, TodoCardEvent.Added), TodoCardUi(done = false), {
                    toggled++
                }, onOpen = { opened++ })
            }
        }
        compose.onNode(isToggleable()).performClick()
        assertEquals(1, toggled)
        assertEquals(0, opened)
    }

    @Test
    fun `a second toggle while the patch is in flight is ignored`() = runTest(dispatcher) {
        var requests = 0
        val http = platformHttp(dispatcher) {
            requests++
            respond(
                """{"id":"t1","title":"Mua sua","done":true,"due_at":null,"created_at":"now"}""",
                HttpStatusCode.OK,
                JSON_HEADERS,
            )
        }
        val vm = TodoCardViewModel(TodoApi(http), "t1", initialDone = false)

        vm.toggle()
        vm.toggle()
        advanceUntilIdle()

        assertEquals(1, requests)
        assertTrue(vm.state.value.done)
    }

    @Test
    fun `a toggle is optimistic and sends the patch`() = runTest(dispatcher) {
        var patched: String? = null
        val http = platformHttp(dispatcher) { request ->
            patched = (request.body as TextContent).text
            respond(
                """{"id":"t1","title":"Mua sua","done":true,"due_at":null,"created_at":"now"}""",
                HttpStatusCode.OK,
                JSON_HEADERS,
            )
        }
        val vm = TodoCardViewModel(TodoApi(http), "t1", initialDone = false)

        vm.toggle()
        assertTrue(vm.state.value.done) // before the response
        advanceUntilIdle()

        assertTrue(vm.state.value.done)
        assertFalse(vm.state.value.pending)
        assertTrue(patched!!.contains("\"done\":true"))
    }

    @Test
    fun `a failed toggle puts the box back and says why`() = runTest(dispatcher) {
        val http = platformHttp(dispatcher) {
            respond("""{"error":{"code":"todo_task_not_found","params":{}}}""", HttpStatusCode.NotFound, JSON_HEADERS)
        }
        val vm = TodoCardViewModel(TodoApi(http), "t1", initialDone = false)

        vm.toggle()
        advanceUntilIdle()

        assertFalse(vm.state.value.done)
        assertEquals(UserMessage(R.string.todo_task_not_found), vm.state.value.error)
    }
}
