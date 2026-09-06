package com.superin.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.app.StoreUiState
import com.superin.app.StoreViewModel
import com.superin.platform.sdk.resolve

@Composable
fun StoreScreen(vm: StoreViewModel) {
    when (val state = vm.state.collectAsStateWithLifecycle().value) {
        is StoreUiState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
            CircularProgressIndicator()
        }
        is StoreUiState.Error -> Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.error_prefix, state.message.resolve()))
            Button(onClick = { vm.refresh() }) { Text(stringResource(R.string.action_retry)) }
        }
        is StoreUiState.Data -> Column {
            // Inline and above the list, not instead of it: a failed install must not
            // blank a catalog the user is still reading. ChatScreen surfaces its errors
            // the same way, over a transcript that likewise survives.
            val error = state.error
            if (error != null) {
                Text(
                    stringResource(R.string.error_prefix, error.resolve()),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            LazyColumn(contentPadding = PaddingValues(16.dp)) {
                items(state.apps, key = { it.id }) { app ->
                    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Row(
                            Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(app.icon, style = MaterialTheme.typography.headlineMedium)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(app.name, style = MaterialTheme.typography.titleMedium)
                                Text(app.description, style = MaterialTheme.typography.bodySmall)
                            }
                            val busy = app.id in state.pending
                            if (app.installed) {
                                OutlinedButton(onClick = { vm.uninstall(app.id) }, enabled = !busy) {
                                    Text(stringResource(R.string.action_uninstall))
                                }
                            } else {
                                Button(onClick = { vm.install(app.id) }, enabled = !busy) {
                                    Text(stringResource(R.string.action_install))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
