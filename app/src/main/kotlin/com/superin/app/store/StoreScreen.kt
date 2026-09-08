package com.superin.app.store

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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import com.superin.app.AppGlyph
import com.superin.app.AppIcon
import com.superin.app.R
import com.superin.app.appIconOf
import com.superin.app.store.StoreContent
import com.superin.app.store.StoreViewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.isRefreshing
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
    val state = vm.state.collectAsStateWithLifecycle().value
    ScreenContent(
        state,
        onRetry = vm::refresh,
        modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.screenMargin),
    ) { content, error ->
        StoreData(
            content = content,
            error = error,
            // The slot hands down `value` and `error` only, so the flag is read from the
            // state here. Widening the slot to pass the whole ScreenState would give every
            // screen back the branch matching that ScreenContent exists to remove.
            refreshing = state.isRefreshing,
            vm = vm,
            bundled = bundled,
            onOpenApp = onOpenApp,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StoreData(
    content: StoreContent,
    error: UserMessage?,
    refreshing: Boolean,
    vm: StoreViewModel,
    bundled: Map<String, AppEntry>,
    onOpenApp: (appId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Saveable: a rotation must not silently drop the user back to "All".
    var showInstalledOnly by rememberSaveable { mutableStateOf(false) }

    Column(modifier) {
        TopAppBar(title = { Text(stringResource(R.string.store_title)) })

        // Inline and above the list, not instead of it: a failed install must not
        // blank a catalog the user is still reading. ChatScreen surfaces its errors
        // the same way, over a transcript that likewise survives.
        error?.let {
            SuperinInlineError(
                it,
                onRetry = vm::refresh,
                modifier = Modifier.padding(horizontal = Spacing.screenMargin),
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

        val installedCount = content.apps.count { it.installed }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            FilterChip(
                selected = !showInstalledOnly,
                onClick = { showInstalledOnly = false },
                label = { Text(stringResource(R.string.store_filter_all, content.apps.size)) },
                modifier = Modifier.minimumInteractiveComponentSize(),
            )
            FilterChip(
                selected = showInstalledOnly,
                onClick = { showInstalledOnly = true },
                label = { Text(stringResource(R.string.store_filter_installed, installedCount)) },
                modifier = Modifier.minimumInteractiveComponentSize(),
            )
        }

        val visibleApps = if (showInstalledOnly) content.apps.filter { it.installed } else content.apps
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = vm::refresh,
            modifier = Modifier.weight(1f),
        ) {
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
                        busy = app.id in content.pending,
                        onOpenApp = onOpenApp,
                        onInstall = { vm.install(app.id) },
                    )
                }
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
