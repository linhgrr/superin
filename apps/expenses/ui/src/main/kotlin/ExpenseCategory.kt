package com.superin.apps.expenses

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

/** The server's category codes (apps/expenses/service/models.py `Category`), in its order, with how they read. */
internal enum class ExpenseCategory(
    val wire: String,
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
        // A newer server's code an older client does not know still renders, as Other.
        fun of(wire: String): ExpenseCategory = entries.firstOrNull { it.wire == wire } ?: Other
    }
}
