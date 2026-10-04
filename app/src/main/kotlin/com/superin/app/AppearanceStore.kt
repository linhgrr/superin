package com.superin.app

import android.content.Context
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
