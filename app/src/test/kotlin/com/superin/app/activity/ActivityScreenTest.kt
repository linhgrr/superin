package com.superin.app.activity

import android.text.format.DateUtils
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.superin.app.R
import com.superin.app.TestAppEntry
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ActivityOut
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import com.superin.platform.sdk.R as SdkR

/** A plugin that labels `todo.add` with any string that exists, so the row text is knowable. */
private class LabelledEntry : AppEntry by TestAppEntry("todo") {
    override fun toolLabel(tool: String): Int? = if (tool == "todo.add") R.string.action_open else null
}

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ActivityScreenTest {
    @get:Rule val compose = createComposeRule()

    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.of(2026, 10, 4)
    private val bundled = mapOf("todo" to LabelledEntry())

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun row(id: String, day: LocalDate, title: String) = ActivityOut(
        id = id,
        appId = "todo",
        tool = "todo.add",
        card = ChatCard(appId = "todo", title = title),
        conversationId = "c1",
        createdAt = day.atTime(12, 0).atZone(zone).toOffsetDateTime().toString(),
    )

    private val rows = listOf(
        row("a1", today, "Buy milk"),
        row("a2", today.minusDays(1), "Call mum"),
    )

    private fun show(
        state: ScreenState<ActivityContent>,
        onRefresh: () -> Unit = {},
        onLoadMore: () -> Unit = {},
        onRow: (ActivityOut) -> Unit = {},
        onErrorShown: () -> Unit = {},
    ) {
        compose.setContent {
            SuperinTheme {
                ActivityScreen(
                    state, bundled, emptyList(), zone, today, onRefresh, onLoadMore, onRow, onErrorShown,
                )
            }
        }
    }

    private fun data(nextCursor: String? = null) = ScreenState.Data(ActivityContent(rows, nextCursor))

    @Test fun `two days show their headers, row labels and card titles`() {
        show(data())

        compose.onNodeWithText(string(R.string.chat_history_today)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.chat_history_yesterday)).assertIsDisplayed()
        compose.onNodeWithText("Buy milk", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Call mum", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.activity_title)).assertIsDisplayed()
        // Both rows carry the tool's label.
        compose.onAllNodesWithText(string(R.string.action_open), useUnmergedTree = true).assertCountEquals(2)
    }

    @Test fun `an older day's header reads as a dated weekday`() {
        val old = today.minusDays(5)
        show(ScreenState.Data(ActivityContent(rows + row("a3", old, "Old task"), null)))

        val label = DateUtils.formatDateTime(
            RuntimeEnvironment.getApplication(),
            old.atStartOfDay(zone).toInstant().toEpochMilli(),
            DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE,
        )
        compose.onNodeWithText(label).assertIsDisplayed()
    }

    @Test fun `a day header is a heading for TalkBack`() {
        show(data())

        compose.onNodeWithText(string(R.string.chat_history_today))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    private val noInlineError
        get() = compose.onNodeWithContentDescription(string(SdkR.string.superin_cd_error), useUnmergedTree = true)

    @Test fun `a failed refresh over rows is a snackbar with retry, and the rows stay`() {
        var refreshes = 0
        show(
            ScreenState.Data(
                ActivityContent(rows, null),
                error = UserMessage(R.string.billing_unavailable),
                reloadFailed = true,
            ),
            onRefresh = { refreshes++ },
        )

        compose.onNodeWithText(string(R.string.billing_unavailable)).assertIsDisplayed()
        compose.onNodeWithText("Buy milk", useUnmergedTree = true).assertIsDisplayed()
        noInlineError.assertDoesNotExist()
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).performClick()
        assertEquals(1, refreshes)
    }

    @Test fun `a failed load-more is a snackbar with no retry`() {
        show(ScreenState.Data(ActivityContent(rows, "n"), error = UserMessage(R.string.billing_unavailable)))

        compose.onNodeWithText(string(R.string.billing_unavailable)).assertIsDisplayed()
        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).assertDoesNotExist()
        noInlineError.assertDoesNotExist()
    }

    @Test fun `tapping a row hands it to onRow`() {
        var tapped: ActivityOut? = null
        show(data(), onRow = { tapped = it })

        compose.onNodeWithText("Call mum", useUnmergedTree = true).performClick()

        assertEquals(rows[1], tapped)
    }

    @Test fun `load more shows only with a next cursor and calls onLoadMore`() {
        var loads = 0
        show(data(nextCursor = "n"), onLoadMore = { loads++ })

        compose.onNodeWithText(string(SdkR.string.superin_action_load_more)).performClick()

        assertEquals(1, loads)
    }

    @Test fun `no next cursor, no load more`() {
        show(data())

        compose.onNodeWithText(string(SdkR.string.superin_action_load_more)).assertDoesNotExist()
    }

    @Test fun `an empty log says so`() {
        show(ScreenState.Data(ActivityContent(emptyList(), null)))

        compose.onNodeWithText(string(R.string.activity_empty_title)).assertIsDisplayed()
        compose.onNodeWithText(string(R.string.activity_empty_body)).assertIsDisplayed()
    }

    @Test fun `an error offers retry, which refreshes`() {
        var refreshes = 0
        show(ScreenState.Error(UserMessage(R.string.billing_unavailable)), onRefresh = { refreshes++ })

        compose.onNodeWithText(string(SdkR.string.superin_action_retry)).performClick()

        assertEquals(1, refreshes)
    }

    @Test fun `the large title is the list's first item`() {
        show(data())

        compose.onNode(hasScrollToIndexAction()).onChildren().onFirst()
            .assert(hasText(string(R.string.activity_title)) and isHeading())
    }

    @Test fun `a day's rows are one inset group under its header`() {
        show(data())

        val header = compose.onNodeWithText(string(R.string.chat_history_today)).getUnclippedBoundsInRoot()
        val row = compose.onNodeWithText("Buy milk").getUnclippedBoundsInRoot()
        assertTrue("header ${header.bottom} above row ${row.top}", header.bottom <= row.top)
    }

    @Test fun `loading keeps the large title over the skeleton`() {
        show(ScreenState.Loading)

        val title = compose.onNode(hasText(string(R.string.activity_title)) and isHeading()).getUnclippedBoundsInRoot()
        val skeleton = compose.onNodeWithContentDescription(
            string(SdkR.string.superin_cd_loading),
        ).getUnclippedBoundsInRoot()
        assertTrue("title ends at ${title.bottom}, skeleton starts at ${skeleton.top}", title.bottom <= skeleton.top)
    }

    @Test fun `an error keeps the large title, with the retry centred in the space under it`() {
        show(ScreenState.Error(UserMessage(R.string.billing_unavailable)))

        val title = compose.onNode(hasText(string(R.string.activity_title)) and isHeading()).getUnclippedBoundsInRoot()
        val retry = compose.onNode(
            hasScrollAction() and hasAnyDescendant(hasText(string(SdkR.string.superin_action_retry))),
        ).getUnclippedBoundsInRoot()
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        // Centred, not hugging the title: a weight that never reached the retry left it at the top.
        // The title's frame ends Spacing.sm under its text, outside the heading's bounds.
        val above = retry.top - (title.bottom + Spacing.sm)
        assertEquals(above.value, (root.bottom - retry.bottom).value, 1f)
    }
}
