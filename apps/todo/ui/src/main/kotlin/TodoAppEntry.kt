package com.superin.apps.todo

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppNotification
import com.superin.platform.sdk.PlatformContext

class TodoAppEntry : AppEntry {
    override val appId = "todo"

    override val titleRes = R.string.todo_title

    override val iconRes = R.drawable.todo_ic_app

    override val descriptionRes = R.string.todo_store_description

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
