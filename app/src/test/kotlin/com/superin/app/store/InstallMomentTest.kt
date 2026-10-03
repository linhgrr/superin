package com.superin.app.store

import android.animation.ValueAnimator
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.AppTile
import com.superin.platform.sdk.ui.theme.SuperinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class InstallMomentTest {
    @get:Rule val compose = createComposeRule()

    private val icon = AppIcon.Emoji("Z")

    @Test
    fun `shouldPlay needs a key and animators on`() {
        assertTrue(shouldPlay(animatorsEnabled = true, popKey = "todo"))
        assertFalse(shouldPlay(animatorsEnabled = true, popKey = null))
        assertFalse(shouldPlay(animatorsEnabled = false, popKey = "todo"))
    }

    @Test
    fun `at rest the tile is laid out like a plain AppTile`() {
        compose.setContent {
            SuperinTheme {
                Column {
                    AppTile(AppIcon.Emoji("Y"), AppAccent.Primary, 52.dp)
                    PoppingAppTile(icon, AppAccent.Primary, 52.dp, popKey = null)
                }
            }
        }
        val plain = compose.onNodeWithText("Y").getUnclippedBoundsInRoot()
        val popping = compose.onNodeWithText("Z").getUnclippedBoundsInRoot()
        assertEquals(plain.right - plain.left, popping.right - popping.left)
        assertEquals(plain.bottom - plain.top, popping.bottom - popping.top)
    }

    /** Sets [popKey] on a fresh tile, runs a few frames by hand, and reports the burst and the pop callbacks. */
    private fun popAndLook(): Pair<Boolean, Int> {
        var key by mutableStateOf<String?>(null)
        var popped = 0
        compose.setContent {
            SuperinTheme { PoppingAppTile(icon, AppAccent.Primary, 52.dp, key, onPopped = { popped++ }) }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            key = "todo"
            Snapshot.sendApplyNotifications()
        }
        compose.mainClock.advanceTimeBy(100)
        return compose.onAllNodesWithTag(SPARKLES_TAG).fetchSemanticsNodes().isNotEmpty() to popped
    }

    @Test
    fun `with animators on a new key bursts sparkles`() {
        val (sparkles, popped) = popAndLook()
        assertTrue(sparkles)
        assertEquals(0, popped) // still mid-pop
    }

    @Test
    fun `with animators off a new key bursts nothing and is popped at once`() {
        setDurationScale(0f)
        try {
            assertFalse(ValueAnimator.areAnimatorsEnabled())
            val (sparkles, popped) = popAndLook()
            assertFalse(sparkles)
            assertEquals(1, popped)
        } finally {
            setDurationScale(1f)
        }
    }

    @Test
    fun `a finished pop calls onPopped once`() {
        var key by mutableStateOf<String?>(null)
        var popped = 0
        compose.setContent {
            SuperinTheme { PoppingAppTile(icon, AppAccent.Primary, 52.dp, key, onPopped = { popped++ }) }
        }
        key = "todo"
        compose.waitForIdle()
        assertEquals(1, popped)
    }

    // The hidden static the system's "remove animations" setting ends up in. Reflective, so a
    // Robolectric bump may break it; the pure `shouldPlay` test backstops the rule if it does.
    private fun setDurationScale(scale: Float) {
        ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, scale)
    }
}
