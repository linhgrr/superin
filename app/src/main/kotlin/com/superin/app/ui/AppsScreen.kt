package com.superin.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.superin.app.StoreState
import com.superin.app.StoreViewModel

@Composable
fun AppsScreen(vm: StoreViewModel, onOpenApp: (appId: String) -> Unit) {
    LaunchedEffect(Unit) { vm.refresh() }
    when (val state = vm.state.collectAsState().value) {
        is StoreState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
            CircularProgressIndicator()
        }
        is StoreState.Error -> Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Lỗi: ${state.message}")
            Button(onClick = { vm.refresh() }) { Text("Thử lại") }
        }
        is StoreState.Data -> {
            val installed = state.apps.filter { it.installed }
            if (installed.isEmpty()) {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text("Chưa có app nào — vào Store để install")
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(16.dp)) {
                    items(installed, key = { it.id }) { app ->
                        ListItem(
                            headlineContent = { Text(app.name) },
                            leadingContent = { Text(app.icon) },
                            modifier = Modifier.clickable { onOpenApp(app.id) }.padding(vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
