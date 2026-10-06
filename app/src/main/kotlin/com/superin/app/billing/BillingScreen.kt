package com.superin.app.billing

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.MascotArt
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.StatusPill
import com.superin.platform.sdk.ui.StatusTone
import com.superin.platform.sdk.ui.SuperinErrorRetry
import com.superin.platform.sdk.ui.SuperinLoading
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.SuperinScaffold
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedEnabled
import com.superin.platform.sdk.ui.theme.rowMotion
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
import java.text.NumberFormat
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
fun BillingRoute(viewModel: BillingViewModel, onPurchased: () -> Unit) {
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
    // The success "peak" cross-fades in over the paywall; only the screen on top is spoken.
    AnimatedContent(
        purchased,
        transitionSpec = {
            fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
        },
        label = "paywallSuccess",
    ) { done ->
        Box(Modifier.semanticsOnlyWhen(done == purchased)) {
            if (done) {
                BillingSuccess(onContinue = onPurchased)
            } else {
                BillingScreen(
                    uiState = uiState,
                    onSubscribe = { product -> activity?.let { viewModel.subscribe(it, product) } },
                    onManageSubscription = { uriHandler.openUri(MANAGE_SUBSCRIPTION_URL) },
                    onRetry = viewModel::refreshCatalog,
                    onRestore = viewModel::restore,
                    onErrorShown = viewModel::errorShown,
                )
            }
        }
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
        animationSpec = Motion.medium(),
        label = "billingSuccessReveal",
    )

    SuperinScaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = Spacing.screenMargin, vertical = Spacing.base),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                MascotArt(MascotPose.Happy, Modifier.size(HeroSize).scale(reveal).alpha(reveal))
                Text(
                    stringResource(R.string.billing_success_title),
                    style = MaterialTheme.typography.headlineLarge,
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
                modifier = Modifier.fillMaxWidth().height(ButtonHeight),
            ) {
                Text(stringResource(R.string.billing_success_cta))
            }
        }
    }
}

/** Which paywall body is up: the four are mutually exclusive, and the swap between them cross-fades. */
private enum class PaywallView { Active, Loading, Unavailable, Catalogue }

/**
 * @param uiState everything the screen renders, in one value. [BillingUiState.loading]
 *   shows a spinner until Play answers, so a slow connect never reads as a failure. Then
 *   [BillingUiState.available] gates the catalogue: false withholds the whole list (and its
 *   Subscribe buttons) in favour of the unavailable message and [onRetry], because a store
 *   the app cannot reach must offer no dead button to press. An active
 *   [BillingUiState.entitlement] outranks all of these; null renders exactly like a free user.
 *
 * Laid out under the shell's Close circle ([com.superin.app.DetailChrome]) and the floating bar.
 * The Close circle also floats over [BillingSuccess]: the shell owns it, so a user who just paid
 * can leave by it as well as by Continue.
 */
@Composable
fun BillingScreen(
    uiState: BillingUiState,
    onSubscribe: (BillingProduct) -> Unit,
    onManageSubscription: () -> Unit,
    onRetry: () -> Unit,
    onRestore: () -> Unit,
    onErrorShown: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    // A subscriber gets their plan in place of the catalogue, never a second Subscribe.
    val premium = uiState.entitlement?.takeIf { it.premiumActive }
    val view = when {
        premium != null -> PaywallView.Active
        uiState.loading -> PaywallView.Loading
        !uiState.available -> PaywallView.Unavailable
        else -> PaywallView.Catalogue
    }
    SuperinScaffold(snackbarHostState = snackbar) { padding ->
        AnimatedContent(
            view,
            transitionSpec = {
                fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                    SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
            },
            label = "paywall",
        ) { shown ->
            val spoken = Modifier.semanticsOnlyWhen(shown == view)
            when (shown) {
                PaywallView.Active ->
                    BillingActive(premium?.premiumUntil, onManageSubscription, spoken.fillMaxSize().padding(padding))
                PaywallView.Loading -> SuperinLoading(spoken.fillMaxSize().padding(padding))
                PaywallView.Unavailable -> SuperinErrorRetry(
                    UserMessage(R.string.billing_unavailable),
                    onRetry,
                    spoken.fillMaxSize().padding(padding),
                )
                PaywallView.Catalogue -> BillingCatalogue(uiState, padding, onSubscribe, onRestore, spoken)
            }
        }
    }
    SuperinMessageSnackbar(uiState.error, snackbar, onShown = onErrorShown)
}

