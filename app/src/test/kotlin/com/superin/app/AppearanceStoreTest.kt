package com.superin.app

import android.app.UiModeManager
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AppearanceStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `a fresh device follows the system`() = assertEquals(Appearance.System, AppearanceStore(context).load())

    @Test
    fun `a choice survives a new store`() {
        AppearanceStore(context).save(Appearance.Dark)
        assertEquals(Appearance.Dark, AppearanceStore(context).load())
    }

    @Test
    fun `an unknown stored value falls back to the system`() {
        context.getSharedPreferences("superin_appearance", Context.MODE_PRIVATE)
            .edit().putString("appearance", "sepia").commit()
        assertEquals(Appearance.System, AppearanceStore(context).load())
    }

    @Test
    fun `applying a choice sets the platform night mode as well as AppCompat's`() {
        val uiMode = context.getSystemService(UiModeManager::class.java)

        applyAppearance(context, Appearance.Light)
        assertEquals(UiModeManager.MODE_NIGHT_NO, shadowOf(uiMode).applicationNightMode)
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.getDefaultNightMode())

        applyAppearance(context, Appearance.Dark)
        assertEquals(UiModeManager.MODE_NIGHT_YES, shadowOf(uiMode).applicationNightMode)

        applyAppearance(context, Appearance.System)
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, shadowOf(uiMode).applicationNightMode)
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, AppCompatDelegate.getDefaultNightMode())
    }

    @Test
    fun `each choice maps to its night mode`() {
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, Appearance.System.nightMode)
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO, Appearance.Light.nightMode)
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, Appearance.Dark.nightMode)
    }
}
