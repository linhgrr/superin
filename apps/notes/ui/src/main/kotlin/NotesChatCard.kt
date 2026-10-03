package com.superin.apps.notes

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.ActionCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.R as SdkR

/** What notes.add puts in its card (apps/notes/service/tools.py). */
internal data class NoteCard(
    val noteId: String,
    val title: String,
    val excerpt: String?,
    val tags: List<String>,
)

internal fun noteCardOf(card: ChatCard): NoteCard? {
    val params = card.params.orEmpty()
    val id = params["noteId"] ?: return null
    return NoteCard(id, card.title, params["excerpt"], params["tags"]?.split(",")?.filter { it.isNotBlank() }.orEmpty())
}

@Composable
internal fun NoteChatCard(card: NoteCard, onOpen: (() -> Unit)?) {
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.notes_ic_app),
        accent = AppAccent.Primary,
        appName = stringResource(R.string.notes_title),
        event = stringResource(R.string.notes_card_saved),
        onClick = onOpen,
        actions = onOpen?.let { open ->
            { TextButton(onClick = open) { Text(stringResource(SdkR.string.superin_action_open)) } }
        },
    ) {
        Text(card.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        card.excerpt?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (card.tags.isNotEmpty()) NoteTagRow(card.tags)
    }
}

@Preview(name = "Note card, light", showBackground = true)
@Composable
private fun NoteChatCardLight() = NoteChatCardPreview()

@Preview(name = "Note card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun NoteChatCardDark() = NoteChatCardPreview()

@Composable
private fun NoteChatCardPreview() {
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            NoteChatCard(NoteCard("1", "Ideas", "Write the app", listOf("work", "ideas", "app", "later")), {})
            NoteChatCard(NoteCard("2", "Empty", null, emptyList()), null)
        }
    }
}
