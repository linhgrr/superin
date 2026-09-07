package com.superin.app.ui

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.superin.app.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.resolve
import com.superin.platform.sdk.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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

/**
 * @param onDeleteAccount deletes the account server-side and ends the session, or throws.
 *   `suspend`, unlike the fire-and-forget [onSignOut], because `AuthService.deleteAccount`
 *   deliberately does not swallow failures: somebody has to catch one, and the only place
 *   that can do anything with it is the screen that shows the message. The shell still owns
 *   the graph — it hands over the call, not a scope.
 */
@Composable
fun SettingsScreen(onSignOut: () -> Unit = {}, onDeleteAccount: suspend () -> Unit = {}) {
    // Read once on entry: setApplicationLocales recreates the activity, so
    // this composable is rebuilt with the new value anyway.
    var selected by remember {
        mutableStateOf(AppCompatDelegate.getApplicationLocales().toLanguageTags())
    }
    var confirming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<UserMessage?>(null) }
    val scope = rememberCoroutineScope()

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
        // A rule and the error palette between the two: "sign out" and "delete account"
        // are one tap apart and only one of them is recoverable, so they must not read as
        // a pair of equivalent ways to leave.
        HorizontalDivider(Modifier.padding(vertical = 16.dp))
        TextButton(
            onClick = { confirming = true },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) {
            Text(stringResource(R.string.settings_delete_account))
        }
        // Under the button that failed, and inline rather than replacing the screen: the
        // user is still signed in and the next thing they may want is the same button
        // again. Same shape as ChatScreen's error row, down to the AnimatedVisibility.
        AnimatedVisibility(visible = deleteError != null) {
            val message = deleteError
            if (message != null) {
                Text(
                    stringResource(R.string.error_prefix, message.resolve()),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        }
    }

    if (confirming) {
        DeleteAccountDialog(
            deleting = deleting,
            onConfirm = {
                deleting = true
                // Clear the previous attempt in the same frame that starts this one, so a
                // stale failure never sits under a fresh spinner (StoreViewModel.mutate).
                deleteError = null
                scope.launch {
                    try {
                        onDeleteAccount()
                        // Success needs no state reset: deleteAccount cleared the token
                        // store, so MainActivity has already swapped this whole shell for
                        // the sign-in screen.
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        deleteError = e.toUserMessage()
                        deleting = false
                        confirming = false
                    }
                }
            },
            onDismiss = { confirming = false },
        )
    }
}

/**
 * The confirmation step. A distinct label and the error colour are the whole of it: this
 * deletes one personal account the owner can re-create by signing in with Google again,
 * so a type-the-word gate would be borrowed from irrecoverable org-scale deletions and
 * would put an untranslatable English word in a Vietnamese dialog.
 *
 * @param deleting request in flight. Nothing dismisses the dialog while it is true — not
 *   the buttons, not a back press, not an outside tap. The modality is load-bearing: it
 *   is what keeps the tab bar out of reach, and a tab switch would dispose this screen and
 *   cancel the DELETE mid-flight, which is the one outcome with no honest message.
 *
 * ponytail: a rotation still disposes it and cancels the request, and the retry then meets
 * a 401 on an already-deleted account. Lifting the call into a ViewModel is the fix if that
 * shows up in the wild; it is not worth a ViewModel, a factory and a state class today.
 */
@Composable
private fun DeleteAccountDialog(deleting: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = { if (!deleting) onDismiss() },
        title = { Text(stringResource(R.string.settings_delete_account)) },
        text = { Text(stringResource(R.string.settings_delete_account_warning)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = !deleting,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                // Beside the label, not instead of it: a spinner-only button is a button
                // with no accessible name. LocalContentColor so the spinner dims with the
                // label it sits next to, rather than staying vivid primary beside it.
                Text(stringResource(R.string.settings_delete_account_confirm))
                if (deleting) {
                    CircularProgressIndicator(
                        Modifier.padding(start = 8.dp).size(16.dp),
                        color = LocalContentColor.current,
                        strokeWidth = 2.dp,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !deleting) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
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
