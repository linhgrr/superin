package com.superin.apps.reminders

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppNotification
import com.superin.platform.sdk.PlatformContext

class RemindersAppEntry : AppEntry {
    override val appId = "reminders"

    override val titleRes = R.string.reminders_title

    override val iconRes = R.drawable.reminders_ic_app

    override val descriptionRes = R.string.reminders_store_description

    override fun notification(data: Map<String, String>): AppNotification? {
        if (data["type"] != "reminder") return null
        // The user's own words, carried as data: the backend wrote no sentence here.
        val text = data["text"] ?: return null
        return AppNotification(
            titleRes = R.string.reminders_push_title,
            bodyRes = R.string.reminders_push_body,
            bodyArgs = listOf(text),
        )
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `params` are this plugin's own keys, carried uninterpreted from whatever
        // ChatCard the user tapped. Unused until this plugin emits a card that points
        // at something; read them in a LaunchedEffect(params), never on every
        // recomposition.
        // The Route, not the Screen: the Screen is a pure function of state (see
        // RemindersScreen.kt), so it is the Route that owns the ViewModel. `viewModel { }`
        // scopes it to this plugin's NavBackStackEntry, which is right for a plugin --
        // the shell's own ViewModels are Activity-scoped for a navigation reason of
        // their own, see MainActivity.openTab.
        RemindersRoute(viewModel { RemindersViewModel(RemindersApi(platform.http)) })
    }
}
