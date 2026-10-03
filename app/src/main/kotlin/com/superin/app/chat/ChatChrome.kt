package com.superin.app.chat

import android.text.format.DateUtils
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AgentAvatar
import com.superin.platform.sdk.ui.AppGlyph
import com.superin.platform.sdk.ui.MascotArt
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.colors
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.R as SdkR

/**
 * Superin's identity strip: its avatar, its name, a live [status] line, and the two actions
 * that switch or discard the conversation.
 *
 * Both actions are disabled while [streaming]: switching or discarding a conversation
 * mid-turn would strand the in-flight stream, and the turn ends on its own within seconds.
 *
 * The status line is a polite live region: it is how a screen reader hears that Superin
 * started or finished working, and Polite queues behind a reply being read.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatTopBar(
    status: ChatStatus,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    streaming: Boolean,
    onHistory: () -> Unit,
    onNewConversation: () -> Unit,
) {
    TopAppBar(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AgentAvatar(thinking = streaming, size = 32.dp, contentDescription = null)
                Column(Modifier.padding(start = Spacing.sm)) {
                    Text(stringResource(SdkR.string.superin_agent_name), style = MaterialTheme.typography.titleMedium)
                    Text(
                        statusText(status, bundled, apps),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        actions = {
            TopBarAction(
                icon = com.superin.platform.sdk.R.drawable.superin_ic_history,
                // The sheet's own title doubles as this button's description: they name
                // the same thing, and two strings for one noun drift.
                description = R.string.chat_history_title,
                enabled = !streaming,
                onClick = onHistory,
            )
            TopBarAction(
                icon = com.superin.platform.sdk.R.drawable.superin_ic_add_comment,
                description = R.string.cd_new_conversation,
                enabled = !streaming,
                onClick = onNewConversation,
            )
        },
    )
}

/** The app's catalogue name, else its plugin's own [AppEntry.titleRes], else null when nothing claims [appId]. */
@Composable
internal fun appLabel(appId: String, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): String? =
    apps.firstOrNull { it.id == appId }?.name ?: bundled[appId]?.let { stringResource(it.titleRes) }

@Composable
internal fun statusText(status: ChatStatus, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): String =
    when (status) {
        is ChatStatus.Ready -> status.apps?.let { pluralStringResource(R.plurals.chat_status_ready, it, it) }
            ?: stringResource(R.string.chat_status_ready_plain)
        ChatStatus.Thinking -> stringResource(R.string.chat_thinking)
        is ChatStatus.Using -> usingText(status.tool, bundled, apps)
    }

/** "Using Todo" for a running [tool]: the status line and the running step say it the same way. */
@Composable
internal fun usingText(tool: String, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): String {
    val appId = appIdOfTool(tool, bundled.keys + apps.map { it.id })
    return stringResource(R.string.chat_status_using, appId?.let { appLabel(it, bundled, apps) } ?: tool)
}

/** [appLabel] for an app known to be bundled, so there is always a name. */
@Composable
internal fun entryLabel(entry: AppEntry, apps: List<StoreAppOut>): String =
    apps.firstOrNull { it.id == entry.appId }?.name ?: stringResource(entry.titleRes)

/**
 * A 40dp top-bar icon button inside a 48dp touch target.
 *
 * The tint is set through [IconButtonDefaults] rather than on the [Icon]: an explicit
 * `tint` overrides the disabled content colour too, so a disabled action would still
 * be drawn as if it were live.
 */
@Composable
private fun TopBarAction(@DrawableRes icon: Int, @StringRes description: Int, enabled: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        modifier = Modifier.size(40.dp).minimumInteractiveComponentSize(),
    ) {
        Icon(painterResource(icon), contentDescription = stringResource(description))
    }
}

/**
 * "Hôm nay, 14:32" for a moment, in the in-app locale.
 *
 * Shared by the transcript's date divider and the history sheet's rows so the two agree.
 * [DateUtils.getRelativeDateTimeString] is correct across midnight by construction and
 * localises "Today"/"Yesterday"/an absolute date itself, which a `chat_date_divider`
 * resource fed a bare time did not: it hard-coded the word "Today", so a transcript left
 * open across midnight labelled yesterday's messages Today.
 */
@Composable
internal fun relativeTimeOf(at: Long): String = DateUtils.getRelativeDateTimeString(
    LocalContext.current,
    at,
    DateUtils.DAY_IN_MILLIS,
    DateUtils.WEEK_IN_MILLIS,
    0,
).toString()

/**
 * The paywall line, with when the allowance comes back if the refusal said -- through
 * [relativeTimeOf], so a near reset reads "Today, 15:00" / "Tomorrow, 09:00" and only a far
 * one an absolute date, always with the time: the window is not calendar-aligned, so the
 * reset can land at any hour.
 */
@Composable
internal fun quotaExhaustedText(resetsAt: Long?): String = if (resetsAt == null) {
    stringResource(R.string.chat_quota_exhausted)
} else {
    stringResource(R.string.chat_quota_exhausted_until, relativeTimeOf(resetsAt))
}

/**
 * What is left of this plan's allowance when that is a tenth of the limit or less -- 0 when
 * none is, which `used` past `limit` after a downgrade also reads as -- or null above that.
 * Integer division, as the owner set it: the free plan's 100 warns from 10 left, Premium's
 * 2,000 from 200.
 */
internal fun EntitlementOut.remainingIfLow(): Int? =
    (messagesLimit - messagesUsed).coerceAtLeast(0).takeIf { it <= messagesLimit / 10 }

/** What the quota row says, and its kind: [out] of messages, or only low on them. */
internal data class QuotaLine(val text: String, val out: Boolean)

