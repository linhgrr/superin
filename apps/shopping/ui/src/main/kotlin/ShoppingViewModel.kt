package com.superin.apps.shopping

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.shopping.generated.ShoppingItemIn
import com.superin.apps.shopping.generated.ShoppingItemOut
import com.superin.apps.shopping.generated.ShoppingItemPatch
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.errorShown
import com.superin.platform.sdk.ui.failing
import com.superin.platform.sdk.ui.refreshing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The longest name the server takes (apps/shopping/service/models.py `ItemName`). */
internal const val ITEM_NAME_MAX = 80

/** The most items one POST /items takes (apps/shopping/service/models.py `AddItems`). */
internal const val ADD_BATCH = 30

// Write keys that are not an item's: a stored id is a Mongo ObjectId, never one of these.
private const val ADDING = "add"
private const val CLEARING = "clear-checked"

/** The pill's text as names: one per comma- or newline-separated piece, trimmed and cut at 80 (spec §4.4). */
internal fun splitItems(text: String): List<String> =
    text.split(',', '\n').map { it.trim().take(ITEM_NAME_MAX).trim() }.filter { it.isNotEmpty() }

/** The whole list as the server holds it (<= 300 rows, unpaginated), oldest first. Grouping is display. */
data class ShoppingContent(val items: List<ShoppingItemOut>) {
    /** Still to buy, under their aisles in shelf order. */
    internal val toBuy: List<Pair<ShoppingAisle, List<ShoppingItemOut>>>
        get() = byAisle(items.filterNot { it.checked })

    /** Bought, oldest first: the "Bought · N" section. */
    val bought: List<ShoppingItemOut> get() = items.filter { it.checked }
}

class ShoppingViewModel(private val api: ShoppingApi) : ViewModel() {
    private val _state = MutableStateFlow<ScreenState<ShoppingContent>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<ShoppingContent>> = _state

    // Cancelled by every newer load, so a slower, older GET can never land last.
    private var loadJob: Job? = null

    // Writes in flight, by item id, ADDING or CLEARING. A second write on a key while one is in
    // flight is dropped: a double tap on Add cannot add a batch twice, a double tap on a checkbox
    // cannot race itself, and a swipe on a row whose tick is still in flight does not delete it.
    private val writing = mutableSetOf<String>()

    private inline fun launchGuarded(reload: Boolean = false, crossinline block: suspend () -> Unit): Job =
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.failing(e.toUserMessage(SHOPPING_MESSAGES), reload) }
            }
        }

    fun refresh() {
        _state.update { it.refreshing() }
        load(reload = true)
    }

    /** On arrival and on a return: only a list that never loaded is fetched again. */
    fun refreshIfUnloaded() {
        if (state.value !is ScreenState.Data) refresh()
    }

    fun errorShown() {
        _state.update { it.errorShown() }
    }

    /** [text]'s pieces into aisle other, at most ADD_BATCH per request; [onSuccess] once all have landed. */
    fun add(text: String, onSuccess: () -> Unit = {}) {
        val names = splitItems(text)
        if (names.isEmpty()) return
        mutate(ADDING, onSuccess) {
            names.chunked(ADD_BATCH).forEach { batch ->
                api.add(batch.map { ShoppingItemIn(name = it, aisle = ShoppingItemIn.Aisle.other) })
            }
        }
    }

    fun setChecked(id: String, checked: Boolean) =
        mutate(id) { put(api.update(id, ShoppingItemPatch(checked = checked))) }

    fun update(id: String, patch: ShoppingItemPatch, onSuccess: () -> Unit = {}) =
        mutate(id, onSuccess) { put(api.update(id, patch)) }

    /** Off the list at once, as the swipe ends. [onDeleted] gets the row DELETE returned, which Undo restores. */
    fun delete(item: ShoppingItemOut, onDeleted: (ShoppingItemOut) -> Unit = {}) {
        if (item.id in writing) return
        edit { c -> c.copy(items = c.items.filterNot { it.id == item.id }) }
        mutate(item.id) { onDeleted(api.delete(item.id)) }
    }

    /** Undo of a delete: [row] must be what DELETE returned, never a row read earlier. */
    fun restore(row: ShoppingItemOut) = mutate(row.id) { put(api.restore(row)) }

    fun clearChecked() = mutate(CLEARING) {
        api.clearChecked()
        edit { c -> c.copy(items = c.items.filterNot { it.checked }) }
    }

    private fun load(reload: Boolean) {
        loadJob?.cancel()
        loadJob = launchGuarded(reload) { show(api.list()) }
    }

    // A write is never cancelled: it may already have happened. Its reload goes through load(),
    // which cancels any older in-flight GET, so the list ends on what the server holds. The reload
    // follows a failed write too: that is what puts back a row a failed delete took off.
    private fun mutate(key: String, onSuccess: () -> Unit = {}, call: suspend () -> Unit) {
        if (!writing.add(key)) return
        launchGuarded {
            try {
                call()
                onSuccess()
            } finally {
                writing.remove(key)
                load(reload = false)
            }
        }
    }

    /** The row a write answered with, in its place, or appended for a restored one. The reload settles order. */
    private fun put(row: ShoppingItemOut) = edit { c ->
        val at = c.items.indexOfFirst { it.id == row.id }
        c.copy(items = if (at < 0) c.items + row else c.items.toMutableList().apply { set(at, row) })
    }

    private inline fun edit(crossinline change: (ShoppingContent) -> ShoppingContent) {
        _state.update { s -> if (s is ScreenState.Data) s.copy(value = change(s.value)) else s }
    }

    // Not `apply`: a member by that name would shadow the stdlib scope function in this class.
    private fun show(items: List<ShoppingItemOut>) {
        // An error a write raised while this load was in flight stays.
        _state.update { ScreenState.Data(ShoppingContent(items), error = (it as? ScreenState.Data)?.error) }
    }
}
