package com.superin.apps.notes

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.superin.apps.notes.generated.NoteOut
import com.superin.apps.notes.generated.NotePage
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.errorShown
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
@Immutable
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
 * three ceilings. A tag that appears only on a page this session never loaded is missing
 * from the row. A tag whose last use was deleted -- or edited away, which is the commoner
 * gesture, since the tag field is in every open of the editor -- lingers in it until the
 * plugin is reopened (tapping it then shows the "nothing matched" line, which is
 * recoverable). And a tag introduced by a note created or edited *outside* the filter in
 * force is missing until a reload that returns that note, because [applyNotes] never took
 * the row. All three close the same way: a `GET /notes/tags` endpoint, out of scope here.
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

    // Which cursor chain [cursor] belongs to, bumped by every reload. A load-more
    // compares this and not the cursor value, because a cursor encodes only the last
    // row's (updated_at, _id) -- see encode_cursor in apps/notes/service/api.py -- so
    // two chains whose page one ends on the same row spell their cursors identically.
    // A chip tap makes that plausible (the newest matching note is often page one's
    // tail), and a value comparison would then pass a page belonging to the parameters
    // the user has just left. Store retired its own epoch counter by cancelling the
    // loader instead; a load-more cannot be cancelled-and-restarted that way, because
    // there is no request to reissue -- the chain it belonged to is gone.
    private var chain = 0

    // The two list parameters. Here rather than only in the payload because the payload
    // exists only in ScreenState.Data, and a reload has to know what to ask for from any
    // state -- including the Error a failed search left behind.
    private var query: String = ""
    private var tag: String? = null

    // The pending debounced reload, kept so the next keystroke can cancel it. Only the
    // timer: `refresh()` starts a coroutine of its own, so this job completes the moment
    // the delay elapses and cancelling it afterwards stops nothing -- which is what
    // [loadJob] is for.
    private var searchJob: Job? = null

    // The list load in flight, and the only one there is: refresh, search, the chip row,
    // the inline error's Retry and pull-to-refresh all go through [refresh].
    private var loadJob: Job? = null

    private val knownTags: List<String>
        get() = (_state.value as? ScreenState.Data)?.value?.tags.orEmpty()

    // Named launchGuarded rather than `run` so it does not shadow Kotlin's stdlib `run`
    // scope function inside this class. Every coroutine that touches the API goes
    // through it, so the two error positions below are decided in exactly one place.
    // The debounce timer in [search] is deliberately outside it: it makes no request
    // and so has no error position of its own.
    // `onSuccess` runs only after `block()` succeeds, so a caller (the editor clearing its
    // draft) can rely on it never firing for a failed operation.
    private inline fun launchGuarded(
        reload: Boolean = false,
        crossinline onSuccess: () -> Unit = {},
        crossinline block: suspend () -> Unit,
    ) = viewModelScope.launch {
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
            _state.update { it.failing(e.toUserMessage(messages), reload) }
        }
    }

    /** Replaces the list with the first page for the parameters in force. */
    private suspend fun reload() {
        val page = api.list(cursor = null, q = query.ifBlank { null }, tag = tag)
        cursor = page.nextCursor
        chain++
        val notes = page.rows()
        _state.value = ScreenState.Data(
            NotesContent(notes, page.nextCursor != null, query, tag, tagsOf(knownTags, notes)),
        )
    }

    /**
     * Maps a mutation's known result into the standing payload, and refreshes the chip
     * vocabulary with any tag a row it *kept* introduced -- a row the filter in force
     * excludes brings its tags no further than the request that created it, which is
     * the third ceiling [tagsOf] names.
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
        // A load issued before this mutation has a request out against pre-mutation server
        // state, and reload()'s wholesale write would land over the row just applied -- the
        // note the user wrote, gone, with the editor already closed behind it. Ask again
        // rather than drop it: refresh() cancels the stale load, and whoever started it
        // wanted current data, which this is. StoreViewModel's mutate() ends the same way;
        // this is the half of its protocol the loadJob guard alone does not cover.
        if (loadJob?.isActive == true) refresh()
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

    /** The snackbar that showed [ScreenState.Data.error] has left; forget it. */
    fun errorShown() {
        _state.update { it.errorShown() }
    }

    fun refresh() {
        // Cancel rather than skip, and here rather than in the debounce: the caller asking
        // again means the caller wants current data, and a stale in-flight response landing
        // after a newer one would show older state -- the old query's rows under the new
        // query's box, and worse, the old chain's cursor, which the next loadMore would then
        // page from. Cancelling is the whole guard: a load suspended in api.list() resumes
        // with CancellationException instead of a value, and no suspension point stands
        // between a value arriving and reload()'s writes, so a cancelled load can never
        // assign. StoreViewModel.refresh guards its own loader the same way and for the
        // same reason. Cancelling `searchJob` cannot do this job -- refresh() starts its own
        // coroutine, so that one has already completed by the time a request is in flight.
        loadJob?.cancel()
        // Only refresh, not the mutations: each of those applies a result it already has
        // and shows no indicator of its own.
        _state.update { it.refreshing() }
        loadJob = launchGuarded(reload = true) { reload() }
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
     * for. It is only a timer, though: two keystrokes further apart than the window each
     * reach [refresh], and it is [refresh]'s own `loadJob?.cancel()` -- not `searchJob` --
     * that keeps a slow early response from landing after a fast later one.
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
        val requestChain = chain
        launchGuarded {
            val page = api.list(cursor = requestCursor, q = query.ifBlank { null }, tag = tag)
            // A refresh landed while this page was in flight and started a new cursor
            // chain, so this response belongs to a pagination sequence that no longer
            // exists. Dropping it is not a lost page: the refreshed first page is what the
            // user is looking at, and appending page three to it would leave page two
            // missing for the session.
            if (chain != requestChain) return@launchGuarded
            // Read fresh, after the await, not captured before launchGuarded started: a
            // mutation racing this load-more must not be clobbered by a stale snapshot.
            val current = (_state.value as? ScreenState.Data)?.value?.notes.orEmpty()
            // Append rather than replace, and de-dupe by id: a note created or edited
            // between the two requests shifts the server's keyset window, so a row can
            // legitimately arrive on both pages. (A double tap is already dropped by the
            // cursor guard above -- both reads see the same cursor, so the second response
            // returns there before reaching this.)
            val known = current.mapTo(mutableSetOf()) { it.id }
            val merged = current + page.rows().filterNot { it.id in known }
            cursor = page.nextCursor
            // A copy, not a fresh ScreenState.Data: rebuilding it takes the defaults
            // `error = null, refreshing = false`, which would retract the pull indicator
            // over a refresh still in flight and quietly clear a message this append has
            // nothing to say about. reload() rebuilds on purpose -- a completed refresh
            // legitimately ends both.
            _state.update { state ->
                if (state !is ScreenState.Data) {
                    state
                } else {
                    state.copy(
                        value = NotesContent(
                            merged,
                            page.nextCursor != null,
                            query,
                            tag,
                            tagsOf(state.value.tags, merged),
                        ),
                    )
                }
            }
        }
    }

    /**
     * Whether a row the server just handed back belongs in the list as it is filtered now.
     *
     * Exact for the tag: equality against a list field is containment in Mongo, so this is
     * the same clause `list_notes` applies.
     *
     * ponytail: `q` is not evaluated here, so a note created or edited while a search is in
     * force stays in the list even if it does not match -- a `$text` match (stemming,
     * tokenisation, the index's own language) cannot be reproduced client-side. Of the two
     * wrong answers that leaves, keeping the note the user just saved beats hiding it, which
     * reads as a save that failed; either way the next refresh settles it. Upgrade path:
     * `reload()` instead of applying locally while `query` is non-blank, at the cost of
     * every page loaded after the first.
     */
    private fun matchesFilter(row: NoteRow): Boolean = tag == null || tag in row.tags

    // A block body, not `= launchGuarded(...)`: the expression form infers Job, and a
    // cancellable handle to a mutation nobody should cancel is not a promise this class
    // wants to make. refresh() and loadMore() are block-bodied for the same reason.
    fun create(title: String, body: String, tags: List<String>, onSuccess: () -> Unit = {}) {
        launchGuarded(onSuccess = onSuccess) {
            // Prepended, not appended: an unfiltered list is ordered -updated_at and a new
            // note's stamp is now, so the server's own next page one would put it first too.
            // Applied locally rather than by reloading page one, which would drop every page
            // loaded after it. Left out entirely when the tag filter in force excludes it --
            // that same page one would not return it at all, so inserting it would be a row
            // contradicting the filter the user is looking at.
            val created = api.create(title, body, tags).row()
            applyNotes { if (matchesFilter(created)) listOf(created) + it else it }
        }
    }

    fun update(id: String, title: String, body: String, tags: List<String>, onSuccess: () -> Unit = {}) {
        launchGuarded(onSuccess = onSuccess) {
            val updated = api.update(id, title, body, tags).row()
            // Moved to the front, not swapped in place. Every accepted PATCH bumps
            // `updated_at` (apps/notes/service/api.py) and the list is ordered by it, so a
            // row left where it was would disagree with the very next refresh -- and with
            // the note the user just edited being, by the server's own ordering, the newest
            // thing they have. An edit that takes the note outside the tag filter in force
            // removes it instead: promoting a row that page one would no longer return is
            // the disagreement, not the fix.
            applyNotes { notes ->
                val without = notes.filterNot { it.id == id }
                if (matchesFilter(updated)) listOf(updated) + without else without
            }
        }
    }

    fun delete(id: String, onSuccess: () -> Unit = {}) {
        launchGuarded(onSuccess = onSuccess) {
            api.delete(id)
            // By id rather than by reloading: the deleted note may sit on page one while
            // later pages are loaded, and page one alone would drop those.
            applyNotes { notes -> notes.filterNot { it.id == id } }
        }
    }
}
