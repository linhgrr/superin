package com.superin.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.PlatformHttp
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.superin.platform.sdk.R as SdkR

/** A shell-owned plugin fixture shared by the JVM and instrumented test suites. */
internal class TestAppEntry(override val appId: String = "test-app") : AppEntry {
    override val titleRes = R.string.app_name
    override val iconRes = SdkR.drawable.superin_ic_extension
    override val descriptionRes = R.string.store_intro_body

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        TestAppRoute(viewModel { TestAppViewModel(TestAppApi(platform.http)) })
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

private data class TestAppState(
    val items: List<String> = emptyList(),
    val loaded: Boolean = false,
    val refreshing: Boolean = false,
)

private class TestAppViewModel(private val api: TestAppApi) : ViewModel() {
    private val _state = MutableStateFlow(TestAppState())
    val state: StateFlow<TestAppState> = _state

    fun refreshIfUnloaded() {
        if (!_state.value.loaded) refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(refreshing = true) }
            try {
                _state.value = TestAppState(items = api.items(), loaded = true)
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
        }
    }
}

@Composable
private fun TestAppRoute(viewModel: TestAppViewModel) {
    LaunchedEffect(Unit) { viewModel.refreshIfUnloaded() }
    TestAppScreen(
        state = viewModel.state.collectAsStateWithLifecycle().value,
        onRefresh = viewModel::refresh,
    )
}

@Composable
private fun TestAppScreen(state: TestAppState, onRefresh: () -> Unit) {
    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        if (state.items.isEmpty()) {
            Text(
                text = stringResource(R.string.apps_empty),
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(state.items) { item -> Text(item) }
            }
        }
    }
}
