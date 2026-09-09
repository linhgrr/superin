package com.superin.apps.notes

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.notes.generated.NoteOut
import com.superin.apps.notes.generated.NotePage
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.failing
import com.superin.platform.sdk.ui.refreshing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.OffsetDateTime

/** How long the search box may go quiet before the request goes out. */
private const val SEARCH_DEBOUNCE_MS = 300L

/**
 * One row of the list, and the whole of what the editor edits.
 *
 * A UI type rather than the generated [NoteOut] it is built from, for one reason: the
 * server's `updated_at` is a string, and the row shows *when* the note changed, so
 * somebody has to parse it. That belongs where a bad value can be reported -- inside a
 * load's `try`, via [serverTimeMillis] -- not in the composable that draws the row, where
 * a throw takes the screen down mid-composition. `:app`'s `ConversationRow` exists for
 * exactly this and is the shape copied here.
 */
@Immutable
data class NoteRow(
    val id: String,
    val title: String,
    val body: String,
    val tags: List<String>,
    // The comment is also what keeps ktlint's function-signature rule from collapsing
    // these five properties onto one line.
    val updatedAtMillis: Long,
)

/**
 * Everything this screen needs alongside its list travels in here, not on
 * [ScreenState]'s branches -- that is what keeps the platform's state type cheap to
 * change. Must be effectively immutable: [ScreenState.Data] is only structurally
 * compared, so a mutated-and-re-emitted list recomposes nothing.
 *
 * @param hasMore true while the server has more notes than [notes] holds. The cursor
 *   itself stays private to [NotesViewModel] -- a fetch parameter, not something the
 *   screen needs -- so this Boolean is the one bit of paging state the payload carries.
 * @param query the live search text. A request parameter owned by the ViewModel and
 *   carried back out here so the search field renders from state alone; the keystroke
 *   lands immediately while the request it triggers is debounced. See [search].
 * @param tag the tag being filtered on, or null for none. Combines with [query] rather
 *   than replacing it, because the endpoint treats them as independent clauses.
 * @param tags the vocabulary the chip row offers. See [tagsOf] for how it is built and
 *   what that costs.
 */
data class NotesContent(
    val notes: List<NoteRow>,
    val hasMore: Boolean = false,
    val query: String = "",
    val tag: String? = null,
    val tags: List<String> = emptyList(),
)

/**
 * A server timestamp (`created_at` / `updated_at`) as epoch milliseconds.
 *
 * [OffsetDateTime], not `Instant.parse`: the backend's `UtcMillis` fields serialize with
 * an explicit `+00:00` offset (server/sdk/datetime_utils.py), and API 26's `Instant.parse`
 * accepts only the `Z` spelling of the same instant.
 *
 * Deliberately strict, with no fallback. A value this cannot parse is our own backend
 * breaking its own contract, and every alternative lies: `now()` re-stamps a note with the
 * moment it was fetched, and epoch 0 dates every note 1970. The throw is safe because
 * every caller is inside [launchGuarded]'s `try`, so a malformed stamp fails the request
 * that carried it -- a state this screen already renders.
 */
private fun serverTimeMillis(iso: String): Long = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

private fun NoteOut.row(): NoteRow = NoteRow(id, title, body, tags, serverTimeMillis(updatedAt))

private fun NotePage.rows(): List<NoteRow> = items.map { it.row() }

/**
 * The tag chip row's vocabulary: every tag seen on a note loaded so far, sorted.
 *
 * Accumulated over [known] rather than recomputed from [notes] alone, because a tag filter
 * narrows the loaded set to notes carrying that one tag -- recomputing would collapse the
 * row to the chip already selected and leave no way to switch to another tag.
 *
 * ponytail: there is no tags endpoint, so this is the whole vocabulary available and it has
 * two ceilings. A tag that appears only on a page this session never loaded is missing from
 * the row, and a tag whose last note was deleted lingers in it until the plugin is reopened
 * (tapping it then shows the "nothing matched" line, which is recoverable). Both close the
 * same way: a `GET /notes/tags` endpoint, which is out of scope for this task.
 */
private fun tagsOf(known: List<String>, notes: List<NoteRow>): List<String> =
    (known + notes.flatMap { it.tags }).distinct().sorted()

class NotesViewModel(private val api: NotesApi) : ViewModel() {
    // Notes' own error codes and their messages. The platform SDK maps only its own
    // vocabulary; a plugin's codes carry its id as a prefix and it renders them itself.
    // tools/lint/check_isolation.py checks that every code the service raises has a string
    // of the same name in this module's res/values.
    private val messages = mapOf("notes_note_not_found" to UserMessage(R.string.notes_note_not_found))

