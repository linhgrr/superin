package com.superin.app.chat

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ChatSpeechTest {
    private fun value(text: String) = TextFieldValue(text, TextRange(text.length))

    @Test fun `dictation fills an empty draft, or joins typed text with one space, cursor at the end`() {
        assertEquals(value("mua sữa"), appendDictation(TextFieldValue(""), "mua sữa"))
        assertEquals(value("thêm mua sữa"), appendDictation(TextFieldValue("thêm  "), "mua sữa"))
    }

    @Test fun `only an OK result with words is heard, and the best guess wins`() {
        val words = Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf("mua sữa", "mưa sữa"))
        assertEquals("mua sữa", spokenText(Activity.RESULT_OK, words))
        assertNull(spokenText(Activity.RESULT_CANCELED, words))
        assertNull(spokenText(Activity.RESULT_OK, null))
        val blank = Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf(" "))
        assertNull(spokenText(Activity.RESULT_OK, blank))
    }

    @Test fun `the intent asks for free-form speech in the given language`() {
        val intent = speechIntent(Locale.forLanguageTag("vi-VN"))
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, intent.action)
        assertEquals(
            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL),
        )
        assertEquals("vi-VN", intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
    }
}
