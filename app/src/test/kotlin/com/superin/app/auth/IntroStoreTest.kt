package com.superin.app.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class IntroStoreTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun `a fresh store has not seen the intro`() = assertFalse(IntroStore(context).seen())

    @Test
    fun `marking it seen sticks, across a new store over the same context`() {
        IntroStore(context).markSeen()

        assertTrue(IntroStore(context).seen())
    }
}
