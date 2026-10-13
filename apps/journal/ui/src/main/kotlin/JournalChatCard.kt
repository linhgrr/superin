package com.superin.apps.journal

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.ActionCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.CardAction
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.time.LocalDate
import com.superin.platform.sdk.R as SdkR

/** Journal's hue (spec §1), one value for the AppEntry and its card so the two cannot drift apart. */
internal val JOURNAL_ACCENT = AppAccent.Indigo

/** The card's mood tile: spec §5.3's 48dp. */
private val CardTileSize = 48.dp

internal enum class EntryCardEvent { Saved, Updated }

/**
 * What journal.write / journal.update put in their card (apps/journal/service/tools.py `_card`).
 * Display data only (spec §1.3): Open navigates by [entryId] and [day], and nothing is sent back.
 */
internal data class EntryCard(
    val entryId: String,
    val mood: Mood,
    val day: LocalDate,
    val excerpt: String,
    val event: EntryCardEvent,
)

internal fun entryCardOf(card: ChatCard): EntryCard? {
    val p = card.params.orEmpty()
    return EntryCard(
        entryId = p["entryId"] ?: return null,
        // Strict: a mood a newer server added falls back to DefaultChatCard rather than read as another.
        mood = p["mood"]?.let { Mood.of(it) } ?: return null,
        day = p["day"]?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null,
        excerpt = p["excerpt"] ?: return null,
        // Strict, like mood: an event this build does not know must not read as "Entry saved".
        event = when (p["event"]) {
            "saved" -> EntryCardEvent.Saved
            "updated" -> EntryCardEvent.Updated
            else -> return null
        },
    )
}

/**
 * Slide 8: the app and what happened, the mood tile with its heading and subline, the user's own
 * words (up to four lines), the day, and Open. No ViewModel: Open writes nothing (plan Ruling 6).
 */
@Composable
internal fun JournalChatCard(card: EntryCard, today: LocalDate, onOpen: (() -> Unit)?) {
    val locale = LocalConfiguration.current.locales[0]
    val event = if (card.event == EntryCardEvent.Updated) R.string.journal_card_updated else R.string.journal_card_saved
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.journal_ic_app),
        accent = JOURNAL_ACCENT,
        appName = stringResource(R.string.journal_title),
        event = stringResource(event),
        onClick = onOpen,
        actions = onOpen?.let { open ->
            { CardAction(stringResource(SdkR.string.superin_action_open), open) }
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
            MoodTile(card.mood, CardTileSize)
            Column {
                Text(stringResource(card.mood.heading), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.journal_mood_subline, stringResource(card.mood.label)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            card.excerpt,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = ENTRY_MAX_LINES,
            overflow = TextOverflow.Ellipsis,
        )
        Pill(dayLabel(card.day, today, locale))
    }
}

@Composable
private fun Pill(text: String) = Text(
    text,
    style = MaterialTheme.typography.labelMedium,
    modifier = Modifier
        .background(SuperinTheme.colors.grayFill, PillShape)
        .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
)

@Preview(name = "Journal card, light", showBackground = true)
@Composable
private fun JournalChatCardLight() = JournalChatCardPreview()

@Preview(name = "Journal card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun JournalChatCardDark() = JournalChatCardPreview()

@Composable
private fun JournalChatCardPreview() {
    val today = LocalDate.of(2026, 10, 5)
    val saved = EntryCard(
        entryId = "1",
        mood = Mood.Great,
        day = today,
        excerpt = "Great day — finished the project and went for a run",
        event = EntryCardEvent.Saved,
    )
    SuperinTheme {
        Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            JournalChatCard(saved, today) {}
            JournalChatCard(
                saved.copy(mood = Mood.Low, excerpt = "Hôm nay mệt quá", event = EntryCardEvent.Updated),
                today,
            ) {}
        }
    }
}
