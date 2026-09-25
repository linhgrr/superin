package com.superin.app.billing

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.ui.SuperinErrorRetry
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.SuperinLoading
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.FormatStyle

/**
 * The purchase screen's integration half: the ViewModel's state collected here and its
 * methods handed on as callbacks, so [BillingScreen] stays a pure function of that state
 * and can be previewed and tested without one -- same shape as `StoreRoute`.
 *
 * @param viewModel received, never created. Task 7 constructs it and wires
 *   `onEntitlementChanged`; no Route in this repo creates its own shell ViewModel.
 * @param onPurchased driven by the VM's one-shot `purchased` event, not by reading
 *   `uiState`: a StateFlow re-delivers its latest value on a config-change re-subscribe,
 *   which would navigate a second time off a purchase already handled.
 */
@Composable
fun BillingRoute(viewModel: BillingViewModel, onClose: () -> Unit, onPurchased: () -> Unit) {
    // LocalActivity, not `LocalContext.current as Activity`: the composition context is a
    // ContextThemeWrapper around the Activity, so the bare cast can throw; LocalActivity
    // walks the wrapper chain. Nullable only outside an Activity host, which the shell
    // never is -- the guard at the call site keeps the pure Screen from having to know it.
    val activity = LocalActivity.current
    val uriHandler = LocalUriHandler.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // Show the success "peak" before returning, rather than popping the instant a purchase
    // verifies (Peak-End: the emotional high was passing by invisibly). rememberSaveable so a
    // rotation on the success screen does not drop it -- the one-shot `purchased` event never
    // re-fires on the re-subscribe a config change causes, so a plain remember could not
    // restore it. The primary way out is the success CTA, which runs the original `onPurchased`.
    var purchased by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.purchased.collect { purchased = true } }
    // Opening the paywall after an earlier failure retries by itself; a no-op when Play's
    // last answer had something to sell.
    LaunchedEffect(Unit) { viewModel.refreshCatalog() }
    if (purchased) {
        BillingSuccess(onContinue = onPurchased)
    } else {
        BillingScreen(
            uiState = uiState,
            onSubscribe = { product -> activity?.let { viewModel.subscribe(it, product) } },
            onClose = onClose,
            onManageSubscription = { uriHandler.openUri(MANAGE_SUBSCRIPTION_URL) },
            onRetry = viewModel::refreshCatalog,
            onRestore = viewModel::restore,
        )
    }
}

/**
 * The purchase "peak": shown once a purchase verifies, before [onContinue] returns the user.
 *
 * No plan/price summary, deliberately: the VM's `purchased` event and [BillingUiState] carry
 * no record of *which* product was bought, and a "Premium · $4.99" line invented here would be
 * a claim the app cannot stand behind (data-honesty). The confirmation is the state, not a
 * receipt.
 *
 * @param reduceMotion when true, the check renders already at rest -- honouring the system's
 *   "Remove animations" accessibility setting ([ValueAnimator.areAnimatorsEnabled], the
 *   platform's own definition of animations-off). Overridable so previews and tests render the
 *   final frame rather than catching the animation mid-flight.
 */
@Composable
internal fun BillingSuccess(onContinue: () -> Unit, reduceMotion: Boolean = !ValueAnimator.areAnimatorsEnabled()) {
    // Back leaves the same way the CTA does, so the success screen never traps the user.
    BackHandler(onBack = onContinue)

    // The check scales + fades in on appear. With reduce-motion on, `visible` starts true so
    // animateFloatAsState's initial value is already 1f and nothing animates.
    var visible by remember { mutableStateOf(reduceMotion) }
    LaunchedEffect(Unit) { visible = true }
    val reveal by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 320),
        label = "billingSuccessReveal",
    )

    Column(
        Modifier.fillMaxSize().padding(Spacing.screenMargin),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PremiumCheck(Modifier.scale(reveal).alpha(reveal))
            Text(
                stringResource(R.string.billing_success_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Spacing.lg),
            )
            Text(
                stringResource(R.string.billing_success_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Spacing.sm),
            )
        }
        Button(
            onClick = onContinue,
            shape = PillShape,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            Text(stringResource(R.string.billing_success_cta))
        }
    }
}

