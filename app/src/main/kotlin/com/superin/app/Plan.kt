package com.superin.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.superin.app.billing.PREMIUM_PRODUCT_ID
import com.superin.platform.sdk.generated.EntitlementOut
import java.text.NumberFormat
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.FormatStyle

// The plan's words, read by Profile, Chat and the paywall alike.

/**
 * "Active until <date, time>" for [premiumUntil], or null when there is no date to show -- none
 * sent, or one that does not parse: the plan still renders, and a bad stamp must not crash
 * the screen. MEDIUM date and SHORT time in the app's locale (LocalConfiguration, so an
 * in-app language switch recomposes it) and the device's zone. The time is what tells a
 * subscription ending later today from one with a day left.
 */
@Composable
internal fun activeUntilText(premiumUntil: String?): String? {
    val date = premiumUntil?.let {
        try {
            OffsetDateTime.parse(it)
        } catch (_: DateTimeParseException) {
            null
        }
    }?.atZoneSameInstant(ZoneId.systemDefault()) ?: return null
    val locale = LocalConfiguration.current.locales[0]
    val format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale)
    val text = date.format(format)
    return stringResource(R.string.billing_active_until, text)
}

/** [count] grouped the app locale's way: "2,000", and "2.000" in Vietnamese. */
@Composable
internal fun countText(count: Int): String =
    NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0]).format(count)

/**
 * When this plan's message allowance resets, epoch millis -- or null for a stamp that does
 * not parse, so a screen drops only the line that needed it, as [activeUntilText] does.
 */
internal fun EntitlementOut.messagesResetMillis(): Long? = try {
    OffsetDateTime.parse(messagesResetAt).toInstant().toEpochMilli()
} catch (_: DateTimeParseException) {
    null
}

/**
 * Play's own subscription center, opened on this app's subscription: where a subscriber
 * cancels, changes payment method or resubscribes. The URL shape is the one Play documents
 * for "Manage subscription" links.
 */
const val MANAGE_SUBSCRIPTION_URL =
    "https://play.google.com/store/account/subscriptions?sku=$PREMIUM_PRODUCT_ID&package=${BuildConfig.APPLICATION_ID}"
