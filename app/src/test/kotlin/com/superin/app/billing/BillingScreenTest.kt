package com.superin.app.billing

import androidx.annotation.StringRes
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import com.superin.platform.sdk.R as SdkR

/**
 * The Route/Screen split's payoff: [BillingScreen] is a pure function of a
 * [BillingUiState], so what no ViewModel test could reach -- whether the composable wires
 * Subscribe to the right product, and whether the unavailable branch really withholds the
 * button -- is asserted here by handing the Screen a state and lambdas directly, with no
 * ViewModel, HTTP client, or dispatcher in sight. Runs on the JVM under Robolectric, so it
 * sits inside the same `./gradlew test` gate as everything else (see StoreScreenTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class BillingScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val product =
        BillingProduct(
            id = "premium_monthly",
            title = "Premium (Monthly)",
            displayPrice = "$4.99",
            billingPeriod = "P1M",
        )

    // Resolved rather than hard-coded: res/values-vi translates these, and a hermetic test
    // must not depend on the JVM's default locale to find the label it clicks.
    private fun string(@StringRes id: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(id, *args)

    private val subscribeLabel: String
        get() = string(com.superin.app.R.string.billing_subscribe)

    // SuperinErrorRetry wraps its message in "Error: …" (superin_error_prefix).
    private val unavailableMessage: String
        get() = string(SdkR.string.superin_error_prefix, string(com.superin.app.R.string.billing_unavailable))

    private val retryLabel: String
        get() = string(SdkR.string.superin_action_retry)

    private val pendingNotice: String
        get() = string(com.superin.app.R.string.billing_pending)

    private val restoreLabel: String
        get() = string(com.superin.app.R.string.billing_restore)

    // What Play policy requires the offer itself to say, beyond the price on the card.
    private val disclosures: List<String>
        get() = listOf(
            com.superin.app.R.string.billing_benefit_apps,
            com.superin.app.R.string.billing_benefit_messages,
            com.superin.app.R.string.billing_renewal_terms,
        ).map { string(it) }

    @Test
    fun `the product row and its price render and Subscribe fires`() {
        var subscribed: BillingProduct? = null
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(products = listOf(product), loading = false, available = true),
                    onSubscribe = { subscribed = it },
                    onClose = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                )
            }
        }

        compose.onNodeWithText(product.title).assertIsDisplayed()
        // The price with its billing frequency, not the bare price: P1M reads "$4.99/month".
        compose.onNodeWithText(string(com.superin.app.R.string.billing_price_per_month, product.displayPrice))
            .assertIsDisplayed()
        disclosures.forEach { compose.onNodeWithText(it).assertIsDisplayed() }

        compose.onNodeWithText(subscribeLabel).performClick()
        // The exact product, not merely "some click happened": a Subscribe wired to a stale
        // or wrong product would click through to the wrong lambda and leave this null/other.
        assertEquals(product, subscribed)
        // A free user has no subscription to manage.
        compose.onNodeWithText(string(com.superin.app.R.string.billing_manage)).assertDoesNotExist()
        // Nothing is pending, so nothing says so.
        compose.onNodeWithText(pendingNotice).assertDoesNotExist()
    }

    @Test
    fun `the catalogue offers Restore purchases and it fires`() {
        var restored = false
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(products = listOf(product), loading = false, available = true),
                    onSubscribe = {},
                    onClose = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = { restored = true },
                )
            }
        }

        compose.onNodeWithText(restoreLabel).assertIsDisplayed().performClick()
        assertTrue(restored)
    }

    @Test
    fun `Restore purchases is disabled while a purchase is in flight`() {
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(
                        products = listOf(product),
                        loading = false,
                        available = true,
                        inFlight = true,
                    ),
                    onSubscribe = {},
                    onClose = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                )
            }
        }

        compose.onNodeWithText(restoreLabel).assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun `a pending payment shows its notice above the catalogue, not in place of it`() {
        // A slow payment method: Play took the purchase but the money has not cleared.
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(
                        products = listOf(product),
                        loading = false,
                        available = true,
                        pendingPurchase = true,
                    ),
                    onSubscribe = {},
                    onClose = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                )
            }
        }

        compose.onNodeWithText(pendingNotice).assertIsDisplayed()
        // The user can still see what they ordered -- but not order it twice.
        compose.onNodeWithText(product.title).assertIsDisplayed()
        compose.onNodeWithText(subscribeLabel).assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun `a multi-month period reads from the plural, with the price and the count in place`() {
        val quarterly = product.copy(billingPeriod = "P3M")
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(products = listOf(quarterly), loading = false, available = true),
                    onSubscribe = {},
                    onClose = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                )
            }
        }

        val expected = RuntimeEnvironment.getApplication().resources
            .getQuantityString(com.superin.app.R.plurals.billing_price_every_months, 3, quarterly.displayPrice, 3)
        compose.onNodeWithText(expected).assertIsDisplayed()
    }

    @Test
    fun `an unavailable billing state shows the unavailable message and Try again, not Subscribe`() {
        // available = false with a product still in the list on purpose: the ONLY thing that
        // may withhold Subscribe here is the `available` gate, so a branch that ignores it
        // and renders the list would show a Subscribe button and fail the assertion below.
        var retried = false
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(products = listOf(product), loading = false, available = false),
                    onSubscribe = {},
                    onClose = {},
                    onManageSubscription = {},
                    onRetry = { retried = true },
                    onRestore = {},
                )
            }
        }

        compose.onNodeWithText(unavailableMessage).assertIsDisplayed()
        compose.onNodeWithText(subscribeLabel).assertDoesNotExist()
        disclosures.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        // A failure is not a dead end: Try again asks Play once more.
        compose.onNodeWithText(retryLabel).performClick()
        assertTrue(retried)
    }

    @Test
    fun `while Play is still answering the paywall shows a spinner, not unavailable`() {
        // The ViewModel's first state, verbatim: nothing loaded yet, so nothing available
        // either. A branch that ignores `loading` would call this unavailable.
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(),
                    onSubscribe = {},
                    onClose = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                )
            }
        }

        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.onNodeWithText(unavailableMessage).assertDoesNotExist()
        compose.onNodeWithText(retryLabel).assertDoesNotExist()
        compose.onNodeWithText(subscribeLabel).assertDoesNotExist()
    }

    @Test
    fun `a premium entitlement shows the active plan, not Subscribe`() {
        // Products present and available on purpose: the entitlement is the only thing that
        // may withhold Subscribe here, so a branch that ignores it would show the button.
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(
                        products = listOf(product),
                        loading = false,
                        available = true,
                        entitlement = EntitlementOut(premiumActive = true, premiumUntil = null),
                    ),
                    onSubscribe = {},
                    onClose = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                )
            }
        }

        compose.onNodeWithText(string(com.superin.app.R.string.billing_active_title)).assertIsDisplayed()
        compose.onNodeWithText(subscribeLabel).assertDoesNotExist()
        disclosures.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        // Nothing to restore for a plan already in force.
        compose.onNodeWithText(restoreLabel).assertDoesNotExist()
    }

    @Test
    fun `a free entitlement shows Subscribe, not the active plan`() {
        // The most common post-read state: asked, answered, not Premium.
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(
                        products = listOf(product),
                        loading = false,
                        available = true,
                        entitlement = EntitlementOut(premiumActive = false, premiumUntil = null),
                    ),
                    onSubscribe = {},
                    onClose = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                )
            }
        }

        compose.onNodeWithText(subscribeLabel).assertIsDisplayed()
        compose.onNodeWithText(string(com.superin.app.R.string.billing_active_title)).assertDoesNotExist()
    }

    @Test
    fun `a subscriber can manage their subscription from the paywall`() {
        // Play policy: a subscriber must be able to find how to manage or cancel.
        var managed = false
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(
                        entitlement = EntitlementOut(premiumActive = true, premiumUntil = null),
                    ),
                    onSubscribe = {},
                    onClose = {},
                    onManageSubscription = { managed = true },
                    onRetry = {},
                    onRestore = {},
                )
            }
        }

        compose.onNodeWithText(string(com.superin.app.R.string.billing_manage)).performClick()
        assertTrue(managed)
    }

    @Test
    fun `the success screen shows its message and the CTA continues`() {
        // The new post-purchase contract: the success "peak" renders, and its CTA -- not an
        // immediate pop on the verify event -- is what returns the user. reduceMotion = true
        // renders the check at rest, so the click lands on a settled frame.
        var continued = false
        compose.setContent {
            SuperinTheme {
                BillingSuccess(onContinue = { continued = true }, reduceMotion = true)
            }
        }

        compose.onNodeWithText(string(com.superin.app.R.string.billing_success_title)).assertIsDisplayed()
        compose.onNodeWithText(string(com.superin.app.R.string.billing_success_cta)).performClick()
        assertTrue(continued)
    }
}
