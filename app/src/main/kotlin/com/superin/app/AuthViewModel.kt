package com.superin.app

import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.platform.sdk.AuthService
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SignInState {
    data object Idle : SignInState
    data object Loading : SignInState
    data class Error(val message: UserMessage) : SignInState
}

class AuthViewModel(
    private val provider: GoogleIdTokenProvider,
    private val authService: AuthService,
    private val deviceId: String?,
) : ViewModel() {
    private val _state = MutableStateFlow<SignInState>(SignInState.Idle)
    val state: StateFlow<SignInState> = _state.asStateFlow()

    fun signIn() {
        viewModelScope.launch {
            _state.value = SignInState.Loading
            try {
                val idToken = provider.getIdToken()
                authService.signInWithGoogle(idToken, deviceId)
                // On success the token store's isSignedIn flips true, which the
                // app root observes to leave the sign-in screen.
                _state.value = SignInState.Idle
            } catch (e: GetCredentialCancellationException) {
                _state.value = SignInState.Idle   // user dismissed the sheet; not an error
            } catch (e: CancellationException) {
                throw e   // coroutine cancellation: rethrow so structured concurrency holds (mirrors AuthService/TodoViewModel)
            } catch (e: Exception) {
                _state.value = SignInState.Error(e.toUserMessage())
            }
        }
    }
}
