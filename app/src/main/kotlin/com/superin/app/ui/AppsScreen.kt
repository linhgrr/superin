package com.superin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.app.StoreUiState
import com.superin.app.StoreViewModel
import com.superin.app.installedApps
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.resolve
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(
    vm: StoreViewModel,
    bundled: Map<String, Int>,
    onOpenApp: (appId: String) -> Unit,
    onBrowseStore: () -> Unit,
) {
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
        is StoreUiState.Data -> AppsData(state, vm, bundled, onOpenApp, onBrowseStore)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppsData(
    state: StoreUiState.Data,
    vm: StoreViewModel,
    bundled: Map<String, Int>,
    onOpenApp: (appId: String) -> Unit,
    onBrowseStore: () -> Unit,
) {
    val installed = installedApps(state).orEmpty()

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(stringResource(R.string.apps_title)) })

        if (installed.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(Spacing.screenMargin),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_extension),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.apps_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(top = Spacing.base),
                )
                Button(onClick = onBrowseStore, modifier = Modifier.padding(top = Spacing.base)) {
                    Text(stringResource(R.string.apps_action_browse_store))
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin, vertical = Spacing.base),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.apps_section_active), style = MaterialTheme.typography.titleSmall)
                Text(
                    installed.size.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryFixed,
                    modifier = Modifier
                        .padding(start = Spacing.sm)
                        .background(MaterialTheme.colorScheme.primaryFixed, PillShape)
                        .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                )
            }

            LazyColumn(
                contentPadding = PaddingValues(Spacing.screenMargin),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                items(installed, key = { it.id }) { app ->
                    InstalledAppCard(
                        app = app,
                        icon = appIconOf(app.id, bundled, app.icon),
                        busy = app.id in state.pending,
                        onOpenApp = onOpenApp,
                        onUninstall = { vm.uninstall(app.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun InstalledAppCard(
    app: StoreAppOut,
    icon: AppIcon,
    busy: Boolean,
    onOpenApp: (appId: String) -> Unit,
    onUninstall: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }

    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(Spacing.base)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(
                        48.dp,
                    ).background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.large),
                    contentAlignment = Alignment.Center,
                ) {
                    AppGlyph(
                        icon,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        style = MaterialTheme.typography.headlineSmall,
                    )
                }

                Text(
                    app.name,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).padding(horizontal = Spacing.base),
                )

                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(
                            painterResource(com.superin.platform.sdk.R.drawable.superin_ic_more_vert),
                            contentDescription = stringResource(R.string.cd_app_options, app.name),
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = {
                                Text(stringResource(R.string.action_uninstall), color = MaterialTheme.colorScheme.error)
                            },
                            leadingIcon = {
                                Icon(
                                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_delete),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                menuOpen = false
                                onUninstall()
                            },
                        )
                    }
                }
            }

            FilledTonalButton(
                onClick = { onOpenApp(app.id) },
                enabled = !busy,
                shape = PillShape,
                // padding BEFORE height: the other order applies the gap inside the
                // fixed height and leaves a 32dp button with a clipped label.
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.base).height(48.dp),
            ) {
                Icon(
                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_open_in_new),
                    contentDescription = null,
                )
                Text(stringResource(R.string.apps_action_open), Modifier.padding(start = Spacing.sm))
            }
        }
    }
}
