package com.superin.app.store

import androidx.compose.runtime.Composable
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut

/**
 * The detail sheet and its wiring, shared by the Store and My apps tabs so the two cannot
 * drift: what Open, Install, a prompt, the notification switch and Uninstall do is decided
 * here, once.
 *
 * @param detailsFor the app whose sheet is open, or null for none. Held by the Route, which
 *   saves it across rotation.
 * @param popping the app just installed, whose hero tile pops while its sheet is open.
 * @param onPrompt called after the sheet has been dismissed -- the prompt leaves for Chat.
 */
@Composable
internal fun AppDetailSheetHost(
    detailsFor: String?,
    apps: List<StoreAppOut>,
    pending: Set<String>,
    bundled: Map<String, AppEntry>,
    prefs: Map<String, Boolean>,
    onOpenApp: (appId: String) -> Unit,
    onInstall: (appId: String) -> Unit,
    onUninstall: (appId: String) -> Unit,
    onToggleNotifications: (appId: String, enabled: Boolean) -> Unit,
    onPrompt: (text: String, sendNow: Boolean) -> Unit,
    popping: String?,
    onPopped: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Gone from the catalogue (or the build) while open leaves nothing to describe: no sheet.
    val app = apps.firstOrNull { it.id == detailsFor }
    val entry = detailsFor?.let(bundled::get)
    if (app == null || entry == null) return
    AppDetailSheet(
        app = app,
        entry = entry,
        busy = app.id in pending,
        notificationsEnabled = prefs[app.id],
        onAction = { action -> if (action == StoreAction.Open) onOpenApp(app.id) else onInstall(app.id) },
        onPrompt = { text, sendNow ->
            onDismiss()
            onPrompt(text, sendNow)
        },
        onToggleNotifications = { onToggleNotifications(app.id, it) },
        popKey = popping.takeIf { it == app.id },
        onPopped = onPopped,
        onUninstall = {
            onUninstall(app.id)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}
