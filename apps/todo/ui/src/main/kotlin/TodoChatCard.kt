package com.superin.apps.todo

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ActionCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.superin.platform.sdk.R as SdkR

internal enum class TodoCardEvent { Added, Completed, Reopened }

/** What todo.add / todo.update put in their card (apps/todo/service/tools.py `_card`). */
internal data class TodoCard(
    val taskId: String,
    val title: String,
    val done: Boolean,
    val dueAt: Long?,
    val event: TodoCardEvent,
    // The platform's id for this one card (ChatCard.id); null on cards stored before it existed.
    val cardId: String? = null,
)

internal fun todoCardOf(card: ChatCard): TodoCard? {
    val params = card.params.orEmpty()
    val taskId = params["taskId"] ?: return null
    val event = when (params["event"]) {
        "completed" -> TodoCardEvent.Completed
        "reopened" -> TodoCardEvent.Reopened
        else -> TodoCardEvent.Added
    }
    return TodoCard(taskId, card.title, params["done"] == "true", params["dueAt"]?.toLongOrNull(), event, card.id)
}

internal data class TodoCardUi(
    val done: Boolean,
    val pending: Boolean = false,
    val error: UserMessage? = null,
)

/**
 * One card's done state. A ViewModel and not remembered state: a PATCH in flight must outlive
 * the card scrolling out of the LazyColumn, which would cancel a composition-scoped job.
 */
internal class TodoCardViewModel(
    private val api: TodoApi,
    private val taskId: String,
    initialDone: Boolean,
) : ViewModel() {
    private val _state = MutableStateFlow(TodoCardUi(done = initialDone))
    val state: StateFlow<TodoCardUi> = _state.asStateFlow()

    fun toggle() {
        if (_state.value.pending) return
        val target = !_state.value.done
        _state.value = TodoCardUi(done = target, pending = true)
        viewModelScope.launch {
            try {
                api.setDone(taskId, target)
                _state.update { it.copy(pending = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = TodoCardUi(done = !target, error = e.toUserMessage(TODO_MESSAGES))
            }
        }
    }
}

@Composable
internal fun TodoChatCardRoute(card: TodoCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
    // Per card, not per task: a later card about the same task and event (the agent re-completes
    // a task the user unticked here) is a new state. A card stored before ids existed falls back
    // to its task and event.
    val vm = viewModel(key = "todo-card:${card.cardId ?: "${card.taskId}:${card.event}"}") {
        TodoCardViewModel(TodoApi(platform.http), card.taskId, card.done)
    }
    TodoChatCard(card, vm.state.collectAsStateWithLifecycle().value, vm::toggle, onOpen)
}

@Composable
internal fun TodoChatCard(card: TodoCard, ui: TodoCardUi, onToggle: () -> Unit, onOpen: (() -> Unit)?) {
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.todo_ic_app),
        accent = AppAccent.Tertiary,
        appName = stringResource(R.string.todo_title),
        event = stringResource(
            when (card.event) {
                TodoCardEvent.Added -> R.string.todo_card_added
                TodoCardEvent.Completed -> R.string.todo_card_completed
                TodoCardEvent.Reopened -> R.string.todo_card_reopened
            },
        ),
        onClick = onOpen,
        actions = onOpen?.let { open ->
            { TextButton(onClick = open) { Text(stringResource(SdkR.string.superin_action_open)) } }
        },
    ) {
        // The row is the toggle, so TalkBack reads the title as the checkbox's label.
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = ui.done, role = Role.Checkbox, onValueChange = {
                    onToggle()
                }),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = ui.done, onCheckedChange = null)
            Text(
                card.title,
                style = MaterialTheme.typography.titleMedium,
                textDecoration = if (ui.done) TextDecoration.LineThrough else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        card.dueAt?.let { due ->
            Text(
                formattedDeadline(due),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, PillShape)
                    .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            )
        }
        ui.error?.let { SuperinInlineError(it) }
    }
}

@Preview(name = "Todo card, light", showBackground = true)
@Composable
private fun TodoChatCardLight() = TodoChatCardPreview()

@Preview(name = "Todo card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun TodoChatCardDark() = TodoChatCardPreview()

@Composable
private fun TodoChatCardPreview() {
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            TodoChatCard(TodoCard("1", PREVIEW_TITLE, false, null, TodoCardEvent.Added), TodoCardUi(done = false), {
            }, {})
            TodoChatCard(
                TodoCard("2", PREVIEW_TITLE, true, 1_789_291_800_000, TodoCardEvent.Completed),
                TodoCardUi(done = true),
                {},
                null,
            )
            TodoChatCard(
                TodoCard("3", PREVIEW_TITLE, false, null, TodoCardEvent.Reopened),
                TodoCardUi(done = false, error = UserMessage(R.string.todo_task_not_found)),
                {},
                {},
            )
        }
    }
}

private const val PREVIEW_TITLE = "Buy milk"
