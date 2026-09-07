package com.superin.apps.todo

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext

class TodoAppEntry : AppEntry {
    override val appId = "todo"

    override val titleRes = R.string.todo_title

    override val iconRes = R.drawable.todo_ic_app

    override val descriptionRes = R.string.todo_store_description

    @Composable
    override fun Content(platform: PlatformContext, params: Map<String, String>) {
        // `taskId` is Todo's own key, set by the todo.add tool's card
        // (apps/todo/service/tools.py). The platform never reads it.
        TodoScreen(
            viewModel { TodoViewModel(TodoApiImpl(platform.http)) },
            highlightedTaskId = params["taskId"],
        )
    }
}
