package com.superin.apps.notes

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.AccessoryButton
import com.superin.platform.sdk.ui.CapsuleChip
import com.superin.platform.sdk.ui.CapsuleSearchField
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.LargeTitle
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinLoadMoreRow
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.SuperinRefreshBox
import com.superin.platform.sdk.ui.SuperinScaffold
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import com.superin.platform.sdk.ui.theme.rowMotion

/**
 * The editor's target while composing a note the server has not seen yet.
 *
 * A sentinel rather than a second `Boolean` beside the id, because the whole of "which
 * note is open" then survives a rotation as one `rememberSaveable` String with no custom
 * Saver. Safe as the empty string: a stored id is a Mongo ObjectId, which never is.
 */
private const val NEW_NOTE = ""

/** How many tags a card shows before the rest become a "+n". */
private const val CARD_TAGS = 3

/**
 * This screen's integration half: the ViewModel's state collected here, its methods
 * handed on as callbacks, so [NotesScreen] stays a pure function of that state. Splitting
 * the two is the platform's hard rule -- never pass a ViewModel into a Screen, nor into
 * any composable under one. What it buys is at the bottom of this file: previews of the
 * real screen, from a state literal, with no API and no transport.
 *
 * @param noteId see [NotesScreen]. Arrives from the chat card's params via
 *   [NotesAppEntry], as plain data -- the platform carries this plugin's own keys and
 *   never reads them.
 */
@Composable
fun NotesRoute(vm: NotesViewModel, noteId: String? = null) {
    // Here and not in the Screen: asking for a load is integration, and a Screen that
    // fired it could not be previewed or driven from a state literal. Keyed on Unit, so
    // it runs once per entry into this destination -- see NotesViewModel.refreshIfUnloaded
    // for why that still re-runs against a ViewModel which survives the composition.
    LaunchedEffect(Unit) { vm.refreshIfUnloaded() }
    NotesScreen(
        state = vm.state.collectAsStateWithLifecycle().value,
        highlightedNoteId = noteId,
        onRefresh = vm::refresh,
        onSearch = vm::search,
        onSelectTag = vm::selectTag,
        // Four parameters each, not three: `create` and `update` take the continuation
        // that closes the editor, so the Screen keeps ownership of its own draft and these
        // stay method references rather than lambdas needing the draft hoisted up here.
        onCreate = vm::create,
        onUpdate = vm::update,
        onDelete = vm::delete,
        onLoadMore = vm::loadMore,
        onErrorShown = vm::errorShown,
    )
}

/**
 * @param highlightedNoteId the note a tapped chat card was about, or null when Notes was
 *   opened from the Apps tab. Tints that card and scrolls it into view once the loaded page
 *   holds it, so the user lands on the thing they asked about rather than on a list where
 *   they have to find it again. A note that is not in the loaded page is neither tinted nor
 *   scrolled to: the screen loads one page and does not page through the rest hunting.
 * @param onCreate title, body, tags, plus what to run only if the create succeeded -- the
 *   Screen passes its own "close the editor", so a failed save leaves the draft in the
 *   fields with the message above them. [NotesViewModel.create] has exactly this shape,
 *   which is why it needs no wrapper.
 */
