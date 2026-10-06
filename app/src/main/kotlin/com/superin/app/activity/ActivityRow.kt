package com.superin.app.activity

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.app.AppTile
import com.superin.app.chat.serverTimeMillis
import com.superin.app.doneStepText
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.ActivityOut
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.util.Date

/** The row's app tile, and with it where the row's text starts. */
internal val ActivityTileSize = 40.dp

/** One thing the agent did: what it did, the card's title when it left one, and the local time. */
@Composable
fun ActivityRow(
    row: ActivityOut,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val time = remember(row.createdAt, context) {
        DateFormat.getTimeFormat(context).format(Date(serverTimeMillis(row.createdAt)))
    }
    ListItem(
        headlineContent = {
            Text(doneStepText(row.tool, bundled, apps), maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = row.card?.title?.let { title ->
            { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        },
        leadingContent = { AppTile(row.appId, bundled, apps, ActivityTileSize) },
        trailingContent = { Text(time, style = MaterialTheme.typography.labelMedium) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.clickable(role = Role.Button, onClick = onClick),
    )
}

private val previewRow = ActivityOut(
    id = "a1",
    appId = "todo",
    tool = "todo.add",
    card = ChatCard(appId = "todo", title = "Buy milk"),
    conversationId = "c1",
    createdAt = "2026-10-04T08:00:00+07:00",
)

@Preview(name = "Light")
@Composable
private fun ActivityRowPreview() = SuperinTheme(darkTheme = false) {
    ActivityRow(previewRow, emptyMap(), emptyList(), onClick = {})
}

@Preview(name = "Dark")
@Composable
private fun ActivityRowDarkPreview() = SuperinTheme(darkTheme = true) {
    ActivityRow(previewRow, emptyMap(), emptyList(), onClick = {})
}
