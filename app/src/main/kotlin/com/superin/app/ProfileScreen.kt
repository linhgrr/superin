package com.superin.app

import android.content.Intent
import android.provider.Settings
import android.text.format.DateUtils
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.billing.MANAGE_SUBSCRIPTION_URL
import com.superin.app.billing.activeUntilText
import com.superin.app.billing.countText
import com.superin.app.billing.messagesResetMillis
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.ui.SettingsRow
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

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
 * A legal page on the backend, [page] being "privacy" or "terms". Each page carries both
 * languages under `#vi` and `#en`, and `legal_lang` picks the section the app is showing.
 * One helper for Profile's rows and the sign-in consent line, so the two cannot drift.
 */
@Composable
internal fun legalUrl(page: String): String =
    "${BuildConfig.SERVER_BASE_URL}/legal/$page#${stringResource(R.string.legal_lang)}"

/**
 * Profile's integration half. It started with one member: the app's language is a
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
 * Account deletion is owned by [ProfileViewModel], so it survives Activity recreation.
 * Opening Play's subscription center or a legal page goes through [LocalUriHandler], a
 * platform global too, so it is read here and the Screen only sees a callback. So is whether
 * notifications are on: after two denials Android stops asking, and the system settings
 * screen is then the only way back -- which is why it is re-read on every resume, the moment
 * the user returns from there.
 */
@Composable
fun ProfileRoute(
    vm: ProfileViewModel,
    onSignOut: () -> Unit,
    entitlement: EntitlementOut? = null,
    onUpgrade: () -> Unit = {},
) {
    // Read once on entry: setApplicationLocales recreates the activity, so
    // this composable is rebuilt with the new value anyway.
    var selected by remember {
        mutableStateOf(AppCompatDelegate.getApplicationLocales().toLanguageTags())
    }
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val notifications = remember(context) { NotificationManagerCompat.from(context) }
    // Read at once as well as on resume, so a tab opened with notifications off does not
    // first draw without the row and then slide it in.
    var notificationsEnabled by remember { mutableStateOf(notifications.areNotificationsEnabled()) }
    LifecycleResumeEffect(notifications) {
        notificationsEnabled = notifications.areNotificationsEnabled()
        onPauseOrDispose {}
    }
    val appearanceStore = remember(context) { AppearanceStore(context) }
    var appearance by remember { mutableStateOf(appearanceStore.load()) }
    val privacyUrl = legalUrl("privacy")
    val termsUrl = legalUrl("terms")
    // The Profile tab is recreated on every switch (see openTab), so re-read the persisted
    // identity on each entry -- same idiom as AppsRoute's refreshIfUnloaded.
    LaunchedEffect(Unit) { vm.refreshIdentity() }
    ProfileScreen(
        state = vm.state.collectAsStateWithLifecycle().value,
        selectedLanguage = selected,
        onSelectLanguage = { tag ->
            selected = tag
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
        },
        appearance = appearance,
        onSelectAppearance = { choice ->
            appearance = choice
            appearanceStore.save(choice)
            // Recreates the Activity, as the language switch does; the stored value is what survives.
            AppCompatDelegate.setDefaultNightMode(choice.nightMode)
        },
        entitlement = entitlement,
        onSignOut = onSignOut,
        onDeleteAccount = vm::deleteAccount,
        onClearDeleteError = vm::clearDeleteError,
        onUpgrade = onUpgrade,
        onManageSubscription = { uriHandler.openUri(MANAGE_SUBSCRIPTION_URL) },
        notificationsEnabled = notificationsEnabled,
        // minSdk 26 is this action's own API level, so there is no older fallback to carry.
        onOpenNotificationSettings = {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
        },
        onOpenPrivacy = { uriHandler.openUri(privacyUrl) },
        onOpenTerms = { uriHandler.openUri(termsUrl) },
    )
}

