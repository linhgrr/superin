package com.superin.app.chat

import android.content.ClipData
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.app.routeForCard
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AppGlyph
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.colors
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import kotlinx.coroutines.launch
import java.util.Date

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
                val accent = accentOf(card.appId, bundled).colors()
                Box(
                    Modifier
                        .size(48.dp)
                        .background(accent.container, MaterialTheme.shapes.large),
                    contentAlignment = Alignment.Center,
                ) {
                    AppGlyph(
                        appIconOf(card.appId, bundled, app?.icon),
                        tint = accent.onContainer,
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
