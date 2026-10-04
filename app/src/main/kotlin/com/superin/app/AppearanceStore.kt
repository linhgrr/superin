package com.superin.app

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate

/**
 * The user's Light / Dark / System choice (spec §7), applied as AppCompat's night mode so the
 * system bars, platform dialogs and `isSystemInDarkTheme()` all follow it. Device-level, like the
 * intro flag: its own file, never cleared at sign-out.
 */
enum class Appearance(val nightMode: Int) {
    System(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    Light(AppCompatDelegate.MODE_NIGHT_NO),
    Dark(AppCompatDelegate.MODE_NIGHT_YES),
}

/**
 * Applies [appearance] to the whole process. AppCompat's night mode covers the Activity, but on
 * Android 12+ the system splash follows the platform's per-app night mode instead, so a Light
 * choice under a Dark system would flash a dark splash on every cold start. Both are set.
 */
fun applyAppearance(context: Context, appearance: Appearance) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(UiModeManager::class.java).setApplicationNightMode(
            when (appearance) {
                Appearance.System -> UiModeManager.MODE_NIGHT_AUTO
                Appearance.Light -> UiModeManager.MODE_NIGHT_NO
                Appearance.Dark -> UiModeManager.MODE_NIGHT_YES
            },
        )
    }
    AppCompatDelegate.setDefaultNightMode(appearance.nightMode)
}

class AppearanceStore(context: Context) {
    private val prefs = context.getSharedPreferences("superin_appearance", Context.MODE_PRIVATE)

    fun load(): Appearance =
        prefs.getString(KEY, null)?.let { stored -> Appearance.entries.firstOrNull { it.name == stored } }
            ?: Appearance.System

    fun save(appearance: Appearance) {
        prefs.edit().putString(KEY, appearance.name).apply()
    }

    private companion object {
        const val KEY = "appearance"
    }
}
