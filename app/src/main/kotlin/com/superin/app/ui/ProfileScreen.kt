package com.superin.app.ui

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.superin.app.R
import com.superin.platform.sdk.ui.theme.Spacing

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(onSignOut: () -> Unit = {}) {
    // Read once on entry: setApplicationLocales recreates the activity, so
    // this composable is rebuilt with the new value anyway.
    var selected by remember {
        mutableStateOf(AppCompatDelegate.getApplicationLocales().toLanguageTags())
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(stringResource(R.string.profile_title)) })

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screenMargin),
        ) {
            Card(
                Modifier.fillMaxWidth().padding(top = Spacing.base),
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Row(
                    Modifier.padding(Spacing.base),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painterResource(com.superin.platform.sdk.R.drawable.superin_ic_account_circle),
                        contentDescription = null,
                        modifier = Modifier.size(56.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        stringResource(R.string.profile_signed_in),
                        Modifier.padding(start = Spacing.base),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }

            Text(
                stringResource(R.string.profile_section_settings),
                Modifier.padding(top = Spacing.lg),
                style = MaterialTheme.typography.titleSmall,
            )

            LANGUAGES.forEach { option ->
                LanguageRow(option, selected) {
                    selected = option.tag
                    AppCompatDelegate.setApplicationLocales(
                        LocaleListCompat.forLanguageTags(option.tag),
                    )
                }
            }

            TextButton(
                onClick = onSignOut,
                modifier = Modifier.padding(top = Spacing.lg),
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Icon(
                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_logout),
                    contentDescription = null,
                )
                Text(
                    stringResource(R.string.settings_sign_out),
                    Modifier.padding(start = Spacing.sm),
                )
            }
        }
    }
}

@Composable
private fun LanguageRow(option: LanguageOption, selected: String, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(
                selected = selected == option.tag,
                role = Role.RadioButton,
                onClick = onSelect,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected == option.tag, onClick = null)
        Text(stringResource(option.labelRes), Modifier.padding(start = Spacing.sm))
    }
}
