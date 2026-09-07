package com.superin.platform.sdk.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Draws the two states a screen cannot draw better than the platform can, and hands
 * over only when there is something to hand over.
 *
 * @param content called for [ScreenState.Data] and nowhere else. That is the contract:
 *   a screen cannot render its list, or its "nothing here yet" message, while the
 *   first request is still in flight. Emitted directly in the caller's own layout
 *   scope, not wrapped in a `Box` -- Task 6's slot draws two siblings (an inline error
 *   row, then a list or an empty state), and a `Box` would stack them instead of
 *   sequencing them. A caller that needs a weight or a fill applies it to the slot's
 *   own root, not to [modifier].
 * @param modifier applies only to the states the platform draws -- [ScreenState.Loading]
 *   and [ScreenState.Error] -- and not to the content slot, which is drawn by [content].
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