/**
 * One line above the composer about the plan's allowance and -- unless the plan is already
 * Premium -- the way past it. Error-coloured when [QuotaLine.out], quieter when only low.
 *
 * Polite live region for the reason the failed-turn row is one: this row is how a refused
 * send -- or a count about to be refused -- reports itself, and silence reads as success.
 * Unlike that row it is not cleared on leaving, so it speaks again on each return to the tab
 * -- accepted: a plan's cap outlives the visit, a failed turn does not.
 */
@Composable
internal fun QuotaRow(line: QuotaLine, premium: Boolean, onUpgrade: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            line.text,
            color = if (line.out) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (!premium) {
            TextButton(onClick = onUpgrade) {
                Text(stringResource(R.string.action_upgrade))
            }
        }
    }
}

/**
 * The paywall as a card: Superin looking sorry, when the allowance returns, one chip per
 * installed app -- the apps keep working without Superin, so they stay one tap away -- and
 * Upgrade unless the plan is already Premium. The line is the same polite live region the
 * low row is, for the same reason: it is how a refused send reports itself.
 */
@Composable
internal fun QuotaCard(
    line: QuotaLine,
    premium: Boolean,
    installed: List<AppEntry>,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    onOpen: (route: String) -> Unit,
    onUpgrade: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin, vertical = Spacing.xs),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(Spacing.base), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            MascotArt(MascotPose.Oops, Modifier.size(56.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(
                    line.text,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (installed.isNotEmpty()) {
                    Text(
                        stringResource(R.string.chat_quota_apps_still_work),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        installed.forEach { entry -> InstalledAppChip(entry, bundled, apps, onOpen) }
                    }
                }
                if (!premium) {
                    TextButton(onClick = onUpgrade, modifier = Modifier.align(Alignment.End)) {
                        Text(stringResource(R.string.action_upgrade))
                    }
                }
            }
        }
    }
}

@Composable
internal fun InstalledAppChip(
    entry: AppEntry,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    onOpen: (route: String) -> Unit,
) {
    val colors = accentOf(entry.appId, bundled).colors()
    AssistChip(
        onClick = { onOpen(AppRegistry.routeOf(entry.appId)) },
        label = { Text(entryLabel(entry, apps)) },
        leadingIcon = {
            Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                AppGlyph(
                    appIconOf(entry.appId, bundled, apps.firstOrNull { it.id == entry.appId }?.icon),
                    tint = colors.onContainer,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        },
        colors = AssistChipDefaults.assistChipColors(
            containerColor = colors.container,
            labelColor = colors.onContainer,
        ),
        shape = PillShape,
        modifier = Modifier.minimumInteractiveComponentSize(),
    )
}

@Composable
internal fun ChatComposer(
    focusRequester: FocusRequester,
    draft: TextFieldValue,
    onDraftChange: (TextFieldValue) -> Unit,
    streaming: Boolean,
    appsKnown: Boolean,
    onOpenApps: () -> Unit,
    onSend: () -> Unit,
) {
    val canSend = !streaming && draft.text.isNotBlank()
    // One pill: the field and its send button share a surface, the button riding the field's
    // last line as it grows to six.
    Surface(
        modifier = Modifier.fillMaxWidth().padding(Spacing.screenMargin).heightIn(min = 56.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        // One line: everything centred in the pill. Taller: the buttons ride the last line.
        // The field's shortest height seen is its one-line height: taller than that = wrapped.
        var oneLinePx by remember { mutableIntStateOf(Int.MAX_VALUE) }
        var multiline by remember { mutableStateOf(false) }
        Row(verticalAlignment = if (multiline) Alignment.Bottom else Alignment.CenterVertically) {
            // Not while the catalogue is unanswered: the sheet would claim "no apps" for what is only unknown.
            // Each button sits in a 56dp box: that is the last-line row it stays centred in once
            // the field grows past one line.
            Box(Modifier.height(56.dp).padding(start = Spacing.xs), contentAlignment = Alignment.Center) {
                IconButton(onClick = onOpenApps, enabled = !streaming && appsKnown) {
                    Icon(
                        painterResource(com.superin.platform.sdk.R.drawable.superin_ic_add),
                        contentDescription = stringResource(R.string.cd_open_apps),
                    )
                }
            }
            TextField(
                value = draft,
                onValueChange = onDraftChange,
                modifier = Modifier
                    .weight(1f)
                    .onSizeChanged {
                        // An empty field is one line by definition: re-anchors a draft restored already wrapped.
                        oneLinePx = if (draft.text.isEmpty()) it.height else minOf(oneLinePx, it.height)
                        multiline = it.height > oneLinePx
                    }
                    .focusRequester(focusRequester)
                    // Hardware Enter sends; Shift+Enter falls through and inserts a newline.
                    .onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && e.key == Key.Enter && !e.isShiftPressed) {
                            if (canSend) onSend()
                            true
                        } else {
                            false
                        }
                    },
                placeholder = { Text(stringResource(R.string.chat_input_placeholder)) },
                maxLines = 6,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
                // The server is the only authority on quota, and the client's
                // cached quotaExhausted must never become a lock on the feature --
                // only an in-flight turn disables the input.
                enabled = !streaming,
            )
            Box(Modifier.height(56.dp).padding(end = Spacing.xs), contentAlignment = Alignment.Center) {
                // M3's default: a 40dp circle inside a 48dp touch target.
                FilledIconButton(
                    onClick = onSend,
                    enabled = canSend,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                    ),
                ) {
                    Icon(
                        painterResource(com.superin.platform.sdk.R.drawable.superin_ic_send),
                        contentDescription = stringResource(R.string.cd_send),
                    )
                }
            }
        }
    }
}
