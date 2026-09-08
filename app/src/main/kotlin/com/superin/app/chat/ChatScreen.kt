package com.superin.app.chat

import android.content.ClipData
import android.content.res.Configuration.UI_MODE_NIGHT_YES
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.AppGlyph
import com.superin.app.R
import com.superin.app.appIconOf
import com.superin.app.routeForCard
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinEmpty
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.SuperinLoadMoreRow
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.launch
import java.util.Date

/**
 * The Chat tab's integration half: the ViewModel's state collected here, its six
 * methods handed on as callbacks, so [ChatScreen] stays a pure function of that state.
 *
 * @param vm received, never created. It is Activity-scoped and hoisted into
 *   `MainActivity` because `openTab` pops without `saveState`, so a destination-scoped
 *   transcript would die on every tab switch -- see that function's KDoc.
 * @param bundled see [ChatScreen].
 */
@Composable
fun ChatRoute(
    vm: ChatViewModel,
    entitledAppIds: Set<String>?,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    onOpen: (route: String) -> Unit,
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
        onOpen = onOpen,
        onSend = vm::send,
        onOpenHistory = vm::openHistory,
        onCloseHistory = vm::closeHistory,
        onSelectConversation = vm::loadConversation,
        onLoadMoreHistory = vm::loadMoreHistory,
        onNewConversation = vm::newConversation,
    )
}

