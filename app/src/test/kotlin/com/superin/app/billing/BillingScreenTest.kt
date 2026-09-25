package com.superin.app.billing

import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsDisplayed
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
                    uiState = BillingUiState(products = listOf(product), available = true),
                    onSubscribe = { subscribed = it },
                    onClose = {},
                    onManageSubscription = {},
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
    }

    @Test
    fun `an unavailable billing state shows the unavailable message, not Subscribe`() {
        // available = false with a product still in the list on purpose: the ONLY thing that
        // may withhold Subscribe here is the `available` gate, so a branch that ignores it
        // and renders the list would show a Subscribe button and fail the assertion below.
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(products = listOf(product), available = false),
                    onSubscribe = {},
                    onClose = {},
                    onManageSubscription = {},
                )
            }
        }

        compose.onNodeWithText(string(com.superin.app.R.string.billing_unavailable)).assertIsDisplayed()
        compose.onNodeWithText(subscribeLabel).assertDoesNotExist()
        disclosures.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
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
                        available = true,
                        entitlement = EntitlementOut(premiumActive = true, premiumUntil = null),
                    ),
                    onSubscribe = {},
                    onClose = {},
                    onManageSubscription = {},
                )
            }
        }

        compose.onNodeWithText(string(com.superin.app.R.string.billing_active_title)).assertIsDisplayed()
        compose.onNodeWithText(subscribeLabel).assertDoesNotExist()
        disclosures.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test
    fun `a free entitlement shows Subscribe, not the active plan`() {
        // The most common post-read state: asked, answered, not Premium.
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(
                        products = listOf(product),
                        available = true,
                        entitlement = EntitlementOut(premiumActive = false, premiumUntil = null),
                    ),
                    onSubscribe = {},
                    onClose = {},
                    onManageSubscription = {},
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
