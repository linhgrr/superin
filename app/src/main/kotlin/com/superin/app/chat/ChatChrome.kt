package com.superin.app.chat

import android.text.format.DateUtils
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.superin.app.FloatingCircleEdgeInset
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AccessoryField
import com.superin.platform.sdk.ui.AgentAvatar
import com.superin.platform.sdk.ui.AppTile
import com.superin.platform.sdk.ui.FloatingCircleButton
import com.superin.platform.sdk.ui.FloatingTouchHeight
import com.superin.platform.sdk.ui.MascotArt
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.frosted
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedEnabled
import com.superin.platform.sdk.R as SdkR

private val HeaderAvatarSize = 52.dp
private val PillHeight = 32.dp
private val PillChevronSize = 14.dp

/** How far a new status rises into the pill as it fades in. */
private val StatusRise = 5.dp

/** How far Chat's floating controls reach below the shell's top chrome: the avatar, then the pill's touch row. */
internal val ChatControlsHeight = HeaderAvatarSize + FloatingTouchHeight

/** The centre column's side inset: past a circle's touch box, plus a gap, so a long status never runs under it. */
private val CentreInset = FloatingCircleEdgeInset + FloatingTouchHeight + Spacing.sm

/**
 * Chat's top (spec §3): no app bar. History on the left, New chat on the right -- both disabled
 * while [streaming], since switching or discarding a conversation mid-turn would strand the stream
 * -- and between them the 3D avatar, bobbing while Superin works, over the "Superin ›" pill.
 */
@Composable
internal fun ChatTopControls(
    status: ChatStatus,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    streaming: Boolean,
    appsKnown: Boolean,
    onHistory: () -> Unit,
    onNewConversation: () -> Unit,
    onOpenApps: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth()) {
        FloatingCircleButton(
            SdkR.drawable.superin_ic_history,
            // The sheet's own title doubles as this button's description: two strings for one noun drift.
            contentDescription = stringResource(R.string.chat_history_title),
            onClick = onHistory,
            modifier = Modifier.align(Alignment.TopStart).padding(start = FloatingCircleEdgeInset),
            enabled = !streaming,
        )
        FloatingCircleButton(
            SdkR.drawable.superin_ic_add_comment,
            contentDescription = stringResource(R.string.cd_new_conversation),
            onClick = onNewConversation,
            modifier = Modifier.align(Alignment.TopEnd).padding(end = FloatingCircleEdgeInset),
            enabled = !streaming,
        )
        Column(
            Modifier.align(Alignment.TopCenter).padding(horizontal = CentreInset),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AgentAvatar(
                thinking = streaming,
                size = HeaderAvatarSize,
                // The pill below says "Superin"; the avatar saying it too would be read twice.
                contentDescription = null,
                modifier = Modifier.background(SuperinTheme.colors.tintSoft, CircleShape),
            )
            // Disabled, not dimmed, while the catalogue is unanswered (the "+"'s rule): it still reads the status.
            SuperinPill(statusText(status, bundled, apps), enabled = appsKnown, onClick = onOpenApps)
        }
    }
}

/**
 * "Superin ›" (spec decision 4): opens the Apps sheet, and is the polite live region that tells a
 * screen reader Superin started or finished working -- Polite queues behind a reply being read.
 */
@Composable
private fun SuperinPill(text: String, enabled: Boolean, onClick: () -> Unit) {
    val c = SuperinTheme.colors
    Box(
        // M3's order: the 48 dp row first, so the ripple and focus ring stay on the 32 dp pill and
        // the touch target reaches the row by touch-bounds expansion.
        Modifier
            .minimumInteractiveComponentSize()
            .clip(PillShape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = stringResource(R.string.cd_open_apps),
                onClick = onClick,
            )
            .semantics { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.height(PillHeight).frosted(PillShape).padding(horizontal = Spacing.base),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            // A new status fades in rising a few dp as the old one fades out above it, and the size
            // transform eases the pill's width between the two -- the pill's animateContentSize.
            // Shrinks before the chevron does: a long "Đang dùng …" ellipsizes, the "›" stays.
            val rise = with(LocalDensity.current) { StatusRise.roundToPx() }
            AnimatedContent(
                targetState = text,
                modifier = Modifier.weight(1f, fill = false),
                transitionSpec = {
                    (fadeIn(Motion.fast()) + slideInVertically(Motion.fast()) { rise }) togetherWith
                        (fadeOut(Motion.fast()) + slideOutVertically(Motion.fast()) { -rise }) using
                        SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
                },
                contentAlignment = Alignment.CenterStart,
                label = "pillStatus",
            ) { status ->
                Text(
                    status,
                    style = MaterialTheme.typography.titleSmall,
                    color = c.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // The outgoing words only fade on screen: in the merged live node they would make it
                    // "Superin Thinking…", and TalkBack would read the status twice.
                    modifier = if (status == text) Modifier else Modifier.clearAndSetSemantics {},
                )
            }
            Icon(
                painterResource(SdkR.drawable.superin_ic_chevron_right),
                contentDescription = null,
                tint = c.label2,
                modifier = Modifier.size(PillChevronSize),
            )
        }
    }
}

