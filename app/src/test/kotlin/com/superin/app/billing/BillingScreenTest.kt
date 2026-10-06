package com.superin.app.billing

import androidx.annotation.StringRes
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private val unavailableMessage: String
        get() = string(com.superin.app.R.string.billing_unavailable)

    private val retryLabel: String
        get() = string(SdkR.string.superin_action_retry)

    // The hero pushes Restore below the fold; a lazy item is not composed until scrolled to.
    private fun scrollToRestore() {
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(restoreLabel))
    }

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
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                    onErrorShown = {},
                )
            }
        }

        compose.onNodeWithText(product.title).assertIsDisplayed()
        // The price with its billing frequency, not the bare price: P1M reads "$4.99/month".
        compose.onNodeWithText(string(com.superin.app.R.string.billing_price_per_month, product.displayPrice))
            .assertIsDisplayed()

        compose.onNodeWithText(subscribeLabel).performClick()
        // The exact product, not merely "some click happened": a Subscribe wired to a stale
        // or wrong product would click through to the wrong lambda and leave this null/other.
        assertEquals(product, subscribed)
        // A free user has no subscription to manage.
        compose.onNodeWithText(string(com.superin.app.R.string.billing_manage)).assertDoesNotExist()
        // The hero and the full-width card push the renewal terms below the fold, as they do Restore.
        disclosures.forEach {
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(it))
            compose.onNodeWithText(it).assertIsDisplayed()
        }
    }

    @Test
    fun `the catalogue offers Restore purchases and it fires`() {
        var restored = false
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(products = listOf(product), loading = false, available = true),
                    onSubscribe = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = { restored = true },
                    onErrorShown = {},
                )
            }
        }

        scrollToRestore()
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
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                    onErrorShown = {},
                )
            }
        }

        scrollToRestore()
        compose.onNodeWithText(restoreLabel).assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun `a multi-month period reads from the plural, with the price and the count in place`() {
        val quarterly = product.copy(billingPeriod = "P3M")
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(products = listOf(quarterly), loading = false, available = true),
                    onSubscribe = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                    onErrorShown = {},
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
                    onManageSubscription = {},
                    onRetry = { retried = true },
                    onRestore = {},
                    onErrorShown = {},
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
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                    onErrorShown = {},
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
                        entitlement = EntitlementOut(
                            premiumActive = true,
                            premiumUntil = null,
                            messagesUsed = 0,
                            messagesLimit = 100,
                            messagesResetAt = "2026-10-04T00:00:00+00:00",
                        ),
                    ),
                    onSubscribe = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                    onErrorShown = {},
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
                        entitlement = EntitlementOut(
                            premiumActive = false,
                            premiumUntil = null,
                            messagesUsed = 0,
                            messagesLimit = 100,
                            messagesResetAt = "2026-10-04T00:00:00+00:00",
                        ),
                    ),
                    onSubscribe = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                    onErrorShown = {},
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
                        entitlement = EntitlementOut(
                            premiumActive = true,
                            premiumUntil = null,
                            messagesUsed = 0,
                            messagesLimit = 100,
                            messagesResetAt = "2026-10-04T00:00:00+00:00",
                        ),
                    ),
                    onSubscribe = {},
                    onManageSubscription = { managed = true },
                    onRetry = {},
                    onRestore = {},
                    onErrorShown = {},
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

    @Test
    fun `the catalogue opens with the hero headline`() {
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(products = listOf(product), loading = false, available = true),
                    onSubscribe = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                    onErrorShown = {},
                )
            }
        }

        compose.onNodeWithText(string(com.superin.app.R.string.billing_hero_title)).assertIsDisplayed()
    }

    @Test
    fun `Subscribe is a full-width capsule under its plan's name and price`() {
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(products = listOf(product), loading = false, available = true),
                    onSubscribe = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                    onErrorShown = {},
                )
            }
        }

        val name = compose.onNodeWithText(product.title).getUnclippedBoundsInRoot()
        val subscribe = compose.onNodeWithText(string(com.superin.app.R.string.billing_subscribe))
            .getUnclippedBoundsInRoot()
        assertTrue("Subscribe ${subscribe.top} under the name ${name.bottom}", subscribe.top >= name.bottom)
        assertEquals("starts where the name does", name.left.value, subscribe.left.value, 1f)
        assertTrue("at least 48 dp", subscribe.height >= 48.dp)
    }

    @Test
    fun `the success state says what happened`() {
        compose.setContent {
            SuperinTheme { BillingSuccess(onContinue = {}, reduceMotion = true) }
        }

        // The old check circle was decorative (no description), so it has no node to assert
        // away; the success state is pinned through what a user reads.
        compose.onNodeWithText(string(com.superin.app.R.string.billing_success_title)).assertIsDisplayed()
        compose.onNodeWithText(string(com.superin.app.R.string.billing_success_body)).assertIsDisplayed()
    }

    @Test
    fun `the paywall hero title is a heading`() {
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(products = listOf(product), loading = false, available = true),
                    onSubscribe = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                    onErrorShown = {},
                )
            }
        }

        compose.onNodeWithText(string(com.superin.app.R.string.billing_hero_title)).assert(isHeading())
    }

    @Test
    fun `the active plan shows the Premium pill`() {
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(
                        products = listOf(product),
                        loading = false,
                        available = true,
                        entitlement = EntitlementOut(
                            premiumActive = true,
                            premiumUntil = null,
                            messagesUsed = 0,
                            messagesLimit = 100,
                            messagesResetAt = "2026-10-04T00:00:00+00:00",
                        ),
                    ),
                    onSubscribe = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                    onErrorShown = {},
                )
            }
        }

        compose.onNodeWithText(string(com.superin.app.R.string.store_badge_premium)).assertIsDisplayed()
    }

    private fun showWithError(message: UserMessage, onErrorShown: () -> Unit = {}) {
        compose.setContent {
            SuperinTheme {
                BillingScreen(
                    uiState = BillingUiState(
                        products = listOf(product),
                        loading = false,
                        available = true,
                        error = message,
                    ),
                    onSubscribe = {},
                    onManageSubscription = {},
                    onRetry = {},
                    onRestore = {},
                    onErrorShown = onErrorShown,
                )
            }
        }
    }

    @Test
    fun `restore with nothing found says so in a snackbar, with no Error text anywhere`() {
        showWithError(UserMessage(com.superin.app.R.string.billing_nothing_to_restore))

        compose.onNodeWithText(string(com.superin.app.R.string.billing_nothing_to_restore)).assertIsDisplayed()
        compose.onAllNodesWithText("Error", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Lỗi", substring = true).assertCountEquals(0)
        compose.onNodeWithContentDescription(
            string(SdkR.string.superin_cd_error),
            useUnmergedTree = true,
        ).assertDoesNotExist()
        compose.onNodeWithText(retryLabel).assertDoesNotExist()
    }

    @Test
    fun `the message reports itself shown once its snackbar times out`() {
        var shown = 0
        compose.mainClock.autoAdvance = false
        showWithError(UserMessage(com.superin.app.R.string.billing_purchase_failed), onErrorShown = { shown++ })

        compose.mainClock.advanceTimeBy(500)
        assertEquals(0, shown)
        compose.mainClock.advanceTimeBy(15_000)

        assertEquals(1, shown)
    }

    @Test
    fun `a failed purchase shows its message as a snackbar`() {
        showWithError(UserMessage(com.superin.app.R.string.billing_purchase_failed))

        compose.onNodeWithText(string(com.superin.app.R.string.billing_purchase_failed)).assertIsDisplayed()
        compose.onNodeWithContentDescription(
            string(SdkR.string.superin_cd_error),
            useUnmergedTree = true,
        ).assertDoesNotExist()
        compose.onNodeWithText(retryLabel).assertDoesNotExist()
    }

    @Test
    fun `the benefit copy does not say mini-app`() {
        assertFalse(string(com.superin.app.R.string.billing_benefit_apps).contains("mini", ignoreCase = true))
        assertFalse(string(com.superin.app.R.string.billing_success_body).contains("mini", ignoreCase = true))
    }

    @Test
    @Config(application = android.app.Application::class, qualifiers = "vi")
    fun `the benefit copy does not say mini-app in Vietnamese`() {
        assertFalse(string(com.superin.app.R.string.billing_benefit_apps).contains("mini", ignoreCase = true))
        assertFalse(string(com.superin.app.R.string.billing_success_body).contains("mini", ignoreCase = true))
    }
}
