package com.superin.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.superin.app.ChatMessage
import com.superin.app.ChatViewModel
import com.superin.app.R
import com.superin.app.routeForCard
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.resolve

@Composable
fun ChatScreen(
    vm: ChatViewModel,
    entitledAppIds: Set<String>?,
    bundledAppIds: Set<String>,
    onOpen: (route: String) -> Unit,
) {
    val messages by vm.messages.collectAsState()
    val streaming by vm.streaming.collectAsState()
    val error by vm.error.collectAsState()
    val quotaExhausted by vm.quotaExhausted.collectAsState()
    var draft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    // Keep the newest bubble in view as the reply streams in.
    LaunchedEffect(messages.size, streaming) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(messages) { message -> ChatBubble(message, entitledAppIds, bundledAppIds, onOpen) }
            if (streaming) {
                item { TypingIndicator() }
            }
        }

        AnimatedVisibility(visible = quotaExhausted) {
            Text(
                stringResource(R.string.chat_quota_exhausted),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        AnimatedVisibility(visible = error != null) {
            val message = error
            if (message != null) {
                Text(
                    stringResource(R.string.error_prefix, message.resolve()),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.chat_input_placeholder)) },
                // R-T9a: the server is the only authority on quota, and the client's
                // cached quotaExhausted must never become a lock on the feature --
                // only an in-flight turn disables the input.
                enabled = !streaming,
            )
            Button(
                onClick = {
                    vm.send(draft)
                    draft = ""
                },
                enabled = !streaming && draft.isNotBlank(),
                modifier = Modifier.padding(start = 8.dp),
            ) {
                Text(stringResource(R.string.chat_action_send))
            }
        }
    }
}

@Composable
private fun ChatBubble(
    message: ChatMessage,
    entitledAppIds: Set<String>?,
    bundledAppIds: Set<String>,
    onOpen: (route: String) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start,
    ) {
        Column(Modifier.fillMaxWidth(0.85f)) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (message.fromUser) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                ),
            ) {
                Text(message.text, modifier = Modifier.padding(12.dp))
            }
            message.cards.forEach { card ->
                ChatCardItem(card, routeForCard(card, entitledAppIds, bundledAppIds), onOpen)
            }
        }
    }
}

@Composable
private fun ChatCardItem(card: ChatCard, route: String?, onOpen: (route: String) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
            .then(if (route != null) Modifier.clickable { onOpen(route) } else Modifier),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(card.title, style = MaterialTheme.typography.titleSmall)
            card.subtitle?.let { subtitle ->
                Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun TypingIndicator() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        ) {
            Row(
                Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    stringResource(R.string.chat_thinking),
                    modifier = Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