@Composable
fun ChatScreen(
    state: ChatUiState,
    entitledAppIds: Set<String>?,
    /**
     * The apps this build bundles: `appId` -> that plugin's [AppEntry]. Both facts a
     * card needs -- its keys are what [routeForCard] means by bundled, and an entry's
     * `iconRes` is the first choice in [appIconOf]'s order.
     */
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    onOpen: (route: String) -> Unit,
    onSend: (text: String) -> Unit,
    onOpenHistory: () -> Unit,
    onCloseHistory: () -> Unit,
    onSelectConversation: (conversationId: String) -> Unit,
    onLoadMoreHistory: () -> Unit,
    onNewConversation: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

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
    LaunchedEffect(visible.size, state.streaming) {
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
            streaming = state.streaming,
            onHistory = onOpenHistory,
            onNewConversation = onNewConversation,
        )

        if (visible.isEmpty()) {
            // A turn always puts the user's own bubble in `visible` first, so this is
            // never the screen a streaming reply arrives on.
            ChatEmptyState(Modifier.weight(1f))
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(Spacing.base),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                item { DateDivider(visible.first().at) }
                items(visible) { message -> ChatBubble(message, entitledAppIds, bundled, apps, onOpen) }
                if (state.streaming) {
                    item { TypingIndicator() }
                }
            }
        }

        AnimatedVisibility(visible = state.quotaExhausted) {
            Text(
                stringResource(R.string.chat_quota_exhausted),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin, vertical = Spacing.xs),
            )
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
 * Assistant identity strip: the avatar and the assistant's name -- since §4.2's
 * revision the only place either appears, the per-reply badge having gone -- a live
 * status line, and the two actions that switch or discard the conversation.
 *
 * Both actions are disabled while [streaming]. That is not decoration standing in
 * for a message: switching or discarding a conversation mid-turn would strand the
 * in-flight stream, and the turn ends on its own within seconds.
 *
 * The status line is wired to [streaming] rather than reading "Sẵn sàng trợ giúp"
 * forever -- a status that never changes is decoration, not status.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatTopBar(streaming: Boolean, onHistory: () -> Unit, onNewConversation: () -> Unit) {
    TopAppBar(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(36.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(com.superin.platform.sdk.R.drawable.superin_ic_auto_awesome),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                }
                Column(Modifier.padding(start = Spacing.sm)) {
                    Text(stringResource(R.string.chat_title), style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.tertiary, CircleShape))
                        Text(
                            stringResource(
                                if (streaming) R.string.chat_thinking else R.string.chat_status_ready,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = Spacing.xs),
                        )
                    }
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
 * Two lines and no suggestion chips. §9 dropped the design's chips because no
 * event backs them, and a chip that fabricates a prompt puts words in the user's
 * mouth as well as the assistant's. The second line points at the Store in prose
 * rather than with a button: the Store is a tab one tap away in the bar below, and
 * a button here would need a tab-switch callback threaded through this screen for
 * a journey the bar already makes.
 *
 * Restyled after AppsScreen's empty state rather than invented: icon, `bodyLarge`
 * line, quieter `bodyMedium` line, all centred.
 */
@Composable
private fun ChatEmptyState(modifier: Modifier = Modifier) {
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
    }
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
private fun relativeTimeOf(at: Long): String = DateUtils.getRelativeDateTimeString(
    LocalContext.current,
    at,
    DateUtils.DAY_IN_MILLIS,
    DateUtils.WEEK_IN_MILLIS,
    0,
).toString()

/**
 * Formats a bubble's [ChatMessage.at] for display, following the device's
 * 12/24-hour setting rather than a hard-coded pattern. The formatter is
 * remembered per composition -- it is immutable once built and reading the
 * system setting on every recomposition would be wasted work.
 */
@Composable
private fun timeOf(at: Long): String {
    val context = LocalContext.current
    val format = remember(context) { DateFormat.getTimeFormat(context) }
    return format.format(Date(at))
}

/**
 * The history sheet: every conversation this account has, newest first.
 *
 * Four states, all reachable and all rendered: [ScreenContent] decides between loading,
 * error over a retry, and the list, and this composable decides between the empty state (a
 * first-run user genuinely has none) and the list. This sheet draws its own inline error --
 * [ScreenState.Data.error] -- in its own slot before that empty/list branch, for a row tap
 * or a "load more" that failed, because neither is a reason to blank a list the user is
 * still reading; the same slot also covers an empty list that carries an error.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatHistorySheet(
    history: ScreenState<ChatHistoryContent>,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onSelect: (conversationId: String) -> Unit,
    onLoadMore: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin)) {
            Text(stringResource(R.string.chat_history_title), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(Spacing.sm))

            // Error line first, then the empty/list branch -- so a Data carrying both an
            // empty list and an error still shows the message, rather than the empty
            // state silently outranking it. Matches TodoScreen's canonical draw order
            // (Task 6); this sheet used to check emptiness first and drop the error for
            // that combination.
            ScreenContent(history, onRetry = onRetry) { content, error ->
                // No horizontal modifier: ChatHistorySheet's Column above already insets
                // every child, unlike StoreScreen's root, which is why StoreScreen passes
                // one of its own into SuperinInlineError.
                error?.let { SuperinInlineError(it) }

                if (content.items.isEmpty()) {
                    SuperinEmpty(stringResource(R.string.chat_history_empty))
                } else {
                    ChatHistoryList(content, onSelect, onLoadMore)
                }
            }
        }
    }
}

@Composable
private fun ChatHistoryList(
    content: ChatHistoryContent,
    onSelect: (conversationId: String) -> Unit,
    onLoadMore: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxWidth()) {
        items(content.items, key = { it.id }) { conversation ->
            ChatHistoryRow(conversation, onSelect)
        }
        // Only while the server says there is another page. Cursor, not page number --
        // same idiom TodoViewModel.loadMore uses.
        if (content.nextCursor != null) {
            item { SuperinLoadMoreRow(onLoadMore) }
        }
    }
}

@Composable
private fun ChatHistoryRow(conversation: ConversationRow, onSelect: (conversationId: String) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { onSelect(conversation.id) }
            .padding(vertical = Spacing.md),
    ) {
        // The title is nullable -- the backend titles a conversation from its first turn,
        // so one that never got that far has none. A blank row would be
        // untappable-looking and indistinguishable from its neighbours.
        Text(
            conversation.title?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.chat_history_untitled),
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            relativeTimeOf(conversation.updatedAtMillis),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// internal, not private: ChatMarkdown.kt's previews render this rather than
// MarkdownBubbleText, so that the card colour and padding are part of what
// they check.
@Composable
internal fun ChatBubble(
    message: ChatMessage,
    entitledAppIds: Set<String>?,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    onOpen: (route: String) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            Modifier.fillMaxWidth(0.85f),
            horizontalAlignment = if (message.fromUser) Alignment.End else Alignment.Start,
        ) {
            if (message.fromUser) {
                UserBubble(message)
            } else {
                AssistantBlock(message, entitledAppIds, bundled, apps, onOpen)
            }
        }
    }
}

@Composable
private fun UserBubble(message: ChatMessage) {
    Card(
        shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryFixed,
            contentColor = MaterialTheme.colorScheme.onPrimaryFixed,
        ),
    ) {
        // Copying a reply is the single most common thing anyone does with
        // one; the user's own bubble gets the same SelectionContainer for
        // consistency even though copying what you just typed is rarer.
        SelectionContainer {
            // The user's own message stays literal. Rendering it as Markdown
            // would silently rewrite what they see themselves having sent.
            Text(message.text.trim(), modifier = Modifier.padding(Spacing.base))
        }
    }
    Text(
        timeOf(message.at),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = Spacing.xs),
    )
}

@Composable
private fun AssistantBlock(
    message: ChatMessage,
    entitledAppIds: Set<String>?,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    onOpen: (route: String) -> Unit,
) {
    // Trimmed, not raw: a model round usually ends in a newline, which
    // Markdown parses as a top-level EOL node and charges another block
    // spacer for at the bottom of the bubble. Trimming also collapses
    // the card-only message (a `card` event before any `text` event) to
    // just its cards instead of an empty 24.dp-tall card.
    val body = message.text.trim()

    // No identity badge above the block (spec §4.2, revised): this is a 1:1
    // conversation with one assistant whose name and avatar are already in the top
    // bar, and the bubble's side and colour say who is speaking. `spacedBy` rather
    // than a Spacer in front of each part, which with the badge gone would have left
    // whichever part comes first indented from the bubble above it.
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        if (message.steps.isNotEmpty()) {
            // Pinned open when the bubble has no prose: the steps are then the only
            // account of the turn there is -- see ToolTraceCard.
            ToolTraceCard(message.steps, apps, noReplyText = body.isEmpty())
        }

        if (body.isNotEmpty()) {
            Card(
                shape = RoundedCornerShape(4.dp, 16.dp, 16.dp, 16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            ) {
                // Copying a reply is the single most common thing anyone
                // does with one. Per bubble rather than one container over
                // the transcript: a SelectionContainer around the LazyColumn
                // would also swallow the taps that open a ChatCardItem.
                SelectionContainer {
                    MarkdownBubbleText(body)
                }
            }
        }

        message.cards.forEach { card ->
            ChatCardItem(card, routeForCard(card, entitledAppIds, bundled.keys), bundled, apps, onOpen)
        }
    }

    Spacer(Modifier.height(Spacing.xs))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            timeOf(message.at),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Only where there is prose to copy: a card-only or steps-only bubble has
        // nothing the clipboard could carry, and a button that copies "" is a lie.
        if (body.isNotEmpty()) CopyReplyButton(body)
    }
}

/**
 * Copies a reply to the clipboard.
 *
 * `LocalClipboard`, not the `LocalClipboardManager` this file would have used a year ago:
 * that one is deprecated for removal in favour of the suspending API, and the cost of
 * following it is a `rememberCoroutineScope` and a `ClipData`.
 *
 * No confirmation toast: Android 13+ shows its own clipboard preview, and a second
 * confirmation on top of the system one is noise.
 *
 * `IconButton`'s own default already is a 48dp target around a smaller glyph, so the
 * accessibility rule needs no modifier here.
 */
@Composable
private fun CopyReplyButton(text: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val label = stringResource(R.string.chat_title)
    IconButton(
        onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text))) } },
        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
    ) {
        Icon(
            painterResource(com.superin.platform.sdk.R.drawable.superin_ic_content_copy),
            contentDescription = stringResource(R.string.cd_copy_reply),
        )
    }
}

