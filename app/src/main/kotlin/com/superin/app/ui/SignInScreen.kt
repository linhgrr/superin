package com.superin.app.ui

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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.AuthViewModel
import com.superin.app.R
import com.superin.app.SignInState
import com.superin.platform.sdk.resolve

@Composable
fun SignInScreen(viewModel: AuthViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()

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
            onClick = { viewModel.signIn() },
            enabled = state !is SignInState.Loading,
            modifier = Modifier.padding(top = 16.dp),
        ) {
            Text(stringResource(R.string.sign_in_google_button))
        }
        if (state is SignInState.Loading) {
            CircularProgressIndicator(Modifier.padding(top = 16.dp))
        }
        if (state is SignInState.Error) {
            Text(
                stringResource(R.string.sign_in_error, (state as SignInState.Error).message.resolve()),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}