/**
 * A list row that fades and places in with the app's motion: the transcript's and the history
 * sheet's. With [exits] false a removed row goes at once instead of fading -- the transcript's
 * pending turn, which fading out lingered as a ghost under the reply. ponytail: fade + placement
 * only; the spec's 8 dp rise is skipped.
 */
internal fun LazyItemScope.rowMotion(exits: Boolean = true): Modifier = Modifier.animateItem(
    fadeInSpec = Motion.fast(),
    placementSpec = Motion.medium(IntOffset.VisibilityThreshold),
    fadeOutSpec = if (exits) Motion.fast() else null,
)

/**
 * An opaque card under a status line that floats in the accessory over the transcript: text never
 * sits on translucent chrome (spec §4 Snackbars). Horizontal only: SuperinInlineError pads its own
 * row vertically, so the caller adds the vertical gap where its content has none (QuotaRow).
 */
@Composable
internal fun Modifier.chatNotice(): Modifier =
    background(SuperinTheme.colors.card, MaterialTheme.shapes.large).padding(horizontal = Spacing.base)

/** The plugin's own [AppEntry.titleRes] when bundled, else the app's catalogue name, else null when nothing claims [appId]. */
@Composable
internal fun appLabel(appId: String, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): String? =
    bundled[appId]?.let { stringResource(it.titleRes) } ?: apps.firstOrNull { it.id == appId }?.name

@Composable
internal fun statusText(status: ChatStatus, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): String =
    when (status) {
        ChatStatus.Ready -> stringResource(SdkR.string.superin_agent_name)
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
internal fun entryLabel(entry: AppEntry): String = stringResource(entry.titleRes)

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
        Modifier.fillMaxWidth().padding(bottom = Spacing.sm).chatNotice().padding(vertical = Spacing.sm),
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
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm),
        color = SuperinTheme.colors.card,
        shape = MaterialTheme.shapes.large,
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
    AssistChip(
        onClick = { onOpen(AppRegistry.routeOf(entry.appId)) },
        label = { Text(entryLabel(entry)) },
        // The hue stays on the tile: a hue is decorative identity, never the label's background.
        leadingIcon = {
            AppTile(
                appIconOf(entry.appId, bundled, apps.firstOrNull { it.id == entry.appId }?.icon),
                accentOf(entry.appId, bundled),
                AssistChipDefaults.IconSize,
            )
        },
        shape = PillShape,
        modifier = Modifier.minimumInteractiveComponentSize(),
    )
}

/**
 * The composer (spec §3): the "+" circle that opens the Apps sheet, the capsule field growing to
 * six lines, and on its last line a mic while the draft is blank and the device can listen
 * ([onDictate] non-null) -- otherwise the send circle.
 */
@Composable
internal fun ChatComposer(
    focusRequester: FocusRequester,
    draft: TextFieldValue,
    onDraftChange: (TextFieldValue) -> Unit,
    streaming: Boolean,
    appsKnown: Boolean,
    onOpenApps: () -> Unit,
    onSend: () -> Unit,
    onDictate: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val canSend = !streaming && draft.text.isNotBlank()
    AccessoryField(
        value = draft,
        onValueChange = onDraftChange,
        placeholder = stringResource(R.string.chat_input_placeholder),
        modifier = modifier,
        fieldModifier = Modifier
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
        // The server is the only authority on quota, and the client's cached quotaExhausted must
        // never become a lock on the feature -- only an in-flight turn disables the input.
        enabled = !streaming,
        leading = {
            // Not while the catalogue is unanswered: the sheet would claim "no apps" for what is only unknown.
            FloatingCircleButton(
                SdkR.drawable.superin_ic_add,
                contentDescription = stringResource(R.string.cd_open_apps),
                onClick = onOpenApps,
                enabled = !streaming && appsKnown,
            )
        },
        // The field swaps these itself: the mic while the draft is blank, send once there are words.
        emptyTrailing = onDictate?.let { dictate ->
            {
                IconButton(
                    onClick = dictate,
                    enabled = !streaming,
                    colors = IconButtonDefaults.iconButtonColors(contentColor = SuperinTheme.colors.label2)
                        .animatedEnabled(!streaming),
                ) {
                    Icon(
                        painterResource(SdkR.drawable.superin_ic_mic),
                        contentDescription = stringResource(R.string.cd_dictate),
                    )
                }
            }
        },
        trailing = {
            // M3's default: a 40 dp circle inside a 48 dp touch target.
            FilledIconButton(
                onClick = onSend,
                enabled = canSend,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                ).animatedEnabled(canSend),
            ) {
                Icon(
                    painterResource(SdkR.drawable.superin_ic_send),
                    contentDescription = stringResource(R.string.cd_send),
                )
            }
        },
    )
}
