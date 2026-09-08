package com.superin.app.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.app.auth.AuthViewModel
import com.superin.app.auth.SignInUiState
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.resolve
import com.superin.platform.sdk.ui.theme.SuperinTheme

/**
 * The sign-in screen's integration half.
 *
 * No navigation of its own, deliberately: a successful sign-in flips the token store's
 * `isSignedIn`, which the app root observes to swap this screen for the shell (see
 * [AuthViewModel.signIn]). So there is no navigation callback for this Route to own, and
 * nothing here to collect but the state.
 *
 * @param viewModel received, never created -- `MainActivity` builds it because only the
 *   Activity has the `applicationContext` and client id its credential provider needs.
 */
@Composable
fun SignInRoute(viewModel: AuthViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SignInScreen(state = state, onSignIn = viewModel::signIn)
}

@Composable
fun SignInScreen(state: SignInUiState, onSignIn: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.sign_in_title),
            style = MaterialTheme.typography.headlineSmall,
        )
        Button(
            onClick = onSignIn,
            enabled = state !is SignInUiState.Loading,
            modifier = Modifier.padding(top = 16.dp),
        ) {
            Text(stringResource(R.string.sign_in_google_button))
        }
        if (state is SignInUiState.Loading) {
            CircularProgressIndicator(Modifier.padding(top = 16.dp))
        }
        // `is`, then a member read on the same smart-cast binding -- the `state as
        // SignInUiState.Error` this replaces was only needed while `state` was a
        // delegated property the compiler could not smart-cast.
        if (state is SignInUiState.Error) {
            Text(
                stringResource(R.string.sign_in_error, state.message.resolve()),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}

@Preview(name = "Sign in, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun SignInScreenPreviewLight() = SignInScreenPreview(darkTheme = false)

@Preview(name = "Sign in, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun SignInScreenPreviewDark() = SignInScreenPreview(darkTheme = true)

/** The button disables itself, so a second tap cannot open a second credential sheet. */
@Preview(name = "Sign in, in flight", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun SignInScreenPreviewLoading() = SignInScreenPreview(darkTheme = false, state = SignInUiState.Loading)

@Preview(name = "Sign in, no Google account", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun SignInScreenPreviewError() = SignInScreenPreview(
    darkTheme = false,
    state = SignInUiState.Error(UserMessage(R.string.sign_in_no_google_account)),
)

@Composable
private fun SignInScreenPreview(darkTheme: Boolean, state: SignInUiState = SignInUiState.Idle) {
    SuperinTheme(darkTheme = darkTheme) {
        SignInScreen(state = state, onSignIn = {})
    }
}
