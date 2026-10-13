package com.superin.app.auth

import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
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
    // Persists the display name and email for the Profile screen. Defaulted to a no-op so
    // the sign-in tests, which do not exercise identity, construct the VM with three args.
    private val saveIdentity: (UserIdentity) -> Unit = {},
) : ViewModel() {
    private val _state = MutableStateFlow<SignInUiState>(SignInUiState.Idle)
    val state: StateFlow<SignInUiState> = _state.asStateFlow()

    fun signIn() {
        viewModelScope.launch {
            _state.value = SignInUiState.Loading
            try {
                val credential = provider.getCredential()
                authService.signInWithGoogle(credential.idToken, deviceId)
                // Only after the server accepted the token: a failed sign-in must not
                // leave an identity on disk. The id token itself is never persisted.
                saveIdentity(UserIdentity(credential.displayName, credential.email, credential.givenName))
                // On success the token store's isSignedIn flips true, which the
                // app root observes to leave the sign-in screen.
                _state.value = SignInUiState.Idle
            } catch (e: GetCredentialCancellationException) {
                _state.value = SignInUiState.Idle // user dismissed the sheet; not an error
            } catch (e: GetCredentialException) {
                // Its own arm because the generic one below is wrong for it: nothing here is an
                // ApiException or a SerializationException, so `toUserMessage()` falls through to
                // "check your connection". CredentialManagerGoogleIdTokenProvider logs the cause.
                val message = when {
                    e.isNoGoogleAccount() -> R.string.sign_in_no_google_account
                    else -> R.string.sign_in_google_failed
                }
                _state.value = SignInUiState.Error(UserMessage(message))
            } catch (e: CancellationException) {
                // Rethrow so structured concurrency holds (mirrors AuthService/TodoViewModel).
                throw e
            } catch (e: Exception) {
                _state.value = SignInUiState.Error(e.toUserMessage())
            }
        }
    }
}

/**
 * True only when the device has no Google account to offer. A NoCredentialException also carries
 * provider failures (an OAuth client mismatch is "[28444] Developer console is not set up
 * correctly."), and telling someone with an account to add one sends them the wrong way. So it
 * matches the two known no-account messages and nothing else: the framework's own (Android 14+,
 * seen on an API 37 emulator with no account) and One Tap's status 16 below Android 14. A reworded
 * message degrades to "try again", never to the wrong advice.
 */
internal fun GetCredentialException.isNoGoogleAccount(): Boolean {
    if (this !is NoCredentialException) return false
    val message = errorMessage?.toString() ?: return false
    return message == "No credentials available" || message.contains("16: Cannot find a matching credential")
}
