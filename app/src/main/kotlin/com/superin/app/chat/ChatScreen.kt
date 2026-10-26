package com.superin.app.chat

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.app.PreviewAppEntry
import com.superin.app.R
import com.superin.app.countText
import com.superin.app.messagesResetMillis
import com.superin.app.routeForCard
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.EntitlementOut
import com.superin.platform.sdk.generated.ReportRequest
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.LocalChromeInsets
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.SuperinLoadMoreRow
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.SuperinScaffold
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.rowMotion
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen

internal const val CHAT_SCREEN_TAG = "chat_screen"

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
    platform: PlatformContext,
    entitledAppIds: Set<String>?,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    pendingInstalls: Set<String>,
    entitlement: EntitlementOut?,
    givenName: String?,
    onOpen: (route: String) -> Unit,
    onUpgrade: () -> Unit,
    onInstall: (appId: String) -> Unit,
    onBrowseStore: () -> Unit,
    onUninstall: (appId: String) -> Unit = {},
    onOpenApp: (appId: String) -> Unit = {},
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
    // Dictation is held here, not in the ViewModel: it is this visit's draft, which the Screen owns.
    // Saveable, so words arriving after a recreate (the recognizer is its own activity) still land.
    var dictated by rememberSaveable { mutableStateOf<String?>(null) }
    val dictate = rememberSpeechInput { dictated = it }
    ChatScreen(
        state = vm.state.collectAsStateWithLifecycle().value,
        platform = platform,
        entitledAppIds = entitledAppIds,
        bundled = bundled,
        apps = apps,
        pendingInstalls = pendingInstalls,
        entitlement = entitlement,
        givenName = givenName,
        onOpen = onOpen,
        onUpgrade = onUpgrade,
        onInstall = onInstall,
        onBrowseStore = onBrowseStore,
        onUninstall = onUninstall,
        onOpenApp = onOpenApp,
        onSend = vm::send,
        onAnswer = vm::answer,
        onOpenHistory = vm::openHistory,
        onCloseHistory = vm::closeHistory,
        onSelectConversation = vm::loadConversation,
        onDeleteConversation = vm::deleteConversation,
        onLoadMoreHistory = vm::loadMoreHistory,
        onLoadOlderMessages = vm::loadOlderMessages,
        onNewConversation = vm::newConversation,
        onComposerFocused = vm::composerFocusHandled,
        onPrefillConsumed = vm::consumePrefill,
        onDismissSuggestion = vm::dismissSuggestion,
        onRetry = vm::retry,
        onReport = vm::report,
        onNoticeShown = vm::clearNotice,
        onDictate = dictate,
        dictated = dictated,
        onDictationConsumed = { dictated = null },
    )
}

