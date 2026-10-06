package com.superin.apps.shopping

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.DefaultChatCard
import com.superin.platform.sdk.ui.LocalChromeInsets

/** Shopping's hue (spec §1), one value for the AppEntry and its card so the two cannot drift apart. */
internal val SHOPPING_ACCENT = AppAccent.Pink

class ShoppingAppEntry : AppEntry {
    override val appId = "shopping"

    override val titleRes = R.string.shopping_title

    override val iconRes = R.drawable.shopping_ic_app

    override val descriptionRes = R.string.shopping_store_description

    override val accent = SHOPPING_ACCENT

    override val abilities = listOf(
        R.string.shopping_ability_add,
        R.string.shopping_ability_aisles,
        R.string.shopping_ability_check,
    )

    override val prompts = listOf(
        AppPrompt(R.string.shopping_prompt_add, sendNow = true),
        AppPrompt(R.string.shopping_prompt_more),
    )

    override val dataUse = listOf(R.string.shopping_data_items)

    // One label per tool in service/tools.py; AppEntryConformanceTest checks the pair.
    override fun toolLabel(tool: String): Int? = when (tool) {
        "shopping.add" -> R.string.shopping_tool_add
        "shopping.list" -> R.string.shopping_tool_list
        "shopping.check" -> R.string.shopping_tool_check
        "shopping.remove" -> R.string.shopping_tool_remove
        "shopping.clear_checked" -> R.string.shopping_tool_clear_checked
        else -> null
    }

    @Composable
    override fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
        val shopping = shoppingCardOf(card)
        if (shopping == null) {
            DefaultChatCard(AppIcon.Drawable(iconRes), accent, stringResource(titleRes), card, onOpen)
        } else {
            ShoppingChatCardRoute(shopping, platform, onOpen)
        }
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // No item focus (spec §4.4): the list is short, so whatever a card carried, this opens the list.
        // F4 interim, deleted by Task 9 when Shopping draws the plugin frame: keeps this pre-frame body
        // below the shell's Back and Ask circles and its bottom content above the floating bar.
        Box(Modifier.windowInsetsPadding(LocalChromeInsets.current)) {
            ShoppingRoute(viewModel { ShoppingViewModel(ShoppingApi(platform.http)) })
        }
    }
}