    private val _state = MutableStateFlow<ScreenState<NotesContent>>(ScreenState.Loading)
    val state: StateFlow<ScreenState<NotesContent>> = _state

    // The server-issued cursor for the next page. Deliberately not part of
    // NotesContent: refresh() and loadMore() carry it forward without a state write
    // of their own, and only the Boolean it implies goes out in the payload.
    private var cursor: String? = null

    // The two list parameters. Here rather than only in the payload because the payload
    // exists only in ScreenState.Data, and a reload has to know what to ask for from any
    // state -- including the Error a failed search left behind.
    private var query: String = ""
    private var tag: String? = null

    // The pending debounced reload, kept so the next keystroke can cancel it.
    private var searchJob: Job? = null

    private val knownTags: List<String>
        get() = (_state.value as? ScreenState.Data)?.value?.tags.orEmpty()

    // Named launchGuarded rather than `run` so it does not shadow Kotlin's stdlib `run`
    // scope function inside this class. Every coroutine this ViewModel starts goes
    // through it, so the two error positions below are decided in exactly one place.
    // `onSuccess` runs only after `block()` succeeds, so a caller (the editor clearing its
    // draft) can rely on it never firing for a failed operation.
    private inline fun launchGuarded(crossinline onSuccess: () -> Unit = {}, crossinline block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                onSuccess()
            } catch (e: CancellationException) {
                // Rethrow before the Exception catch below: CancellationException IS an
                // Exception, and Kotlin takes the first matching clause, so reversing
                // this order would silently swallow cancellation and break structured
                // concurrency.
                throw e
            } catch (e: Exception) {
                // failing(), not a bare ScreenState.Error: a failure over a standing
                // list -- a failed mutation, or a refresh that finds nothing wrong with
                // what is already on screen -- must not blank it. Only a failure with
                // nothing loaded yet becomes Error, which is the transition failing()
                // encodes. `messages` is this plugin's own vocabulary: the SDK maps the
                // platform's codes and never learns notes_note_not_found.
                _state.update { it.failing(e.toUserMessage(messages)) }
            }
        }
    }

    /** Replaces the list with the first page for the parameters in force. */
    private suspend fun reload() {
        val page = api.list(cursor = null, q = query.ifBlank { null }, tag = tag)
        cursor = page.nextCursor
        val notes = page.rows()
        _state.value = ScreenState.Data(
            NotesContent(notes, page.nextCursor != null, query, tag, tagsOf(knownTags, notes)),
        )
    }

    /**
     * Maps a mutation's known result into the standing payload, and refreshes the chip
     * vocabulary with any tag it introduced.
     *
     * A mutation cannot succeed against a screen that never loaded, so any other state is
     * left alone -- provably, not just assumed: every mutation here runs on a note taken
     * from a rendered row or from an editor the screen only opens over
     * [ScreenState.Data]. Widen that gate and a mutation can again land on a screen with
     * nothing to update, silently, since this function's no-op branch has no error to
     * surface.
     *
     * Clears [ScreenState.Data.error] in the same emission: a mutation that reached here
     * succeeded, so the message a previous attempt left is no longer true. `StoreViewModel`
     * clears its own the same way.
     */
    private fun applyNotes(transform: (List<NoteRow>) -> List<NoteRow>) {
        _state.update { state ->
            if (state !is ScreenState.Data) return@update state
            val notes = transform(state.value.notes)
            state.copy(
                value = state.value.copy(notes = notes, tags = tagsOf(state.value.tags, notes)),
                error = null,
            )
        }
    }

    /**
     * Publishes the list parameters into the payload so the search field and the chips
     * render the user's own input at once, ahead of the reload it triggers -- a control
     * that waited for the response would feel broken.
     */
    private fun showParameters() {
        _state.update { state ->
            if (state is ScreenState.Data) state.copy(value = state.value.copy(query = query, tag = tag)) else state
        }
    }

    fun refresh() = launchGuarded {
        // Only refresh, not the mutations: each of those applies a result it already has
        // and shows no indicator of its own.
        _state.update { it.refreshing() }
        reload()
    }

    /**
     * Loads the list only if there is nothing loaded yet.
     *
     * For a caller whose effect re-runs while this ViewModel does not. `NotesAppEntry`
     * builds it with `viewModel { }`, scoping it to the `NavBackStackEntry`, which survives
     * a configuration change -- rotation, fold, split-screen resize, dark-mode toggle --
     * while the composition around it is rebuilt. Unguarded, each of those costs a request
     * and, since [refresh] sets the refreshing flag, paints a pull indicator over a list
     * nobody asked to reload.
     *
     * Here rather than as an `if` in the screen: *when* a load is needed is a fact about
     * this ViewModel's state, not a rendering decision. [ScreenState.Data] -- a list
     * standing on screen -- is the only state a reload would disturb, so it is the whole
     * predicate; see the comment in the body.
     */
    fun refreshIfUnloaded() {
        // Not `is ScreenState.Loading`: [ScreenState.Error] is "a first load that produced
        // nothing to keep" by its own KDoc, which is equally unloaded -- so treating it as
        // loaded would leave a launch that failed offline stuck on the error screen with no
        // retry beyond the user's own tap. [ScreenState.Data] is the only state a reload
        // would disturb, so it is the whole predicate.
        if (state.value !is ScreenState.Data) refresh()
    }

    /**
     * Records the search text now and asks the server [SEARCH_DEBOUNCE_MS] later.
     *
     * The debounce is the point: `q` is a `$text` query behind a text index, and firing one
     * per keystroke would spend a request on every prefix of a word nobody meant to search
     * for. Cancelling the pending job rather than filtering the responses also means only
     * the last query is ever in flight, so a slow early response cannot land after a fast
     * later one and leave the list disagreeing with the box.
     */
    fun search(text: String) {
        query = text
        showParameters()
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            refresh()
        }
    }

    /**
     * Filters on a tag, or clears the filter with null.
     *
     * Reloads at once, unlike [search]: a chip tap is one deliberate act, not a stream.
     * The pending debounce is cancelled because [query] is already up to date, so this
     * reload carries the newest text too and a later one would only repeat it.
     */
    fun selectTag(tag: String?) {
        this.tag = tag
        showParameters()
        searchJob?.cancel()
        refresh()
    }

    fun loadMore() {
        val requestCursor = cursor ?: return
        launchGuarded {
            val page = api.list(cursor = requestCursor, q = query.ifBlank { null }, tag = tag)
            // A refresh landed while this page was in flight and reset the cursor chain,
            // so this response belongs to a pagination sequence that no longer exists.
            // Dropping it is not a lost page: the refreshed first page is what the user
            // is looking at, and appending page three to it would leave page two missing
            // for the session.
            if (cursor != requestCursor) return@launchGuarded
            // Read fresh, after the await, not captured before launchGuarded started: a
            // mutation racing this load-more must not be clobbered by a stale snapshot.
            val current = (_state.value as? ScreenState.Data)?.value?.notes.orEmpty()
            // Append rather than replace, and guard against a double-tap appending the
            // same page twice.
            val known = current.mapTo(mutableSetOf()) { it.id }
            val merged = current + page.rows().filterNot { it.id in known }
            cursor = page.nextCursor
            _state.value = ScreenState.Data(
                NotesContent(merged, page.nextCursor != null, query, tag, tagsOf(knownTags, merged)),
            )
        }
    }

    fun create(title: String, body: String, tags: List<String>, onSuccess: () -> Unit = {}) = launchGuarded(onSuccess) {
        // Prepended, not appended: the list is ordered -updated_at and a new note's
        // stamp is now, so the server's own next page one would put it first too.
        // Applied locally rather than by reloading page one, which would drop every
        // page loaded after it.
        val created = api.create(title, body, tags)
        applyNotes { listOf(created.row()) + it }
    }

    fun update(id: String, title: String, body: String, tags: List<String>, onSuccess: () -> Unit = {}) =
        launchGuarded(onSuccess) {
            val updated = api.update(id, title, body, tags)
            // Moved to the front, not swapped in place. Every accepted PATCH bumps
            // `updated_at` (apps/notes/service/api.py) and the list is ordered by it, so a
            // row left where it was would disagree with the very next refresh -- and with
            // the note the user just edited being, by the server's own ordering, the newest
            // thing they have.
            applyNotes { notes -> listOf(updated.row()) + notes.filterNot { it.id == id } }
        }

    fun delete(id: String, onSuccess: () -> Unit = {}) = launchGuarded(onSuccess) {
        api.delete(id)
        // By id rather than by reloading: the deleted note may sit on page one while later
        // pages are loaded, and page one alone would drop those.
        applyNotes { notes -> notes.filterNot { it.id == id } }
    }
}
