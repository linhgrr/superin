package com.superin.apps.todo

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppNotification
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.NotificationArg
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.DefaultChatCard
import java.util.Locale

/** Todo's hue (spec §1), one value for the AppEntry and its card so the two cannot drift apart. */
internal val TODO_ACCENT = AppAccent.Green

class TodoAppEntry : AppEntry {
    override val appId = "todo"

    override val titleRes = R.string.todo_title

    override val iconRes = R.drawable.todo_ic_app

    override val descriptionRes = R.string.todo_store_description

    override val accent = TODO_ACCENT

    override val abilities = listOf(
        R.string.todo_ability_add,
        R.string.todo_ability_review,
        R.string.todo_ability_complete,
    )

    override val prompts = listOf(
        AppPrompt(R.string.todo_prompt_add),
        AppPrompt(R.string.todo_prompt_focus, sendNow = true),
    )

    override val dataUse = listOf(R.string.todo_data_tasks, R.string.todo_data_push)

    override fun toolLabel(tool: String): Int? = when (tool) {
        "todo.add" -> R.string.todo_tool_add
        "todo.list" -> R.string.todo_tool_list
        "todo.update" -> R.string.todo_tool_update
        "todo.delete" -> R.string.todo_tool_delete
        else -> null
    }

    override fun notification(data: Map<String, String>, locale: Locale): AppNotification? {
        if (data["type"] != "todo_due") return null
        val taskId = data["todo_id"] ?: return null
        return AppNotification(
            titleRes = R.string.todo_push_due_title,
            bodyRes = R.string.todo_push_due_body,
            bodyArgs = listOf(NotificationArg.Text(data["title"].orEmpty())),
            params = mapOf("taskId" to taskId),
        )
    }

    @Composable
    override fun ChatCard(card: ChatCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
        val todo = todoCardOf(card)
        if (todo == null) {
            DefaultChatCard(AppIcon.Drawable(iconRes), accent, stringResource(titleRes), card, onOpen)
        } else {
            TodoChatCardRoute(todo, platform, onOpen)
        }
    }

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `taskId` is Todo's own key, set by the todo.add tool's card
        // (apps/todo/service/tools.py). The platform never reads it.
        TodoRoute(
            viewModel { TodoViewModel(TodoApi(platform.http)) },
            highlightedTaskId = params["taskId"],
        )
    }
}
