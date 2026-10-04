package com.superin.apps.reminders

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.apps.reminders.generated.ReminderIn
import com.superin.apps.reminders.generated.ReminderOut
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.Repeat
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/**
 * The editor's target while composing a reminder the server has not seen yet.
 *
 * A sentinel rather than a second `Boolean` beside the id, so the whole of "which reminder
 * is open" survives a rotation as one `rememberSaveable` String -- the same call NotesScreen
 * makes for `NEW_NOTE`. Safe as the empty string: a stored id is `uuid4().hex`
 * (apps/reminders/service/api.py, tools.py), which never is.
 */
private const val NEW_REMINDER = ""

/**
 * The band at the bottom that the FAB owns: its height, its [Spacing.screenMargin] inset, and
 * one margin more as the gap above it. The list's bottom padding, so the last card can scroll
 * out from under the FAB, and the snackbar's, so it sits above the FAB rather than on it.
 * 56dp is the M3 `FloatingActionButton` container size -- M3 exposes no public token for it.
 */
private val FabSize = 56.dp
private val FabClearance = FabSize + Spacing.screenMargin * 2

/**
 * This screen's integration half: the ViewModel's state collected here, its methods
 * handed on as callbacks, so [RemindersScreen] stays a pure function of that state. Splitting
 * the two is the platform's hard rule -- never pass a ViewModel into a Screen, nor into
 * any composable under one. What it buys is at the bottom of this file: previews of the
 * real screen, from a state literal, with no API and no transport.
 */
@Composable
fun RemindersRoute(vm: RemindersViewModel, editReminderId: String? = null) {
    // Here and not in the Screen: asking for a load is integration, and a Screen that
    // fired it could not be previewed or driven from a state literal. Keyed on Unit, so
    // it runs once per entry into this destination -- see RemindersViewModel.refreshIfUnloaded
    // for why that still re-runs against a ViewModel which survives the composition.
    LaunchedEffect(Unit) { vm.refreshIfUnloaded() }
    RemindersScreen(
        state = vm.state.collectAsStateWithLifecycle().value,
        onRefresh = vm::refresh,
        onCreate = vm::create,
        onUpdate = vm::update,
        onDelete = vm::delete,
        onRestore = vm::restore,
        onErrorShown = vm::errorShown,
        editReminderId = editReminderId,
    )
}