@Composable
fun ChatScreen(
    state: ChatUiState,
    platform: PlatformContext,
    entitledAppIds: Set<String>?,
    /**
     * The apps this build bundles: `appId` -> that plugin's [AppEntry]. Both facts a
     * card needs -- its keys are what [routeForCard] means by bundled, and an entry's
     * `iconRes` is the first choice in [com.superin.platform.sdk.ui.appIconOf]'s order.
     */
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    /** App ids with an install in flight, so the empty chat's Install button can show progress. */
    pendingInstalls: Set<String>,
    /**
     * The plan, or null while it is not known -- read as free. Premium drops the Upgrade
     * button (a Premium user at the cap has nothing to upgrade to); the message allowance
     * drives the low/out row above the composer.
     */
    entitlement: EntitlementOut?,
    /** The user's given name for the greeting; null shows the greeting alone. */
    givenName: String?,
    onOpen: (route: String) -> Unit,
    onUpgrade: () -> Unit,
    onInstall: (appId: String) -> Unit,
    onBrowseStore: () -> Unit,
    onSend: (text: String) -> Unit,
    onOpenHistory: () -> Unit,
    onCloseHistory: () -> Unit,
    onSelectConversation: (conversationId: String) -> Unit,
    onDeleteConversation: (conversationId: String) -> Unit,
    onLoadMoreHistory: () -> Unit,
    onLoadOlderMessages: () -> Unit,
    onNewConversation: () -> Unit,
    /** The composer took the focus [ChatUiState.focusComposer] asked for. */
    onComposerFocused: () -> Unit,
    /** The composer took the [ChatUiState.prefill] handed over; the hand-over is spent. */
    onPrefillConsumed: () -> Unit,
    onDismissSuggestion: (appId: String) -> Unit,
    /** Sends a report of an assistant reply; its outcome comes back as [ChatUiState.notice]. */
    onReport: (messageId: String, reason: ReportRequest.Reason, note: String) -> Unit,
    /** The [ChatUiState.notice] snackbar has been shown; the notice is spent. */
    onNoticeShown: () -> Unit,
    /** Fetches the answer a [ChatUiState.retryable] error lost; offered on the error row only then. */
    onRetry: () -> Unit = {},
    /** Starts the system recognizer; null when the device has none, which hides the mic. */
    onDictate: (() -> Unit)? = null,
    /** Words the recognizer heard, appended to the draft once; [onDictationConsumed] spends them. */
    dictated: String? = null,
    onDictationConsumed: () -> Unit = {},
    /** Undo on an app the agent added: the Store's uninstall. */
    onUninstall: (appId: String) -> Unit = {},
    /** Open on an app the agent added. */
    onOpenApp: (appId: String) -> Unit = {},
    /** A tap on an ask's options: the asking reply's id, the labels the user sees, the values sent. */
    onAnswer: (to: String, labels: List<String>, values: List<String>) -> Unit = { _, _, _ -> },
) {
    var draft by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var appsSheetOpen by rememberSaveable { mutableStateOf(false) }
    // The reply being reported, by its stored id; non-null shows the report sheet.
    var reporting by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val composerFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val inputModes = LocalInputModeManager.current
    val answer = { to: String, labels: List<String>, values: List<String> ->
        onAnswer(to, labels, values)
        // A keyboard user's focus sat on the chip, which takes no taps now: it moves on to the composer, so the next
        // keystrokes type the reply. Without showing the IME, which a hardware keyboard does not need.
        if (inputModes.inputMode == InputMode.Keyboard) composerFocus.requestFocus()
    }
    LaunchedEffect(state.focusComposer) {
        if (state.focusComposer) {
            composerFocus.requestFocus()
            onComposerFocused()
        }
    }
    val listState = rememberLazyListState()
    val premium = entitlement?.premiumActive == true
    val installed = remember(entitledAppIds, bundled, apps) { installedEntries(entitledAppIds, bundled, apps) }
    val status = chatStatus(state)

    // Only into an empty field: a prompt must not discard text the user has already typed.
    val fillDraft = { text: String ->
        if (draft.text.isBlank()) draft = TextFieldValue(text, TextRange(text.length))
        composerFocus.requestFocus()
    }
    LaunchedEffect(state.prefill) {
        state.prefill?.let {
            fillDraft(it)
            onPrefillConsumed()
        }
    }
    LaunchedEffect(dictated) {
        dictated?.let {
            draft = appendDictation(draft, it)
            // The caret goes where the words landed, so the user can edit or send at once.
            composerFocus.requestFocus()
            onDictationConsumed()
        }
    }
    val onPrompt: (String, Boolean) -> Unit = { text: String, sendNow: Boolean ->
        if (sendNow) sendPrompt(text, state.streaming, onSend) else fillDraft(text)
    }

    // ChatViewModel appends the reply bubble empty and fills it as the events
    // arrive, so a turn briefly puts a message in this list with nothing in it at
    // all. Rendering that would still cost the list's 8.dp gap, so it is dropped
    // here rather than inside the bubble -- and the scroll target below has to be
    // an index into what is actually rendered, not into the transcript.
    //
    // `suggestedApps` counts too: a turn can be nothing but an install offer.
    // `steps` counts: the backend emits a round's text AFTER that round's tool
    // events (server/agent/loop.py), so a first-round tool call leaves the bubble
    // steps-only for the whole time the call is running -- exactly the window the
    // spinner exists to fill. Remembered because the draft TextField recomposes
    // this whole screen on every keystroke.
    val visible = remember(state.messages, bundled, apps, state.dismissedSuggestions, entitlement?.premiumActive) {
        state.messages.filter {
            it.text.isNotBlank() ||
                it.cards.isNotEmpty() ||
                it.steps.isNotEmpty() ||
                shownSuggestions(it, bundled, apps, state.dismissedSuggestions, entitlement?.premiumActive).isNotEmpty()
        }
    }

    // What "Try again" re-sends, per turn that has a suggestion: the user message before it.
    // One pass, not a scan per row.
    val retryText = remember(visible) {
        var lastAsked: String? = null
        buildMap {
            visible.forEach { m ->
                if (m.fromUser) {
                    lastAsked = m.text
                } else {
                    lastAsked?.let {
                        if (m.suggestedApps.isNotEmpty()) put(m.displayKey, it)
                    }
                }
            }
        }
    }

    // From the transcript, not the visible rows: an ask is open only while nothing at all follows it.
    val asks = remember(state.messages) { askStates(state.messages) }

    // No reply bubble yet: the user's own is the last visible message.
    val pendingTurn = state.streaming && visible.lastOrNull()?.fromUser == true

    // Keep the newest row in view as the reply streams in. The index counts what the LazyColumn
    // below emits -- optional load-more, the timestamp, the messages, the pending turn -- not
    // the transcript, so it is right before the list has laid anything out. Not a key: a page
    // of older messages moves it too, and that must not yank the reader to the bottom.
    val lastRow = (if (state.messageCursor != null) 1 else 0) + 1 + visible.size + (if (pendingTurn) 1 else 0) - 1
    LaunchedEffect(visible.lastOrNull(), state.streaming) {
        if (visible.isNotEmpty()) listState.animateScrollToItem(lastRow)
    }

    // The sheet is a window of its own, so it sits outside the scaffold rather than
    // inside the transcript's layout. Null means closed -- see ChatUiState.history.
    state.history?.let { history ->
        ChatHistorySheet(
            history = history,
            onDismiss = onCloseHistory,
            onRetry = onOpenHistory,
            onSelect = onSelectConversation,
            onDelete = onDeleteConversation,
            onLoadMore = onLoadMoreHistory,
        )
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

    // The shell's chrome (status bar + 8 dp above; navigation bar + tab bar below), plus Chat's own
    // floating controls under its top edge. The scaffold pads and fades by all of it, so the
    // transcript scrolls under the controls and the bar and dissolves there (spec §2, §3).
    val chrome = LocalChromeInsets.current
    val chatChrome = remember(chrome) { chrome.add(WindowInsets(top = ChatControlsHeight)) }
    Box(Modifier.fillMaxSize().testTag(CHAT_SCREEN_TAG)) {
        CompositionLocalProvider(LocalChromeInsets provides chatChrome) {
            // No imePadding: the accessory rides the keyboard by the union rule, and both together
            // would float the composer a tab bar's height above it (spec §2's IME rule).
            SuperinScaffold(
                snackbarHostState = snackbar,
                accessory = {
                    Column {
                        // AnimatedContent keeps the outgoing row composed through its exit, so it
                        // fades with its words. Keyed by kind, not text: 10 left becoming 9 updates in
                        // place, while a row that comes, goes, or turns from low to out animates. No
                        // row is a full-width Spacer, not nothing: sized 0x0, the size transform wiped
                        // a row in from the top-left corner.
                        AnimatedContent(
                            targetState = quotaLine,
                            contentKey = { it?.out },
                            transitionSpec = {
                                Motion.rowEnter togetherWith Motion.rowExit using
                                    SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
                            },
                            label = "quotaRow",
                        ) { line ->
                            Box(Modifier.semanticsOnlyWhen(line?.out == quotaLine?.out).fillMaxWidth()) {
                                when {
                                    line == null -> Spacer(Modifier.fillMaxWidth())
                                    line.out -> QuotaCard(
                                        line,
                                        premium,
                                        installed.orEmpty(),
                                        bundled,
                                        apps,
                                        onOpen,
                                        onUpgrade,
                                    )
                                    else -> QuotaRow(line, premium, onUpgrade)
                                }
                            }
                        }
                        // A live region because nothing else reports a failed turn: the pill goes
                        // back to "Superin" without announcing and the typing indicator simply stops,
                        // so silence here reads as a send that worked. Polite rather than Assertive
                        // because a reply the user is already reading is worth more than this row,
                        // and `send` clears `error` before it can be set again, so a run of failures
                        // announces once per turn, not per frame.
                        AnimatedRow(state.error) { message ->
                            SuperinInlineError(
                                message,
                                Modifier.padding(bottom = Spacing.sm).chatNotice(),
                                onRetry = onRetry.takeIf { state.retryable },
                            )
                        }
                        ChatComposer(
                            focusRequester = composerFocus,
                            draft = draft,
                            onDraftChange = { draft = it },
                            streaming = state.streaming,
                            appsKnown = installed != null,
                            onOpenApps = { appsSheetOpen = true },
                            onSend = {
                                // Cleared unconditionally, which is today's behaviour and stays it:
                                // ChatViewModel.send no-ops on a blank draft or a turn already
                                // streaming, so there is nothing for the field to hold on to.
                                onSend(draft.text)
                                draft = TextFieldValue("")
                            },
                            onDictate = onDictate,
                        )
                    }
                },
            ) { padding ->
                // The empty state and the transcript crossfade. Keyed by emptiness, not by the list,
                // so a new message updates the transcript in place; and the outgoing side keeps its
                // own `shown`, so a transcript fading out after New chat still has rows to draw.
                AnimatedContent(
                    targetState = visible,
                    contentKey = { it.isEmpty() },
                    transitionSpec = {
                        fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) using
                            SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
                    },
                    label = "transcript",
                ) { shown ->
                    if (shown.isEmpty()) {
                        // A turn always puts the user's own bubble in `visible` first, so this is
                        // never the screen a streaming reply arrives on.
                        ChatEmptyState(
                            installed = installed,
                            bundled = bundled,
                            apps = apps,
                            pendingInstalls = pendingInstalls,
                            givenName = givenName,
                            onPrompt = onPrompt,
                            onInstall = onInstall,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = padding,
                        )
                    } else {
                        val newest = shown.last()
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            state = listState,
                            contentPadding = PaddingValues(
                                start = Spacing.base,
                                end = Spacing.base,
                                top = padding.calculateTopPadding() + Spacing.sm,
                                bottom = padding.calculateBottomPadding() + Spacing.base,
                            ),
                            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                        ) {
                            if (state.messageCursor != null) {
                                item { SuperinLoadMoreRow(onLoadOlderMessages) }
                            }
                            item { TranscriptTime(shown.first().at) }
                            items(shown, key = { it.displayKey }) { message ->
                                val retry = retryText[message.displayKey]?.let {
                                    { sendPrompt(it, state.streaming, onSend) }
                                }
                                // A withdrawn answer (a refused tap, not yet stored, so no id) leaves with motion;
                                // nothing else ever leaves, and a stored answer must not fade on a conversation switch.
                                Box(rowMotion(exits = message.answer != null && message.id == null)) {
                                    ChatBubble(
                                        message,
                                        entitledAppIds,
                                        bundled,
                                        platform,
                                        apps,
                                        onOpen,
                                        thinking = state.streaming && message === newest && message.text.isBlank(),
                                        dismissed = state.dismissedSuggestions,
                                        pendingInstalls = pendingInstalls,
                                        onInstall = onInstall,
                                        onDismissSuggestion = onDismissSuggestion,
                                        retry = retry,
                                        onReport = { reporting = it },
                                        premiumActive = entitlement?.premiumActive,
                                        turnRunning = state.streaming,
                                        onUpgrade = onUpgrade,
                                        onUninstall = onUninstall,
                                        onOpenApp = onOpenApp,
                                        askState = asks[message.displayKey],
                                        askEnabled = !state.streaming,
                                        onAnswer = answer,
                                        onOther = {
                                            composerFocus.requestFocus()
                                            keyboard?.show()
                                        },
                                    )
                                }
                            }
                            if (pendingTurn) {
                                item(key = "pending") {
                                    Box(rowMotion(exits = false)) {
                                        PendingTurn()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        // Drawn after the scaffold, so it floats over the transcript; placed under the shell's top chrome.
        ChatTopControls(
            status = status,
            bundled = bundled,
            apps = apps,
            streaming = state.streaming,
            appsKnown = installed != null,
            onHistory = onOpenHistory,
            onNewConversation = onNewConversation,
            onOpenApps = { appsSheetOpen = true },
            modifier = Modifier.windowInsetsPadding(chrome.only(WindowInsetsSides.Top)),
        )
    }

    if (appsSheetOpen) {
        ChatAppsSheet(
            installed = installed.orEmpty(),
            bundled = bundled,
            apps = apps,
            streaming = state.streaming,
            onPrompt = onPrompt,
            onBrowseStore = onBrowseStore,
            onDismiss = { appsSheetOpen = false },
        )
    }
    reporting?.let { messageId ->
        ReportReplySheet(
            onSend = { reason, note ->
                onReport(messageId, reason, note)
                reporting = null
            },
            onDismiss = { reporting = null },
        )
    }
    SuperinMessageSnackbar(state.notice, snackbar, onShown = onNoticeShown)
}

/** A prompt that sends as it is, unless a turn is already streaming. */
private fun sendPrompt(text: String, streaming: Boolean, onSend: (String) -> Unit) {
    if (!streaming) onSend(text)
}

/** The "Today, 12:32 PM" footnote above the first bubble, centred (spec §3; the pill is gone). See [relativeTimeOf]. */
@Composable
private fun TranscriptTime(at: Long) {
    Text(
        relativeTimeOf(at),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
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
private fun ChatEmptyPreview() = ChatScreenPreview(ChatUiState(), onDictate = {})

/**
 * A turn in flight: the pending turn (thinking avatar and dots) under the user's bubble, and
 * both floating circles disabled -- switching or discarding a conversation mid-turn would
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

/** A turn whose answer was lost on the way: the error row offers "Try again". */
@Preview(name = "Chat, lost turn", showBackground = true, widthDp = 360, heightDp = 640)
@Preview(
    name = "Chat, lost turn, dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 640,
    uiMode = UI_MODE_NIGHT_YES,
)
@Composable
private fun ChatRetryablePreview() = ChatScreenPreview(
    ChatUiState(
        messages = PREVIEW_MESSAGES.take(1),
        error = UserMessage(com.superin.platform.sdk.R.string.superin_error_network),
        retryable = true,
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
                    ConversationRow("c3", "Ý tưởng cuối tuần", System.currentTimeMillis() - 30 * 86_400_000L),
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
    onDictate: (() -> Unit)? = null,
) {
    SuperinTheme {
        Surface {
            ChatScreen(
                state = state,
                platform = PreviewPlatform,
                entitledAppIds = apps.map { it.id }.toSet(),
                // Empty unless a preview is about the installed apps: the others exercise a
                // card's "app unknown" path rather than faking a catalogue, as ChatMarkdown's
                // BubblePreview does.
                bundled = bundled,
                apps = apps,
                pendingInstalls = emptySet(),
                entitlement = entitlement,
                givenName = "Linh",
                onOpen = {},
                onUpgrade = {},
                onInstall = {},
                onBrowseStore = {},
                onSend = {},
                onOpenHistory = {},
                onCloseHistory = {},
                onSelectConversation = {},
                onDeleteConversation = {},
                onLoadMoreHistory = {},
                onLoadOlderMessages = {},
                onNewConversation = {},
                onComposerFocused = {},
                onPrefillConsumed = {},
                onDismissSuggestion = {},
                onRetry = {},
                onReport = { _, _, _ -> },
                onNoticeShown = {},
                onDictate = onDictate,
            )
        }
    }
}
