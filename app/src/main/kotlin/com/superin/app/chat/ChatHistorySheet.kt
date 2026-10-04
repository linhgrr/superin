package com.superin.app.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SectionHeader
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.SuperinLoadMoreRow
import com.superin.platform.sdk.ui.theme.Spacing
import kotlinx.coroutines.launch
import java.time.ZoneId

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
internal fun ChatHistorySheet(
    history: ScreenState<ChatHistoryContent>,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onSelect: (conversationId: String) -> Unit,
    onDelete: (conversationId: String) -> Unit,
    onLoadMore: () -> Unit,
) {
    var confirmId by rememberSaveable { mutableStateOf<String?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    // A chosen row slides the sheet shut first, then loads (the apps sheet's closeThen). The
    // hidden sheet stays composed until the ViewModel drops `history` on a successful load, so
    // a load that fails brings it back up: its error line lives in here.
    val onChoose: (String) -> Unit = { id ->
        scope.launch { sheetState.hide() }.invokeOnCompletion { onSelect(id) }
    }
    val failed = (history as? ScreenState.Data)?.error != null
    LaunchedEffect(failed, history) { if (failed) sheetState.show() }
    // Fully expanded, never half: the list scrolls inside the sheet, and a half-open one hides
    // its own rows from the first frame. Its only closes are the swipe / scrim (which M3
    // already slides shut), a chosen row (slid shut above), and the ViewModel dropping
    // `history` once a conversation has loaded.
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.screenMargin)) {
            // The first section header brings its own top gap, so no spacer under the title.
            Text(stringResource(R.string.chat_history_title), style = MaterialTheme.typography.titleMedium)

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
                    IllustratedState(MascotPose.Rest, stringResource(R.string.chat_history_empty), artSize = 96.dp)
                } else {
                    ChatHistoryList(content, onChoose, onLongPress = { confirmId = it }, onLoadMore)
                }
            }
        }
    }
    confirmId?.let { id ->
        AlertDialog(
            onDismissRequest = { confirmId = null },
            title = { Text(stringResource(R.string.chat_history_delete_title)) },
            text = { Text(stringResource(R.string.chat_history_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(id)
                        confirmId = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.chat_history_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmId = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun ChatHistoryList(
    content: ChatHistoryContent,
    onSelect: (conversationId: String) -> Unit,
    onLongPress: (conversationId: String) -> Unit,
    onLoadMore: () -> Unit,
) {
    // Grouped once per page of rows; "now" is fixed for the sheet's life, so a sheet left
    // open across midnight keeps yesterday's grouping until reopened.
    val now = remember { System.currentTimeMillis() }
    val groups = remember(content.items) { groupHistory(content.items, now, ZoneId.systemDefault()) }
    LazyColumn(Modifier.fillMaxWidth()) {
        groups.forEach { (bucket, rows) ->
            item(key = bucket) { SectionHeader(stringResource(bucket.label())) }
            items(rows, key = { it.id }) { ChatHistoryRow(it, onSelect, onLongPress) }
        }
        // Only while the server says there is another page. Cursor, not page number --
        // same idiom TodoViewModel.loadMore uses.
        if (content.nextCursor != null) {
            item { SuperinLoadMoreRow(onLoadMore) }
        }
    }
}

private fun HistoryBucket.label() = when (this) {
    HistoryBucket.Today -> R.string.chat_history_today
    HistoryBucket.Yesterday -> R.string.chat_history_yesterday
    HistoryBucket.Previous7Days -> R.string.chat_history_week
    HistoryBucket.Older -> R.string.chat_history_older
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatHistoryRow(
    conversation: ConversationRow,
    onSelect: (conversationId: String) -> Unit,
    onLongPress: (conversationId: String) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                role = Role.Button,
                onClick = { onSelect(conversation.id) },
                onLongClick = { onLongPress(conversation.id) },
                onLongClickLabel = stringResource(R.string.chat_history_delete),
            )
            .padding(vertical = Spacing.md),
    ) {
        // The title is nullable -- the backend titles a conversation from its first turn,
        // so one that never got that far has none. A blank row would be
        // untappable-looking and indistinguishable from its neighbours.
        Text(
            conversation.title?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.chat_history_untitled),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            relativeTimeOf(conversation.updatedAtMillis),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
