package com.superin.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.superin.app.store.assertOneWholeLine
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class CapsuleTabBarTest {
    @get:Rule val compose = createComposeRule()

    private fun string(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun tab(label: Int) = compose.onNode(hasText(string(label)) and isSelectable())

    @Test
    fun `every tab is a Tab in one group and only the lit one is selected`() {
        compose.setContent { SuperinTheme { CapsuleTabBar(TABS, selected = "store", onSelect = {}) } }

        tab(R.string.tab_store).assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        listOf(R.string.tab_chat, R.string.tab_apps, R.string.tab_profile).forEach { tab(it).assertIsNotSelected() }
    }

    @Test
    fun `tapping a tab hands back its route`() {
        val picked = mutableListOf<String>()
        compose.setContent { SuperinTheme { CapsuleTabBar(TABS, selected = "chat", onSelect = { picked += it }) } }

        tab(R.string.tab_apps).performClick()

        assertEquals(listOf("apps"), picked)
    }

    @Test
    fun `each tab is at least a 48 dp target`() {
        compose.setContent { SuperinTheme { CapsuleTabBar(TABS, selected = "chat", onSelect = {}) } }
        TABS.forEach { tab(it.label).assertHeightIsAtLeast(48.dp) }
    }

    @Test
    @Config(application = android.app.Application::class, qualifiers = "w800dp-h600dp")
    fun `on a wide window the bar is capped at 420 dp`() {
        compose.setContent { SuperinTheme { CapsuleTabBar(TABS, selected = "chat", onSelect = {}) } }
        compose.onNodeWithTag(TAB_BAR_TAG).assertWidthIsEqualTo(TabBarMaxWidth)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text layout, see StoreScreenTest's badge tests
    @Config(application = android.app.Application::class, qualifiers = "vi-w360dp-h640dp")
    fun `at 360 dp every Vietnamese tab label is whole on one line`() {
        // Spec §5 risk: "App của tôi" at 11 sp in a quarter of the bar.
        compose.setContent { SuperinTheme { CapsuleTabBar(TABS, selected = "apps", onSelect = {}) } }
        TABS.forEach { compose.onNodeWithText(string(it.label), useUnmergedTree = true).assertOneWholeLine() }
    }

    @Test
    fun `switching tabs slides the lit pill under the new tab`() {
        var selected by mutableStateOf("chat")
        compose.setContent { SuperinTheme { CapsuleTabBar(TABS, selected = selected, onSelect = {}) } }
        val chat = tab(R.string.tab_chat).getBoundsInRoot()
        val profile = tab(R.string.tab_profile).getBoundsInRoot()

        // Mid-slide the pill is on its way, between the two tabs: it moves, it does not jump.
        compose.mainClock.autoAdvance = false
        selected = "profile"
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(MID_SLIDE_MS)
        val moving = compose.onNodeWithTag(TAB_INDICATOR_TAG).getBoundsInRoot()
        assertTrue("pill at ${moving.left}, chat ${chat.left}, profile ${profile.left}", moving.left > chat.left)
        assertTrue("pill at ${moving.left}, profile at ${profile.left}", moving.left < profile.left)

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val settled = compose.onNodeWithTag(TAB_INDICATOR_TAG).getBoundsInRoot()
        assertEquals(profile.left.value, settled.left.value, 1f)
        assertEquals(profile.right.value, settled.right.value, 1f)
        assertEquals(profile.top.value, settled.top.value, 1f)
        assertEquals(profile.bottom.value, settled.bottom.value, 1f)
    }
}

/** Inside the slide: Motion.medium's spring is still travelling here. */
private const val MID_SLIDE_MS = 64L
