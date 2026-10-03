package com.superin.app.chat

import android.animation.ValueAnimator
import android.content.res.Configuration.UI_MODE_NIGHT_YES
import android.text.format.DateUtils
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.R
import com.superin.app.billing.countText
import com.superin.app.billing.messagesResetMillis
import com.superin.app.routeForCard
import com.superin.app.store.PreviewAppEntry
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppRegistry
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AgentAvatar
import com.superin.platform.sdk.ui.AppGlyph
import com.superin.platform.sdk.ui.MascotArt
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.SuperinLoadMoreRow
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.colors
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.R as SdkR

/**
 * The Chat tab's integration half: the ViewModel's state collected here, its six
 * methods handed on as callbacks, so [ChatScreen] stays a pure function of that state.
 *
 * @param vm received, never created. It is Activity-scoped and hoisted into
 *   `MainActivity` because `openTab` pops without `saveState`, so a destination-scoped
 *   transcript would die on every tab switch -- see that function's KDoc.
 * @param bundled see [ChatScreen].
 * @param entitlement see [ChatScreen].
 */
@Composable
fun ChatRoute(
    vm: ChatViewModel,
    entitledAppIds: Set<String>?,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    entitlement: EntitlementOut?,
    onOpen: (route: String) -> Unit,
    onUpgrade: () -> Unit,
) {
    // On the way out, not on the way in: this ViewModel is Activity-scoped, so an entry-side
    // clear would still compose the stale row once before the effect ran -- and one frame is
    // all a live region needs to speak. Disposing leaves nothing to announce. A rotation
    // disposes this composition too and so drops the row as well: accepted, because after a
    // recreate nothing tells that failure apart from one that just happened, so showing it
    // again would be a claim the screen cannot support.
    //
    // In the Route because it is a fact about the *ViewModel's* lifetime against this
    // composition's, and an unconditional child of it, so it is composed and disposed at
    // exactly the moments the pre-split ChatScreen's was -- gate it and the moment the
    // error clears moves.
    //
    // What the gate holds, measured rather than assumed. `ChatScreenTest`'s "leaving the
    // screen takes a failed turn's message with it, but not the transcript" pins that the
    // clear happens on dispose at all: delete these three lines and it is the only one of
    // the file's 18 that fails. It does NOT pin that the Route is what owns the effect --
    // an `onLeave: () -> Unit` parameter on the Screen, with this DisposableEffect behind
    // it, keeps all 18 green, because the Screen is an unconditional child either way.
    // Route placement is the layering rule, not something a test can hold.
    DisposableEffect(Unit) {
        onDispose { vm.clearError() }
    }
    ChatScreen(
        state = vm.state.collectAsStateWithLifecycle().value,
        entitledAppIds = entitledAppIds,
        bundled = bundled,
        apps = apps,
        entitlement = entitlement,
        onOpen = onOpen,
        onUpgrade = onUpgrade,
        onSend = vm::send,
        onOpenHistory = vm::openHistory,
        onCloseHistory = vm::closeHistory,
        onSelectConversation = vm::loadConversation,
        onLoadMoreHistory = vm::loadMoreHistory,
        onLoadOlderMessages = vm::loadOlderMessages,
        onNewConversation = vm::newConversation,
        onComposerFocused = vm::composerFocusHandled,
    )
}

