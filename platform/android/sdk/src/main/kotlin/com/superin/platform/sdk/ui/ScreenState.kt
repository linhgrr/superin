package com.superin.platform.sdk.ui

import androidx.compose.runtime.Immutable
import com.superin.platform.sdk.UserMessage

/**
 * What a screen that fetches something has to show.
 *
 * Three copies of this shape converged independently before it was extracted --
 * `StoreUiState`, `ChatHistory`, and, missing two of its three states, a set of loose
 * flows in `TodoViewModel`. The one that was not a sealed type is the one that
 * shipped a screen telling users they had no tasks while the request was still in
 * flight, which is the argument for a contract rather than a component library: the
 * author has to have thought of the state before there is anything to draw for it.
 *
 * `T` is the payload, so anything a particular screen needs alongside its list travels
 * inside it -- `pending` for the Store, `nextCursor` for chat history, `hasMore` for
 * Todo. Nothing screen-specific belongs on the branches themselves; that is what keeps
 * this type cheap to change. Payloads must be effectively immutable -- emit a new list,
 * never mutate one already handed over -- because [Data] is only structurally compared:
 * a caller that mutates in place and re-emits the same instance gets `equals == true` and
 * no recomposition, silently.
 *
 * **Enforced on the render side only.** [ScreenContent] cannot draw content that is not
 * there, but nothing here stops a ViewModel assigning [Error] over a standing [Data].
 * [failing] is the one place that choice is made.
 */
@Immutable
sealed interface ScreenState<out T> {
    data object Loading : ScreenState<Nothing>

    /**
     * @param error an action that failed while this content stands -- a failed install
     *   over a catalogue, a failed toggle over a list. Carried *with* the payload
     *   rather than replacing it, because one failed action must not blank something
     *   the user is still reading. [Error] is for a first load that produced nothing.
     */
    data class Data<T>(val value: T, val error: UserMessage? = null) : ScreenState<T>

    /** A first load that produced nothing to keep, so there is nothing to show but this. */
    data class Error(val message: UserMessage) : ScreenState<Nothing>
}

/**
 * The two error positions, decided in one place.
 *
 * Every `catch` in a ViewModel routes through this instead of choosing for itself.
 * `StoreViewModel` had both behaviours thirty-five lines apart before this existed --
 * `mutate` kept the catalogue, `loadCatalog` blanked it on a failed refresh -- and
 * `TodoViewModel` got it right by hand, which a migration copied from the wrong one of
 * those two would have taken away.
 *
 * The rule it encodes is a **transition**, not a fourth render state: nothing draws
 * "failed while refreshing" differently from "failed with content standing", so a
 * branch for it in [ScreenState] would be one nobody draws.
 */
fun <T> ScreenState<T>.failing(message: UserMessage): ScreenState<T> =
    if (this is ScreenState.Data) copy(error = message) else ScreenState.Error(message)
