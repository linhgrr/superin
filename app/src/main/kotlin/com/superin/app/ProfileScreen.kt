package com.superin.app

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * `tag` is empty for "follow the system language" — an empty LocaleListCompat
 * is how AppCompat is told to clear an app-specific override, not null.
 * [ProfileRoute] is where that call is made; this screen only carries the tag.
 */
private data class LanguageOption(val tag: String, val labelRes: Int)

private val LANGUAGES = listOf(
    LanguageOption("", R.string.settings_language_system),
    LanguageOption("en", R.string.settings_language_en),
    LanguageOption("vi", R.string.settings_language_vi),
)

/**
 * Profile's integration half, and it exists for one member: the app's language is a
 * process-global that `AppCompatDelegate` reads and writes, and writing it recreates the
 * Activity. Reading and writing that is integration however few lines it takes, so the
 * read, the write and the optimistic local copy all live here.
 *
 * What it buys is at the bottom of this file. [ProfileScreen] takes the selection as a
 * plain `String`, so a checked radio on a non-default row is previewable; from inside a
 * composable that asks `AppCompatDelegate` it is not. Measured under Robolectric: with no
 * `AppCompatDelegate` registered, `getApplicationLocales()` does not throw -- it silently
 * answers "" -- which is why `ProfileScreenTest`'s locale test has to stand an
 * `AppCompatActivity` up first, and why a `@Preview`, which has no Activity at all, could
 * only ever have rendered the "System" row checked.
 *
 * The delete flow deliberately stays in the screen; see [ProfileScreen] for why, and
 * [DeleteAccountDialog] for the ceiling that decision accepts.
 *
 * @param onDeleteAccount see [ProfileScreen] -- passed straight through.
 */
@Composable
fun ProfileRoute(onSignOut: () -> Unit, onDeleteAccount: suspend () -> Unit, onUpgrade: () -> Unit = {}) {
    // Read once on entry: setApplicationLocales recreates the activity, so
    // this composable is rebuilt with the new value anyway.
    var selected by remember {
        mutableStateOf(AppCompatDelegate.getApplicationLocales().toLanguageTags())
    }
    ProfileScreen(
        selectedLanguage = selected,
        onSelectLanguage = { tag ->
            selected = tag
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
        },
        onSignOut = onSignOut,
        onDeleteAccount = onDeleteAccount,
        onUpgrade = onUpgrade,
    )
}