/**
 * Turns the icon it is applied to while [spinning], and leaves it still when it is not.
 *
 * The `if` is what stops a resolved trace animating forever: the transition is only
 * remembered inside the taken branch, so it is discarded — not merely ignored — the moment
 * the last call comes back.
 */
@Composable
private fun Modifier.spinning(spinning: Boolean): Modifier {
    if (!spinning) return this
    val transition = rememberInfiniteTransition(label = "tool-spin")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1_000, easing = LinearEasing)),
        label = "tool-angle",
    )
    return graphicsLayer { rotationZ = angle }
}

/** The tool-call trace: a header naming the app, then one row per [ToolStep] in stream order. */
@Composable
private fun ToolTraceCard(steps: List<ToolStep>, apps: List<StoreAppOut>, noReplyText: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    // Both facts the data states, never a guess at intent: a call still running (the
    // spinner is the whole reason to show a trace live), and a bubble with no prose.
    val pinnedOpen = noReplyText || steps.any { it.ok == null }
    val showSteps = pinnedOpen || expanded

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        // No spacedBy on this Column: AnimatedVisibility keeps a zero-size node while it
        // is hidden, and an arrangement would still charge a gap for it -- leaving a
        // collapsed card padded as though something were under the header.
        Column(Modifier.padding(Spacing.md)) {
            ToolTraceHeader(
                steps = steps,
                apps = apps,
                showSteps = showSteps,
                onToggle = if (pinnedOpen) null else ({ expanded = !expanded }),
            )
            AnimatedVisibility(visible = showSteps) {
                Column(
                    Modifier.padding(top = Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    steps.forEach { step -> ToolStepRow(step) }
                }
            }
        }
    }
}

