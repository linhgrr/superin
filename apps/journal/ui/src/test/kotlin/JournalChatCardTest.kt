package com.superin.apps.journal

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.generated.ChatCard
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import com.superin.platform.sdk.R as SdkR

private val TODAY = LocalDate.of(2026, 10, 5)

// What the user typed, which the card shows as it was saved (spec §5.3: slide 8 is re-shot with it).
private const val SAID = "Great day — finished the project and went for a run"

private val SAVED = EntryCard(
    entryId = "e1",
    mood = Mood.Great,
    day = TODAY,
    excerpt = SAID,
    event = EntryCardEvent.Saved,
)

private val PARAMS = mapOf(
    "entryId" to "e1",
    "mood" to "great",
    "day" to "2026-10-05",
    "excerpt" to SAID,
    "event" to "saved",
)

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// en-rUS pins the English strings and the date format.
@Config(application = android.app.Application::class, qualifiers = "en-rUS")
class JournalChatCardTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val compose = createComposeRule(dispatcher)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun show(card: EntryCard, onOpen: (() -> Unit)? = {}) =
        compose.setContent { SuperinTheme { JournalChatCard(card, TODAY, onOpen) } }

    @Test
    fun `params parse into the card, and a missing key, a bad day, an unknown mood or an unknown event give null`() {
        val card = ChatCard(appId = "journal", title = SAID, params = PARAMS)

        assertEquals(SAVED, entryCardOf(card))
        assertEquals(EntryCardEvent.Updated, entryCardOf(card.copy(params = PARAMS + ("event" to "updated")))?.event)
        // Strict: an event a newer server added ("deleted") must not read as "Entry saved".
        assertNull(entryCardOf(card.copy(params = PARAMS + ("event" to "deleted"))))
        for (key in PARAMS.keys) {
            assertNull(key, entryCardOf(card.copy(params = PARAMS - key)))
        }
        assertNull(entryCardOf(card.copy(params = PARAMS + ("day" to "yesterday"))))
        // Strict: a mood a newer server added is not drawn as one of these five.
        assertNull(entryCardOf(card.copy(params = PARAMS + ("mood" to "ecstatic"))))
        assertNull(entryCardOf(card.copy(params = null)))
    }

    @Test
    fun `shows the slide-8 card - app, event, mood heading and subline, the words, the day and Open`() {
        show(SAVED)
        val texts = listOf(
            "Journal",
            "Entry saved",
            "Great day",
            "Mood · Happy",
            SAID,
            "Today",
            string(SdkR.string.superin_action_open),
        )
        for (text in texts) {
            compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    fun `each mood reads its own heading and subline`() {
        compose.setContent {
            SuperinTheme {
                Column { Mood.entries.forEach { JournalChatCard(SAVED.copy(mood = it), TODAY, null) } }
            }
        }
        val expected = listOf(
            "Great day" to "Mood · Happy",
            "Good day" to "Mood · Content",
            "Okay day" to "Mood · Neutral",
            "Low day" to "Mood · Down",
            "Bad day" to "Mood · Upset",
        )
        for ((heading, subline) in expected) {
            compose.onNodeWithText(heading, useUnmergedTree = true).assertExists()
            compose.onNodeWithText(subline, useUnmergedTree = true).assertExists()
        }
    }

    @Test
    fun `the updated event reads Entry updated`() {
        show(SAVED.copy(event = EntryCardEvent.Updated))
        compose.onNodeWithText("Entry updated", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `an earlier day reads Yesterday or its date`() {
        val october1 = LocalDate.of(2026, 10, 1)
        compose.setContent {
            SuperinTheme {
                Column {
                    JournalChatCard(SAVED.copy(day = TODAY.minusDays(1)), TODAY, null)
                    JournalChatCard(SAVED.copy(day = october1), TODAY, null)
                }
            }
        }
        val date = october1.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.US))
        compose.onNodeWithText("Yesterday", useUnmergedTree = true).assertExists()
        compose.onNodeWithText(date, useUnmergedTree = true).assertExists()
    }

    @Test
    fun `Open and the card itself call onOpen`() {
        var opened = 0
        show(SAVED, onOpen = { opened++ })
        compose.onNodeWithText(string(SdkR.string.superin_action_open)).performClick()
        compose.onNodeWithText(SAID, useUnmergedTree = true).performClick()
        assertEquals(2, opened)
    }

    @Test
    fun `without onOpen the card offers no Open`() {
        show(SAVED, onOpen = null)
        compose.onNodeWithText(string(SdkR.string.superin_action_open)).assertDoesNotExist()
    }

    @Test
    fun `AppEntry draws the journal card for its params and DefaultChatCard for params it cannot parse`() {
        val http = platformHttp(dispatcher) { respond("", HttpStatusCode.NoContent) }
        val known = ChatCard(appId = "journal", title = SAID, params = PARAMS)
        val unknown = ChatCard(appId = "journal", title = SAID, params = PARAMS + ("mood" to "ecstatic"))
        compose.setContent {
            SuperinTheme {
                Column {
                    JournalAppEntry().ChatCard(known, PlatformContext(http), null)
                    JournalAppEntry().ChatCard(unknown, PlatformContext(http), null)
                }
            }
        }
        // Both show the words (the excerpt, the fallback's title); only the journal card names a mood.
        compose.onAllNodesWithText(SAID, useUnmergedTree = true).assertCountEquals(2)
        compose.onAllNodesWithText("Great day", useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithText("Mood · Happy", useUnmergedTree = true).assertCountEquals(1)
    }
}
