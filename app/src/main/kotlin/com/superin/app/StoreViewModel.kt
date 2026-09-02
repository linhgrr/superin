package com.superin.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface StoreState {
    data object Loading : StoreState
    data class Data(val apps: List<StoreAppOut>) : StoreState
    data class Error(val message: String) : StoreState
}

class StoreViewModel(private val api: StoreApi) : ViewModel() {
    private val _state = MutableStateFlow<StoreState>(StoreState.Loading)
    val state: StateFlow<StoreState> = _state

    fun refresh() {
        viewModelScope.launch {
            _state.value = try {
                StoreState.Data(api.listApps())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                StoreState.Error(e.toUserMessage())
            }
        }
    }

    fun install(appId: String) {
        viewModelScope.launch {
            try {
                api.install(appId)
                _state.value = StoreState.Data(api.listApps())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = StoreState.Error(e.toUserMessage())
            }
        }
    }

    fun uninstall(appId: String) {
        viewModelScope.launch {
            try {
                api.uninstall(appId)
                _state.value = StoreState.Data(api.listApps())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = StoreState.Error(e.toUserMessage())
            }
        }
    }
}