@Composable
fun NotesScreen(
    // The whole ScreenState, not its unwrapped payload: ScreenContent below is what
    // matches on it, in one place, so no Route ever has to. The comment is also what keeps
    // ktlint's function-signature rule from collapsing these parameters onto one line.
    state: ScreenState<NotesContent>,
    highlightedNoteId: String?,
    onRefresh: () -> Unit,
    onSearch: (text: String) -> Unit,
    onSelectTag: (tag: String?) -> Unit,
    onCreate: (title: String, body: String, tags: List<String>, onSuccess: () -> Unit) -> Unit,
    onUpdate: (id: String, title: String, body: String, tags: List<String>, onSuccess: () -> Unit) -> Unit,
    onDelete: (id: String, onSuccess: () -> Unit) -> Unit,
    onLoadMore: () -> Unit,
    onErrorShown: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val data = state as? ScreenState.Data

    // The editor's own state, in the Screen and not the ViewModel: which note is open and
    // what has been typed into it are this screen's business, not the ViewModel's -- the
    // call ProfileScreen makes for its delete-confirm dialog. `rememberSaveable` and not
    // `remember`, unlike there: a typed draft has to survive a rotation where a confirm
    // prompt does not. Four Strings, which the default Saver handles as they are.
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var draftTitle by rememberSaveable { mutableStateOf("") }
    var draftBody by rememberSaveable { mutableStateOf("") }
    var draftTags by rememberSaveable { mutableStateOf("") }

    // Whether this editor has tried anything -- saved or deleted. The payload's `error` is
    // whatever last failed, including a refresh from before the sheet was even open, and
    // presenting that above the fields would read as a rejected save; showing nothing at
    // all is worse, though, because the sheet's one error slot is the only report either
    // action has. Both lambdas below set it. Keyed on `target`, so it resets each time the
    // editor opens on a different note.
    var actionAttempted by rememberSaveable(target) { mutableStateOf(false) }

    // The sheet draws its own save or delete failure inline; a snackbar would sit behind its scrim.
    val inlineError = target != null && actionAttempted

    // Closing the editor forgets what it showed, so a failed attempt does not resurface as a snackbar.
    // Only an attempt's failure: a failed refresh's Retry snackbar was never shown inline and must
    // survive the close.
    fun closeEditor() {
        target = null
        if (actionAttempted) onErrorShown()
    }

    fun openEditor(note: NoteRow?) {
        target = note?.id ?: NEW_NOTE
        val (title, body, tags) = draftOf(note)
        draftTitle = title
        draftBody = body
        draftTags = tags
    }

    // No imePadding: the accessory rides the keyboard by the union rule, and both together would
    // float it a tab bar's height above it (spec §2). The search field's keyboard needs nothing:
    // the field sits at the top, and the list scrolls under it.
    SuperinScaffold(
        snackbarHostState = snackbar,
        accessory = {
            // Present from the first frame, enabled once the first load lands: `create` applies its
            // result through a helper that is deliberately a no-op on any other state, so a note
            // created before the list existed would be one this screen then never shows. TodoScreen
            // gates its add on the same condition.
            AccessoryButton(
                icon = com.superin.platform.sdk.R.drawable.superin_ic_add_circle,
                label = stringResource(R.string.notes_action_new),
                onClick = { openEditor(null) },
                enabled = state is ScreenState.Data,
            )
        },
    ) { padding ->
        // ScreenContent draws Loading and Error itself and runs the slot below for Data alone, so
        // this screen cannot render its list -- or its "nothing here yet" line, or a search box over
        // a list that does not exist yet -- while the first request is still in flight. `modifier`
        // reaches only those two; Data lays out its own list with contentPadding.
        ScreenContent(
            state,
            onRetry = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
            title = stringResource(R.string.notes_title),
        ) { content, _ ->
            SuperinRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                topInset = padding.calculateTopPadding(),
                modifier = Modifier.fillMaxSize(),
            ) {
                NotesList(
                    content = content,
                    highlightedNoteId = highlightedNoteId,
                    padding = padding,
                    onSearch = onSearch,
                    onSelectTag = onSelectTag,
                    onOpen = { openEditor(it) },
                    onLoadMore = onLoadMore,
                )
            }
        }
    }
    SuperinMessageSnackbar(
        data?.error.takeUnless { inlineError },
        snackbar,
        onShown = onErrorShown,
        onRetry = onRefresh.takeIf { data?.reloadFailed == true },
    )

    target?.let { id ->
        val dirty = if (id == NEW_NOTE) {
            listOf(draftTitle, draftBody, draftTags).any { it.isNotBlank() }
        } else {
            // Against the seed openEditor derived, re-derived from the note as loaded now. A
            // note no longer in the loaded page has nothing to compare with, so it asks.
            val note = (state as? ScreenState.Data)?.value?.notes?.find { it.id == id }
            note == null || draftOf(note) != Triple(draftTitle, draftBody, draftTags)
        }
        NotesEditorSheet(
            editing = id != NEW_NOTE,
            dirty = dirty,
            title = draftTitle,
            body = draftBody,
            tagText = draftTags,
            // Read off the state rather than taken from the slot above: the sheet is drawn
            // outside it, and a save or a delete that failed is the one failure the user
            // cannot see behind the scrim -- `onSuccess` never fires, so the sheet stays
            // open over it. Only once something has been tried -- see `actionAttempted`.
            error = if (actionAttempted) data?.error else null,
            onTitleChange = { draftTitle = it },
            onBodyChange = { draftBody = it },
            onTagTextChange = { draftTags = it },
            onSave = {
                // Closed only once the mutation's local update has actually run, so a
                // failed save leaves the draft in the fields instead of discarding it
                // alongside the error message.
                actionAttempted = true
                val tags = parseTags(draftTags)
                val title = draftTitle.trim()
                if (id == NEW_NOTE) {
                    onCreate(title, draftBody, tags) { closeEditor() }
                } else {
                    onUpdate(id, title, draftBody, tags) { closeEditor() }
                }
            },
            onDelete = if (id == NEW_NOTE) {
                null
            } else {
                // The flag as much as the call: delete is this plugin's only delete
                // affordance and it lives in this sheet, so a failure it did not record
                // is a button that does nothing, twice, with no reason given.
                (
                    {
                        actionAttempted = true
                        onDelete(id) { closeEditor() }
                    }
                    )
            },
            onDismiss = ::closeEditor,
        )
    }
}

