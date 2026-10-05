package com.superin.apps.shopping

import androidx.compose.runtime.Composable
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
        // Task 5 replaces this with ShoppingRoute.
    }
}