@Composable
fun ChatScreen(
    state: ChatUiState,
    entitledAppIds: Set<String>?,
    /**
     * The apps this build bundles: `appId` -> that plugin's [AppEntry]. Both facts a
     * card needs -- its keys are what [routeForCard] means by bundled, and an entry's
     * `iconRes` is the first choice in [com.superin.platform.sdk.ui.appIconOf]'s order.
     */
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    /**
     * The plan, or null while it is not known -- read as free. Premium drops the Upgrade
     * button (a Premium user at the cap has nothing to upgrade to); the message allowance
     * drives the low/out row above the composer.
     */
    entitlement: EntitlementOut?,
    onOpen: (route: String) -> Unit,
    onUpgrade: () -> Unit,
    onSend: (text: String) -> Unit,
    onOpenHistory: () -> Unit,
    onCloseHistory: () -> Unit,
    onSelectConversation: (conversationId: String) -> Unit,
    onLoadMoreHistory: () -> Unit,
    onLoadOlderMessages: () -> Unit,
    onNewConversation: () -> Unit,
    /** The composer took the focus [ChatUiState.focusComposer] asked for. */
    onComposerFocused: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    val composerFocus = remember { FocusRequester() }
    LaunchedEffect(state.focusComposer) {
        if (state.focusComposer) {
            composerFocus.requestFocus()
            onComposerFocused()
        }
    }
    val listState = rememberLazyListState()
    val premium = entitlement?.premiumActive == true
    val installed = remember(entitledAppIds, bundled, apps) { installedEntries(entitledAppIds, bundled, apps) }
    val status = chatStatus(state, installed?.size)

    // ChatViewModel appends the reply bubble empty and fills it as the events
    // arrive, so a turn briefly puts a message in this list with nothing in it at
    // all. Rendering that would still cost the list's 8.dp gap, so it is dropped
    // here rather than inside the bubble -- and the scroll target below has to be
    // an index into what is actually rendered, not into the transcript.
    //
    // `steps` counts: the backend emits a round's text AFTER that round's tool
    // events (server/agent/loop.py), so a first-round tool call leaves the bubble
    // steps-only for the whole time the call is running -- exactly the window the
    // spinner exists to fill. Remembered because the draft TextField recomposes
    // this whole screen on every keystroke.
    val visible = remember(state.messages) {
        state.messages.filter { it.text.isNotBlank() || it.cards.isNotEmpty() || it.steps.isNotEmpty() }
    }

    // Keep the newest bubble in view as the reply streams in.
    LaunchedEffect(visible.lastOrNull(), state.streaming) {
        if (visible.isNotEmpty()) listState.animateScrollToItem(visible.lastIndex)
    }

    // The sheet is a window of its own, so it sits outside the Column rather than
    // inside the transcript's layout. Null means closed -- see ChatUiState.history.
    state.history?.let { history ->
        ChatHistorySheet(
            history = history,
            onDismiss = onCloseHistory,
            onRetry = onOpenHistory,
            onSelect = onSelectConversation,
            onLoadMore = onLoadMoreHistory,
        )
    }

    // imePadding on the root, not on the composer: the composer is the last child
    // of a fillMaxSize Column, so lifting the whole column is what keeps the field
    // and its send button above the keyboard instead of behind it.
    Column(Modifier.fillMaxSize().imePadding()) {
        ChatTopBar(
            status = status,
            bundled = bundled,
            apps = apps,
            streaming = state.streaming,
            onHistory = onOpenHistory,
            onNewConversation = onNewConversation,
        )

        if (visible.isEmpty()) {
            // A turn always puts the user's own bubble in `visible` first, so this is
            // never the screen a streaming reply arrives on.
            // Only into an empty field: a starter chip must not discard text the user has
            // already typed (the empty state can be on screen with a non-blank draft).
            ChatEmptyState(onPrefill = { if (draft.isBlank()) draft = it }, modifier = Modifier.weight(1f))
        } else {
            val animateItems = ValueAnimator.areAnimatorsEnabled()
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(Spacing.base),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                if (state.messageCursor != null) {
                    item { SuperinLoadMoreRow(onLoadOlderMessages) }
                }
                item { DateDivider(visible.first().at) }
                items(visible, key = { it.displayKey }) { message ->
                    // ponytail: fade + placement only; the spec's 8 dp rise is skipped.
                    Box(if (animateItems) Modifier.animateItem() else Modifier) {
                        ChatBubble(
                            message,
                            entitledAppIds,
                            bundled,
                            apps,
                            onOpen,
                            thinking = state.streaming && message === visible.last() && message.text.isBlank(),
                        )
                    }
                }
                // No reply bubble yet: the user's own is the last visible message.
                if (state.streaming && visible.last().fromUser) {
                    item(key = "pending") {
                        Box(if (animateItems) Modifier.animateItem() else Modifier) { PendingTurn() }
                    }
                }
            }
        }

        // Not a dead end: when the allowance comes back, and -- unless the plan is already
        // Premium -- the way past it. Gone once that time has passed (the app sat in the
        // background across the reset): "available again: yesterday" would contradict itself.
        // Read at composition, so a return to the tab re-checks it; the next send re-asks.
        val quotaStillOut = state.quotaExhausted && (state.quotaResetsAt ?: Long.MAX_VALUE) > System.currentTimeMillis()
        // Before any send is refused, the plan's own count: from a tenth left (the owner's
        // threshold), and at none the refusal's own words. A refusal outranks it -- the count
        // was read after the last turn -- and it too is gone once its window resets. The server
        // stays the authority, so nothing here touches the composer.
        val allowanceResetsAt = remember(entitlement) { entitlement?.messagesResetMillis() }
        val remaining = entitlement?.remainingIfLow()
            ?.takeIf { allowanceResetsAt != null && allowanceResetsAt > System.currentTimeMillis() }
        // One row, picked once: at none left the count and a refusal say the same sentence, and
        // as two rows every retry at the cap cross-faded it into itself and announced it twice.
        val quotaLine = when {
            quotaStillOut -> QuotaLine(quotaExhaustedText(state.quotaResetsAt), out = true)
            remaining == 0 && allowanceResetsAt != null -> QuotaLine(quotaExhaustedText(allowanceResetsAt), out = true)
            remaining != null && allowanceResetsAt != null -> QuotaLine(
                pluralStringResource(
                    R.plurals.chat_quota_low,
                    remaining,
                    countText(remaining),
                    relativeTimeOf(allowanceResetsAt),
                ),
                out = false,
            )
            else -> null
        }
        // AnimatedContent keeps the outgoing row composed through its exit, so it fades with its
        // words. Keyed by kind, not text: 10 left becoming 9 updates in place, while a row that
        // comes, goes, or turns from low to out animates. No row is a full-width Spacer, not
        // nothing: sized 0x0, the size transform wiped a row in from the top-left corner.
        AnimatedContent(
            targetState = quotaLine,
            contentKey = { it?.out },
            transitionSpec = {
                (fadeIn() + expandVertically()) togetherWith (fadeOut() + shrinkVertically())
            },
            label = "quotaRow",
        ) { line ->
            when {
                line == null -> Spacer(Modifier.fillMaxWidth())
                line.out -> QuotaCard(line, premium, installed.orEmpty(), bundled, apps, onOpen, onUpgrade)
                else -> QuotaRow(line, premium, onUpgrade)
            }
        }
        // A live region because nothing else reports a failed turn: the status line above
        // goes back to "ready" without announcing and the typing indicator simply stops, so
        // silence here reads as a send that worked. Polite rather than Assertive because a
        // reply the user is already reading is worth more than this row -- Polite queues
        // behind that speech instead of cutting it off -- and `send` clears `error` before
        // it can be set again, so a run of failures announces once per turn, not per frame.
        AnimatedVisibility(visible = state.error != null) {
            val message = state.error
            if (message != null) {
                SuperinInlineError(message, modifier = Modifier.padding(horizontal = Spacing.screenMargin))
            }
        }

        ChatComposer(
            focusRequester = composerFocus,
            draft = draft,
            onDraftChange = { draft = it },
            streaming = state.streaming,
            onSend = {
                // Cleared unconditionally, which is today's behaviour and stays it: no
                // onSuccess continuation, because ChatViewModel.send has none -- it
                // no-ops on a blank draft or a turn already streaming, so there is
                // nothing for the field to hold on to.
                onSend(draft)
                draft = ""
            },
        )
    }
}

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
private fun ChatTopBar(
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
private fun appLabel(appId: String, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): String? =
    apps.firstOrNull { it.id == appId }?.name ?: bundled[appId]?.let { stringResource(it.titleRes) }

@Composable
private fun statusText(status: ChatStatus, bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): String =
    when (status) {
        is ChatStatus.Ready -> status.apps?.let { pluralStringResource(R.plurals.chat_status_ready, it, it) }
            ?: stringResource(R.string.chat_status_ready_plain)
        ChatStatus.Thinking -> stringResource(R.string.chat_thinking)
        is ChatStatus.Using -> {
            val appId = appIdOfTool(status.tool, bundled.keys + apps.map { it.id })
            stringResource(
                R.string.chat_status_using,
                appId?.let { appLabel(it, bundled, apps) } ?: status.tool,
            )
        }
    }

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
 * What the chat shows before there is anything to show.
 *
 * This is the app's landing screen and the first thing a new account sees, and it
 * was empty white space between the top bar and the composer -- every other list
 * screen here has an empty state (`apps_empty`, `chat_history_empty`,
 * `todo_empty`), and the one screen that opens on nothing had none.
 *
 * The three starter chips are static examples, not AI-generated: a tap prefills the
 * composer's draft (`onPrefill`) with the prompt and stops -- the user edits and
 * sends it themselves. That is the whole distinction from §9's dropped chips, which
 * were generated *after* a reply and so put words in the assistant's mouth; a fixed
 * example the user chooses to send puts words in no one's, and nothing behind it
 * needs a backend event. Prefill only, no focus grab: tapping fills the field, the
 * keyboard stays for the user's own tap -- the send button is what turns a filled
 * draft into a turn, exactly as a typed one.
 *
 * The second line still points at the Store in prose rather than with a button: the
 * Store is a tab one tap away in the bar below, and a button here would need a
 * tab-switch callback threaded through this screen for a journey the bar already makes.
 *
 * Restyled after AppsScreen's empty state rather than invented: icon, `bodyLarge`
 * line, quieter `bodyMedium` line, all centred; the chips stack below in one column
 * so a sentence-length label reads on its own line at 360dp.
 */
@Composable
private fun ChatEmptyState(onPrefill: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(Spacing.screenMargin),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painterResource(com.superin.platform.sdk.R.drawable.superin_ic_auto_awesome),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            stringResource(R.string.chat_empty_title),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Spacing.base),
        )
        Text(
            stringResource(R.string.chat_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = Spacing.sm),
        )
        Column(
            Modifier.padding(top = Spacing.base),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            StarterChip(
                R.string.chat_starter_remind,
                com.superin.platform.sdk.R.drawable.superin_ic_check_circle,
                onPrefill,
            )
            StarterChip(R.string.chat_starter_task, com.superin.platform.sdk.R.drawable.superin_ic_add_task, onPrefill)
            StarterChip(
                R.string.chat_starter_draft,
                com.superin.platform.sdk.R.drawable.superin_ic_add_comment,
                onPrefill,
            )
        }
    }
}

