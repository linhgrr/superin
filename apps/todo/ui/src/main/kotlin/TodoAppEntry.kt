package com.superin.apps.todo

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext

class TodoAppEntry : AppEntry {
    override val appId = "todo"

    @Composable
    override fun Content(platform: PlatformContext) {
        TodoScreen(viewModel { TodoViewModel(TodoApiImpl(platform.http)) })
    }
}
