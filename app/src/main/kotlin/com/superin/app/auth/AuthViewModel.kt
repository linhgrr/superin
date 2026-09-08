package com.superin.app.auth

import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.app.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SignInUiState {
    data object Idle : SignInUiState
    data object Loading : SignInUiState
    data class Error(val message: UserMessage) : SignInUiState
}

class AuthViewModel(
    private val provider: GoogleIdTokenProvider,
    private val authService: AuthService,
    private val deviceId: String?,
) : ViewModel() {
    private val _state = MutableStateFlow<SignInUiState>(SignInUiState.Idle)
    val state: StateFlow<SignInUiState> = _state.asStateFlow()

    fun signIn() {
        viewModelScope.launch {
            _state.value = SignInUiState.Loading
            try {
                val idToken = provider.getIdToken()
                authService.signInWithGoogle(idToken, deviceId)
                // On success the token store's isSignedIn flips true, which the
                // app root observes to leave the sign-in screen.
                _state.value = SignInUiState.Idle
            } catch (e: GetCredentialCancellationException) {
                _state.value = SignInUiState.Idle // user dismissed the sheet; not an error
            } catch (e: NoCredentialException) {
                // Its own arm because the generic one below is wrong for it: nothing here
                // is an ApiException or a SerializationException, so `toUserMessage()`
                // falls through to the network message -- and "check your connection" is
                // the one answer guaranteed not to help someone whose device simply has
                // no Google account on it. Distinct from the dismissal above too:
                // declining the sheet is a decision, having no account is a blocker with
                // something to do about it.
                _state.value = SignInUiState.Error(UserMessage(R.string.sign_in_no_google_account))
            } catch (e: CancellationException) {
                // Rethrow so structured concurrency holds (mirrors AuthService/TodoViewModel).
                throw e
            } catch (e: Exception) {
                _state.value = SignInUiState.Error(e.toUserMessage())
            }
        }
    }
}
