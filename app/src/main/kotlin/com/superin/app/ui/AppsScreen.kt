package com.superin.app.ui

import androidx.compose.foundation.clickable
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
import com.superin.app.installedApps
import com.superin.platform.sdk.resolve

@Composable
fun AppsScreen(vm: StoreViewModel, onOpenApp: (appId: String) -> Unit) {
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
        is StoreUiState.Data -> {
            val installed = installedApps(state).orEmpty()
            if (installed.isEmpty()) {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text(stringResource(R.string.apps_empty))
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(16.dp)) {
                    items(installed, key = { it.id }) { app ->
                        ListItem(
                            headlineContent = { Text(app.name) },
                            leadingContent = { Text(app.icon) },
                            modifier = Modifier.clickable { onOpenApp(app.id) }.padding(vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