@Composable
fun RemindersScreen(
    // The whole ScreenState, not its unwrapped payload: ScreenContent below is what
    // matches on it, in one place, so no Route ever has to. The comment is also what
    // keeps ktlint's function-signature rule from collapsing these two parameters
    // onto one line, which for a long app id would then break max_line_length.
    state: ScreenState<RemindersContent>,
    onRefresh: () -> Unit,
    onCreate: (ReminderIn, () -> Unit) -> Unit,
    onUpdate: (String, ReminderIn, () -> Unit) -> Unit,
    onDelete: (String, () -> Unit) -> Unit,
    onRestore: (String, ReminderIn) -> Unit,
    onErrorShown: () -> Unit,
    editReminderId: String? = null,
) {
    // One zone and one locale for the whole screen, so a row's summary, its next-fire
    // line and a freshly opened draft all agree with each other. LocalConfiguration
    // rather than Locale.getDefault(): both ultimately come from the same Configuration,
    // but only the former recomposes when it changes underneath a running app.
    val zone = remember { ZoneId.systemDefault() }
    val locale = LocalConfiguration.current.locales[0]
    val resources = LocalContext.current.resources

    // The editor's own state, in the Screen and not the ViewModel -- the call NotesScreen
    // makes. `target` is rememberSaveable, so a rotation mid-edit reopens the editor on the
    // same reminder. The draft below is only the editor's seed, recomputed from what the
    // ViewModel still has loaded; what was typed since survives in ReminderEditor, which
    // saves its own draft.
    var target by rememberSaveable { mutableStateOf(editReminderId) }

    // Whether this editor has tried a save -- the payload's `error` is whatever last
    // failed, including a refresh from before the sheet was even open, and showing that
    // unconditionally would read as a rejected save nobody attempted. Keyed on `target`,
    // like NotesScreen's own flag, so it resets each time the editor opens on a
    // different reminder.
    var actionAttempted by rememberSaveable(target) { mutableStateOf(false) }

    // Looked up fresh every recomposition, not cached: after a process-death restore,
    // `target` comes back from rememberSaveable before the new ViewModel's first load
    // lands, so `item` is null on that first pass. `located` (NotesList's own name for
    // this, at NotesScreen.kt's highlightedIndex/located pair) is what lets the draft
    // below recompute once the item actually shows up, rather than caching that first
    // null forever under a `remember(target)` that never saw it change.
    val data = state as? ScreenState.Data
    val item = data?.value?.items?.find { it.id == target }
    val located = item != null
    val draft = remember(target, located) {
        when (target) {
            null -> null
            NEW_REMINDER -> ReminderDraft.new(ZonedDateTime.now(zone))
            else -> item?.let { ReminderDraft.from(it, zone) }
        }
    }

    // Delete at once, then offer Undo -- Material's delete-with-undo, not a confirm first. Only
    // on success: a delete that failed has deleted nothing, and says so in a snackbar.
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val deletedText = stringResource(R.string.reminders_deleted)
    val undoLabel = stringResource(R.string.reminders_undo)
    fun delete(item: ReminderOut) = onDelete(item.id) {
        scope.launch {
            // Replace rather than queue: showSnackbar waits its turn behind the one showing,
            // so a second quick delete would otherwise sit out the first's whole timeout.
            snackbar.currentSnackbarData?.dismiss()
            // Long, and explicitly: M3 defaults a snackbar with an action to Indefinite.
            val result = snackbar.showSnackbar(deletedText, undoLabel, duration = SnackbarDuration.Long)
            // Restored exactly as it was, under its own id, zone and every Repeat field included --
            // not through ReminderDraft, which models fewer fields and writes the device's zone.
            // A one-time reminder whose moment passed in the meantime comes back as a 422 in a
            // snackbar; any failed Undo lands there, and the reminder stays deleted.
            if (result == SnackbarResult.ActionPerformed) {
                onRestore(item.id, ReminderIn(text = item.text, at = item.at, repeat = item.repeat))
            }
        }
    }

    // The editor draws its own save failure inline; the snackbar would sit behind its scrim.
    val inlineError = target != null && actionAttempted

    // Closing the editor forgets what it showed, so a failed attempt does not resurface as a snackbar.
    // Only an attempt's failure: a failed refresh's Retry snackbar was never shown inline and must
    // survive the close.
    fun closeEditor() {
        target = null
        if (actionAttempted) onErrorShown()
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = Spacing.screenMargin)) {
            // ScreenContent draws Loading and Error itself and runs the slot below for
            // Data alone, so this screen cannot render its list -- or its "nothing here
            // yet" line -- while the first request is still in flight.
            ScreenContent(state, onRetry = onRefresh, modifier = Modifier.weight(1f)) { content, _ ->
                PullToRefreshBox(
                    isRefreshing = state.isRefreshing,
                    onRefresh = onRefresh,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    // A Column inside the box, not the if/else directly: BoxScope and
                    // ColumnScope both carry @LayoutScopeMarker, so the outer Column's
                    // receiver is hidden here -- and both branches below need it, the
                    // empty state for its weight and the list for being declared on
                    // ColumnScope.
                    Column(Modifier.fillMaxSize()) {
                        if (content.items.isEmpty()) {
                            // PullToRefreshBox delivers its gesture through nested scroll
                            // alone -- no pointer input of its own -- so a non-scrollable
                            // child here would leave the pull with nothing to dispatch to.
                            // Centred inside the scrollable Column, as the shell's empty states
                            // are: IllustratedState is Top-arranged, so weight alone parks it at the top.
                            Column(
                                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                IllustratedState(
                                    MascotPose.Rest,
                                    title = stringResource(R.string.reminders_empty),
                                    body = stringResource(R.string.reminders_empty_body),
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                                // The FAB floats over the last card's lower right; without
                                // this that card could never scroll clear of it.
                                contentPadding = PaddingValues(bottom = FabClearance),
                            ) {
                                items(content.items, key = { it.id }) { item ->
                                    RemindersItemRow(
                                        item = item,
                                        resources = resources,
                                        zone = zone,
                                        locale = locale,
                                        onOpen = { target = item.id },
                                        onDelete = { delete(item) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Rendered only once there is a standing Data to create against -- not merely
        // gated at onClick -- so a first load still in flight shows no dead-looking FAB.
        if (state is ScreenState.Data) {
            FloatingActionButton(
                onClick = { target = NEW_REMINDER },
                modifier = Modifier.align(Alignment.BottomEnd).padding(Spacing.screenMargin),
            ) {
                Icon(
                    painterResource(com.superin.platform.sdk.R.drawable.superin_ic_add),
                    contentDescription = stringResource(R.string.reminders_add),
                )
            }
        }

        // Positioned by hand rather than by a Scaffold of this screen's own, which would bring
        // its own background, insets and FAB spacing into a screen the shell already frames.
        // Above the FAB, where M3's Scaffold puts it too, so neither covers the other.
        // The same host carries Undo and the error message: an error replacing a showing Undo is intended.
        SuperinMessageSnackbar(
            data?.error.takeUnless { inlineError },
            snackbar,
            onShown = onErrorShown,
            onRetry = onRefresh.takeIf { data?.reloadFailed == true },
        )
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = FabClearance))
    }

    draft?.let { d ->
        ReminderEditor(
            initial = d,
            isNew = target == NEW_REMINDER,
            // Read off the state rather than from the slot above: the editor is drawn
            // outside it, and a save that failed is the one failure the user cannot see
            // behind the scrim -- onSuccess never fires, so the sheet stays open over it.
            // Only once something has actually been tried.
            error = if (actionAttempted) data?.error else null,
            onDismiss = ::closeEditor,
            onSave = { updated ->
                // Set before the mutation runs, not inside onSuccess: a save that fails
                // never calls it, and the whole point is to show that failure.
                actionAttempted = true
                when (val id = target) {
                    NEW_REMINDER -> onCreate(updated.toInput(zone)) { closeEditor() }
                    null -> Unit
                    else -> onUpdate(id, updated.toInput(zone)) { closeEditor() }
                }
            },
        )
    }
}

@Composable
private fun RemindersItemRow(
    item: ReminderOut,
    resources: Resources,
    zone: ZoneId,
    locale: Locale,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    RaisedCard {
        Column(
            Modifier
                .fillMaxWidth()
                // The whole card opens the editor, matching NoteCard and TodoTaskRow.
                // Role.Button, because a card is not one by shape.
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(Spacing.base),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    item.text,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDelete) {
                    Icon(
                        painterResource(com.superin.platform.sdk.R.drawable.superin_ic_delete),
                        // One resource for every row, not the item's own text: the
                        // platform's icon-only delete buttons in Notes/Todo carry the
                        // row's title in theirs, but this plugin's brief pins the plain
                        // "Delete reminder" string instead.
                        contentDescription = stringResource(R.string.reminders_delete),
                    )
                }
            }
            Text(
                item.summary(resources, zone, locale),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Repeating only: a one-time reminder's summary already carries its instant, so
            // a "Next:" line would say the same date-time twice.
            if (item.repeat != null) {
                Text(
                    stringResource(R.string.reminders_next, item.nextFireText(zone, locale)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// Both themes, because the palette is defined for both and a screen that only looks
// right in one is a bug nobody sees until a user switches. The whole screen rather than
// one row, which is what the Route/Screen split above buys: RemindersScreen is a pure
// function, so a state literal is the entire fixture -- no ViewModel, no API, no
// MockEngine.
@Preview(name = "Reminders, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun RemindersScreenPreviewLight() = RemindersScreenPreview(darkTheme = false)

@Preview(name = "Reminders, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun RemindersScreenPreviewDark() = RemindersScreenPreview(darkTheme = true)

/** The branch the loaded previews cannot show, and the one whose scrollability the pull needs. */
@Preview(name = "Reminders, empty", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun RemindersScreenPreviewEmpty() = RemindersScreenPreview(darkTheme = false, items = emptyList())

@Preview(name = "Reminders, empty, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun RemindersScreenPreviewEmptyDark() = RemindersScreenPreview(darkTheme = true, items = emptyList())

/** A failed mutation standing over the list it failed on -- what launchGuarded's catch produces. */
@Preview(name = "Reminders, error over content", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun RemindersScreenPreviewFailing() = RemindersScreenPreview(
    darkTheme = false,
    error = UserMessage(R.string.reminders_not_found),
)

@Preview(name = "Reminders, error over content, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun RemindersScreenPreviewFailingDark() = RemindersScreenPreview(
    darkTheme = true,
    error = UserMessage(R.string.reminders_not_found),
)

private val PREVIEW_ITEMS = listOf(
    ReminderOut(
        id = "1",
        text = "Take pills",
        at = "2026-09-25T00:00:00Z",
        repeat = null,
        nextFireAt = "2026-09-25T00:00:00Z",
    ),
    ReminderOut(
        id = "2",
        text = "Stretch",
        at = null,
        repeat = Repeat(
            every = Repeat.Every.day,
            time = "07:00",
            start = "2026-09-01",
            tz = "Asia/Ho_Chi_Minh",
        ),
        nextFireAt = "2026-09-25T00:00:00Z",
    ),
    ReminderOut(
        id = "3",
        text = "Gym",
        at = null,
        repeat = Repeat(
            every = Repeat.Every.week,
            time = "18:30",
            start = "2026-09-01",
            tz = "Asia/Ho_Chi_Minh",
            weekdays = listOf(0, 2, 4),
        ),
        nextFireAt = "2026-09-25T00:00:00Z",
    ),
    ReminderOut(
        id = "4",
        text = "Pay rent",
        at = null,
        repeat = Repeat(
            every = Repeat.Every.month,
            time = "09:00",
            start = "2026-09-01",
            tz = "Asia/Ho_Chi_Minh",
            monthDay = 1,
        ),
        nextFireAt = "2026-10-01T02:00:00Z",
    ),
)

/**
 * The whole screen from one state literal, which is what the Route/Screen split above
 * buys: no ViewModel, no API, no MockEngine. One of each [RepeatKind] by default, so a
 * reviewer sees every summary line this plugin renders without opening the editor.
 */
@Composable
private fun RemindersScreenPreview(
    darkTheme: Boolean,
    items: List<ReminderOut> = PREVIEW_ITEMS,
    error: UserMessage? = null,
) {
    SuperinTheme(darkTheme = darkTheme) {
        RemindersScreen(
            state = ScreenState.Data(RemindersContent(items), error = error),
            onRefresh = {},
            onCreate = { _, _ -> },
            onUpdate = { _, _, _ -> },
            onDelete = { _, _ -> },
            onRestore = { _, _ -> },
            onErrorShown = {},
        )
    }
}