/**
 * One static starter prompt. The chip's accessible name is its label, so the leading
 * icon is decorative (`contentDescription = null`); `minimumInteractiveComponentSize`
 * gives the 32dp chip a 48dp touch target without stretching it, the same treatment
 * the top-bar actions and StoreScreen's filter chips get.
 */
@Composable
private fun StarterChip(@StringRes prompt: Int, @DrawableRes icon: Int, onPrefill: (String) -> Unit) {
    val text = stringResource(prompt)
    SuggestionChip(
        onClick = { onPrefill(text) },
        label = { Text(text) },
        icon = {
            Icon(
                painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(SuggestionChipDefaults.IconSize),
            )
        },
        shape = PillShape,
        modifier = Modifier.minimumInteractiveComponentSize(),
    )
}

/** The "Hôm nay, 14:32" strip above the first bubble. See [relativeTimeOf] for the format. */
@Composable
private fun DateDivider(at: Long) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            relativeTimeOf(at),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, PillShape)
                .padding(horizontal = Spacing.md, vertical = Spacing.xs),
        )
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
private fun quotaExhaustedText(resetsAt: Long?): String = if (resetsAt == null) {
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
private fun EntitlementOut.remainingIfLow(): Int? =
    (messagesLimit - messagesUsed).coerceAtLeast(0).takeIf { it <= messagesLimit / 10 }

/** What the quota row says, and its kind: [out] of messages, or only low on them. */
private data class QuotaLine(val text: String, val out: Boolean)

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
private fun QuotaRow(line: QuotaLine, premium: Boolean, onUpgrade: () -> Unit) {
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
private fun QuotaCard(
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
private fun InstalledAppChip(
    entry: AppEntry,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    onOpen: (route: String) -> Unit,
) {
    val colors = accentOf(entry.appId, bundled).colors()
    AssistChip(
        onClick = { onOpen(AppRegistry.routeOf(entry.appId)) },
        label = { Text(appLabel(entry.appId, bundled, apps) ?: stringResource(entry.titleRes)) },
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
private fun ChatComposer(
    focusRequester: FocusRequester,
    draft: String,
    onDraftChange: (String) -> Unit,
    streaming: Boolean,
    onSend: () -> Unit,
) {
    val canSend = !streaming && draft.isNotBlank()
    // One pill: the field and its send button share a surface, the button riding the field's
    // last line as it grows to six.
    Surface(
        modifier = Modifier.fillMaxWidth().padding(Spacing.screenMargin).heightIn(min = 56.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            TextField(
                value = draft,
                onValueChange = onDraftChange,
                modifier = Modifier
                    .weight(1f)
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
            FilledIconButton(
                onClick = onSend,
                enabled = canSend,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                ),
                // 40dp is the visual size; minimumInteractiveComponentSize() makes the
                // target 48dp without stretching the button.
                modifier = Modifier.padding(end = Spacing.xs).size(40.dp).minimumInteractiveComponentSize(),
            ) {
                Icon(
                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_send),
                    contentDescription = stringResource(R.string.cd_send),
                )
            }
        }
    }
}

private val PREVIEW_MESSAGES = listOf(
    ChatMessage("Nhắc tôi mua sữa chiều nay", fromUser = true),
    ChatMessage("Đã thêm **Mua sữa** vào danh sách của bạn.", fromUser = false),
)

/**
 * The transcript, in both schemes.
 *
 * `uiMode` rather than a `darkTheme` parameter, matching ChatMarkdown.kt's previews in
 * this same package and for its stated reason: what is under test is the
 * `isSystemInDarkTheme()` path the app itself takes.
 */
@Preview(name = "Chat", showBackground = true, widthDp = 360, heightDp = 640)
@Preview(name = "Chat, dark", showBackground = true, widthDp = 360, heightDp = 640, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ChatPreview() = ChatScreenPreview(ChatUiState(messages = PREVIEW_MESSAGES))

/** The `visible.isEmpty()` branch: a first-run account, before any turn. */
@Preview(name = "Chat, empty", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun ChatEmptyPreview() = ChatScreenPreview(ChatUiState())

/**
 * A turn in flight: the pending turn (thinking avatar and dots) under the user's bubble, and
 * both top-bar actions disabled -- switching or discarding a conversation mid-turn would
 * strand the stream. Only the user's own bubble is in `visible`, because the reply bubble is
 * appended empty and filtered out until the first event lands.
 */
@Preview(name = "Chat, streaming", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun ChatStreamingPreview() = ChatScreenPreview(
    ChatUiState(messages = PREVIEW_MESSAGES.take(1), streaming = true),
)

private val PREVIEW_CARDS = listOf(
    ChatCard(appId = "todo", title = "Mua sữa"),
    ChatCard(appId = "todo", title = "Gọi cho mẹ"),
)

/** A turn mid-call: the running step stays open under the apps row, with thinking dots. */
@Preview(name = "Chat, running step", showBackground = true, widthDp = 360, heightDp = 640)
@Preview(
    name = "Chat, running step, dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 640,
    uiMode = UI_MODE_NIGHT_YES,
)
@Composable
private fun ChatRunningStepPreview() = ChatScreenPreview(
    ChatUiState(
        messages = PREVIEW_MESSAGES.take(1) + ChatMessage(
            "",
            fromUser = false,
            steps = listOf(ToolStep("todo.add", ok = true), ToolStep("reminders.add")),
        ),
        streaming = true,
    ),
    apps = listOf(
        StoreAppOut(id = "todo", name = "Todo", icon = "", premium = false, installed = true, entitled = true),
        StoreAppOut(
            id = "reminders",
            name = "Reminders",
            icon = "",
            premium = false,
            installed = true,
            entitled = true,
        ),
    ),
    bundled = mapOf("todo" to PreviewAppEntry, "reminders" to PreviewAppEntry),
)

/** A finished turn: collapsed apps row, prose, and two results grouped under "Done". */
@Preview(name = "Chat, finished with two cards", showBackground = true, widthDp = 360, heightDp = 640)
@Preview(
    name = "Chat, finished with two cards, dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 640,
    uiMode = UI_MODE_NIGHT_YES,
)
@Composable
private fun ChatTwoCardsPreview() = ChatScreenPreview(
    ChatUiState(
        messages = PREVIEW_MESSAGES.take(1) + ChatMessage(
            "Đã thêm hai việc.",
            fromUser = false,
            steps = listOf(ToolStep("todo.add", ok = true), ToolStep("todo.add", ok = true)),
            cards = PREVIEW_CARDS,
        ),
    ),
    apps = listOf(
        StoreAppOut(id = "todo", name = "Todo", icon = "", premium = false, installed = true, entitled = true),
    ),
    bundled = mapOf("todo" to PreviewAppEntry),
)

/** A step the stream abandoned: pinned open, in the error colour. */
@Preview(name = "Chat, failed step", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun ChatFailedStepPreview() = ChatScreenPreview(
    ChatUiState(
        messages = PREVIEW_MESSAGES.take(1) + ChatMessage(
            "",
            fromUser = false,
            steps = listOf(ToolStep("todo.add", ok = false)),
        ),
    ),
    apps = listOf(
        StoreAppOut(id = "todo", name = "Todo", icon = "", premium = false, installed = true, entitled = true),
    ),
    bundled = mapOf("todo" to PreviewAppEntry),
)

/**
 * Both bottom rows at once, which is the point of one preview rather than two: they are
 * separate by design -- an exhausted plan is a paywall, a failed turn is a failure -- and
 * only seeing them stacked shows what the composer is pushed down by when they coincide.
 */
@Preview(name = "Chat, failed turn and quota", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun ChatErrorPreview() = ChatScreenPreview(
    ChatUiState(
        messages = PREVIEW_MESSAGES.take(1),
        error = UserMessage(R.string.chat_error_llm_unavailable),
        quotaExhausted = true,
        quotaResetsAt = 1_792_929_600_000L, // 2026-10-25T12:00Z: fixed, so the preview is too
    ),
)

/** The paywall card with two installed apps one tap away. */
@Preview(name = "Chat, quota exhausted with apps", showBackground = true, widthDp = 360, heightDp = 640)
@Preview(
    name = "Chat, quota exhausted with apps, dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 640,
    uiMode = UI_MODE_NIGHT_YES,
)
@Composable
private fun ChatQuotaAppsPreview() = ChatScreenPreview(
    ChatUiState(
        messages = PREVIEW_MESSAGES.take(1),
        quotaExhausted = true,
        quotaResetsAt = 4_070_908_800_000L, // 2099-01-01: far off, so the card never ages out
    ),
    apps = listOf(
        StoreAppOut(id = "todo", name = "Todo", icon = "", premium = false, installed = true, entitled = true),
        StoreAppOut(id = "notes", name = "Notes", icon = "", premium = false, installed = true, entitled = true),
    ),
    bundled = mapOf("todo" to PreviewAppEntry, "notes" to PreviewAppEntry),
)

/** A free plan with a tenth of its allowance left: the quieter row, before any refusal. */
@Preview(name = "Chat, allowance low", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun ChatAllowanceLowPreview() = ChatScreenPreview(
    ChatUiState(messages = PREVIEW_MESSAGES),
    EntitlementOut(
        premiumActive = false,
        premiumUntil = null,
        messagesUsed = 90,
        messagesLimit = 100,
        messagesResetAt = "2099-10-25T12:00:00Z", // far off, so the row never ages out of the preview
    ),
)

/** The history sheet open over a transcript -- `ChatUiState.history` non-null. */
@Preview(name = "Chat, history sheet", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun ChatHistoryPreview() = ChatScreenPreview(
    ChatUiState(
        messages = PREVIEW_MESSAGES,
        history = ScreenState.Data(
            ChatHistoryContent(
                items = listOf(
                    ConversationRow("c1", "Danh sách việc cần làm", System.currentTimeMillis()),
                    ConversationRow("c2", null, System.currentTimeMillis() - 86_400_000L),
                ),
                nextCursor = "c2",
            ),
        ),
    ),
)

/**
 * `Surface`, because ChatScreen's root Column paints no background of its own and
 * `showBackground` gives the preview a white one regardless of scheme -- so the dark
 * preview would otherwise draw dark-scheme content on white.
 */
@Composable
private fun ChatScreenPreview(
    state: ChatUiState,
    entitlement: EntitlementOut? = null,
    apps: List<StoreAppOut> = emptyList(),
    bundled: Map<String, AppEntry> = emptyMap(),
) {
    SuperinTheme {
        Surface {
            ChatScreen(
                state = state,
                entitledAppIds = apps.map { it.id }.toSet(),
                // Empty unless a preview is about the installed apps: the others exercise a
                // card's "app unknown" path rather than faking a catalogue, as ChatMarkdown's
                // BubblePreview does.
                bundled = bundled,
                apps = apps,
                entitlement = entitlement,
                onOpen = {},
                onUpgrade = {},
                onSend = {},
                onOpenHistory = {},
                onCloseHistory = {},
                onSelectConversation = {},
                onLoadMoreHistory = {},
                onLoadOlderMessages = {},
                onNewConversation = {},
                onComposerFocused = {},
            )
        }
    }
}
