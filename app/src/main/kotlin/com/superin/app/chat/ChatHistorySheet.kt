package com.superin.app.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.superin.app.R
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinEmpty
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.SuperinLoadMoreRow
import com.superin.platform.sdk.ui.theme.Spacing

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
