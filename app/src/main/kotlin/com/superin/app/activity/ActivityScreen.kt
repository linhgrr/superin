package com.superin.app.activity

import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ActivityOut
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinLoadMoreRow
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.time.LocalDate
import java.time.ZoneId
import com.superin.platform.sdk.R as SdkR

/** The ViewModel is the shell's, like the Store's; every visit refreshes, so a return shows what happened since. */
@Composable
fun ActivityRoute(
    vm: ActivityViewModel,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    entitledAppIds: Set<String>?,
    onBack: () -> Unit,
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
        onBack = onBack,
        onRefresh = vm::refresh,
        onLoadMore = vm::loadMore,
        onRow = { row -> onOpen(activityTarget(row, entitledAppIds, bundled.keys)) },
        onErrorShown = vm::errorShown,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityScreen(
    state: ScreenState<ActivityContent>,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    zone: ZoneId,
    today: LocalDate,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onRow: (ActivityOut) -> Unit,
    onErrorShown: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val data = state as? ScreenState.Data
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(stringResource(R.string.activity_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painterResource(SdkR.drawable.superin_ic_arrow_back),
                            contentDescription = stringResource(SdkR.string.superin_cd_back),
                        )
                    }
                },
            )
            ScreenContent(state, onRetry = onRefresh, modifier = Modifier.weight(1f)) { content, _ ->
                Column(Modifier.fillMaxSize()) {
                    PullToRefreshBox(
                        isRefreshing = state.isRefreshing,
                        onRefresh = onRefresh,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (content.items.isEmpty()) {
                            // Scrollable so the pull still reaches PullToRefreshBox -- see AppsScreen.
                            Column(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                IllustratedState(
                                    pose = MascotPose.Rest,
                                    title = stringResource(R.string.activity_empty_title),
                                    body = stringResource(R.string.activity_empty_body),
                                )
                            }
                        } else {
                            ActivityList(content, bundled, apps, zone, today, onLoadMore, onRow)
                        }
                    }
                }
            }
        }
        SuperinMessageSnackbar(
            data?.error,
            snackbar,
            onShown = onErrorShown,
            onRetry = onRefresh.takeIf { data?.reloadFailed == true },
        )
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActivityList(
    content: ActivityContent,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    zone: ZoneId,
    today: LocalDate,
    onLoadMore: () -> Unit,
    onRow: (ActivityOut) -> Unit,
) {
    val days = remember(content.items, zone) { activityDays(content.items, zone) }
    LazyColumn(Modifier.fillMaxSize()) {
        days.forEach { (day, rows) ->
            stickyHeader(key = day.toString()) {
                Text(
                    dayLabel(day, today, zone),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .semantics { heading() }
                        .padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm),
                )
            }
            items(rows, key = { it.id }) { ActivityRow(it, bundled, apps, onClick = { onRow(it) }) }
        }
        if (content.nextCursor != null) {
            item { SuperinLoadMoreRow(onLoadMore) }
        }
    }
}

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
    ActivityScreen(state, emptyMap(), emptyList(), previewZone, previewToday, {}, {}, {}, {}, {})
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
