package com.superin.app.store

import com.superin.platform.sdk.generated.StoreAppOut

internal enum class StoreAction { Install, Open, Upgrade }

/**
 * The one rule the Store card, the detail sheet and the chat suggestion card share for
 * what an app's primary button does. `null` = nothing to offer: this build does not
 * bundle the app, so it needs an update first.
 */
internal fun storeAction(app: StoreAppOut, bundled: Boolean): StoreAction? = when {
    !bundled -> null
    app.installed && app.entitled == true -> StoreAction.Open
    app.installed -> StoreAction.Upgrade
    else -> StoreAction.Install
}
