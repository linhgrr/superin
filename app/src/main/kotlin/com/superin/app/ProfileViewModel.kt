package com.superin.app

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class ProfileUiState(val deleting: Boolean = false, val deleteError: UserMessage? = null)

/** Owns account deletion so configuration changes cannot cancel the request. */
class ProfileViewModel(private val deleteAccountRequest: suspend () -> Unit) : ViewModel() {
    private val _state = MutableStateFlow(ProfileUiState())
    val state: StateFlow<ProfileUiState> = _state.asStateFlow()

    fun deleteAccount() {
        if (_state.value.deleting) return
        _state.value = ProfileUiState(deleting = true)
        viewModelScope.launch {
            try {
                deleteAccountRequest()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ProfileUiState(deleteError = e.toUserMessage())
            }
        }
    }

    fun clearDeleteError() {
        _state.update { it.copy(deleteError = null) }
    }

    fun signOut() {
        viewModelScope.coroutineContext.cancelChildren()
        _state.value = ProfileUiState()
    }
}
