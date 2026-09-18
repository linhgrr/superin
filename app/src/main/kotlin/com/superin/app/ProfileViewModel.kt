package com.superin.app

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.app.auth.UserIdentity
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
data class ProfileUiState(
    val displayName: String? = null,
    val email: String? = null,
    val deleting: Boolean = false,
    val deleteError: UserMessage? = null,
)

/**
 * Owns account deletion so configuration changes cannot cancel the request, and holds the
 * signed-in user's identity for display.
 *
 * @param loadIdentity reads the persisted name/email. Defaulted to "no identity" so the
 *   screen tests, which do not exercise it, construct the VM with the delete request alone.
 *   It is a `() ->` rather than a captured value because the Profile tab is recreated on
 *   every switch (see `openTab`), so [refreshIdentity] re-reads it on each entry — which is
 *   what lets a second account's identity replace the first without recreating this VM.
 */
class ProfileViewModel(
    private val deleteAccountRequest: suspend () -> Unit,
    private val loadIdentity: () -> UserIdentity = { UserIdentity(null, null) },
) : ViewModel() {
    private val _state = MutableStateFlow(identityState())
    val state: StateFlow<ProfileUiState> = _state.asStateFlow()

    private fun identityState(): ProfileUiState {
        val identity = loadIdentity()
        return ProfileUiState(displayName = identity.displayName, email = identity.email)
    }

    /** Re-reads the persisted identity into state; called by the Route on each entry. */
    fun refreshIdentity() {
        val identity = loadIdentity()
        _state.update { it.copy(displayName = identity.displayName, email = identity.email) }
    }

    fun deleteAccount() {
        if (_state.value.deleting) return
        // copy, not a fresh ProfileUiState: the delete flow must not blank the identity
        // line while the request is in flight or after it fails.
        _state.update { it.copy(deleting = true, deleteError = null) }
        viewModelScope.launch {
            try {
                deleteAccountRequest()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(deleting = false, deleteError = e.toUserMessage()) }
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
