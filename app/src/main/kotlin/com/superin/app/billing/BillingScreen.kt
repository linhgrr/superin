package com.superin.app.billing

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.app.chat.serverTimeMillis
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.ui.SuperinEmpty
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
    if (purchased) {
        BillingSuccess(onContinue = onPurchased)
    } else {
        BillingScreen(
            uiState = uiState,
            onSubscribe = { product -> activity?.let { viewModel.subscribe(it, product) } },
            onClose = onClose,
            onManageSubscription = { uriHandler.openUri(MANAGE_SUBSCRIPTION_URL) },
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
 * @param uiState everything the screen renders, in one value. [BillingUiState.available]
 *   gates the catalogue: false withholds the whole list (and its Subscribe buttons) in
 *   favour of the unavailable message, because a store the app cannot reach must offer no
 *   dead button to press. An active [BillingUiState.entitlement] outranks both; null renders
 *   exactly like a free user.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BillingScreen(
    uiState: BillingUiState,
    onSubscribe: (BillingProduct) -> Unit,
    onClose: () -> Unit,
    onManageSubscription: () -> Unit,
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
        // Crossfade, so a plan read landing while the paywall is open fades rather than snaps.
        val premium = uiState.entitlement?.takeIf { it.premiumActive }
        Crossfade(premium, Modifier.weight(1f), label = "billingPremium") { active ->
            when {
                active != null -> BillingActive(active.premiumUntil, onManageSubscription)
                !uiState.available ->
                    SuperinEmpty(stringResource(R.string.billing_unavailable), Modifier.fillMaxSize())
                else -> LazyColumn(
                    contentPadding = PaddingValues(Spacing.screenMargin),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    items(uiState.products, key = { it.id }) { product ->
                        // A purchase already in flight disables every Subscribe: the stub turns
                        // one tap into one purchase, and a second tap mid-verify would stack a
                        // second unacknowledged purchase behind the first.
                        BillingProductCard(product, enabled = !uiState.inFlight, onSubscribe = onSubscribe)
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
    val millis = premiumUntil?.let { runCatching { serverTimeMillis(it) }.getOrNull() } ?: return null
    val locale = LocalConfiguration.current.locales[0]
    val date = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    return stringResource(R.string.billing_active_until, date)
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
                    product.displayPrice,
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

private val PREVIEW_PRODUCTS = listOf(
    BillingProduct(id = "premium_monthly", title = "Premium (Monthly)", displayPrice = "$4.99"),
    BillingProduct(id = "premium_yearly", title = "Premium (Yearly)", displayPrice = "$39.99"),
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

/** No products and no reachable store: the unavailable message, and no button to press. */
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
    available: Boolean = true,
    inFlight: Boolean = false,
    error: UserMessage? = null,
    entitlement: EntitlementOut? = null,
) {
    SuperinTheme(darkTheme = darkTheme) {
        BillingScreen(
            uiState = BillingUiState(
                products = products,
                available = available,
                inFlight = inFlight,
                error = error,
                entitlement = entitlement,
            ),
            onSubscribe = {},
            onClose = {},
            onManageSubscription = {},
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
