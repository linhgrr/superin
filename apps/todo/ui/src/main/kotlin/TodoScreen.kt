package com.superin.apps.todo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.apps.todo.R
import com.superin.platform.sdk.resolve

/**
 * @param highlightedTaskId the task a tapped chat card was about, or null when Todo
 *   was opened from the Apps tab. Tints that row and scrolls it into view once the
 *   loaded page holds it, so the user lands on the thing they asked about rather than
 *   on a list where they have to find it again. A task that is not in the loaded page
 *   is neither tinted nor scrolled to: the screen loads one page and does not page
 *   through the rest hunting for it.
 */
@Composable
fun TodoScreen(vm: TodoViewModel, highlightedTaskId: String? = null) {
    LaunchedEffect(Unit) { vm.refresh() }
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val hasMore by vm.hasMore.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    // Keyed on the resolved index, not the id alone: tasks arrives after the first frame,
    // and the index is -1 both then and for a task on a page this screen never loaded, so
    // one guard covers both. It scrolls when the row appears, and again only if the row
    // moves -- deleting a task above it keeps it in view. Animated so the move is legible
    // rather than looking like the row simply rendered at the top.
    val highlightedIndex = tasks.indexOfFirst { it.id == highlightedTaskId }
    LaunchedEffect(highlightedTaskId, highlightedIndex) {
        if (highlightedIndex >= 0) listState.animateScrollToItem(highlightedIndex)
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        val title = "✅ " + stringResource(R.string.todo_title)
        Text(title, style = MaterialTheme.typography.headlineSmall)
        error?.let {
            Text(
                stringResource(R.string.todo_error_prefix, it.resolve()),
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.todo_input_placeholder)) },
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    if (input.isNotBlank()) {
                        // Clear the draft only once add() (and the reload after it) has
                        // actually succeeded, so a failed add leaves the typed text in place
                        // instead of silently discarding it alongside the error message.
                        vm.add(input.trim()) { input = "" }
                    }
                },
            ) { Text(stringResource(R.string.todo_action_add)) }
        }
        LazyColumn(Modifier.padding(top = 8.dp), state = listState) {
            items(tasks, key = { it.id }) { task ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            if (task.id == highlightedTaskId) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                Color.Transparent
                            },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = task.done, onCheckedChange = { vm.toggle(task) })
                    Text(task.title, Modifier.weight(1f))
                    TextButton(onClick = { vm.remove(task) }) { Text(stringResource(R.string.todo_action_delete)) }
                }
            }
            if (hasMore) {
                item {
                    TextButton(
                        onClick = { vm.loadMore() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.todo_action_load_more)) }
                }
            }
        }
    }
}
