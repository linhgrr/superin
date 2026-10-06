package com.superin.app.store

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.superin.app.StoreAction
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.StoreAppOut

/**
 * The detail sheet and its wiring, shared by the Store and My apps tabs so the two cannot
 * drift: what Open, Install, a prompt, the notification switch and Uninstall do is decided
 * here, once.
 *
 * @param detailsFor the app whose sheet is open, or null for none. Held by the Route, which
 *   saves it across rotation.
 * @param popping the app just installed, whose hero tile pops while its sheet is open.
 * @param reloadFailed [error] is a failed reload, which the sheet never shows and a close must not clear.
 * @param onPrompt the prompt leaves for Chat; the sheet slides away behind it.
 * @param onSheetShown the app whose sheet is on screen, or null when none is. The sheet is its own
 *   window, so the Shell's snackbar would draw under its scrim; the Shell skips the install banner
 *   for that app instead, as the sheet's own *Try saying* chips already do its job.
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
    onSheetShown: (appId: String?) -> Unit,
    error: UserMessage?,
    reloadFailed: Boolean,
    onErrorShown: () -> Unit,
    onDismiss: () -> Unit,
) {
    // The OS notification switch is the user's to flip in Settings, so it is re-read on every
    // resume -- same source the My apps pill reads, so the sheet toggle cannot disagree with it.
    val context = LocalContext.current
    val osNotifications = remember(context) { NotificationManagerCompat.from(context) }
    var osAllowed by remember { mutableStateOf(osNotifications.areNotificationsEnabled()) }
    LifecycleResumeEffect(osNotifications) {
        osAllowed = osNotifications.areNotificationsEnabled()
        onPauseOrDispose {}
    }
    // Gone from the catalogue (or the build) while open leaves nothing to describe: no sheet.
    val app = apps.firstOrNull { it.id == detailsFor }
    val entry = detailsFor?.let(bundled::get)
    val shown = shownDetail(detailsFor, apps, bundled)
    DisposableEffect(shown) {
        onSheetShown(shown)
        onDispose { onSheetShown(null) }
    }
    if (app == null || entry == null) return
    AppDetailSheet(
        app = app,
        entry = entry,
        busy = app.id in pending,
        error = error,
        notificationsEnabled = prefs[app.id],
        osNotificationsAllowed = osAllowed,
        onAction = { action -> if (action == StoreAction.Open) onOpenApp(app.id) else onInstall(app.id) },
        onPrompt = onPrompt,
        onToggleNotifications = { onToggleNotifications(app.id, it) },
        popKey = popping.takeIf { it == app.id },
        onPopped = onPopped,
        onUninstall = { onUninstall(app.id) },
        // Closing the sheet clears the failure it showed inline, so it does not pop up as a snackbar
        // afterwards. A failed reload was never shown there, so it survives the close and gets the
        // screen's snackbar with Retry. The pending guard only covers a swipe-dismiss of a sheet whose
        // app is mid-request: Uninstall's slide-away captures this lambda before pending updates.
        onDismiss = {
            if (app.id !in pending && !reloadFailed) onErrorShown()
            onDismiss()
        },
    )
}

/** The app whose sheet is on screen, or null: gone from the catalogue or the build leaves no sheet. */
internal fun shownDetail(detailsFor: String?, apps: List<StoreAppOut>, bundled: Map<String, AppEntry>): String? =
    detailsFor.takeIf { id -> apps.any { it.id == id } && id in bundled }
