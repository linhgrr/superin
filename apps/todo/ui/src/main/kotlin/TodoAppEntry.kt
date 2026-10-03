package com.superin.apps.todo

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppNotification
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.PlatformContext

class TodoAppEntry : AppEntry {
    override val appId = "todo"

    override val titleRes = R.string.todo_title

    override val iconRes = R.drawable.todo_ic_app

    override val descriptionRes = R.string.todo_store_description

    override val accent = AppAccent.Tertiary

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
        else -> null
    }

    override fun notification(data: Map<String, String>): AppNotification? {
        if (data["type"] != "todo_due") return null
        val taskId = data["todo_id"] ?: return null
        return AppNotification(
            titleRes = R.string.todo_push_due_title,
            bodyRes = R.string.todo_push_due_body,
            bodyArgs = listOf(data["title"].orEmpty()),
            params = mapOf("taskId" to taskId),
        )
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
