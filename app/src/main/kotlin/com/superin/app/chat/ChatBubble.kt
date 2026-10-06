package com.superin.app.chat

import android.content.ClipData
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.app.routeForCard
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.InMemoryTokenStore
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AgentAvatar
import com.superin.platform.sdk.ui.DefaultChatCard
import com.superin.platform.sdk.ui.SectionHeader
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.colors
import com.superin.platform.sdk.ui.theme.Spacing
import kotlinx.coroutines.launch
import java.util.Date

// internal, not private: ChatMarkdown.kt's previews render this rather than
// MarkdownBubbleText, so that the surface and padding are part of what they check.
@Composable
internal fun ChatBubble(
    message: ChatMessage,
    entitledAppIds: Set<String>?,
    bundled: Map<String, AppEntry>,
    platform: PlatformContext,
    apps: List<StoreAppOut>,
    onOpen: (route: String) -> Unit,
    thinking: Boolean,
    dismissed: Set<String> = emptySet(),
    pendingInstalls: Set<String> = emptySet(),
    onInstall: (appId: String) -> Unit = {},
    onDismissSuggestion: (appId: String) -> Unit = {},
    retry: (() -> Unit)? = null,
) {
    if (message.fromUser) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            Column(Modifier.fillMaxWidth(BUBBLE_MAX_FRACTION), horizontalAlignment = Alignment.End) {
                UserBubble(message)
            }
        }
    } else {
        AgentTurn(
            message, entitledAppIds, bundled, platform, apps, onOpen, thinking,
            dismissed, pendingInstalls, onInstall, onDismissSuggestion, retry,
        )
    }
}

private val BubbleCorner = 19.dp

/** The strip a bubble reserves on its tail side: a Shape cannot paint outside its bounds, so the tail is drawn inside it. */
internal val BubbleTail = 5.dp

// The mock's tail (chat.tpl.html), a 13 x 18 dp path whose outer tip is the bubble's edge.
private const val TAIL_WIDTH = 13f
private const val TAIL_HEIGHT = 18f

/** Spec §3 risks: a bubble is at most three quarters of the transcript; code blocks scroll inside it. */
private const val BUBBLE_MAX_FRACTION = 0.75f

/** The bubble's own box (fill, tail and padding), for tests that measure it rather than its text. */
internal const val BUBBLE_TAG = "chat-bubble"

/** A bubble's fill and its text colour. */
internal data class BubbleColors(val container: Color, val content: Color)

/**
 * The two bubbles' roles (spec §1): the user's is the sent bubble (`primaryContainer`, white in
 * both themes), the agent's the received bubble (`surfaceContainer`, label text). Both pairs are
 * pinned in ColorSchemeContrastTest.
 */
@Composable
internal fun bubbleColors(fromUser: Boolean): BubbleColors {
    val scheme = MaterialTheme.colorScheme
    return if (fromUser) {
        BubbleColors(scheme.primaryContainer, scheme.onPrimaryContainer)
    } else {
        BubbleColors(scheme.surfaceContainer, scheme.onSurface)
    }
}

/**
 * iMessage's bubble (spec §3): a [BubbleCorner] rounded rect with a tail at its bottom corner on
 * the end side ([tailAtEnd], the user's) or the start side (the agent's). The rect stops
 * [BubbleTail] short of the tail side and the tail fills that strip.
 */
internal class BubbleShape(private val tailAtEnd: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val dp = density.density
        val tail = BubbleTail.value * dp
        val right = tailAtEnd == (layoutDirection == LayoutDirection.Ltr)
        val body = Path().apply {
            addRoundRect(
                RoundRect(
                    left = if (right) 0f else tail,
                    top = 0f,
                    right = if (right) size.width - tail else size.width,
                    bottom = size.height,
                    cornerRadius = CornerRadius(BubbleCorner.value * dp),
                ),
            )
        }
        fun x(u: Float) = if (right) size.width - (TAIL_WIDTH - u) * dp else (TAIL_WIDTH - u) * dp
        fun y(v: Float) = size.height - (TAIL_HEIGHT - v) * dp
        val tailPath = Path().apply {
            moveTo(x(0f), y(0f))
            cubicTo(x(0.5f), y(9f), x(4f), y(15f), x(13f), y(17.6f))
            cubicTo(x(6f), y(18f), x(2.2f), y(17f), x(0f), y(15.2f))
            close()
        }
        return Outline.Generic(Path().apply { op(body, tailPath, PathOperation.Union) })
    }
}

/** A bubble of either side: its fill and tail, its padding (the tail strip included), and its text colour. */
@Composable
internal fun Bubble(fromUser: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = bubbleColors(fromUser)
    val shape = remember(fromUser) { BubbleShape(tailAtEnd = fromUser) }
    Box(
        modifier
            .testTag(BUBBLE_TAG)
            .background(colors.container, shape)
            .padding(
                start = if (fromUser) Spacing.md else Spacing.md + BubbleTail,
                end = if (fromUser) Spacing.md + BubbleTail else Spacing.md,
                // The Markdown renderer leads with a Spacing.xs block spacer; take it off the
                // received bubble's top so the reply sits centred.
                top = if (fromUser) Spacing.sm else Spacing.sm - Spacing.xs,
                bottom = Spacing.sm,
            ),
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.content) { content() }
    }
}