/**
 * @param uiState everything the screen renders, in one value. [BillingUiState.loading]
 *   shows a spinner until Play answers, so a slow connect never reads as a failure. Then
 *   [BillingUiState.available] gates the catalogue: false withholds the whole list (and its
 *   Subscribe buttons) in favour of the unavailable message and [onRetry], because a store
 *   the app cannot reach must offer no dead button to press. An active
 *   [BillingUiState.entitlement] outranks all of these; null renders exactly like a free user.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BillingScreen(
    uiState: BillingUiState,
    onSubscribe: (BillingProduct) -> Unit,
    onClose: () -> Unit,
    onManageSubscription: () -> Unit,
    onRetry: () -> Unit,
    onRestore: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.billing_title)) },
            navigationIcon = {
                IconButton(onClick = onClose) {
                    Icon(
                        painterResource(com.superin.platform.sdk.R.drawable.superin_ic_arrow_back),
                        contentDescription = stringResource(com.superin.platform.sdk.R.string.superin_cd_back),
                    )
                }
            },
        )

        // Inline and above the content, not instead of it: a failed verify must not blank a
        // catalogue the user is still reading -- StoreScreen surfaces its errors the same way.
        uiState.error?.let {
            SuperinInlineError(it, modifier = Modifier.padding(horizontal = Spacing.screenMargin))
        }

        // AnimatedVisibility, so the progress bar fades rather than snapping as a purchase
        // starts and settles.
        AnimatedVisibility(visible = uiState.inFlight) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        // A subscriber gets their plan in place of the catalogue, never a second Subscribe.
        val premium = uiState.entitlement?.takeIf { it.premiumActive }
        when {
            premium != null -> BillingActive(premium.premiumUntil, onManageSubscription)
            uiState.loading -> SuperinLoading(Modifier.weight(1f))
            !uiState.available ->
                SuperinErrorRetry(UserMessage(R.string.billing_unavailable), onRetry, Modifier.weight(1f))
            else -> LazyColumn(
                contentPadding = PaddingValues(Spacing.screenMargin),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                // Above the plans, not in their place: the user may still want to see what
                // they ordered.
                if (uiState.pendingPurchase) {
                    item(key = "pending") { BillingPendingNotice() }
                }
                item { BillingBenefits() }
                items(uiState.products, key = { it.id }) { product ->
                    // A purchase already in flight disables every Subscribe: the stub turns
                    // one tap into one purchase, and a second tap mid-verify would stack a
                    // second unacknowledged purchase behind the first. A pending payment is
                    // an order already placed, so it disables them too.
                    BillingProductCard(
                        product,
                        enabled = !uiState.inFlight && !uiState.pendingPurchase,
                        onSubscribe = onSubscribe,
                    )
                }
                // Play's Subscriptions policy: renewal terms and how to cancel, on the offer
                // itself -- the cost and billing frequency are on each card.
                item {
                    Text(
                        stringResource(R.string.billing_renewal_terms),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // For a purchase this Google account already owns -- a reinstall, a new phone.
                item {
                    TextButton(
                        onClick = onRestore,
                        enabled = !uiState.inFlight,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text(stringResource(R.string.billing_restore))
                    }
                }
            }
        }
    }
}

/** A subscriber's plan, and the way to manage or cancel it that Play policy requires. */
@Composable
private fun BillingActive(premiumUntil: String?, onManage: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(Spacing.screenMargin),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PremiumCheck()
        Text(
            stringResource(R.string.billing_active_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Spacing.lg),
        )
        activeUntilText(premiumUntil)?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Spacing.sm),
            )
        }
        // Outlined, not filled: a secondary action on a screen with nothing left to buy.
        OutlinedButton(
            onClick = onManage,
            shape = PillShape,
            modifier = Modifier.padding(top = Spacing.lg).height(48.dp),
        ) {
            Text(stringResource(R.string.billing_manage))
        }
    }
}

/** The check-in-a-circle shared by the purchase peak and the already-Premium state. */
@Composable
private fun PremiumCheck(modifier: Modifier = Modifier) {
    Box(
        modifier.size(96.dp).background(MaterialTheme.colorScheme.tertiaryFixed, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(com.superin.platform.sdk.R.drawable.superin_ic_check_circle),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.size(48.dp),
        )
    }
}

/**
 * "Active until <date>" for [premiumUntil], or null when there is no date to show -- none
 * sent, or one that does not parse: the plan still renders, and a bad stamp must not crash
 * the screen. MEDIUM date in the app's locale (LocalConfiguration, so an in-app language
 * switch recomposes it) and the device's zone.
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
    val text = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    return stringResource(R.string.billing_active_until, text)
}

@Composable
private fun BillingProductCard(product: BillingProduct, enabled: Boolean, onSubscribe: (BillingProduct) -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            Modifier.padding(Spacing.base),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = Spacing.base)) {
                Text(product.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    priceText(product),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Button(
                onClick = { onSubscribe(product) },
                enabled = enabled,
                shape = PillShape,
                // 48dp, the minimum touch target -- height applied after any padding so the
                // gap is not counted inside a shrunken button (see StoreScreen's Install).
                modifier = Modifier.height(48.dp),
            ) {
                Text(stringResource(R.string.billing_subscribe))
            }
        }
    }
}

/** A purchase Play took whose payment has not cleared -- neutral, since nothing went wrong. */
@Composable
private fun BillingPendingNotice() {
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Text(
            stringResource(R.string.billing_pending),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(Spacing.base),
        )
    }
}