/**
 * @param selectedLanguage the tag in force, "" for "follow the system language" -- see
 *   [LanguageOption]. A parameter rather than a read of `AppCompatDelegate`, which is what
 *   makes this screen previewable at all; [ProfileRoute] owns both halves of that global.
 * @param onDeleteAccount suspending, unlike the fire-and-forget [onSignOut], because it
 *   is the one action here whose failure the user has to see: `AuthService.deleteAccount`
 *   deliberately does not swallow one, so somebody has to catch it and the only place
 *   that can do anything with it is the screen that shows the message. The shell still
 *   owns the graph — it hands over the call, not a scope.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    selectedLanguage: String,
    onSelectLanguage: (tag: String) -> Unit,
    onSignOut: () -> Unit = {},
    onDeleteAccount: suspend () -> Unit = {},
    onUpgrade: () -> Unit = {},
) {
    var confirming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<UserMessage?>(null) }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(stringResource(R.string.profile_title)) })

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screenMargin)
                // Inside the scroll, so it is the content's end margin: the column no
                // longer ends in a text button carrying its own content padding.
                .padding(bottom = Spacing.xl),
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
                LanguageRow(option, selectedLanguage) { onSelectLanguage(option.tag) }
            }

            // Its own entry point rather than a Store-tab-only affordance: a user who
            // never opens the Store still has to be able to find this.
            TextButton(
                onClick = onUpgrade,
                modifier = Modifier.padding(top = Spacing.lg),
            ) {
                Icon(
                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_auto_awesome),
                    contentDescription = null,
                )
                Text(
                    stringResource(R.string.profile_upgrade),
                    Modifier.padding(start = Spacing.sm),
                )
            }

            TextButton(
                onClick = onSignOut,
                modifier = Modifier.padding(top = Spacing.base),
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

            // Sign-out is already error-coloured, so colour can no longer be the thing
            // that says "only one of these is recoverable" -- and a divider between two
            // red buttons would still leave two red buttons. Containment does it
            // instead: sign-out is one more line in the settings list a thumb is already
            // travelling down, and this is a bounded surface the list does not continue
            // into, so a slip cannot land here. An error-tinted *container* and not a
            // filled error Button, because M3 emphasis means importance -- the loudest
            // control on the screen would be the one nobody came for.
            Card(
                Modifier.fillMaxWidth().padding(top = Spacing.xl),
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
            ) {
                TextButton(
                    onClick = { confirming = true },
                    modifier = Modifier.padding(Spacing.sm),
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Icon(
                        painterResource(com.superin.platform.sdk.R.drawable.superin_ic_delete),
                        contentDescription = null,
                    )
                    Text(
                        stringResource(R.string.settings_delete_account),
                        Modifier.padding(start = Spacing.sm),
                    )
                }
            }

            // Inline rather than replacing the screen: the account is still there and the
            // user is still signed in, so the next thing they may want is this same
            // button. Outside the card above, where `error` on `surface` is the pair the
            // palette's contrast test actually pins.
            //
            // A live region because the modal has just closed and this row is the only
            // report of the outcome the user was waiting on -- without it TalkBack says
            // nothing whatever about a delete that failed.
            AnimatedVisibility(visible = deleteError != null) {
                val message = deleteError
                if (message != null) {
                    SuperinInlineError(message)
                }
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
 *   is what keeps the tab bar out of reach, and a tab switch would pop this destination,
 *   dispose the screen and cancel the DELETE mid-flight, which is the one outcome with
 *   no honest message.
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
                // label it sits next to.
                Text(stringResource(R.string.settings_delete_account_confirm))
                if (deleting) {
                    CircularProgressIndicator(
                        Modifier.padding(start = Spacing.sm).size(16.dp),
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

@Preview(name = "Profile, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ProfileScreenPreviewLight() = ProfileScreenPreview(darkTheme = false)

@Preview(name = "Profile, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ProfileScreenPreviewDark() = ProfileScreenPreview(darkTheme = true)

/**
 * The only way to see a radio checked on a row other than "System" without a device: the
 * selection arrives as a parameter now, where before it came from a process-global that
 * answers "" wherever there is no Activity.
 */
@Preview(name = "Profile, Vietnamese selected", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ProfileScreenPreviewSelected() = ProfileScreenPreview(darkTheme = false, selectedLanguage = "vi")

@Composable
private fun ProfileScreenPreview(darkTheme: Boolean, selectedLanguage: String = "") {
    SuperinTheme(darkTheme = darkTheme) {
        ProfileScreen(selectedLanguage = selectedLanguage, onSelectLanguage = {})
    }
}

@Preview(name = "Delete dialog", showBackground = true, widthDp = 360)
@Composable
private fun DeleteDialogPreview() = DeleteAccountDialogPreview(deleting = false)

/**
 * The branch a device only reaches on a slow network: the spinner beside the confirm
 * label, and both buttons dead so nothing can dismiss the dialog out from under a DELETE
 * whose outcome the user still needs.
 */
@Preview(name = "Delete dialog, in flight", showBackground = true, widthDp = 360)
@Composable
private fun DeleteDialogDeletingPreview() = DeleteAccountDialogPreview(deleting = true)

@Composable
private fun DeleteAccountDialogPreview(deleting: Boolean) {
    SuperinTheme {
        DeleteAccountDialog(deleting = deleting, onConfirm = {}, onDismiss = {})
    }
}
