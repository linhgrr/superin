package com.superin.platform.sdk.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.superin.platform.sdk.UserMessage

/**
 * Draws the two states a screen cannot draw better than the platform can, and hands
 * over only when there is something to hand over.
 *
 * @param content called for [ScreenState.Data] and nowhere else. That is the contract:
 *   a screen cannot render its list, or its "nothing here yet" message, while the
 *   first request is still in flight. Emitted directly in the caller's own layout
 *   scope, not wrapped in a `Box` -- a slot may draw several siblings, such as an
 *   inline error above a list, and a `Box` would stack them instead of sequencing
 *   them. A caller that needs a weight or a fill applies it to the slot's own root,
 *   not to [modifier]. The second parameter is [ScreenState.Data.error] -- the failure
 *   that arrived over this content, drawable with `SuperinInlineError` -- handed to the
 *   slot rather than drawn by this function, because a caller's own header (a
 *   `TopAppBar`, say) may need to sit above it; placement is the caller's, not the
 *   platform's. A slot with nothing to draw for it ignores it: `{ value, _ -> ... }`.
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
    content: @Composable (T, UserMessage?) -> Unit,
) {
    when (state) {
        is ScreenState.Loading -> SuperinLoading(modifier)
        is ScreenState.Error -> SuperinErrorRetry(state.message, onRetry, modifier)
        is ScreenState.Data -> content(state.value, state.error)
    }
}