/** The offer: the mascot hero, what Premium buys, a card per plan, Play's renewal terms and Restore. */
@Composable
private fun BillingCatalogue(
    uiState: BillingUiState,
    padding: PaddingValues,
    onSubscribe: (BillingProduct) -> Unit,
    onRestore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = padding) {
        // A purchase or restore in flight: the bar eases in and out rather than snapping.
        item(key = "progress") {
            AnimatedVisibility(uiState.inFlight, enter = Motion.rowEnter, exit = Motion.rowExit) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin))
            }
        }
        item(key = "hero") { BillingHero() }
        item(key = "benefits") { BillingBenefits() }
        items(uiState.products, key = { it.id }) { product ->
            // A purchase already in flight disables every Subscribe: the stub turns one tap into one
            // purchase, and a second tap mid-verify would stack a second unacknowledged purchase.
            BillingProductCard(
                product,
                enabled = !uiState.inFlight,
                onSubscribe = onSubscribe,
                modifier = rowMotion().padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm),
            )
        }
        // Play's Subscriptions policy: renewal terms and how to cancel, on the offer itself.
        item(key = "terms") {
            Text(
                stringResource(R.string.billing_renewal_terms),
                Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // For a purchase this Google account already owns -- a reinstall, a new phone.
        item(key = "restore") {
            TextButton(
                onClick = onRestore,
                enabled = !uiState.inFlight,
                colors = ButtonDefaults.textButtonColors().animatedEnabled(!uiState.inFlight),
                modifier = Modifier.padding(horizontal = Spacing.sm).height(ButtonHeight),
            ) {
                Text(stringResource(R.string.billing_restore))
            }
        }
    }
}

/** A subscriber's plan, and the way to manage or cancel it that Play policy requires. */
@Composable
private fun BillingActive(premiumUntil: String?, onManage: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(Spacing.screenMargin),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MascotArt(MascotPose.Happy, Modifier.size(96.dp))
        StatusPill(
            stringResource(R.string.store_badge_premium),
            StatusTone.Positive,
            Modifier.padding(top = Spacing.md),
        )
        Text(
            stringResource(R.string.billing_active_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Spacing.md),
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
            modifier = Modifier.padding(top = Spacing.lg).height(ButtonHeight),
        ) {
            Text(stringResource(R.string.billing_manage))
        }
    }
}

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

/** One plan: its name, its price in tint, and a full-width tint capsule (spec §4 Paywall). */
@Composable
private fun BillingProductCard(
    product: BillingProduct,
    enabled: Boolean,
    onSubscribe: (BillingProduct) -> Unit,
    modifier: Modifier = Modifier,
) {
    RaisedCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.base)) {
            Text(product.title, style = MaterialTheme.typography.titleMedium)
            Text(
                priceText(product),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Button(
                onClick = { onSubscribe(product) },
                enabled = enabled,
                shape = PillShape,
                colors = ButtonDefaults.buttonColors().animatedEnabled(enabled),
                // Height after the padding, so the gap is not counted inside the 48 dp target.
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.md).height(ButtonHeight),
            ) {
                Text(stringResource(R.string.billing_subscribe))
            }
        }
    }
}

/** Superin presenting the plan: the 3D mascot and a Title 1 headline. */
@Composable
private fun BillingHero() {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin, vertical = Spacing.base),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MascotArt(MascotPose.Present, Modifier.size(HeroSize))
        Text(
            stringResource(R.string.billing_hero_title),
            style = MaterialTheme.typography.headlineLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Spacing.md).semantics { heading() },
        )
    }
}

/** What Premium buys: one inset group, a tint check on each row (spec §4 Paywall). */
@Composable
private fun BillingBenefits() {
    InsetGroup {
        listOf(R.string.billing_benefit_apps, R.string.billing_benefit_messages).forEachIndexed { index, benefit ->
            if (index > 0) InsetSeparator(startIndent = BenefitTextIndent)
            Row(
                Modifier.fillMaxWidth().padding(Spacing.base),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                Icon(
                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_check),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(CheckSize),
                )
                Text(stringResource(benefit), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

private val ButtonHeight = 48.dp
private val HeroSize = 120.dp
private val CheckSize = 24.dp

/** The row's padding, the check and its gap: where the benefit text starts. */
private val BenefitTextIndent = Spacing.base + CheckSize + Spacing.md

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
    entitlement = EntitlementOut(
        premiumActive = true,
        premiumUntil = "2026-10-25T12:00:00+00:00",
        messagesUsed = 0,
        messagesLimit = 100,
        messagesResetAt = "2026-10-04T00:00:00+00:00",
    ),
)

@Composable
private fun BillingScreenPreview(
    darkTheme: Boolean,
    products: List<BillingProduct> = PREVIEW_PRODUCTS,
    loading: Boolean = false,
    available: Boolean = true,
    inFlight: Boolean = false,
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
                error = error,
                entitlement = entitlement,
            ),
            onSubscribe = {},
            onManageSubscription = {},
            onRetry = {},
            onRestore = {},
            onErrorShown = {},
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
