package com.superin.app.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AppTile
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf

/** The tile for [appId] from the catalogue and the bundled plugins. */
@Composable
internal fun AppTile(appId: String, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>, size: Dp) = AppTile(
    appIconOf(appId, bundled, apps.firstOrNull { it.id == appId }?.icon),
    accentOf(appId, bundled),
    size,
)
