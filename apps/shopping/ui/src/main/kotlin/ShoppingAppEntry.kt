package com.superin.apps.shopping

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext

class ShoppingAppEntry : AppEntry {
    override val appId = "shopping"

    override val titleRes = R.string.shopping_title

    override val iconRes = R.drawable.shopping_ic_app

    override val descriptionRes = R.string.shopping_store_description

    override val accent = AppAccent.Primary

    override val abilities = listOf(
        R.string.shopping_ability_list,
        R.string.shopping_ability_more,
    )

    override val prompts = listOf(
        AppPrompt(R.string.shopping_prompt_list, sendNow = true),
        AppPrompt(R.string.shopping_prompt_more),
    )

    override val dataUse = listOf(R.string.shopping_data_items)

    // One label per tool in service/tools.py; AppEntryConformanceTest checks the pair.
    override fun toolLabel(tool: String): Int? = when (tool) {
        "shopping.list" -> R.string.shopping_tool_list
        else -> null
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `params` are this plugin's own keys, carried uninterpreted from whatever
        // ChatCard the user tapped. Unused until this plugin emits a card that points
        // at something; read them in a LaunchedEffect(params), never on every
        // recomposition.
        // The Route, not the Screen: the Screen is a pure function of state (see
        // ShoppingScreen.kt), so it is the Route that owns the ViewModel. `viewModel { }`
        // scopes it to this plugin's NavBackStackEntry, which is right for a plugin --
        // the shell's own ViewModels are Activity-scoped for a navigation reason of
        // their own, see MainActivity.openTab.
        ShoppingRoute(viewModel { ShoppingViewModel(ShoppingApi(platform.http)) })
    }
}
