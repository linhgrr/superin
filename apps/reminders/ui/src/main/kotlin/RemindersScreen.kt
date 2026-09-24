package com.superin.apps.reminders

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinEmpty
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.SuperinLoadMoreRow
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

/**
 * This screen's integration half: the ViewModel's state collected here, its methods
 * handed on as callbacks, so [RemindersScreen] stays a pure function of that state. Splitting
 * the two is the platform's hard rule -- never pass a ViewModel into a Screen, nor into
 * any composable under one. What it buys is at the bottom of this file: previews of the
 * real screen, from a state literal, with no API and no transport.
 */
@Composable
fun RemindersRoute(vm: RemindersViewModel) {
    // Here and not in the Screen: asking for a load is integration, and a Screen that
    // fired it could not be previewed or driven from a state literal. Keyed on Unit, so
    // it runs once per entry into this destination -- see RemindersViewModel.refreshIfUnloaded
    // for why that still re-runs against a ViewModel which survives the composition.
    LaunchedEffect(Unit) { vm.refreshIfUnloaded() }
    RemindersScreen(
        state = vm.state.collectAsStateWithLifecycle().value,
        onRefresh = vm::refresh,
        onLoadMore = vm::loadMore,
    )
}

@Composable
fun RemindersScreen(
    // The whole ScreenState, not its unwrapped payload: ScreenContent below is what
    // matches on it, in one place, so no Route ever has to. The comment is also what
    // keeps ktlint's function-signature rule from collapsing these three parameters
    // onto one line, which for a long app id would then break max_line_length.
    state: ScreenState<RemindersContent>,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = Spacing.screenMargin)) {
        // ScreenContent draws Loading and Error itself and runs the slot below for
        // Data alone, so this screen cannot render its list -- or its "nothing here
        // yet" line -- while the first request is still in flight.
        ScreenContent(state, onRetry = onRefresh, modifier = Modifier.weight(1f)) { content, error ->
            // Error row first, then the empty/list branch. Reversing them means a Data
            // carrying both an empty list and a failed action silently drops the
            // message, because the empty branch would return before drawing it.
            //
            // No horizontal padding passed to SuperinInlineError: it insets nothing
            // horizontally by design, and the Column above already insets every child
            // by screenMargin, so a modifier here would double the inset. A screen
            // whose siblings are *not* inset passes
            // Modifier.padding(horizontal = Spacing.screenMargin) instead.
            error?.let { SuperinInlineError(it, onRetry = onRefresh) }

            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                // A Column inside the box, not the if/else directly: BoxScope and
                // ColumnScope both carry @LayoutScopeMarker, so the outer Column's
                // receiver is hidden here -- and both branches below need it, the
                // empty state for its weight and the list for being declared on
                // ColumnScope.
                Column(Modifier.fillMaxSize()) {
                    if (content.items.isEmpty()) {
                        // PullToRefreshBox delivers its gesture through nested scroll
                        // alone -- no pointer input of its own -- so a non-scrollable
                        // child here would leave the pull with nothing to dispatch to.
                        SuperinEmpty(
                            stringResource(R.string.reminders_empty),
                            Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                        ) {
                            items(content.items, key = { it.id }) { item -> RemindersItemRow(item) }
                            // The client half of the endpoint's cursor paging. Without
                            // it the screen would show only the first page, for good
                            // and in silence.
                            if (content.hasMore) {
                                item { SuperinLoadMoreRow(onLoadMore) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemindersItemRow(item: RemindersItemOut) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Text(
            item.title,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.fillMaxWidth().padding(Spacing.base),
        )
    }
}

// Both themes, because the palette is defined for both and a screen that only looks
// right in one is a bug nobody sees until a user switches. The whole screen rather than
// one row, which is what the Route/Screen split above buys: RemindersScreen is a pure
// function, so a state literal is the entire fixture -- no ViewModel, no API, no
// MockEngine. Add an error-over-content and an empty preview the same way, by passing a
// different literal: ScreenState.Data(RemindersContent(emptyList())), or an `error =`.
@Preview(name = "Reminders, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun RemindersScreenPreviewLight() = RemindersScreenPreview(darkTheme = false)

@Preview(name = "Reminders, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun RemindersScreenPreviewDark() = RemindersScreenPreview(darkTheme = true)

@Composable
private fun RemindersScreenPreview(darkTheme: Boolean) {
    val items = listOf(
        RemindersItemOut(id = "1", title = "First item", createdAt = "2026-01-01T00:00:00Z"),
        RemindersItemOut(id = "2", title = "Second item", createdAt = "2026-01-01T00:00:00Z"),
    )
    SuperinTheme(darkTheme = darkTheme) {
        RemindersScreen(
            state = ScreenState.Data(RemindersContent(items)),
            onRefresh = {},
            onLoadMore = {},
        )
    }
}
