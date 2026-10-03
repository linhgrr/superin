package com.superin.app.store

import android.animation.ValueAnimator
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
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

    @Test
    fun `with animators off a new key neither scales nor bursts`() {
        setDurationScale(0f)
        try {
            assertFalse(ValueAnimator.areAnimatorsEnabled())
            var key by mutableStateOf<String?>(null)
            compose.setContent {
                SuperinTheme { PoppingAppTile(icon, AppAccent.entries.first(), 52.dp, popKey = key) }
            }
            val before = compose.onNodeWithText("Z").getUnclippedBoundsInRoot()
            key = "todo"
            compose.waitForIdle()
            assertEquals(before, compose.onNodeWithText("Z").getUnclippedBoundsInRoot())
        } finally {
            setDurationScale(1f)
        }
    }

    // The hidden static the system's "remove animations" setting ends up in.
    private fun setDurationScale(scale: Float) {
        ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, scale)
    }
}
