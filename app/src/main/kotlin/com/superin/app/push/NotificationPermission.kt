package com.superin.app.push

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/**
 * Asks POST_NOTIFICATIONS (API 33+) when it is not granted yet -- when it matters, never at launch (spec §4.1).
 * The returned lambda is true when it launched the dialog, and then [onAnswered] runs from its result, granted or
 * denied; false when there was nothing to ask.
 */
@Composable
fun rememberNotificationPermissionAsk(onAnswered: () -> Unit = {}): () -> Boolean {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onAnswered() }
    return remember(context, launcher) {
        {
            if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                true
            } else {
                false
            }
        }
    }
}
