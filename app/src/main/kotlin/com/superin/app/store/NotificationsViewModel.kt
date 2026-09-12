package com.superin.app.store

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.app.push.NotificationApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

class NotificationsViewModel(private val api: NotificationApi) : ViewModel() {
    private val _prefs = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val prefs: StateFlow<Map<String, Boolean>> = _prefs.asStateFlow()

    private val work = CoroutineScope(
        viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext.job),
    )
    private val pending = mutableSetOf<String>()
    private var loaded = false
    private var refreshJob: Job? = null

    fun refreshIfUnloaded() {
        if (!loaded) refresh()
    }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = work.launch {
            try {
                _prefs.value = api.prefs().prefs.associate { it.appId to it.enabled }
                loaded = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The Apps tab keeps working without toggles when this optional list fails.
            }
        }
    }

    fun setEnabled(appId: String, enabled: Boolean) {
        if (!pending.add(appId)) return
        val previous = _prefs.value[appId]
        _prefs.update { it + (appId to enabled) }
        work.launch {
            try {
                api.setPref(appId, enabled)
                pending.remove(appId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _prefs.update { current ->
                    if (previous == null) current - appId else current + (appId to previous)
                }
                pending.remove(appId)
            }
        }
    }

    fun signOut() {
        work.coroutineContext.cancelChildren()
        refreshJob = null
        pending.clear()
        loaded = false
        _prefs.value = emptyMap()
    }
}
