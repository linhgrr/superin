package com.superin.app

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.ui.LargeTitle
import com.superin.platform.sdk.ui.SuperinScaffold
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.superin.platform.sdk.R as SdkR

/** A shell-owned plugin fixture shared by the JVM and instrumented test suites. */
internal class TestAppEntry(override val appId: String = "test-app") : AppEntry {
    // A title per app, so a test tells two bundled rows apart; any other id keeps the app's own name.
    override val titleRes = when (appId) {
        "todo" -> R.string.test_app_todo
        "notes" -> R.string.test_app_notes
        "reminders" -> R.string.test_app_reminders
        else -> R.string.app_name
    }
    override val iconRes = SdkR.drawable.superin_ic_extension
    override val descriptionRes = R.string.chat_apps_empty_body

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        TestAppRoute(viewModel { TestAppViewModel(TestAppApi(platform.http)) }, titleRes)
    }
}

/** The minimal API surface needed to prove a pull gesture crosses an [AppEntry] boundary. */
private class TestAppApi(http: PlatformHttp) {
    private val client = http.client

    suspend fun items(): List<String> = client.get("/test-app/items").bodyAsText()
        .lineSequence()
        .filter(String::isNotBlank)
        .toList()
}

private data class TestAppState(val items: List<String> = emptyList(), val refreshing: Boolean = false)

private class TestAppViewModel(private val api: TestAppApi) : ViewModel() {
    private val _state = MutableStateFlow(TestAppState())
    val state: StateFlow<TestAppState> = _state

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(refreshing = true) }
            try {
                val items = api.items()
                _state.update { it.copy(items = items) }
            } finally {
                // The one place refreshing is cleared, so the success path leaves it set
                // and no write publishes a state with the indicator already off early.
                _state.update { it.copy(refreshing = false) }
            }
        }
    }
}

@Composable
private fun TestAppRoute(viewModel: TestAppViewModel, @StringRes title: Int) {
    LaunchedEffect(Unit) { viewModel.refresh() }
    val state by viewModel.state.collectAsStateWithLifecycle()
    TestAppScreen(state = state, title = title, onRefresh = viewModel::refresh)
}

@Composable
private fun TestAppScreen(state: TestAppState, @StringRes title: Int, onRefresh: () -> Unit) {
    // The plugin frame (spec §4): under the floating chrome, the large title first.
    SuperinScaffold { padding ->
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (state.items.isEmpty()) {
                // verticalScroll is load-bearing, not decoration: PullToRefreshBox drives the
                // pull through a nested-scroll connection, so the empty branch still needs a
                // scrollable child or the gesture never reaches onRefresh. The only thing that
                // fails without it is RefreshGestureTest's empty case, and no Gradle gate runs
                // instrumented tests -- only compiles them -- so nothing else would catch it.
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding)) {
                    LargeTitle(stringResource(title))
                    Text(stringResource(R.string.apps_empty_title))
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                    item { LargeTitle(stringResource(title)) }
                    items(state.items) { item -> Text(item) }
                }
            }
        }
    }
}
