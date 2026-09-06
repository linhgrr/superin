package com.superin.apps.todo

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext

class TodoAppEntry : AppEntry {
    override val appId = "todo"

    override val titleRes = R.string.todo_title

    @Composable
    override fun Content(platform: PlatformContext) {
        TodoScreen(viewModel { TodoViewModel(TodoApi(platform.http)) })
    }
}
