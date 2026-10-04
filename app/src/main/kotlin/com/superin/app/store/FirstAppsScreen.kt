package com.superin.app.store

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.CenteredColumn
import com.superin.app.R
import com.superin.app.SignedOutMaxWidth
import com.superin.app.chat.PREVIEW_BUNDLED
import com.superin.app.push.rememberNotificationPermissionAsk
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AppTile
import com.superin.platform.sdk.ui.MascotArt
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.appNameOf
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

private val STARTER_APPS = setOf("todo", "reminders")

/** The free bundled apps among the starter pair, which the offer opens with already ticked. */
fun firstAppsDefaults(apps: List<StoreAppOut>, bundled: Set<String>): Set<String> =
    apps.filter { it.id in bundled && it.id in STARTER_APPS && selectable(it) }.map { it.id }.toSet()

/** A premium app the user is not entitled to can be seen but not picked. */
fun selectable(app: StoreAppOut): Boolean = !app.premium || app.entitled == true

/** A sign-in seen in this process: signed out a moment ago, signed in now. */
fun isFreshSignIn(previous: Boolean?, now: Boolean): Boolean = previous == false && now

@Composable
fun FirstAppsGate(vm: StoreViewModel, bundled: Map<String, AppEntry>, onDone: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refreshIfUnloaded() }
    val content = (state as? ScreenState.Data)?.value
    val offer = content?.apps?.filter { it.id in bundled }.orEmpty()
    // Declared before the early return so the slot order never depends on the load state; null until
    // the user toggles, so the defaults follow the first offer that arrives.
    var picked by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val selected = picked ?: firstAppsDefaults(offer, bundled.keys).toList()
    // The dialog is asked here, before the hand-over: the Shell collects `installed` only once it is composed,
    // so installs landing as it mounts would never ask. Once started, install flips `installed()` at once and
    // must not tear the gate down under the dialog.
    var started by rememberSaveable { mutableStateOf(false) }
    val askNotifications = rememberNotificationPermissionAsk(onAnswered = onDone)
    // Only an account with nothing installed is offered a first pick (spec §6); anything else -- a
    // returning account, a failed catalogue, a build bundling nothing the server lists -- goes on.
    val handOver =
        !started &&
            (state is ScreenState.Error || (content != null && (content.installed().isNotEmpty() || offer.isEmpty())))
    LaunchedEffect(handOver) { if (handOver) onDone() }
    if (content == null || handOver) {
        CenteredColumn(SignedOutMaxWidth) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
        return
    }
    FirstAppsScreen(
        apps = offer,
        bundled = bundled,
        selected = selected.toSet(),
        onToggle = { id -> picked = if (id in selected) selected - id else selected + id },
        onStart = {
            started = true
            selected.forEach(vm::install)
            val notifies = offer.any { it.id in selected && it.notifications == true }
            if (!(notifies && askNotifications())) onDone()
        },
        onSkip = onDone,
    )
}

@Composable
fun FirstAppsScreen(
    apps: List<StoreAppOut>,
    bundled: Map<String, AppEntry>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onStart: () -> Unit,
    onSkip: () -> Unit,
) {
    CenteredColumn(SignedOutMaxWidth) {
        Scaffold(
            contentWindowInsets = WindowInsets(0),
            bottomBar = {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm)
                        .navigationBarsPadding(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onSkip) { Text(stringResource(R.string.first_apps_skip)) }
                    Button(onClick = onStart, enabled = selected.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.first_apps_start))
                    }
                }
            },
        ) { padding ->
            LazyColumn(
                Modifier.padding(padding).statusBarsPadding(),
                contentPadding = PaddingValues(horizontal = Spacing.screenMargin),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = Spacing.base),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        MascotArt(MascotPose.Present, Modifier.size(96.dp))
                        Text(
                            stringResource(R.string.first_apps_title),
                            style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            stringResource(R.string.first_apps_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(apps, key = { it.id }) { app ->
                    FirstAppRow(app, bundled, app.id in selected, onToggle)
                }
            }
        }
    }
}

@Composable
private fun FirstAppRow(
    app: StoreAppOut,
    bundled: Map<String, AppEntry>,
    checked: Boolean,
    onToggle: (String) -> Unit,
) {
    val enabled = selectable(app)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle(app.id) }),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppTile(appIconOf(app.id, bundled, app.icon), accentOf(app.id, bundled), 48.dp)
        Column(Modifier.weight(1f)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(appNameOf(app.id, bundled, app.name), style = MaterialTheme.typography.titleMedium)
                if (app.premium) PremiumPill()
            }
            bundled[app.id]?.let {
                Text(
                    stringResource(it.descriptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

private val PREVIEW_OFFER = listOf(
    StoreAppOut(id = "todo", name = "Todo", icon = "", premium = false, installed = false),
    StoreAppOut(id = "reminders", name = "Reminders", icon = "", premium = false, installed = false),
    StoreAppOut(id = "notes", name = "Notes", icon = "", premium = true, installed = false),
)

@Composable
private fun FirstAppsPreview() = SuperinTheme {
    FirstAppsScreen(PREVIEW_OFFER, PREVIEW_BUNDLED, setOf("todo", "reminders"), {}, {}, {})
}

@Preview(name = "First apps light", showBackground = true)
@Composable
private fun FirstAppsLightPreview() = FirstAppsPreview()

@Preview(name = "First apps dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun FirstAppsDarkPreview() = FirstAppsPreview()
