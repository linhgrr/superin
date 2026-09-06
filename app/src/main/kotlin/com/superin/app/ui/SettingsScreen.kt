package com.superin.app.ui

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.superin.app.R

/**
 * `tag` is empty for "follow the system language" — an empty LocaleListCompat
 * is how AppCompat is told to clear an app-specific override, not null.
 */
private data class LanguageOption(val tag: String, val labelRes: Int)

private val LANGUAGES = listOf(
    LanguageOption("", R.string.settings_language_system),
    LanguageOption("en", R.string.settings_language_en),
    LanguageOption("vi", R.string.settings_language_vi),
)

@Composable
fun SettingsScreen(onSignOut: () -> Unit = {}) {
    // Read once on entry: setApplicationLocales recreates the activity, so
    // this composable is rebuilt with the new value anyway.
    var selected by remember {
        mutableStateOf(AppCompatDelegate.getApplicationLocales().toLanguageTags())
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            stringResource(R.string.settings_language),
            style = MaterialTheme.typography.titleMedium,
        )
        LANGUAGES.forEach { option ->
            LanguageRow(option, selected) {
                selected = option.tag
                AppCompatDelegate.setApplicationLocales(
                    LocaleListCompat.forLanguageTags(option.tag),
                )
            }
        }
        TextButton(onClick = onSignOut) {
            Text(stringResource(R.string.settings_sign_out))
        }
    }
}

@Composable
private fun LanguageRow(option: LanguageOption, selected: String, onSelect: () -> Unit) {
    Row(
        Modifier.selectable(selected = selected == option.tag, onClick = onSelect)
            .padding(vertical = 8.dp),
    ) {
        RadioButton(selected = selected == option.tag, onClick = onSelect)
        Text(stringResource(option.labelRes), Modifier.padding(start = 8.dp))
    }
}
