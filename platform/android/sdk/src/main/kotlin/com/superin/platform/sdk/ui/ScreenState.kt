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
 * [failing] and [refreshing] are the two places that choice is made.
 */
@Immutable
sealed interface ScreenState<out T> {
    data object Loading : ScreenState<Nothing>

    /**
     * @param error an action that failed while this content stands -- a failed install
     *   over a catalogue, a failed toggle over a list. Carried *with* the payload
     *   rather than replacing it, because one failed action must not blank something
     *   the user is still reading. [Error] is for a first load that produced nothing.
     * @param refreshing a reload in flight over this same content. Not screen-specific --
     *   every screen that loads anything can be reloading -- which is why it is here and
     *   not in `T` alongside `hasMore` and `nextCursor`.
     */
    data class Data<T>(
        val value: T,
        val error: UserMessage? = null,
        val refreshing: Boolean = false,
        /**
         * The error is a failed reload of this content, so *Retry* reloads; false for a failed
         * action, whose own control is still on screen.
         */
        val reloadFailed: Boolean = false,
    ) : ScreenState<T>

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
 *
 * It also ends a refresh in progress -- a failure and a live indicator can't both be true
 * of the same content at once.
 *
 * [reload] marks the failure as that of a reload, so the screen offers *Retry*; leave it false for a failed
 * action, whose own control is still on screen.
 */
fun <T> ScreenState<T>.failing(message: UserMessage, reload: Boolean = false): ScreenState<T> =
    if (this is ScreenState.Data) {
        copy(error = message, refreshing = false, reloadFailed = reload)
    } else {
        ScreenState.Error(message)
    }

/**
 * A reload starting over content that still stands.
 *
 * Clears [ScreenState.Data.error] in the same emission that sets the flag, matching what
 * `StoreViewModel.mutate` and `ChatViewModel.send` already do for their own spinners.
 *
 * A no-op on [ScreenState.Loading], which already draws a full-screen spinner, and on
 * [ScreenState.Error], which has no content to keep. That condition is the reason this
 * exists at all rather than being a `copy` at each call site -- the same reason [failing]
 * exists.
 */
fun <T> ScreenState<T>.refreshing(): ScreenState<T> =
    if (this is ScreenState.Data) copy(error = null, reloadFailed = false, refreshing = true) else this

/**
 * What a screen calls after its snackbar has shown the message: the error is spent, the content
 * and any reload in flight stand. A no-op where there is no content to carry an error.
 */
fun <T> ScreenState<T>.errorShown(): ScreenState<T> =
    if (this is ScreenState.Data) copy(error = null, reloadFailed = false) else this

/**
 * Whether a reload is in flight over content that still stands.
 *
 * Reads the flag without asking the caller to narrow the type first. The
 * `(state as? ScreenState.Data)?.refreshing == true` this replaces stood at every
 * `PullToRefreshBox` call site, and `tools/new_app.py` stamps one into every new
 * plugin -- so that count grows with the store, not with the codebase.
 *
 * An extension rather than a member of [ScreenState]: only [ScreenState.Data] can carry
 * the flag, and a member would have to answer for [ScreenState.Loading] and
 * [ScreenState.Error] as well. The answer there is "no" -- [ScreenState.Loading] draws a
 * full-screen spinner instead, and [refreshing] is a documented no-op on both -- which is
 * what this returns, but stating it once here beats each branch overriding it.
 */
val ScreenState<*>.isRefreshing: Boolean
    get() = this is ScreenState.Data && refreshing
