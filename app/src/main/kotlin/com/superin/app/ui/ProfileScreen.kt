package com.superin.app.ui

import androidx.compose.runtime.Composable

/**
 * Temporary stub for the Hồ sơ tab: this task only rewires the shell's route from
 * "settings" to "profile" and needs something to compile and test against. Task 3
 * replaces this with the real profile screen and deletes both this file and
 * [SettingsScreen].
 */
@Composable
fun ProfileScreen(onSignOut: () -> Unit) {
    SettingsScreen(onSignOut)
}