/** What Premium buys, above the plans. */
@Composable
private fun BillingBenefits() {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        for (benefit in listOf(R.string.billing_benefit_apps, R.string.billing_benefit_messages)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                Icon(
                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_check_circle),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(stringResource(benefit), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** The price with how often it is charged -- the bare price when the period does not parse. */
@Composable
private fun priceText(product: BillingProduct): String {
    val price = product.displayPrice
    val (count, unit) = parseBillingPeriod(product.billingPeriod) ?: return price
    return when {
        count == 1 && unit == 'W' -> stringResource(R.string.billing_price_per_week, price)
        count == 1 && unit == 'M' -> stringResource(R.string.billing_price_per_month, price)
        count == 1 && unit == 'Y' -> stringResource(R.string.billing_price_per_year, price)
        unit == 'W' -> pluralStringResource(R.plurals.billing_price_every_weeks, count, price, count)
        unit == 'M' -> pluralStringResource(R.plurals.billing_price_every_months, count, price, count)
        else -> price // multi-year: Play sells no such period
    }
}

private val BILLING_PERIOD = Regex("""P(\d+)([WMY])""")

/**
 * Play's ISO-8601 [period] -- `P1M`, `P3M`, `P1Y` -- as a count and a unit (`W`, `M` or `Y`),
 * or null for anything else.
 */
internal fun parseBillingPeriod(period: String): Pair<Int, Char>? {
    val (count, unit) = BILLING_PERIOD.matchEntire(period)?.destructured ?: return null
    return count.toIntOrNull()?.takeIf { it > 0 }?.let { it to unit.single() }
}

private val PREVIEW_PRODUCTS = listOf(
    BillingProduct(id = "premium_monthly", title = "Premium (Monthly)", displayPrice = "$4.99", billingPeriod = "P1M"),
    BillingProduct(id = "premium_yearly", title = "Premium (Yearly)", displayPrice = "$39.99", billingPeriod = "P1Y"),
)

@Preview(name = "Billing, populated, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun BillingScreenPreviewLight() = BillingScreenPreview(darkTheme = false)

@Preview(name = "Billing, populated, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun BillingScreenPreviewDark() = BillingScreenPreview(darkTheme = true)

/** A verify in flight, over the catalogue it was launched from -- Subscribe disabled. */
@Preview(name = "Billing, in flight", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun BillingScreenPreviewInFlight() = BillingScreenPreview(darkTheme = false, inFlight = true)

/** A slow payment method: Play took the purchase, the money has not cleared -- the plans stay. */
@Preview(name = "Billing, payment pending", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun BillingScreenPreviewPending() = BillingScreenPreview(darkTheme = false, pendingPurchase = true)

/** Play has not answered yet: a spinner, not the unavailable message. */
@Preview(name = "Billing, loading", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun BillingScreenPreviewLoading() =
    BillingScreenPreview(darkTheme = false, products = emptyList(), loading = true, available = false)

/** Play answered with nothing to buy: the unavailable message and Try again, no Subscribe. */
@Preview(name = "Billing, unavailable", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun BillingScreenPreviewUnavailable() =
    BillingScreenPreview(darkTheme = false, products = emptyList(), available = false)

/** A subscriber on the paywall: their plan and its end date, and no Subscribe to press. */
@Preview(name = "Billing, already Premium", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun BillingScreenPreviewPremium() = BillingScreenPreview(
    darkTheme = false,
    entitlement = EntitlementOut(premiumActive = true, premiumUntil = "2026-10-25T12:00:00+00:00"),
)

@Composable
private fun BillingScreenPreview(
    darkTheme: Boolean,
    products: List<BillingProduct> = PREVIEW_PRODUCTS,
    loading: Boolean = false,
    available: Boolean = true,
    inFlight: Boolean = false,
    pendingPurchase: Boolean = false,
    error: UserMessage? = null,
    entitlement: EntitlementOut? = null,
) {
    SuperinTheme(darkTheme = darkTheme) {
        BillingScreen(
            uiState = BillingUiState(
                products = products,
                loading = loading,
                available = available,
                inFlight = inFlight,
                pendingPurchase = pendingPurchase,
                error = error,
                entitlement = entitlement,
            ),
            onSubscribe = {},
            onClose = {},
            onManageSubscription = {},
            onRetry = {},
            onRestore = {},
        )
    }
}

@Preview(name = "Billing success, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun BillingSuccessPreviewLight() = BillingSuccessPreview(darkTheme = false)

@Preview(name = "Billing success, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun BillingSuccessPreviewDark() = BillingSuccessPreview(darkTheme = true)

@Composable
private fun BillingSuccessPreview(darkTheme: Boolean) {
    // reduceMotion = true so the preview shows the check at rest, not a mid-animation frame.
    SuperinTheme(darkTheme = darkTheme) {
        BillingSuccess(onContinue = {}, reduceMotion = true)
    }
}
