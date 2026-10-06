package com.superin.app.chat

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.util.Locale

/**
 * The system speech UI (spec §3 Mic): free-form, in the app's language. The system records, so the
 * app needs no RECORD_AUDIO; the manifest's `<queries>` lets this resolve on API 30+.
 */
internal fun speechIntent(locale: Locale): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag())

/** The best transcription, or null when the user backed out or nothing was heard. */
internal fun spokenText(resultCode: Int, data: Intent?): String? = data?.takeIf { resultCode == Activity.RESULT_OK }
    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
    ?.firstOrNull()
    ?.takeIf { it.isNotBlank() }

/** [spoken] after what is already typed, one space between, the cursor at the end. It never sends. */
internal fun appendDictation(draft: TextFieldValue, spoken: String): TextFieldValue {
    val typed = draft.text.trimEnd()
    val text = if (typed.isEmpty()) spoken else "$typed $spoken"
    return TextFieldValue(text, TextRange(text.length))
}

/**
 * Starts the system recognizer and hands its words to [onText]; null when this device has none,
 * which hides the mic. Called by the Route: a launcher is a platform effect, and the Screen only
 * receives the words.
 */
@Composable
internal fun rememberSpeechInput(onText: (String) -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    // The in-app language (AppCompat per-app locales land in the configuration), not the device's.
    val locale = LocalConfiguration.current.locales[0]
    val intent = remember(locale) { speechIntent(locale) }
    var available by remember(intent) { mutableStateOf(intent.resolveActivity(context.packageManager) != null) }
    // A recognizer installed or removed while the app was away is picked up on return.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        available = intent.resolveActivity(context.packageManager) != null
    }
    val latest by rememberUpdatedState(onText)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        spokenText(it.resultCode, it.data)?.let(latest)
    }
    if (!available) return null
    return {
        try {
            launcher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            // Resolved at the last resume; a recognizer removed since is a tap that does nothing, not a crash.
        }
    }
}