/**
 * The editor's title, body and tag text as [NotesScreen] seeds them for [note], or for a new
 * note when it is null. One function for the seed and the dirty check, so the two cannot
 * disagree. Tags are joined with the separator parseTags splits on, so opening a note and
 * saving it untouched cannot change its tags.
 */
private fun draftOf(note: NoteRow?) = Triple(
    note?.title.orEmpty(),
    note?.body.orEmpty(),
    note?.tags?.joinToString(", ").orEmpty(),
)

/**
 * The line an empty list shows, and it is three different sentences.
 *
 * "You have no notes" and "your search found none" call for different next actions -- write
 * one, or search for something else -- and telling a user with two hundred notes that they
 * have none is the failure this branch exists to avoid. The search text wins over the tag
 * when both are set: it is the more specific thing the user just typed.
 */
@Composable
private fun emptyLine(content: NotesContent): Pair<String, String?> = when {
    content.query.isNotBlank() -> stringResource(R.string.notes_empty_search, content.query.trim()) to null
    content.tag != null -> stringResource(R.string.notes_empty_tag, content.tag) to null
    // Only the plain empty notebook has something to suggest; a search or tag miss is just a miss.
    else -> stringResource(R.string.notes_empty) to stringResource(R.string.notes_empty_body)
}

/** The rows above the first note: the large title, the search field and the tag row. */
private const val NOTES_FIRST_ITEM = 3

/**
 * The search box, which drives the `q` parameter.
 *
 * Every keystroke goes straight out to [NotesViewModel.search] -- the debounce is there,
 * not here, because *when to ask the server* is a fact about the request and a screen that
 * held a timer of its own could not be driven from a state literal.
 *
 * The spec's gray capsule (§4). Its placeholder goes once there is text, but the capsule also
 * carries the placeholder as its semantic name, so the field a screen reader lands on after the
 * first keystroke is still "Search your notes" (WCAG 3.3.2, Level A).
 */