/**
 * The one-line summary above the steps: which app was called, how long its finished
 * calls took by the client's own measurement, and -- when there is more than one -- how
 * many steps are behind it, so a collapsed trace still says how much it is holding.
 *
 * Named from the *first* step, not from every step: the header is one sentence and a turn's
 * calls in practice come from the app the request was about. [appNameForTool] falls back to
 * the raw tool name when the catalogue cannot name it, so nothing here invents a name.
 *
 * The elapsed clause is dropped entirely while [elapsedTotalMs] is null rather than rendered
 * as `0 ms` -- a zero would claim a measurement that has not been taken.
 *
 * A null [onToggle] means there is nothing to toggle, because the steps are pinned open.
 * The row is then not clickable and grows no chevron, rather than offering a tap that
 * would do nothing visible.
 */
@Composable
private fun ToolTraceHeader(
    steps: List<ToolStep>,
    apps: List<StoreAppOut>,
    showSteps: Boolean,
    onToggle: (() -> Unit)?,
) {
    val name = appNameForTool(steps.first().tool, apps)
    val elapsed = elapsedTotalMs(steps)
    // The whole row is the control, so it is the row that carries the state TalkBack
    // reads; the chevron is decorative and takes no description of its own.
    val state = stringResource(
        if (showSteps) R.string.chat_trace_steps_shown else R.string.chat_trace_steps_hidden,
    )
    val chevron by animateFloatAsState(if (showSteps) 180f else 0f, label = "trace-chevron")
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (onToggle == null) {
                    Modifier
                } else {
                    // heightIn, not padding: this row is the affordance's touch target
                    // and has to clear 48dp on its own (§10).
                    Modifier
                        .clickable(role = Role.Button, onClick = onToggle)
                        .semantics { stateDescription = state }
                        .heightIn(min = 48.dp)
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Icon(
            painterResource(com.superin.platform.sdk.R.drawable.superin_ic_sync),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.spinning(steps.any { it.ok == null }),
        )
        Text(
            if (elapsed == null) {
                stringResource(R.string.chat_trace_header_pending, name)
            } else {
                stringResource(R.string.chat_trace_header, name, elapsed)
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (steps.size > 1) {
            Text(
                // A plural although the guard above means English never selects `one`: the
                // `one` class covers 21, 31, ... elsewhere, so the form has to exist to translate.
                pluralStringResource(R.plurals.chat_trace_steps, steps.size, steps.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onToggle != null) {
            Icon(
                painterResource(com.superin.platform.sdk.R.drawable.superin_ic_expand_more),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.rotate(chevron),
            )
        }
    }
}

@Composable
private fun ToolStepRow(step: ToolStep) {
    when (step.ok) {
        null -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Icon(
                painterResource(com.superin.platform.sdk.R.drawable.superin_ic_progress_activity),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.spinning(true),
            )
            // tool is the raw tool name the stream sent (e.g. "todo_add"); this
            // app has no catalogue of prose names for tools, so the identifier
            // is framed rather than prettified -- see ToolStep's own doc.
            Text(
                stringResource(R.string.chat_tool_running, step.tool),
                style = MaterialTheme.typography.bodySmall,
            )
        }

        true -> ResolvedStepRow(
            step,
            icon = com.superin.platform.sdk.R.drawable.superin_ic_check_circle,
            accent = MaterialTheme.colorScheme.tertiary,
            container = MaterialTheme.colorScheme.tertiaryFixed,
            onContainer = MaterialTheme.colorScheme.onTertiaryFixed,
            label = R.string.chat_tool_done,
        )

        false -> ResolvedStepRow(
            step,
            icon = com.superin.platform.sdk.R.drawable.superin_ic_error,
            accent = MaterialTheme.colorScheme.error,
            container = MaterialTheme.colorScheme.errorContainer,
            onContainer = MaterialTheme.colorScheme.onErrorContainer,
            label = R.string.chat_tool_failed,
        )
    }
}

/**
 * A call that finished, whichever way it went: the same row, the same fields, one
 * colour role apart.
 *
 * Written once rather than twice because the failed row had drifted into showing
 * only the word "Lỗi" -- no tool name, no timing -- which turns a dropped stream
 * mid-multi-tool-turn into a stack of identical anonymous rows. A shared body makes
 * that divergence impossible rather than merely fixed.
 *
 * [step] carries no elapsed time when the turn ended without resolving it
 * (failUnresolvedSteps), so the timing is omitted rather than invented.
 */
@Composable
private fun ResolvedStepRow(
    step: ToolStep,
    @DrawableRes icon: Int,
    accent: Color,
    container: Color,
    onContainer: Color,
    @StringRes label: Int,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(container.copy(alpha = 0.2f), MaterialTheme.shapes.small)
            .padding(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = accent)
        Text(step.tool, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        step.elapsedMs?.let { elapsed ->
            Text(
                stringResource(R.string.chat_tool_elapsed, elapsed),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            stringResource(label),
            style = MaterialTheme.typography.labelSmall,
            color = onContainer,
            modifier = Modifier
                .background(container, PillShape)
                .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
        )
    }
}

@Composable
private fun ChatCardItem(
    card: ChatCard,
    route: String?,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    onOpen: (route: String) -> Unit,
) {
    val app = apps.firstOrNull { it.id == card.appId }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (route != null) Modifier.clickable { onOpen(route) } else Modifier),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        // Two rows, not one: the button sits under the text rather than beside it.
        // Beside it, the button is the Row's unweighted child, so it measures at its
        // intrinsic width FIRST and `Modifier.weight(1f)` hands the title whatever is
        // left -- and "Open in <app>" grows with the app's name, so a long name squeezed
        // the title down to a column of single characters. Its own line removes the
        // competition rather than capping one side of it, and is what the design draws.
        Column(Modifier.padding(Spacing.base)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Always a tile now, where an unknown app used to get none: appIconOf
                // ends in a generic mini-app symbol, which claims nothing the screen does
                // not know and still reads as a card rather than as a rendering fault.
                Box(
                    Modifier
                        .size(48.dp)
                        .background(MaterialTheme.colorScheme.primaryFixed, MaterialTheme.shapes.large),
                    contentAlignment = Alignment.Center,
                ) {
                    AppGlyph(
                        appIconOf(card.appId, bundled, app?.icon),
                        tint = MaterialTheme.colorScheme.onPrimaryFixed,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Spacer(Modifier.width(Spacing.base))

                Column(Modifier.weight(1f)) {
                    app?.name?.uppercase()?.let { name ->
                        Text(
                            name,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    // One line, ellipsised: a title is the user's own text and has no
                    // length limit, and the design truncates rather than letting a long
                    // one grow the card.
                    Text(
                        card.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    card.subtitle?.let { subtitle ->
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // No button, and the card above is not clickable, when route is
            // null -- the rule routeForCard already enforces, now made visible.
            if (route != null) {
                Row(
                    Modifier.fillMaxWidth().padding(top = Spacing.md),
                    horizontalArrangement = Arrangement.End,
                ) {
                    FilledTonalButton(
                        onClick = { onOpen(route) },
                        shape = PillShape,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.primaryFixed,
                            contentColor = MaterialTheme.colorScheme.onPrimaryFixed,
                        ),
                        modifier = Modifier.height(48.dp),
                    ) {
                        Icon(
                            painterResource(com.superin.platform.sdk.R.drawable.superin_ic_open_in_new),
                            contentDescription = null,
                        )
                        Text(
                            if (app != null) {
                                stringResource(R.string.chat_card_open, app.name)
                            } else {
                                stringResource(R.string.action_open)
                            },
                            modifier = Modifier.padding(start = Spacing.sm),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatComposer(draft: String, onDraftChange: (String) -> Unit, streaming: Boolean, onSend: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(Spacing.screenMargin),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Surface(
            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
        ) {
            TextField(
                value = draft,
                onValueChange = onDraftChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.chat_input_placeholder)) },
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
        }
        FilledIconButton(
            onClick = onSend,
            enabled = !streaming && draft.isNotBlank(),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
            // The design draws this at 40dp -- that's the visual size, not the
            // touch target. minimumInteractiveComponentSize() expands the target to
            // 48dp without stretching the button itself, same treatment as the 32dp
            // FilterChips in StoreScreen.
            modifier = Modifier.size(40.dp).minimumInteractiveComponentSize(),
        ) {
            Icon(
                painterResource(com.superin.platform.sdk.R.drawable.superin_ic_send),
                contentDescription = stringResource(R.string.cd_send),
            )
        }
    }
}

@Composable
private fun TypingIndicator() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Card(
            shape = RoundedCornerShape(4.dp, 16.dp, 16.dp, 16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        ) {
            Row(
                Modifier.padding(Spacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    stringResource(R.string.chat_thinking),
                    modifier = Modifier.padding(start = Spacing.sm),
                    style = MaterialTheme.typography.bodySmall,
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
 * A turn in flight: the typing indicator under the transcript, and both top-bar actions
 * disabled -- switching or discarding a conversation mid-turn would strand the stream.
 * Only the user's own bubble is in `visible`, because the reply bubble is appended empty
 * and filtered out until the first delta lands.
 */
@Preview(name = "Chat, streaming", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun ChatStreamingPreview() = ChatScreenPreview(
    ChatUiState(messages = PREVIEW_MESSAGES.take(1), streaming = true),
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
private fun ChatScreenPreview(state: ChatUiState) {
    SuperinTheme {
        Surface {
            ChatScreen(
                state = state,
                entitledAppIds = emptySet(),
                // Both empty, honestly, for the reason ChatMarkdown's BubblePreview gives:
                // these previews have no catalogue, so they exercise a card's "app unknown"
                // path rather than faking one -- and a card's own paths are that file's
                // subject, not the screen's.
                bundled = emptyMap(),
                apps = emptyList(),
                onOpen = {},
                onSend = {},
                onOpenHistory = {},
                onCloseHistory = {},
                onSelectConversation = {},
                onLoadMoreHistory = {},
                onNewConversation = {},
            )
        }
    }
}
