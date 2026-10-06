package com.superin.app.activity

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ActivityOut
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.LargeTitle
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SectionHeader
import com.superin.platform.sdk.ui.SuperinLoadMoreRow
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.SuperinRefreshBox
import com.superin.platform.sdk.ui.SuperinScaffold
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.rowMotion
import java.time.LocalDate
import java.time.ZoneId

/** The ViewModel is the shell's, like the Store's; every visit refreshes, so a return shows what happened since. */
@Composable
fun ActivityRoute(
    vm: ActivityViewModel,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    entitledAppIds: Set<String>?,
    onOpen: (ActivityTarget) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }
    ActivityScreen(
        state = state,
        bundled = bundled,
        apps = apps,
        zone = remember { ZoneId.systemDefault() },
        // Once per visit: a screen left open across midnight keeps yesterday's labels until re-entry. Accepted.
        today = remember { LocalDate.now() },
        onRefresh = vm::refresh,
        onLoadMore = vm::loadMore,
        onRow = { row -> onOpen(activityTarget(row, entitledAppIds, bundled.keys)) },
        onErrorShown = vm::errorShown,
    )
}

/**
 * Activity in the flat-frosted frame (spec §4): under the shell's Back circle ([com.superin.app.DetailChrome]), a
 * large title, then each day's header over that day's rows as one inset group.
 */
@Composable
fun ActivityScreen(
    state: ScreenState<ActivityContent>,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    zone: ZoneId,
    today: LocalDate,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onRow: (ActivityOut) -> Unit,
    onErrorShown: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val data = state as? ScreenState.Data
    val title = stringResource(R.string.activity_title)
    SuperinScaffold(snackbarHostState = snackbar) { padding ->
        // `modifier` reaches only Loading and Error; Data lays out its own list with contentPadding,
        // so the two paddings never stack.
        ScreenContent(
            state,
            onRetry = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
            title = title,
        ) { content, _ ->
            SuperinRefreshBox(state.isRefreshing, onRefresh, padding.calculateTopPadding(), Modifier.fillMaxSize()) {
                ActivityList(content, title, bundled, apps, zone, today, padding, onLoadMore, onRow)
            }
        }
    }
    SuperinMessageSnackbar(
        data?.error,
        snackbar,
        onShown = onErrorShown,
        onRetry = onRefresh.takeIf { data?.reloadFailed == true },
    )
}

@Composable
private fun ActivityList(
    content: ActivityContent,
    title: String,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    zone: ZoneId,
    today: LocalDate,
    padding: PaddingValues,
    onLoadMore: () -> Unit,
    onRow: (ActivityOut) -> Unit,
) {
    val days = remember(content.items, zone) { activityDays(content.items, zone) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item(key = "title") { LargeTitle(title) }
        if (days.isEmpty()) {
            // An item, so the pull still reaches the refresh box through the list's nested scroll.
            item(key = "empty") {
                Column(rowMotion().fillParentMaxHeight(), verticalArrangement = Arrangement.Center) {
                    IllustratedState(
                        pose = MascotPose.Rest,
                        title = stringResource(R.string.activity_empty_title),
                        body = stringResource(R.string.activity_empty_body),
                    )
                }
            }
        }
        days.forEach { (day, rows) ->
            item(key = "day-$day") { SectionHeader(dayLabel(day, today, zone), rowMotion()) }
            itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                Column(rowMotion().insetGroupItem(index, rows.size)) {
                    if (index > 0) InsetSeparator(startIndent = ActivityTextIndent)
                    ActivityRow(row, bundled, apps, onClick = { onRow(row) })
                }
            }
        }
        if (content.nextCursor != null) {
            item(key = "more") { SuperinLoadMoreRow(onLoadMore, rowMotion()) }
        }
    }
}

/** Where a row's text starts (ListItem's 16 dp, the tile, its 16 dp gap), so separators line up with it. */
private val ActivityTextIndent = Spacing.base + ActivityTileSize + Spacing.base

@Composable
private fun dayLabel(day: LocalDate, today: LocalDate, zone: ZoneId): String = when (day) {
    today -> stringResource(R.string.chat_history_today)
    today.minusDays(1) -> stringResource(R.string.chat_history_yesterday)
    else -> DateUtils.formatDateTime(
        LocalContext.current,
        day.atStartOfDay(zone).toInstant().toEpochMilli(),
        DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE,
    )
}

private val previewZone = ZoneId.of("UTC")
private val previewToday = LocalDate.of(2026, 10, 4)

private fun previewRow(id: String, createdAt: String) = ActivityOut(
    id = id,
    appId = "todo",
    tool = "todo.add",
    card = ChatCard(appId = "todo", title = "Buy milk"),
    conversationId = "c1",
    createdAt = createdAt,
)

private val previewContent = ActivityContent(
    listOf(previewRow("a1", "2026-10-04T08:00:00Z"), previewRow("a2", "2026-10-03T09:00:00Z")),
    nextCursor = "n",
)

@Composable
private fun PreviewScreen(state: ScreenState<ActivityContent>, dark: Boolean = false) = SuperinTheme(darkTheme = dark) {
    ActivityScreen(state, emptyMap(), emptyList(), previewZone, previewToday, {}, {}, {}, {})
}

@Preview(name = "Populated")
@Composable
private fun ActivityPopulatedPreview() = PreviewScreen(ScreenState.Data(previewContent))

@Preview(name = "Empty")
@Composable
private fun ActivityEmptyPreview() = PreviewScreen(ScreenState.Data(ActivityContent(emptyList(), null)))

@Preview(name = "Error over content")
@Composable
private fun ActivityErrorOverContentPreview() =
    PreviewScreen(ScreenState.Data(previewContent, error = UserMessage(R.string.billing_unavailable)))

@Preview(name = "Loading")
@Composable
private fun ActivityLoadingPreview() = PreviewScreen(ScreenState.Loading)

@Preview(name = "Dark")
@Composable
private fun ActivityDarkPreview() = PreviewScreen(ScreenState.Data(previewContent), dark = true)
