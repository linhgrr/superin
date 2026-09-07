package com.superin.platform.sdk.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Draws the two states a screen cannot draw better than the platform can, and hands
 * over only when there is something to hand over.
 *
 * @param content called for [ScreenState.Data] and nowhere else. That is the contract:
 *   a screen cannot render its list, or its "nothing here yet" message, while the
 *   first request is still in flight.
 * @param modifier needed by both known callers -- a plugin screen puts this under
 *   `weight(1f)` above its composer, and the chat history sheet nests it in a
 *   `ModalBottomSheet`'s column.
 *
 * The empty case is deliberately not here. `Data(emptyList())` is legitimately `Data`,
 * and the sentence for it belongs to the caller ("no tasks yet" is not "no apps yet").
 * Callers draw it with [SuperinEmpty] inside the slot.
 */
@Composable
fun <T> ScreenContent(
    state: ScreenState<T>,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    when (state) {
        is ScreenState.Loading -> SuperinLoading(modifier)
        is ScreenState.Error -> SuperinErrorRetry(state.message, onRetry, modifier)
        is ScreenState.Data -> content(state.value)
    }
}
