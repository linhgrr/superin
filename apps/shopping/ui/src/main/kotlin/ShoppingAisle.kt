package com.superin.apps.shopping

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.superin.apps.shopping.generated.ShoppingItemOut

/** The server's aisles (apps/shopping/service/models.py `Aisle`), in its shelf order, with how they read. */
internal enum class ShoppingAisle(
    val wire: String,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
) {
    Produce("produce", R.string.shopping_aisle_produce, R.drawable.shopping_ic_produce),
    DairyEggs("dairy_eggs", R.string.shopping_aisle_dairy_eggs, R.drawable.shopping_ic_dairy_eggs),
    MeatFish("meat_fish", R.string.shopping_aisle_meat_fish, R.drawable.shopping_ic_meat_fish),
    Bakery("bakery", R.string.shopping_aisle_bakery, R.drawable.shopping_ic_bakery),
    Pantry("pantry", R.string.shopping_aisle_pantry, R.drawable.shopping_ic_pantry),
    Frozen("frozen", R.string.shopping_aisle_frozen, R.drawable.shopping_ic_frozen),
    Drinks("drinks", R.string.shopping_aisle_drinks, R.drawable.shopping_ic_drinks),
    Household("household", R.string.shopping_aisle_household, R.drawable.shopping_ic_household),
    PersonalCare("personal_care", R.string.shopping_aisle_personal_care, R.drawable.shopping_ic_personal_care),
    Other("other", R.string.shopping_aisle_other, R.drawable.shopping_ic_other),
    ;

    companion object {
        // A wire value the enum knows but this table does not (an entry added to the generated enum first)
        // renders as Other.
        fun of(wire: String): ShoppingAisle = entries.firstOrNull { it.wire == wire } ?: Other
    }
}

/** [items] under their aisles, in shelf order, each aisle's rows in list order; empty aisles are absent. */
internal fun byAisle(items: List<ShoppingItemOut>): List<Pair<ShoppingAisle, List<ShoppingItemOut>>> =
    items.groupBy { ShoppingAisle.of(it.aisle.value) }.toSortedMap().toList()
