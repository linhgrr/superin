package com.superin.apps.expenses

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.superin.apps.expenses.generated.CategoryOut

/** The category every expense of a deleted one moves to (apps/expenses/service/categories.py `OTHER`). */
internal const val OTHER_KEY = "other"

/** The seven seeded categories (categories.py `DEFAULTS`): how one reads until the user renames it or gives it an emoji. */
internal enum class DefaultCategory(
    val key: String,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
) {
    Food("food", R.string.expenses_category_food, R.drawable.expenses_ic_food),
    Transport("transport", R.string.expenses_category_transport, R.drawable.expenses_ic_transport),
    Shopping("shopping", R.string.expenses_category_shopping, R.drawable.expenses_ic_shopping),
    Bills("bills", R.string.expenses_category_bills, R.drawable.expenses_ic_bills),
    Entertainment("entertainment", R.string.expenses_category_entertainment, R.drawable.expenses_ic_entertainment),
    Health("health", R.string.expenses_category_health, R.drawable.expenses_ic_health),
    Other("other", R.string.expenses_category_other, R.drawable.expenses_ic_other),
    ;

    companion object {
        fun of(key: String): DefaultCategory? = entries.firstOrNull { it.key == key }
    }
}

/** One category as the screen draws it: a label, and an emoji or else a glyph. */
internal data class CategoryLook(
    val label: String,
    val emoji: String?,
    @DrawableRes val icon: Int,
)

/** A default's own label; any other key reads as Other's. */
@Composable
internal fun defaultLabel(key: String): String =
    stringResource((DefaultCategory.of(key) ?: DefaultCategory.Other).label)

/**
 * [key] as the user named it, or as the default reads. A key missing from [categories] (deleted
 * while this month was loaded) reads as Other, where its expenses now are. A custom category with
 * no emoji takes Other's glyph.
 */
@Composable
internal fun lookOf(key: String, categories: List<CategoryOut>): CategoryLook {
    val row = categories.firstOrNull { it.key == key } ?: categories.firstOrNull { it.key == OTHER_KEY }
    val shownKey = row?.key ?: key
    val default = DefaultCategory.of(shownKey) ?: DefaultCategory.Other
    return CategoryLook(row?.name ?: defaultLabel(shownKey), row?.emoji, default.icon)
}

/** Decorative: every caller also shows [CategoryLook.label]. */
@Composable
internal fun CategoryGlyph(look: CategoryLook, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    if (look.emoji != null) {
        Text(look.emoji, modifier, style = MaterialTheme.typography.titleMedium)
    } else {
        Icon(painterResource(look.icon), contentDescription = null, modifier, tint = tint)
    }
}