/**
 * @param selectedLanguage the tag in force, "" for "follow the system language" -- see
 *   [LanguageOption]. A parameter rather than a read of `AppCompatDelegate`, which is what
 *   makes this screen previewable at all; [ProfileRoute] owns both halves of that global.
 * @param entitlement the plan from `BillingUiState`; null (unknown) renders as free.
 * @param notificationsEnabled false shows the one row that leads back to the system setting.
 * @param versionName a parameter so a preview or a test can pin what the footer reads.
 * Account deletion arrives as state and callbacks, so this screen starts no integration work.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    state: ProfileUiState,
    selectedLanguage: String,
    onSelectLanguage: (tag: String) -> Unit,
    appearance: Appearance = Appearance.System,
    onSelectAppearance: (Appearance) -> Unit = {},
    entitlement: EntitlementOut? = null,
    onSignOut: () -> Unit = {},
    onDeleteAccount: () -> Unit = {},
    onClearDeleteError: () -> Unit = {},
    onUpgrade: () -> Unit = {},
    onManageSubscription: () -> Unit = {},
    notificationsEnabled: Boolean = true,
    onOpenNotificationSettings: () -> Unit = {},
    onOpenPrivacy: () -> Unit = {},
    onOpenTerms: () -> Unit = {},
    versionName: String = BuildConfig.VERSION_NAME,
) {
    // Saveable, because a rotation must not close a dialog the user deliberately opened.
    var confirming by rememberSaveable { mutableStateOf(false) }
    var choosingLanguage by rememberSaveable { mutableStateOf(false) }
    var choosingAppearance by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.deleteError) {
        if (state.deleteError != null) confirming = false
    }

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
                    val name = state.displayName?.takeIf { it.isNotBlank() }
                    val email = state.email?.takeIf { it.isNotBlank() }
                    if (name != null || email != null) {
                        // Decorative next to the visible name below, so cleared from
                        // semantics -- the initials would otherwise be read out before it.
                        Box(
                            Modifier
                                .size(56.dp)
                                .clearAndSetSemantics {}
                                .background(MaterialTheme.colorScheme.primaryFixed, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                initialsOf(name, email),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryFixed,
                            )
                        }
                        Column(Modifier.padding(start = Spacing.base)) {
                            Text(name ?: email!!, style = MaterialTheme.typography.titleMedium)
                            // Only when it adds something the name line does not already say.
                            if (email != null && email != name) {
                                Text(
                                    email,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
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
            }

            // Directly under identity, because the plan is what people open this tab for. Its
            // own entry point rather than a Store-tab-only affordance: a user who never opens
            // the Store still has to be able to find this. A subscriber sees their plan
            // instead of an offer to buy it again.
            PlanCard(entitlement, onUpgrade, onManageSubscription, Modifier.padding(top = Spacing.base))

            Text(
                stringResource(R.string.profile_section_settings),
                Modifier.padding(top = Spacing.lg),
                style = MaterialTheme.typography.titleSmall,
            )

            SettingsRow(
                headline = stringResource(R.string.settings_appearance),
                supporting = stringResource(appearance.labelRes),
                onClick = { choosingAppearance = true },
            )

            // One row naming the setting, not three radios under a generic header: "System
            // default" alone never said *what* follows the system.
            SettingsRow(
                headline = stringResource(R.string.settings_language),
                supporting = LANGUAGES.find { it.tag == selectedLanguage }?.let { stringResource(it.labelRes) },
                onClick = { choosingLanguage = true },
            )

            AnimatedVisibility(visible = !notificationsEnabled) {
                NotificationsOffCard(onOpenNotificationSettings)
            }

            // Under Settings rather than an "About" header of their own: sign-out follows
            // them, and would otherwise read as an "About" item.
            SettingsRow(stringResource(R.string.settings_privacy), onClick = onOpenPrivacy)
            SettingsRow(stringResource(R.string.settings_terms), onClick = onOpenTerms)

            // A row like the ones above it, not a TextButton: the button's own content padding
            // indented it past the text every other line starts at.
            SettingsRow(
                headline = stringResource(R.string.settings_sign_out),
                onClick = onSignOut,
                headlineColor = MaterialTheme.colorScheme.error,
            )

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
            AnimatedVisibility(visible = state.deleteError != null) {
                val message = state.deleteError
                if (message != null) {
                    SuperinInlineError(message)
                }
            }

            Text(
                stringResource(R.string.profile_version, versionName),
                Modifier.fillMaxWidth().padding(top = Spacing.xl),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }

    // `|| state.deleting` and not `confirming` alone: the request outlives this composition
    // (it belongs to [ProfileViewModel]) and it is the ViewModel's flag that says so, so
    // an Activity recreated mid-DELETE has to be told to put the modal back. Without it
    // the screen comes back with the dialog gone, no spinner, and every control live --
    // including a delete button that starts nothing, because `deleting` is still true --
    // while the request the user is waiting on is still out.
    if (confirming || state.deleting) {
        DeleteAccountDialog(
            deleting = state.deleting,
            onConfirm = {
                onClearDeleteError()
                onDeleteAccount()
            },
            onDismiss = { confirming = false },
        )
    }

    if (choosingLanguage) {
        LanguageDialog(
            selected = selectedLanguage,
            onSelect = { tag ->
                // Closed BEFORE the pick is applied: applying it recreates the Activity, and a
                // saved `true` would put this dialog straight back up on the other side.
                choosingLanguage = false
                if (tag != selectedLanguage) onSelectLanguage(tag)
            },
            onDismiss = { choosingLanguage = false },
        )
    }

    if (choosingAppearance) {
        AppearanceDialog(
            selected = appearance,
            onSelect = { choice ->
                // Closed BEFORE the pick is applied: it recreates the Activity, and a saved `true`
                // would put this dialog straight back up on the other side.
                choosingAppearance = false
                if (choice != appearance) onSelectAppearance(choice)
            },
            onDismiss = { choosingAppearance = false },
        )
    }
}

private val Appearance.labelRes
    get() = when (this) {
        Appearance.System -> R.string.settings_appearance_system
        Appearance.Light -> R.string.settings_appearance_light
        Appearance.Dark -> R.string.settings_appearance_dark
    }

@Composable
private fun AppearanceDialog(selected: Appearance, onSelect: (Appearance) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_appearance)) },
        text = {
            Column(Modifier.selectableGroup()) {
                Appearance.entries.forEach { option ->
                    RadioChoiceRow(stringResource(option.labelRes), option == selected) { onSelect(option) }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/**
 * M3's simple dialog: tapping an option is the choice, so there is nothing to confirm, only
 * a way out. The options are a selectable group, so TalkBack announces them as one set.
 */
