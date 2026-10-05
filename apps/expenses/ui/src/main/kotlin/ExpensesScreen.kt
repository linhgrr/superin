package com.superin.apps.expenses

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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinEmpty
import com.superin.platform.sdk.ui.SuperinLoadMoreRow
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

/**
 * This screen's integration half: the ViewModel's state collected here, its methods
 * handed on as callbacks, so [ExpensesScreen] stays a pure function of that state. Splitting
 * the two is the platform's hard rule -- never pass a ViewModel into a Screen, nor into
 * any composable under one. What it buys is at the bottom of this file: previews of the
 * real screen, from a state literal, with no API and no transport.
 */
@Composable
fun ExpensesRoute(vm: ExpensesViewModel) {
    // Here and not in the Screen: asking for a load is integration, and a Screen that
    // fired it could not be previewed or driven from a state literal. Keyed on Unit, so
    // it runs once per entry into this destination -- see ExpensesViewModel.refreshIfUnloaded
    // for why that still re-runs against a ViewModel which survives the composition.
    LaunchedEffect(Unit) { vm.refreshIfUnloaded() }
    ExpensesScreen(
        state = vm.state.collectAsStateWithLifecycle().value,
        onRefresh = vm::refresh,
        onLoadMore = vm::loadMore,
        onErrorShown = vm::errorShown,
    )
}

@Composable
fun ExpensesScreen(
    // The whole ScreenState, not its unwrapped payload: ScreenContent below is what
    // matches on it, in one place, so no Route ever has to. The comment is also what
    // keeps ktlint's function-signature rule from collapsing these four parameters
    // onto one line, which for a long app id would then break max_line_length.
    state: ScreenState<ExpensesContent>,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onErrorShown: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val data = state as? ScreenState.Data
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = Spacing.screenMargin)) {
            // ScreenContent draws Loading and Error itself and runs the slot below for
            // Data alone, so this screen cannot render its list -- or its "nothing here
            // yet" line -- while the first request is still in flight.
            ScreenContent(state, onRetry = onRefresh, modifier = Modifier.weight(1f)) { content, _ ->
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
                                stringResource(R.string.expenses_empty),
                                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                            ) {
                                items(content.items, key = { it.id }) { item -> ExpensesItemRow(item) }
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
        // Spec section 9 Feedback: an action's outcome, or a reload that failed over standing
        // content, is a snackbar. Retry only for the reload -- a failed action keeps its own
        // control. A screen with a bottom composer or button pads this host above it, so the
        // snackbar never covers the input. A failure inside a sheet, dialog or editor stays
        // inline, with SuperinInlineError.
        SuperinMessageSnackbar(
            data?.error,
            snackbar,
            onShown = onErrorShown,
            onRetry = onRefresh.takeIf { data?.reloadFailed == true },
        )
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun ExpensesItemRow(item: ExpensesItemOut) {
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
// one row, which is what the Route/Screen split above buys: ExpensesScreen is a pure
// function, so a state literal is the entire fixture -- no ViewModel, no API, no
// MockEngine. Add an error-over-content and an empty preview the same way, by passing a
// different literal: ScreenState.Data(ExpensesContent(emptyList())), or an `error =`.
@Preview(name = "Expenses, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun ExpensesScreenPreviewLight() = ExpensesScreenPreview(darkTheme = false)

@Preview(name = "Expenses, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun ExpensesScreenPreviewDark() = ExpensesScreenPreview(darkTheme = true)

@Composable
private fun ExpensesScreenPreview(darkTheme: Boolean) {
    val items = listOf(
        ExpensesItemOut(id = "1", title = "First item", createdAt = "2026-01-01T00:00:00Z"),
        ExpensesItemOut(id = "2", title = "Second item", createdAt = "2026-01-01T00:00:00Z"),
    )
    SuperinTheme(darkTheme = darkTheme) {
        ExpensesScreen(
            state = ScreenState.Data(ExpensesContent(items)),
            onRefresh = {},
            onLoadMore = {},
            onErrorShown = {},
        )
    }
}
