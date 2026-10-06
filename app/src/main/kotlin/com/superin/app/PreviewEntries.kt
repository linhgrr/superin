package com.superin.app

import androidx.compose.runtime.Composable
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.R as SdkR

// Stand-ins for a bundled plugin, drawn by the previews of Chat, My apps and Store alike (and by their tests),
// so owned by none of them: the module root (AGENTS.md).

/** Also the test fake: one app with two abilities, two prompts and one data-use line. */
internal object PreviewEntry : AppEntry {
    override val appId = "todo"
    override val titleRes = R.string.app_name
    override val iconRes = SdkR.drawable.superin_ic_extension
    override val descriptionRes = R.string.chat_apps_empty_body
    override val abilities = listOf(R.string.apps_title, R.string.apps_status_active)
    override val prompts =
        listOf(AppPrompt(R.string.apps_action_details, sendNow = true), AppPrompt(R.string.apps_action_browse_store))
    override val dataUse = listOf(R.string.apps_uninstall_body)

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
}

/**
 * A stand-in for a bundled plugin, for the previews in this module.
 *
 * Deliberately not the real `TodoAppEntry()` the screen tests construct: `:app/src/main`
 * reaches plugins only through `AppRegistry.load()`, and naming one here would be the
 * shell's first compile-time dependency on a specific plugin -- with `bundledAppIds` in
 * app/build.gradle.kts discovered from the filesystem, deleting that plugin would then
 * stop the shell compiling. The screens read exactly three things off an entry (its
 * `iconRes`, its `descriptionRes`, and the presence of its map key -- never its own
 * `appId`), so any real resource ids satisfy all three. Not reachable at runtime either:
 * discovery is by `META-INF/services`, which only a plugin module writes.
 */
internal object PreviewAppEntry : AppEntry {
    override val appId = "preview"
    override val titleRes = R.string.store_title
    override val iconRes = com.superin.platform.sdk.R.drawable.superin_ic_extension
    override val descriptionRes = R.string.chat_apps_empty_body

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) = Unit
}
