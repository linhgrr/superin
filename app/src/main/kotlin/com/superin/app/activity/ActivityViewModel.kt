package com.superin.app.activity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.generated.ActivityOut
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.errorShown
import com.superin.platform.sdk.ui.failing
import com.superin.platform.sdk.ui.refreshing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ActivityContent(val items: List<ActivityOut>, val nextCursor: String?)

/** The newest event, which My apps shows as its Recent activity row; null until the feed has one. */
val ScreenState<ActivityContent>.latest: ActivityOut?
    get() = (this as? ScreenState.Data)?.value?.items?.firstOrNull()

/**
 * Activity-scoped, like StoreViewModel: My apps' strip and the Activity screen are two views of
 * one log, and the strip must not reload from nothing every time the tab is recreated.
 */
class ActivityViewModel(private val api: ActivityApi) : ViewModel() {
    private val _state = MutableStateFlow<ScreenState<ActivityContent>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<ActivityContent>> = _state.asStateFlow()
    private var refreshJob: Job? = null
    private var loadMoreJob: Job? = null

    /** The first page. Over standing rows it refreshes in place, so the strip never blinks. */
    fun refresh() {
        refreshJob?.cancel()
        // A page fetched for the old cursor must not land on the fresh list.
        loadMoreJob?.cancel()
        _state.update { it.refreshing() }
        refreshJob = viewModelScope.launch {
            try {
                val page = api.activity()
                _state.value = ScreenState.Data(ActivityContent(page.items, page.nextCursor))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.failing(e.toUserMessage(), reload = true) }
            }
        }
    }

    /** The next page, de-duplicated by id as ChatViewModel.loadMoreHistory does it. */
    fun loadMore() {
        if (loadMoreJob?.isActive == true) return
        val cursor = (_state.value as? ScreenState.Data)?.value?.nextCursor ?: return
        loadMoreJob = viewModelScope.launch {
            try {
                val page = api.activity(cursor = cursor)
                _state.update { state ->
                    val data = state as? ScreenState.Data ?: return@update state
                    val known = data.value.items.mapTo(mutableSetOf()) { it.id }
                    data.copy(
                        value = ActivityContent(
                            data.value.items + page.items.filterNot { it.id in known },
                            page.nextCursor,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.failing(e.toUserMessage()) }
            }
        }
    }

    /** The snackbar showing the error has gone; forget it so it is not shown again. */
    fun errorShown() {
        _state.update { it.errorShown() }
    }

    fun signOut() {
        viewModelScope.coroutineContext.cancelChildren()
        refreshJob = null
        loadMoreJob = null
        _state.value = ScreenState.Loading
    }
}