@Composable
private fun NotesSearchField(query: String, onSearch: (String) -> Unit, modifier: Modifier = Modifier) {
    CapsuleSearchField(
        value = query,
        // Capped like the editor's fields, and for the same reason: `q` is declared
        // max_length=200, so a pasted 201st character would answer validation_error on
        // every keystroke past the cap instead of just not fitting.
        onValueChange = { if (it.length <= NOTE_QUERY_MAX) onSearch(it) },
        placeholder = stringResource(R.string.notes_search_placeholder),
        modifier = modifier,
    )
}

/**
 * The tag filter, which drives the `tag` parameter and combines with the search above.
 *
 * Horizontally scrollable rather than wrapped: a note may carry twenty tags, and a row that
 * grew downwards would push the list off the screen. Draws nothing until some loaded note has
 * a tag, so a user who does not use tags never sees a filter for them -- but its list item is
 * always there, so the notes always start at [NOTES_FIRST_ITEM], and the row's arrival moves
 * the notes down through rowMotion instead of jumping them.
 */
@Composable
private fun NotesTagRow(
    tags: List<String>,
    selected: String?,
    onSelectTag: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedRow(tags.takeIf { it.isNotEmpty() }, modifier) { shown ->
        Row(
            Modifier
                .fillMaxWidth()
                .selectableGroup()
                // Padded inside the scroll, so a chip scrolls out to the screen's edge, not to the margin.
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screenMargin)
                // The gap below rides inside the animated row, so it leaves with the chips.
                .padding(bottom = Spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            CapsuleChip(
                selected = selected == null,
                onClick = { onSelectTag(null) },
                label = stringResource(R.string.notes_filter_all),
                singleChoice = true,
            )
            shown.forEach { tag ->
                CapsuleChip(
                    selected = selected == tag,
                    // Tapping the selected chip clears the filter, so the row needs no
                    // second control to undo itself.
                    onClick = { onSelectTag(tag.takeIf { it != selected }) },
                    label = tag,
                    singleChoice = true,
                )
            }
        }
    }
}

/**
 * Everything the loaded screen shows, as one LazyColumn under the floating chrome: the large
 * title, the search field, the tag row, then the notes as one inset group or the empty line.
 * One list, so the title and the search scroll away with the notes (spec §2) and every row
 * moves with [rowMotion].
 */
@Composable
private fun NotesList(
    content: NotesContent,
    highlightedNoteId: String?,
    padding: PaddingValues,
    onSearch: (String) -> Unit,
    onSelectTag: (String?) -> Unit,
    onOpen: (NoteRow) -> Unit,
    onLoadMore: () -> Unit,
) {
    val notes = content.notes
    val listState = rememberLazyListState()
    // Keyed on whether the row is locatable, not on where it is: `notes` arrives after the
    // first frame, and the index is -1 both then and for a note on a page this screen never
    // loaded, so one flag covers both. Keying on the index instead would re-fire on every
    // change of *position*, and create and update both move rows to the head by design --
    // so writing a note would yank the viewport back to whatever a chat card pointed at,
    // away from the note just written, every time. Animated so the one scroll that does
    // happen is legible rather than looking like the row simply rendered at the top.
    //
    // A search or a tag filter that excludes the highlighted note therefore neither tints
    // nor scrolls to it, which is the same answer as "not in the loaded page" and the right
    // one: the filter is the user's own more recent choice.
    val highlightedIndex = notes.indexOfFirst { it.id == highlightedNoteId }
    val located = highlightedIndex >= 0
    LaunchedEffect(highlightedNoteId, located) {
        if (located) listState.animateScrollToItem(highlightedIndex + NOTES_FIRST_ITEM)
    }

    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = padding) {
        item(key = "title") { LargeTitle(stringResource(R.string.notes_title)) }
        item(key = "search") {
            NotesSearchField(
                content.query,
                onSearch,
                rowMotion().padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm),
            )
        }
        item(key = "tags") {
            NotesTagRow(content.tags, content.tag, onSelectTag, rowMotion())
        }
        if (notes.isEmpty()) {
            item(key = "empty") {
                // An item, not a sibling of the list: the pull reaches it through the list's nested
                // scroll, the search field stays above a search that found nothing, and the empty
                // line and the first note fade into each other. Centred in the viewport, as the
                // shell's empty states are -- IllustratedState itself is Top-arranged.
                val (title, body) = emptyLine(content)
                Column(rowMotion().fillParentMaxHeight(), verticalArrangement = Arrangement.Center) {
                    IllustratedState(MascotPose.Rest, title = title, body = body)
                }
            }
        } else {
            itemsIndexed(notes, key = { _, note -> note.id }) { index, note ->
                NoteCard(
                    note,
                    highlighted = note.id == highlightedNoteId,
                    index = index,
                    count = notes.size,
                    onOpen = { onOpen(note) },
                    modifier = rowMotion(),
                )
            }
            // The client half of the endpoint's cursor paging. Without it the screen would show
            // only the first page, for good and in silence.
            if (content.hasMore) {
                item(key = "more") { SuperinLoadMoreRow(onLoadMore, rowMotion()) }
            }
        }
    }
}

