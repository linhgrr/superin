package com.superin.app.ui

import androidx.annotation.StringRes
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.resolve
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing

/**
 * @param bundled app id -> that plugin's `AppEntry`, for the plugins this build actually
 *   ships. An id absent from the map is an app the server offers and this APK has no
 *   code for; it gets no description (there is no resource to read) and cannot be
 *   installed or opened, because installing would grant an entitlement for code the user
 *   does not have. Told to update rather than hidden: a user who heard about a feature
 *   should learn why it is missing instead of finding nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoreScreen(vm: StoreViewModel, bundled: Map<String, AppEntry>, onOpenApp: (appId: String) -> Unit) {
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
        is StoreUiState.Data -> StoreData(state, vm, bundled, onOpenApp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StoreData(
    state: StoreUiState.Data,
    vm: StoreViewModel,
    bundled: Map<String, AppEntry>,
    onOpenApp: (appId: String) -> Unit,
) {
    // Saveable: a rotation must not silently drop the user back to "All".
    var showInstalledOnly by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(stringResource(R.string.store_title)) })

        // Inline and above the list, not instead of it: a failed install must not
        // blank a catalog the user is still reading. ChatScreen surfaces its errors
        // the same way, over a transcript that likewise survives.
        val error = state.error
        if (error != null) {
            Text(
                stringResource(R.string.error_prefix, error.resolve()),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm),
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin, vertical = Spacing.base),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(com.superin.platform.sdk.R.drawable.superin_ic_extension),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.padding(start = Spacing.base)) {
                Text(
                    stringResource(R.string.store_intro_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    stringResource(R.string.store_intro_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        val installedCount = state.apps.count { it.installed }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            FilterChip(
                selected = !showInstalledOnly,
                onClick = { showInstalledOnly = false },
                label = { Text(stringResource(R.string.store_filter_all, state.apps.size)) },
                modifier = Modifier.minimumInteractiveComponentSize(),
            )
            FilterChip(
                selected = showInstalledOnly,
                onClick = { showInstalledOnly = true },
                label = { Text(stringResource(R.string.store_filter_installed, installedCount)) },
                modifier = Modifier.minimumInteractiveComponentSize(),
            )
        }

        val visibleApps = if (showInstalledOnly) state.apps.filter { it.installed } else state.apps
        LazyColumn(
            contentPadding = PaddingValues(Spacing.screenMargin),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            items(visibleApps, key = { it.id }) { app ->
                StoreAppCard(
                    app = app,
                    icon = appIconOf(app.id, bundled, app.icon),
                    // Absent from the map == this build has no code for the app.
                    descriptionRes = bundled[app.id]?.descriptionRes,
                    busy = app.id in state.pending,
                    onOpenApp = onOpenApp,
                    onInstall = { vm.install(app.id) },
                )
            }
        }
    }
}

/**
 * @param descriptionRes the plugin's own one-line description, or null when this build
 *   does not bundle the app. Null also drops the row's action entirely: there is nothing
 *   to open, and installing would grant an entitlement for code the user does not have.
 *   Dropped rather than disabled -- a disabled Install reads as "try later", and the
 *   supporting line already says what to do instead.
 */
@Composable
private fun StoreAppCard(
    app: StoreAppOut,
    icon: AppIcon,
    @StringRes descriptionRes: Int?,
    busy: Boolean,
    onOpenApp: (appId: String) -> Unit,
    onInstall: () -> Unit,
) {
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            Modifier.padding(Spacing.base),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(52.dp).background(MaterialTheme.colorScheme.primaryFixed, MaterialTheme.shapes.large),
                contentAlignment = Alignment.Center,
            ) {
                AppGlyph(
                    icon,
                    tint = MaterialTheme.colorScheme.onPrimaryFixed,
                    style = MaterialTheme.typography.headlineSmall,
                )
            }

            Column(Modifier.weight(1f).padding(horizontal = Spacing.base)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(app.name, style = MaterialTheme.typography.titleMedium)
                    if (app.premium) {
                        Text(
                            stringResource(R.string.store_badge_premium),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryFixed,
                            modifier = Modifier
                                .padding(start = Spacing.sm)
                                .background(MaterialTheme.colorScheme.tertiaryFixed, PillShape)
                                .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                        )
                    }
                }
                Text(
                    stringResource(descriptionRes ?: R.string.store_needs_update),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            when {
                // Nothing to install into, and nothing to open.
                descriptionRes == null -> Unit
                app.installed ->
                    FilledTonalButton(
                        onClick = { onOpenApp(app.id) },
                        enabled = !busy,
                        shape = PillShape,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Icon(
                            painterResource(com.superin.platform.sdk.R.drawable.superin_ic_open_in_new),
                            contentDescription = null,
                        )
                        Text(stringResource(R.string.action_open), Modifier.padding(start = Spacing.sm))
                    }
                else ->
                    Button(
                        onClick = onInstall,
                        enabled = !busy,
                        shape = PillShape,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Icon(
                            painterResource(com.superin.platform.sdk.R.drawable.superin_ic_add_task),
                            contentDescription = null,
                        )
                        Text(stringResource(R.string.action_install), Modifier.padding(start = Spacing.sm))
                    }
            }
        }
    }
}