/** The user's bubble, shared with the intro's demo so the two never drift. It pads itself: pass bare text. */
@Composable
internal fun UserBubbleCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Bubble(fromUser = true, modifier, content)

@Composable
private fun UserBubble(message: ChatMessage) {
    UserBubbleCard {
        SelectionContainer {
            // The user's own message stays literal. Rendering it as Markdown
            // would silently rewrite what they see themselves having sent.
            val text = message.text.trim()
            val said = stringResource(R.string.chat_cd_user_said, text)
            Text(text, modifier = Modifier.semantics { contentDescription = said })
        }
    }
    Text(
        timeOf(message.at),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = Spacing.xs),
    )
}

/** A pending turn: the avatar and the dots, before any reply event has arrived. */
@Composable
internal fun PendingTurn() {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AgentAvatar(thinking = true, size = TraceAvatarSize)
        ThinkingDots()
    }
}

/**
 * An agent turn: its avatar or trace row, the reply in a received bubble, then cards. Trimmed text, not raw: a model
 * round usually ends in a newline, which Markdown parses as a top-level EOL node and charges
 * another block spacer for; trimming also collapses a card-only turn to just its cards.
 */
@Composable
private fun AgentTurn(
    message: ChatMessage,
    entitledAppIds: Set<String>?,
    bundled: Map<String, AppEntry>,
    platform: PlatformContext,
    apps: List<StoreAppOut>,
    onOpen: (route: String) -> Unit,
    thinking: Boolean,
    dismissed: Set<String>,
    pendingInstalls: Set<String>,
    onInstall: (appId: String) -> Unit,
    onDismissSuggestion: (appId: String) -> Unit,
    retry: (() -> Unit)?,
) {
    val body = message.text.trim()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        val avatarThinking = thinking && body.isEmpty()
        if (message.steps.isNotEmpty()) {
            ToolTrace(message.steps, bundled, apps, noReplyText = body.isEmpty(), avatarThinking = avatarThinking)
        } else {
            // Its default description, Superin, is TalkBack's speaker attribution for the turn.
            AgentAvatar(thinking = avatarThinking, size = TraceAvatarSize)
        }
        if (body.isNotEmpty()) {
            // Wraps a short reply; never wider than three quarters of the transcript.
            Box(Modifier.fillMaxWidth(BUBBLE_MAX_FRACTION)) {
                Bubble(fromUser = false) {
                    // Per turn rather than one container over the transcript: a SelectionContainer
                    // around the LazyColumn would also swallow the taps that open a ChatCardItem.
                    SelectionContainer { MarkdownBubbleText(body) }
                }
            }
        }
        if (thinking) ThinkingDots()
        if (message.cards.size >= 2) {
            val n = message.cards.size
            // SectionHeader assumes a full-width parent; the transcript pads its sides by
            // screenMargin, so pull it back to line up with the cards' text.
            SectionHeader(
                pluralStringResource(R.plurals.chat_cards_done, n, n),
                Modifier.offset(x = -Spacing.screenMargin),
            )
        }
        message.cards.forEach { card ->
            ChatCardItem(card, routeForCard(card, entitledAppIds, bundled.keys), platform, bundled, apps, onOpen)
        }
        shownSuggestions(message, bundled, apps, dismissed).forEach { app ->
            AppSuggestionCard(
                app,
                bundled.getValue(app.id),
                installing = app.id in pendingInstalls,
                onInstall = { onInstall(app.id) },
                onNotNow = { onDismissSuggestion(app.id) },
                onTryAgain = retry,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                timeOf(message.at),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Only where there is prose to copy: a button that copies "" is a lie.
            if (body.isNotEmpty()) CopyReplyButton(body)
        }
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
    val label = stringResource(com.superin.platform.sdk.R.string.superin_agent_name)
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

@Composable
private fun ChatCardItem(
    card: ChatCard,
    route: String?,
    platform: PlatformContext,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    onOpen: (route: String) -> Unit,
) {
    val open = route?.let { { onOpen(it) } }
    val entry = bundled[card.appId]
    if (entry != null) {
        // The plugin draws its own result (spec §3); routeForCard still decides whether it may open.
        entry.ChatCard(card, platform, open)
    } else {
        // An app this build does not bundle: no plugin to draw it and no route to it.
        val app = apps.firstOrNull { it.id == card.appId }
        DefaultChatCard(
            appIconOf(card.appId, bundled, app?.icon),
            accentOf(card.appId, bundled),
            app?.name.orEmpty(),
            card,
            onOpen = null,
        )
    }
}

// Previews never reach the network: a card there is the default card, which never touches it.
internal val PreviewPlatform: PlatformContext by lazy {
    PlatformContext(PlatformHttp("http://localhost", InMemoryTokenStore()))
}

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
