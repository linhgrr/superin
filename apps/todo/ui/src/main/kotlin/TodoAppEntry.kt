package com.superin.apps.todo

import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.PlatformContext

class TodoAppEntry : AppEntry {
    override val appId = "todo"
    override val rootRoute = "todo"

    override fun register(builder: NavGraphBuilder, platform: PlatformContext) {
        builder.composable(rootRoute) {
            TodoScreen(viewModel { TodoViewModel(TodoApiImpl(platform.http)) })
        }
    }
}