@Composable
private fun LanguageDialog(selected: String, onSelect: (tag: String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_language)) },
        text = {
            Column(Modifier.selectableGroup()) {
                LANGUAGES.forEach { option ->
                    RadioChoiceRow(stringResource(option.labelRes), selected == option.tag) { onSelect(option.tag) }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/**
 * Reminders and Todo pushes silently never arrive while notifications are off, so this is
 * the one settings line in a card. The neutral container the other Profile cards use, with
 * only the headline in error: tertiary was green here and read as "all fine", and an error
 * container would be a second danger beside the delete card.
 */
@Composable
private fun NotificationsOffCard(onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.sm)
            .semantics { role = Role.Button },
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(Spacing.base)) {
            Text(
                stringResource(R.string.settings_notifications_off),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
            )
            Text(
                stringResource(R.string.settings_notifications_off_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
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
 * The request lives in ProfileViewModel, so recreating this dialog cannot cancel it.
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

/**
 * The plan, its message allowance, and the one action that goes with the plan -- stacked,
 * with the action under the text and never beside it: beside it, "Active until …" had a
 * third of the row and wrapped to four lines on a Pixel 4 (F-B3). Manage is the button Play
 * policy requires a subscriber be able to find; everyone else gets the upgrade.
 *
 * The text reads as one stop to TalkBack, the button as its own.
 *
 * @param entitlement null (not asked yet, or the ask failed) renders as free and without the
 *   usage lines: with no numbers there is nothing to show.
 */
@Composable
private fun PlanCard(
    entitlement: EntitlementOut?,
    onUpgrade: () -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val premium = entitlement?.takeIf { it.premiumActive }
    Card(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(Spacing.base)) {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(stringResource(R.string.profile_plan_title), style = MaterialTheme.typography.titleSmall)
                val planRes = if (premium != null) R.string.store_badge_premium else R.string.profile_plan_free
                val plan = stringResource(planRes)
                val until = premium?.let { activeUntilText(it.premiumUntil) }
                Text(
                    if (until != null) stringResource(R.string.profile_plan_detail, plan, until) else plan,
                    Modifier.padding(top = Spacing.xs),
                )
                AnimatedVisibility(visible = entitlement != null) {
                    if (entitlement != null) AllowanceLines(entitlement)
                }
            }
            if (premium != null) {
                TextButton(onClick = onManage, modifier = Modifier.padding(top = Spacing.sm)) {
                    Text(stringResource(R.string.billing_manage))
                }
            } else {
                TextButton(onClick = onUpgrade, modifier = Modifier.padding(top = Spacing.sm)) {
                    Icon(
                        painterResource(com.superin.platform.sdk.R.drawable.superin_ic_auto_awesome),
                        contentDescription = null,
                    )
                    Text(stringResource(R.string.profile_upgrade), Modifier.padding(start = Spacing.sm))
                }
            }
        }
    }
}

/**
 * "AI messages: 11 of 2,000 used", its bar, and when it resets. `used` can pass `limit` just
 * after a downgrade: the line says so as it is, and the bar stops at full.
 */
@Composable
private fun AllowanceLines(entitlement: EntitlementOut) {
    val used = entitlement.messagesUsed
    val limit = entitlement.messagesLimit
    Column {
        Text(
            stringResource(R.string.profile_messages_used, countText(used), countText(limit)),
            Modifier.padding(top = Spacing.sm),
            style = MaterialTheme.typography.bodyMedium,
        )
        val fraction by animateFloatAsState(
            (used.toFloat() / limit.coerceAtLeast(1)).coerceIn(0f, 1f),
            label = "allowanceUsed",
        )
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().padding(top = Spacing.xs))
        // Absolute, in the device's zone: this card is read at leisure, not against a clock.
        // Time and date apart, each in its slot of the string: vi's combined format opens with
        // "lúc" of its own, which read "Làm mới lúc lúc 7:00 …" (F-Q1).
        entitlement.messagesResetMillis()?.let { at ->
            val context = LocalContext.current
            val time = DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_TIME)
            val date = DateUtils.formatDateTime(
                context,
                at,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH,
            )
            Text(
                stringResource(R.string.profile_messages_reset, time, date),
                Modifier.padding(top = Spacing.xs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RadioChoiceRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = Spacing.sm))
    }
}

/**
 * Avatar initials: the first letter of up to the first two words of [name], uppercased;
 * the email's first letter when the name is blank. Pure presentation of dynamic data, so
 * no string resource. Callers pass the already blank-filtered name/email.
 */
private fun initialsOf(name: String?, email: String?): String {
    val words = name?.split(' ')?.filter { it.isNotBlank() }.orEmpty()
    return if (words.isNotEmpty()) {
        words.take(2).joinToString("") { it.first().uppercase() }
    } else {
        email?.firstOrNull()?.uppercase().orEmpty()
    }
}

@Preview(name = "Profile, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ProfileScreenPreviewLight() = ProfileScreenPreview(darkTheme = false)

@Preview(name = "Profile, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ProfileScreenPreviewDark() = ProfileScreenPreview(darkTheme = true)

/**
 * The language row naming a choice other than "System" -- only previewable because the
 * selection arrives as a parameter, not from a process-global that answers "" wherever there
 * is no Activity.
 */
@Preview(name = "Profile, Vietnamese selected", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ProfileScreenPreviewSelected() = ProfileScreenPreview(darkTheme = false, selectedLanguage = "vi")

/** The fallback: a session with no persisted identity yet -- the generic icon + "signed in". */
@Preview(name = "Profile, appearance Dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ProfileScreenPreviewAppearanceDark() = ProfileScreenPreview(darkTheme = true, appearance = Appearance.Dark)

@Preview(name = "Profile, no identity", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ProfileScreenPreviewNoIdentity() = ProfileScreenPreview(darkTheme = false, state = ProfileUiState())

/** A free plan partway through its allowance: the usage lines, and the upgrade under them. */
@Preview(name = "Profile, free plan", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ProfileScreenPreviewFree() = ProfileScreenPreview(
    darkTheme = false,
    entitlement = EntitlementOut(
        premiumActive = false,
        premiumUntil = null,
        messagesUsed = 11,
        messagesLimit = 100,
        messagesResetAt = "2026-10-04T00:00:00+00:00",
    ),
)

/** A subscriber: the plan status in place of "Upgrade to Premium". */
@Preview(name = "Profile, Premium", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ProfileScreenPreviewPremium() = ProfileScreenPreview(
    darkTheme = false,
    entitlement = EntitlementOut(
        premiumActive = true,
        premiumUntil = "2026-10-25T12:00:00+00:00",
        messagesUsed = 11,
        messagesLimit = 2000,
        messagesResetAt = "2026-10-04T00:00:00+00:00",
    ),
)

/** The way back after the permission prompt has stopped appearing. */
@Preview(name = "Profile, notifications off", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun ProfileScreenPreviewNotificationsOff() =
    ProfileScreenPreview(darkTheme = false, notificationsEnabled = false)

@Composable
private fun ProfileScreenPreview(
    darkTheme: Boolean,
    selectedLanguage: String = "",
    state: ProfileUiState = ProfileUiState(displayName = "Ada Lovelace", email = "ada@example.com"),
    entitlement: EntitlementOut? = null,
    notificationsEnabled: Boolean = true,
    appearance: Appearance = Appearance.System,
) {
    SuperinTheme(darkTheme = darkTheme) {
        ProfileScreen(
            appearance = appearance,
            state = state,
            selectedLanguage = selectedLanguage,
            onSelectLanguage = {},
            entitlement = entitlement,
            notificationsEnabled = notificationsEnabled,
        )
    }
}

/** The dialog with a radio checked on a row other than "System". */
@Preview(name = "Language dialog", showBackground = true, widthDp = 360)
@Composable
private fun LanguageDialogPreview() {
    SuperinTheme {
        LanguageDialog(selected = "vi", onSelect = {}, onDismiss = {})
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
