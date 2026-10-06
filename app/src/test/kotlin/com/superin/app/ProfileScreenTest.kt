package com.superin.app

import android.app.NotificationManager
import android.provider.Settings
import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.superin.app.auth.UserIdentity
import com.superin.app.billing.MANAGE_SUBSCRIPTION_URL
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import com.superin.platform.sdk.R as SdkR

/**
 * The profile tab carries the two settings a user changes and the one action they cannot
 * undo. The tab rather than [ProfileScreen], because since the split one of those two
 * settings is written by the Route.
 *
 * Deletion being irreversible is what decides which properties are worth a test: one
 * tap must not delete, cancelling must not delete, an in-flight request must not be
 * tappable twice, and a failure must both say so and leave the screen in a state the
 * user can act from -- including trying again.
 *
 * The tests drive [ProfileRoute] with a small real [ProfileViewModel]. That keeps the
 * request lifetime and rendered state in the same test without constructing the app graph;
 * only the locale case additionally stands up an AppCompat activity for the platform global.
 * What the Screen renders from plain values alone -- the language row and its dialog, the
 * order of the column, the version footer -- goes through [showScreen] instead, which pins
 * the value the Route would otherwise read from a global or BuildConfig.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// Same reason as StoreScreenTest: a screen test has no business booting the app graph.
// SuperinApp would survive being built here now (EncryptedTokenStoreTest covers exactly
// that), but it would still stand up an HTTP client and a device id this screen never
// touches.
@Config(application = android.app.Application::class)
class ProfileScreenTest {

    // The dispatcher-taking overload supplies ProfileViewModel's viewModelScope with the
    // test scheduler, so delete completion and error rendering stay deterministic.
    @get:Rule val compose = createComposeRule(StandardTestDispatcher())

    // The language pair is fixture noise everywhere except the locale test, which drives
    // the Route instead -- so it is named once here rather than at six call sites. Same
    // idiom as ChatScreenTest.render and AppsScreenTest.show. Every URL the Route opens lands
    // in [opened] rather than in a browser.
    private fun show(
        onSignOut: () -> Unit = {},
        onDeleteAccount: suspend () -> Unit = {},
        entitlement: EntitlementOut? = null,
    ): ProfileViewModel {
        val vm = ProfileViewModel(onDeleteAccount)
        compose.setContent {
            SuperinTheme {
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                    ProfileRoute(
                        vm = vm,
                        onSignOut = onSignOut,
                        entitlement = entitlement,
                    )
                }
            }
        }
        return vm
    }

    private val opened = mutableListOf<String>()
    private val uriHandler = object : UriHandler {
        override fun openUri(uri: String) {
            opened += uri
        }
    }

    private fun showScreen(
        selectedLanguage: String = "",
        onSelectLanguage: (tag: String) -> Unit = {},
        versionName: String = BuildConfig.VERSION_NAME,
        appearance: Appearance = Appearance.System,
        onSelectAppearance: (Appearance) -> Unit = {},
    ) {
        compose.setContent {
            SuperinTheme {
                ProfileScreen(
                    state = ProfileUiState(),
                    selectedLanguage = selectedLanguage,
                    onSelectLanguage = onSelectLanguage,
                    versionName = versionName,
                    appearance = appearance,
                    onSelectAppearance = onSelectAppearance,
                )
            }
        }
    }

    @Test
    fun `the plan comes before the settings`() {
        // It is what people open this tab for.
        showScreen()

        val plan = compose.onNodeWithText(string(R.string.profile_plan_title)).getUnclippedBoundsInRoot()
        val language = compose.onNodeWithText(string(R.string.settings_language)).getUnclippedBoundsInRoot()
        assertTrue("plan at ${plan.top}, language at ${language.top}", plan.top < language.top)
    }

    @Test
    fun `sign out is one full-width button, like the rows above it`() {
        showScreen()

        val signOut = hasText(string(R.string.settings_sign_out))
        compose.onAllNodes(signOut).assertCountEquals(1)
        val button = compose.onNode(signOut)
            .assert(hasClickAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .getUnclippedBoundsInRoot()
        // Spanning the terms row exactly: a wrapping button would not.
        val terms = compose.onNodeWithText(string(R.string.settings_terms)).getUnclippedBoundsInRoot()
        assertEquals(terms.left, button.left)
        assertEquals(terms.right, button.right)
    }

    @Test
    fun `the plan reads Free with no plan, once -- the pill left the identity row`() {
        show(entitlement = null)

        compose.onAllNodesWithText(string(R.string.profile_plan_free)).assertCountEquals(1)
        // Any "Premium" but the upgrade row's, which is on this screen by design.
        compose.onAllNodes(
            hasText(string(R.string.store_badge_premium), substring = true) and
                !hasText(string(R.string.profile_upgrade)),
        ).assertCountEquals(0)
    }

    @Test
    fun `the plan line cross-fades when the plan arrives, and reads only the new plan`() {
        var entitlement by mutableStateOf<EntitlementOut?>(null)
        compose.setContent {
            SuperinTheme {
                ProfileScreen(ProfileUiState(), selectedLanguage = "", onSelectLanguage = {}, entitlement = entitlement)
            }
        }
        compose.mainClock.autoAdvance = false
        // Section headers clear their own semantics too; count the cross-fades' children on top of them.
        val headers = compose.onAllNodes(silenced, useUnmergedTree = true).fetchSemanticsNodes().size

        compose.runOnUiThread { entitlement = plan(premium = true, until = "2026-10-25T12:00:00+00:00") }
        // Same idiom as MonthSwitcherTest: one frame composes the new line, reading the tree lays it
        // out, and the next frame starts its fade.
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText(string(R.string.store_badge_premium), substring = true).assertExists()
        compose.mainClock.advanceTimeByFrame()
        // Mid-fade "Free" is still drawn but silenced, and the plan reads Premium alone.
        compose.onNodeWithText(string(R.string.profile_plan_free)).assertDoesNotExist()
        // Two outgoing children fading: the plan line's "Free" and the action's Upgrade row.
        compose.onAllNodes(silenced, useUnmergedTree = true).assertCountEquals(headers + 2)

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onAllNodes(silenced, useUnmergedTree = true).assertCountEquals(headers)
    }

    @Test
    fun `the plan reads Premium when the plan is active`() {
        show(entitlement = plan(premium = true, until = "2026-10-25T12:00:00+00:00"))

        compose.onNodeWithText(string(R.string.store_badge_premium), substring = true).assertExists()
        compose.onNodeWithText(string(R.string.profile_plan_free)).assertDoesNotExist()
    }

    @Test
    fun `the red group follows Privacy -- sign out, then delete account, which opens the dialog`() {
        showScreen()

        val header = compose.onNodeWithText(string(R.string.profile_section_privacy), ignoreCase = true)
            .getUnclippedBoundsInRoot()
        val terms = compose.onNodeWithText(string(R.string.settings_terms)).getUnclippedBoundsInRoot()
        val signOut = compose.onNodeWithText(string(R.string.settings_sign_out)).getUnclippedBoundsInRoot()
        val delete = compose.onNodeWithText(string(R.string.settings_delete_account))
            .assert(hasClickAction())
            .getUnclippedBoundsInRoot()
        assertTrue(header.top < terms.top && terms.top < signOut.top && signOut.top < delete.top)

        compose.onNodeWithText(string(R.string.settings_delete_account)).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).assertExists()
    }

    @Test
    fun `Profile opens on its large title`() {
        showScreen()

        compose.onNode(hasText(string(R.string.profile_title)) and isHeading()).assertExists()
    }

    @Test
    fun `appearance and language show their value at the trailing end of their own row`() {
        showScreen(selectedLanguage = "vi", appearance = Appearance.Dark)

        for ((name, value) in listOf(
            R.string.settings_appearance to R.string.settings_appearance_dark,
            R.string.settings_language to R.string.settings_language_vi,
        )) {
            val n = compose.onNodeWithText(string(name), useUnmergedTree = true).getUnclippedBoundsInRoot()
            val v = compose.onNodeWithText(string(value), useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertEquals("one row", n.top.value, v.top.value, 1f)
            assertTrue("value trails", v.left > n.right)
        }
    }

    @Test
    fun `the Settings and Privacy section headers are headings`() {
        showScreen()

        compose.onNodeWithText(string(R.string.profile_section_settings), ignoreCase = true).assert(isHeading())
        compose.onNodeWithText(string(R.string.profile_section_privacy), ignoreCase = true).assert(isHeading())
    }

    @Test
    fun `the footer reads the version it is given`() {
        showScreen(versionName = "9.8.7")

        compose.onNodeWithText(string(R.string.profile_version, "9.8.7")).assertExists()
    }

    @Test
    fun `the language row names the language in force`() {
        showScreen(selectedLanguage = "vi")

        // One node carrying both lines: the choice reads as part of the row it belongs to.
        compose.onNode(hasText(string(R.string.settings_language)) and hasText(string(R.string.settings_language_vi)))
            .assertExists()
        // And the radios are no longer on the screen itself.
        compose.onNode(isSelectable()).assertDoesNotExist()
    }

    @Test
    fun `tapping the language row opens the choices as one selectable group`() {
        showScreen(selectedLanguage = "vi")

        compose.onNodeWithText(string(R.string.settings_language)).performScrollTo().performClick()

        // A group, so TalkBack announces the three as one set of choices.
        compose.onNode(selectableGroup).onChildren().assertCountEquals(3)
        radioOption(R.string.settings_language_vi).assertIsSelected()
    }

    @Test
    fun `choosing a language applies its tag and closes the dialog`() {
        val picked = mutableListOf<String>()
        showScreen(selectedLanguage = "", onSelectLanguage = { picked += it })

        compose.onNodeWithText(string(R.string.settings_language)).performScrollTo().performClick()
        radioOption(R.string.settings_language_en).performClick()

        assertEquals(listOf("en"), picked)
        compose.onNode(isSelectable()).assertDoesNotExist()
    }

    @Test
    fun `choosing the language already in force only closes the dialog`() {
        // Applying it again would recreate the Activity for nothing.
        val picked = mutableListOf<String>()
        showScreen(selectedLanguage = "vi", onSelectLanguage = { picked += it })

        compose.onNodeWithText(string(R.string.settings_language)).performScrollTo().performClick()
        radioOption(R.string.settings_language_vi).performClick()

        assertEquals(emptyList<String>(), picked)
        compose.onNode(isSelectable()).assertDoesNotExist()
    }

    @Test
    fun `the appearance row names the choice in force`() {
        showScreen(appearance = Appearance.Dark)

        compose.onNode(
            hasText(string(R.string.settings_appearance)) and hasText(string(R.string.settings_appearance_dark)),
        )
            .assertExists()
    }

    @Test
    fun `tapping the appearance row opens three choices as one selectable group`() {
        showScreen(appearance = Appearance.Dark)

        compose.onNodeWithText(string(R.string.settings_appearance)).performClick()

        compose.onNode(selectableGroup).onChildren().assertCountEquals(3)
        radioOption(R.string.settings_appearance_dark).assertIsSelected()
    }

    @Test
    fun `choosing light applies it once and closes the dialog`() {
        val picked = mutableListOf<Appearance>()
        showScreen(onSelectAppearance = { picked += it })

        compose.onNodeWithText(string(R.string.settings_appearance)).performClick()
        radioOption(R.string.settings_appearance_light).performClick()

        assertEquals(listOf(Appearance.Light), picked)
        compose.onNode(isSelectable()).assertDoesNotExist()
    }

    @Test
    fun `choosing the appearance already in force only closes the dialog`() {
        val picked = mutableListOf<Appearance>()
        showScreen(appearance = Appearance.Dark, onSelectAppearance = { picked += it })

        compose.onNodeWithText(string(R.string.settings_appearance)).performClick()
        radioOption(R.string.settings_appearance_dark).performClick()

        assertEquals(emptyList<Appearance>(), picked)
        compose.onNode(isSelectable()).assertDoesNotExist()
    }

    @Test
    fun `an open language dialog survives recreation`() {
        val restoration = recreatable(ProfileViewModel(deleteAccountRequest = {}))

        compose.onNodeWithText(string(R.string.settings_language)).performScrollTo().performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        compose.onNode(selectableGroup).assertExists()
    }

    @Test
    fun `a free plan shows its usage, when it resets, and the upgrade`() {
        // The most common post-read state: asked, answered, not Premium.
        show(entitlement = plan(used = 11, limit = 100))

        compose.onAllNodesWithText(string(R.string.profile_plan_free)).assertCountEquals(1)
        compose.onNodeWithText(string(R.string.profile_messages_used, "11", "100")).assertExists()
        compose.onNodeWithText(string(R.string.profile_messages_reset, *resetArgs(RESET))).assertExists()
        compose.onNode(progressBar).assertExists()
        compose.onNodeWithText(string(R.string.profile_upgrade)).assertExists()
        compose.onNodeWithText(string(R.string.billing_manage)).assertDoesNotExist()
    }

    @Test
    fun `a premium user sees their plan with its expiry time, the usage and Manage`() {
        // With the time: a date alone made a subscription ending later today read as valid.
        val stamp = "2026-10-25T12:00:00+00:00"
        show(entitlement = plan(premium = true, until = stamp, used = 11, limit = 2000))

        val locale = RuntimeEnvironment.getApplication().resources.configuration.locales[0]
        val date = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale)
            .format(OffsetDateTime.parse(stamp).atZoneSameInstant(ZoneId.systemDefault()))
        val premium = string(R.string.store_badge_premium)
        compose.onNodeWithText(
            string(R.string.profile_plan_detail, premium, string(R.string.billing_active_until, date)),
        )
            .assertExists()
        compose.onNodeWithText(string(R.string.profile_messages_used, "11", "2,000")).assertExists()
        compose.onNodeWithText(string(R.string.billing_manage)).assertExists()
        compose.onNodeWithText(string(R.string.profile_upgrade)).assertDoesNotExist()
    }

    @Test
    fun `an unknown plan reads as free, with no usage to show`() {
        // Null is "not asked yet / the ask failed", which must read as free -- see
        // BillingUiState.entitlement. With no numbers there is nothing to put in the lines.
        show(entitlement = null)

        compose.onAllNodesWithText(string(R.string.profile_plan_free)).assertCountEquals(1)
        compose.onNode(progressBar).assertDoesNotExist()
        compose.onNode(resetLine).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.profile_upgrade)).assertExists()
        compose.onNodeWithText(string(R.string.billing_manage)).assertDoesNotExist()
    }

    @Test
    fun `a reset stamp that does not parse drops only its own line`() {
        show(entitlement = plan(used = 11, limit = 100, resetAt = "next tuesday"))

        compose.onNode(resetLine).assertDoesNotExist()
        // ...and nothing else: the plan, its usage and the action all still render.
        compose.onAllNodesWithText(string(R.string.profile_plan_free)).assertCountEquals(1)
        compose.onNodeWithText(string(R.string.profile_messages_used, "11", "100")).assertExists()
        compose.onNode(progressBar).assertExists()
        compose.onNodeWithText(string(R.string.profile_upgrade)).assertExists()
    }

    @Test
    @Config(qualifiers = "vi")
    fun `the numbers are grouped the app language's way`() {
        // "2.000" in Vietnamese, where a bare %d would print "2000" and English "2,000".
        show(entitlement = plan(premium = true, used = 1500, limit = 2000))

        compose.onNodeWithText(string(R.string.profile_messages_used, "1.500", "2.000")).assertExists()
    }

    @Test
    @Config(qualifiers = "vi")
    fun `the Vietnamese reset line says lúc once`() {
        // F-Q1, seen on device: vi's date-and-time format opens with "lúc" itself, so the line
        // read "Làm mới lúc lúc 7:00 4 tháng 10".
        show(entitlement = plan(used = 11, limit = 100))

        // The line's own Text, unmerged: the plan group merges its lines into one node.
        val line = compose.onNode(resetLine, useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertEquals(line, 1, Regex("lúc").findAll(line).count())
    }

    @Test
    fun `a premium user can open Play's subscription center`() {
        // Play policy: a subscriber must be able to find how to manage or cancel. Through the
        // Route with a fake UriHandler, so both the button and the URL the Route opens are pinned.
        show(entitlement = plan(premium = true, until = "2026-10-25T12:00:00+00:00"))

        // Scrolled to, so the click lands inside the viewport whatever the window's height.
        compose.onNodeWithText(string(R.string.billing_manage)).performScrollTo().performClick()

        assertEquals(listOf(MANAGE_SUBSCRIPTION_URL), opened)
    }

    @Test
    @Config(qualifiers = "vi")
    fun `the privacy and terms rows open their pages at the app language's section`() {
        // Vietnamese, not the default: "en" is also what a missing translation would fall
        // back to, so only "#vi" shows the fragment follows the app language.
        show()

        compose.onNodeWithText(string(R.string.settings_privacy)).performScrollTo().performClick()
        compose.onNodeWithText(string(R.string.settings_terms)).performScrollTo().performClick()

        assertEquals(
            listOf(
                "${BuildConfig.SERVER_BASE_URL}/legal/privacy#vi",
                "${BuildConfig.SERVER_BASE_URL}/legal/terms#vi",
            ),
            opened,
        )
    }

    @Test
    fun `sign out button reports the tap`() {
        var signedOut = false
        show(onSignOut = { signedOut = true })

        compose.onNodeWithText(string(R.string.settings_sign_out)).performScrollTo().performClick()

        assertTrue(signedOut)
    }

    @Test
    fun `the account card shows the signed-in name and email`() {
        // The identity path, driven through the Route so refreshIdentity() reads it into
        // state on entry the same way it does in production.
        val vm = ProfileViewModel(
            deleteAccountRequest = {},
            loadIdentity = { UserIdentity("Ada Lovelace", "ada@example.com") },
        )
        compose.setContent { SuperinTheme { ProfileRoute(vm = vm, onSignOut = {}) } }

        compose.onNodeWithText("Ada Lovelace").assertExists()
        compose.onNodeWithText("ada@example.com").assertExists()
    }

    @Test
    fun `selecting a language row applies that locale`() {
        // AppCompatDelegate only routes get/setApplicationLocales through the real
        // (Robolectric-shadowed) LocaleManager once some AppCompatDelegate is
        // registered — production has MainActivity for that. Compose's own test
        // host is a bare ComponentActivity, so without this the calls are no-ops
        // and every assertion below would read back "" no matter what shipped.
        Robolectric.buildActivity(AppCompatActivity::class.java).setup()

        // The Route, not the Screen: the Route is what reads and writes the
        // process-wide locale, and this test's assertions are about that write.
        //
        // Driving the Route puts the whole chain inside one test's reach, unlike the retry
        // assertions in StoreScreenTest: a real pick in the dialog, through the Screen's
        // callback, to the Route's `setApplicationLocales`. Dropping either end fails this
        // test, so no second test is needed to cover the Route's own link.
        val vm = ProfileViewModel(deleteAccountRequest = {})
        compose.setContent { SuperinTheme { ProfileRoute(vm = vm, onSignOut = {}) } }

        compose.onNodeWithText(string(R.string.settings_language)).performScrollTo().performClick()
        radioOption(R.string.settings_language_vi).performClick()
        assertEquals("vi", AppCompatDelegate.getApplicationLocales().toLanguageTags())

        // System default clears the override rather than setting a locale — an
        // empty LocaleListCompat, not "" as a language tag among others.
        compose.onNodeWithText(string(R.string.settings_language)).performScrollTo().performClick()
        radioOption(R.string.settings_language_system).performClick()
        assertEquals("", AppCompatDelegate.getApplicationLocales().toLanguageTags())
    }

    @Test
    fun `with notifications off, the row opens this app's notification settings`() {
        // Through the Route, so the read of the system state and the Intent it starts are
        // both pinned, not only the Screen's branch.
        shadowOf(notificationManager()).setNotificationsEnabled(false)
        show()

        compose.onNodeWithText(string(R.string.settings_notifications_off))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performScrollTo()
            .performClick()

        val started = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, started.action)
        assertEquals(
            RuntimeEnvironment.getApplication().packageName,
            started.getStringExtra(Settings.EXTRA_APP_PACKAGE),
        )
    }

    @Test
    fun `the notifications row is absent while they are on, and appears on return with them off`() {
        // The way back runs through system settings, and coming back from there resumes the
        // Activity without recomposing anything -- so a read on entry alone would miss it.
        // A lifecycle of the test's own, so "went away and came back" is a step it can take.
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        val vm = ProfileViewModel(deleteAccountRequest = {})
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                SuperinTheme { ProfileRoute(vm = vm, onSignOut = {}) }
            }
        }
        compose.onNodeWithText(string(R.string.settings_notifications_off)).assertDoesNotExist()

        shadowOf(notificationManager()).setNotificationsEnabled(false)
        owner.lifecycle.currentState = Lifecycle.State.STARTED
        owner.lifecycle.currentState = Lifecycle.State.RESUMED

        compose.onNodeWithText(string(R.string.settings_notifications_off)).assertExists()
    }

    private fun notificationManager() =
        RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)

    @Test
    fun `opening the dialog deletes nothing`() {
        var calls = 0
        show(onDeleteAccount = { calls++ })

        // Scrolled to first, because the profile content scrolls and the delete row sits
        // below the fold on a phone-sized window: an un-scrolled click is injected
        // outside the viewport, hits nothing, and looks exactly like a dead button.
        compose.onNodeWithText(string(R.string.settings_delete_account))
            .performScrollTo()
            .performClick()
        compose.waitForIdle()

        assertEquals(0, calls)
        // The confirm label, not the delete label: the delete one is on both the row
        // and the dialog's title, so it matches two nodes once the dialog is up.
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).assertExists()
    }

    @Test
    fun `cancelling closes the dialog and deletes nothing`() {
        // The other way out of the dialog, and the one a user reaches for after opening
        // it by accident. Nothing else asserts that Cancel is wired to the dismiss and
        // not to the confirm -- the two buttons sit four lines apart.
        var calls = 0
        show(onDeleteAccount = { calls++ })

        compose.onNodeWithText(string(R.string.settings_delete_account))
            .performScrollTo()
            .performClick()
        compose.onNodeWithText(string(R.string.action_cancel)).performClick()
        compose.waitForIdle()

        assertEquals(0, calls)
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).assertDoesNotExist()
    }

    @Test
    fun `a delete in flight cannot be tapped again`() {
        // Never returns, so "in flight" is a fact about the request rather than an
        // artefact of a scheduler the test declines to advance.
        show(onDeleteAccount = { awaitCancellation() })

        compose.onNodeWithText(string(R.string.settings_delete_account))
            .performScrollTo()
            .performClick()
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).performClick()
        compose.waitForIdle()

        // Both buttons dead: the DELETE cannot be fired twice, and the dialog cannot be
        // dismissed out from under a request whose outcome the user still needs.
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.action_cancel)).assertIsNotEnabled()
    }

    @Test
    fun `an in-flight delete survives recreation with its dialog and spinner`() {
        // The request lives in the ViewModel precisely so a rotation cannot cancel it --
        // but the dialog that reports it was remembered in the composition, so a recreated
        // screen came back with the modal gone, no spinner and every control live, while
        // the DELETE was still out. `StateRestorationTester` is the recreation: it throws
        // the composition away and rebuilds it from saved state, which is what a
        // configuration change does to everything held in `remember`.
        val vm = ProfileViewModel(deleteAccountRequest = { awaitCancellation() })
        val restoration = recreatable(vm)

        openDialog()
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).performClick()
        compose.waitForIdle()

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        // Still modal, still reporting, and still not tappable twice -- the same three
        // properties the un-rotated in-flight test pins, now across a recreation.
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm))
            .assertExists()
            .assertIsNotEnabled()
        compose.onNodeWithText(string(R.string.action_cancel)).assertIsNotEnabled()
        assertTrue(vm.state.value.deleting)
    }

    @Test
    fun `a dialog opened but not confirmed also survives recreation`() {
        // The other half, and what `rememberSaveable` is for: nothing is in flight yet, so
        // `deleting` cannot put this dialog back. A rotation here dropped a modal the user
        // had deliberately opened, which is a smaller bug than the one above and the same
        // one -- and the guard that keeps that test from passing on `deleting` alone.
        val vm = ProfileViewModel(deleteAccountRequest = { awaitCancellation() })
        val restoration = recreatable(vm)

        openDialog()

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        assertFalse(vm.state.value.deleting)
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).assertExists()
    }

    /** [show], but through a tester that can throw the composition away and rebuild it. */
    private fun recreatable(vm: ProfileViewModel): StateRestorationTester {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { SuperinTheme { ProfileRoute(vm = vm, onSignOut = {}) } }
        return restoration
    }

    private fun openDialog() {
        compose.onNodeWithText(string(R.string.settings_delete_account))
            .performScrollTo()
            .performClick()
        compose.waitForIdle()
    }

    @Test
    fun `a failed delete is reported and the dialog closes`() {
        show(onDeleteAccount = { throw IOException("offline") })

        compose.onNodeWithText(string(R.string.settings_delete_account))
            .performScrollTo()
            .performClick()
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).performClick()
        compose.waitForIdle()

        // toUserMessage maps a non-ApiException to the SDK's network message; asserting the resolved
        // string pins that this screen renders a UserMessage rather than a message of its own.
        // A snackbar (TalkBack reads it through M3's own semantics), not an inline row.
        compose.onNodeWithText(string(SdkR.string.superin_error_network)).assertExists()
        compose.onNodeWithContentDescription(string(SdkR.string.superin_cd_error), useUnmergedTree = true)
            .assertDoesNotExist()
        // And the dialog is gone: leave it up and the message renders behind a modal the user
        // cannot dismiss, since nothing dismisses it while a request is in flight.
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).assertDoesNotExist()
    }

    @Test
    fun `the delete error is cleared once its snackbar goes`() {
        val vm = show(onDeleteAccount = { throw IOException("offline") })
        compose.onNodeWithText(string(R.string.settings_delete_account)).performScrollTo().performClick()
        compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).performClick()
        compose.waitUntil { vm.state.value.deleteError != null }
        compose.waitUntil(timeoutMillis = 20_000) { vm.state.value.deleteError == null }

        assertNull(vm.state.value.deleteError)
    }

    @Test
    fun `a failed delete can be tried again`() {
        // The other half of that reset. Forget the in-flight flag and the dialog reopens
        // with a permanently disabled confirm button -- one network error would cost the
        // user the ability to delete their account at all, and it would look like a dead
        // button rather than an error.
        var attempts = 0
        val vm = show(
            onDeleteAccount = {
                attempts++
                throw IOException("offline")
            },
        )

        repeat(2) {
            compose.onNodeWithText(string(R.string.settings_delete_account))
                .performScrollTo()
                .performClick()
            compose.onNodeWithText(string(R.string.settings_delete_account_confirm)).performClick()
            compose.waitForIdle()
            // The snackbar sits over the bottom of the screen; let it go before the next tap.
            compose.waitUntil(timeoutMillis = 20_000) { vm.state.value.deleteError == null }
        }

        assertEquals(2, attempts)
    }

    private fun string(@StringRes id: Int, vararg args: Any): String =
        RuntimeEnvironment.getApplication().getString(id, *args)

    private fun plan(
        premium: Boolean = false,
        until: String? = null,
        used: Int = 0,
        limit: Int = 100,
        resetAt: String = RESET,
    ) = EntitlementOut(
        premiumActive = premium,
        premiumUntil = until,
        messagesUsed = used,
        messagesLimit = limit,
        messagesResetAt = resetAt,
    )

    /** The time and date a reset at [iso] must render, from DateUtils itself rather than the screen. */
    private fun resetArgs(iso: String): Array<String> {
        val app = RuntimeEnvironment.getApplication()
        val at = Instant.parse(iso).toEpochMilli()
        return arrayOf(
            DateUtils.formatDateTime(app, at, DateUtils.FORMAT_SHOW_TIME),
            DateUtils.formatDateTime(app, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH),
        )
    }

    /** What `semanticsOnlyWhen` leaves of an outgoing cross-fade child. */
    private val silenced = SemanticsMatcher("cleared semantics") { it.config.isClearingSemantics }

    private val progressBar = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

    private val selectableGroup = SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)

    /** A radio in the language or appearance dialog; its label alone also matches the row behind it. */
    private fun radioOption(@StringRes label: Int) = compose.onNode(isSelectable() and hasText(string(label)))

    /** Any reset line: what the string reads before its first slot. */
    private val resetLine
        get() = hasText(
            RuntimeEnvironment.getApplication().getString(R.string.profile_messages_reset).substringBefore('%'),
            substring = true,
        )
}

private const val RESET = "2026-10-04T00:00:00Z"