/** One note: a row of the notes' inset group -- title and time, a two-line excerpt, its tags. */
@Composable
private fun NoteCard(
    note: NoteRow,
    highlighted: Boolean,
    index: Int,
    count: Int,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = SuperinTheme.colors
    // The note a chat card was about, tinted under the group's clip so the tint keeps the row's corners.
    val tint = animatedColor(if (highlighted) c.tintSoft else c.tintSoft.copy(alpha = 0f), "highlight")
    Column(modifier.insetGroupItem(index, count).background(tint)) {
        if (index > 0) InsetSeparator()
        Column(
            Modifier
                .fillMaxWidth()
                // The whole row opens the editor, which is also this plugin's only route
                // to editing and deleting. Role.Button, because a row is not one by shape.
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(Spacing.base),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    note.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // The title takes the weight and ellipsizes, so a long one shortens itself
                // rather than pushing the timestamp off the row.
                Text(
                    updatedLine(note.updatedAtMillis),
                    style = MaterialTheme.typography.labelSmall,
                    color = c.label2,
                    modifier = Modifier.padding(start = Spacing.sm),
                )
            }

            if (note.body.isNotBlank()) {
                // The excerpt, cut by the layout rather than by slicing the string: two
                // lines of whatever fits this width in this locale, and no risk of cutting
                // a multi-byte character in half.
                Text(
                    note.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.label2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (note.tags.isNotEmpty()) NoteTagRow(note.tags)
        }
    }
}

@Composable
internal fun NoteTagRow(tags: List<String>, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        // fill = false, so short tags stay short and only a long one is capped
        // at its share of the row and ellipsized.
        tags.take(CARD_TAGS).forEach { NoteTagPill(it, Modifier.weight(1f, fill = false)) }
        if (tags.size > CARD_TAGS) {
            Text(
                stringResource(R.string.notes_tags_more, tags.size - CARD_TAGS),
                style = MaterialTheme.typography.labelSmall,
                color = SuperinTheme.colors.label2,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }
    }
}

/**
 * "Today, 14:32" for a note's last change, in the in-app locale.
 *
 * [DateUtils.getRelativeDateTimeString] is correct across midnight by construction and
 * localises "Today"/"Yesterday"/an absolute date itself, which a `notes_updated` resource
 * fed a bare time could not: it would hard-code the word, so a screen left open across
 * midnight would label yesterday's notes Today. `:app`'s chat transcript formats its own
 * timestamps with the identical call, which a plugin cannot reach -- see the report's
 * findings on the SDK's surface.
 */
@Composable
private fun updatedLine(millis: Long): String = DateUtils.getRelativeDateTimeString(
    LocalContext.current,
    millis,
    DateUtils.DAY_IN_MILLIS,
    DateUtils.WEEK_IN_MILLIS,
    0,
).toString()

// A fixed instant rather than `now()`, so a preview renders the same string every time it
// is opened -- 2026-02-25T09:33:20Z.
private const val PREVIEW_AT = 1_772_012_000_000L

private val PREVIEW_NOTES = listOf(
    NoteRow(
        id = "1",
        title = "Standup notes",
        body = "Ship the notes plugin. Ask whether the tags endpoint is worth doing before the store listing.",
        tags = listOf("work", "standup"),
        updatedAtMillis = PREVIEW_AT,
    ),
    NoteRow(
        id = "2",
        title = "Bánh mì recipe",
        body = "",
        tags = listOf("food", "recipe", "saigon", "weekend"),
        updatedAtMillis = PREVIEW_AT,
    ),
    NoteRow(
        id = "3",
        title = "Books to read",
        body = "Seeing Like a State.",
        tags = emptyList(),
        updatedAtMillis = PREVIEW_AT,
    ),
)

private val PREVIEW_TAGS = listOf("food", "recipe", "saigon", "standup", "weekend", "work")

@Preview(name = "Notes, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun NotesScreenPreviewLight() = NotesScreenPreview(darkTheme = false)

@Preview(name = "Notes, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun NotesScreenPreviewDark() = NotesScreenPreview(darkTheme = true)

/** A failed mutation standing over the list it failed on -- what launchGuarded's catch produces. */
@Preview(name = "Notes, error over content", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun NotesScreenPreviewFailingLight() = NotesScreenPreview(
    darkTheme = false,
    error = UserMessage(R.string.notes_note_not_found),
)

@Preview(name = "Notes, error over content, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun NotesScreenPreviewFailingDark() = NotesScreenPreview(
    darkTheme = true,
    error = UserMessage(R.string.notes_note_not_found),
)

/** The branch the loaded previews cannot show, and the one whose scrollability the pull needs. */
@Preview(name = "Notes, empty", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun NotesScreenPreviewEmptyLight() = NotesScreenPreview(darkTheme = false, notes = emptyList())

@Preview(name = "Notes, empty, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun NotesScreenPreviewEmptyDark() = NotesScreenPreview(darkTheme = true, notes = emptyList())

/**
 * The other empty state: a search that matched nothing, which is a different sentence from
 * having no notes and the one a reviewer would otherwise have to type a query to see.
 */
@Preview(name = "Notes, search matched nothing", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun NotesScreenPreviewNoMatch() = NotesScreenPreview(
    darkTheme = false,
    notes = emptyList(),
    query = "bánh mì",
)

/**
 * The third empty sentence, and the one the tag row's stated ceiling depends on being
 * visible: a chip whose last note was deleted or edited away stays in the row, and this is
 * what tapping it shows.
 */
@Preview(name = "Notes, no notes for this tag", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun NotesScreenPreviewNoTagMatch() = NotesScreenPreview(
    darkTheme = false,
    notes = emptyList(),
    tag = "saigon",
)

/**
 * The whole screen from one state literal, which is what the Route/Screen split above
 * buys: no ViewModel, no API, no MockEngine. `highlightedNoteId` is set, so the tint a chat
 * card produces stays visible without a device.
 */
@Composable
private fun NotesScreenPreview(
    darkTheme: Boolean,
    notes: List<NoteRow> = PREVIEW_NOTES,
    query: String = "",
    tag: String? = null,
    error: UserMessage? = null,
) {
    SuperinTheme(darkTheme = darkTheme) {
        NotesScreen(
            state = ScreenState.Data(
                NotesContent(notes, notes.isNotEmpty(), query, tag, PREVIEW_TAGS),
                error = error,
            ),
            highlightedNoteId = "2",
            onRefresh = {},
            onSearch = {},
            onSelectTag = {},
            onCreate = { _, _, _, _ -> },
            onUpdate = { _, _, _, _, _ -> },
            onDelete = { _, _ -> },
            onLoadMore = {},
            onErrorShown = {},
        )
    }
}
