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
import com.superin.app.routeForApp
import com.superin.platform.sdk.resolve

/**
 * @param bundledDescriptions app id -> that plugin's `descriptionRes`, for the plugins
 *   this build ships. An installed app absent from the map has no nav destination
 *   registered, so its row must not be tappable — see [routeForApp].
 */
@Composable
fun AppsScreen(vm: StoreViewModel, bundledDescriptions: Map<String, Int>, onOpenApp: (appId: String) -> Unit) {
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
                        // Ask routeForApp rather than testing the map directly: the
                        // bundled precondition stays named in exactly one place, and a
                        // row is tappable only when a destination really is registered.
                        val route = routeForApp(app.id, bundledDescriptions.keys)
                        val descriptionRes = bundledDescriptions[app.id]
                        ListItem(
                            headlineContent = { Text(app.name) },
                            supportingContent = {
                                Text(stringResource(descriptionRes ?: R.string.store_needs_update))
                            },
                            leadingContent = { Text(app.icon) },
                            modifier = (
                                if (route == null) {
                                    Modifier
                                } else {
                                    Modifier.clickable { onOpenApp(app.id) }
                                }
                                ).padding(vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
