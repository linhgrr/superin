package com.superin.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import com.superin.app.chat.StepLabel
import com.superin.app.chat.nameOf
import com.superin.app.chat.stepLabel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AppTile
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf

// Drawn by Chat, My apps and Activity alike, so owned by none of them: the module root
// (AGENTS.md -- a feature folder never imports another's).

/** The tile for [appId] from the catalogue and the bundled plugins. */
@Composable
internal fun AppTile(appId: String, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>, size: Dp) = AppTile(
    appIconOf(appId, bundled, apps.firstOrNull { it.id == appId }?.icon),
    accentOf(appId, bundled),
    size,
)

/** A finished step's words (spec §2.3), shared by Chat's trace and the Activity rows: the plugin's label, else "Used <app>". */
@Composable
internal fun doneStepText(tool: String, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): String =
    when (val label = stepLabel(tool, bundled, bundled.keys + apps.map { it.id })) {
        is StepLabel.Known -> stringResource(label.res)
        is StepLabel.UsedApp -> stringResource(R.string.chat_apps_used, nameOf(label.appId, bundled, apps))
        is StepLabel.Raw -> stringResource(R.string.chat_apps_used, label.tool)
    }
