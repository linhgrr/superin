package com.superin.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface StoreState {
    data object Loading : StoreState
    data class Data(val apps: List<StoreAppOut>) : StoreState
    data class Error(val message: UserMessage) : StoreState
}

/**
 * The apps this user has installed (per-user `UserApp` entitlement), or null when that
 * is not known yet.
 *
 * [Loading] and [Error] both yield null, never `emptyList()` -- "the Store request
 * hasn't answered" and "the user has installed nothing" are different facts, and a
 * caller that conflated them would treat every app as uninstalled the moment a request
 * is merely slow or fails (see routeForCard's entitledAppIds, which relies on this
 * distinction).
 *
 * One pure, tested source of truth for this translation rather than two composables
 * (`Shell`, `AppsScreen`) each unwrapping [StoreState] the same way: the same class of
 * gap that produced Task 9's bug and Task 10's first two fix rounds is "correct pure
 * logic fed an untested or duplicated value," and this project has no Compose UI test
 * infrastructure to catch a second copy silently drifting (e.g. one call site adding a
 * premium re-check the other forgets).
 */
fun installedApps(state: StoreState): List<StoreAppOut>? =
    (state as? StoreState.Data)?.apps?.filter { it.installed }

class StoreViewModel(private val api: StoreApi) : ViewModel() {
    private val _state = MutableStateFlow<StoreState>(StoreState.Loading)
    val state: StateFlow<StoreState> = _state

    /** App ids with an install/uninstall in flight, so the UI can disable those buttons. */
    private val _pending = MutableStateFlow<Set<String>>(emptySet())
    val pending: StateFlow<Set<String>> = _pending

    private var refreshJob: Job? = null

    fun refresh() {
        // Cancel rather than skip: the caller asking again means the caller
        // wants current data, and a stale in-flight response landing after a
        // newer one would show older state.
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch { loadInto(_state) }
    }

    fun install(appId: String) = mutate(appId) { api.install(appId) }

    fun uninstall(appId: String) = mutate(appId) { api.uninstall(appId) }

    private inline fun mutate(appId: String, crossinline block: suspend () -> Unit) {
        // Per-app-id guard, not a global lock: installing Todo must not block
        // installing Notes. A repeated tap on the same app is dropped, which
        // is what stops two responses racing to set the list.
        if (appId in _pending.value) return
        _pending.update { it + appId }
        viewModelScope.launch {
            try {
                block()
                loadInto(_state)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // block() (install/uninstall) failed: surface it rather than
                // falling through to loadInto with a stale list.
                _state.value = StoreState.Error(e.toUserMessage())
            } finally {
                // finally, not after the try: a cancelled ViewModel scope must
                // not leave the id stuck in `pending` forever.
                _pending.update { it - appId }
            }
        }
    }

    private suspend fun loadInto(target: MutableStateFlow<StoreState>) {
        target.value = try {
            StoreState.Data(api.listApps())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            StoreState.Error(e.toUserMessage())
        }
    }
}
