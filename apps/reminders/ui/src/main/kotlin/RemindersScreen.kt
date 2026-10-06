package com.superin.apps.reminders

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.apps.reminders.generated.ReminderIn
import com.superin.apps.reminders.generated.ReminderOut
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.Repeat
import com.superin.platform.sdk.ui.AccessoryButton
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.LargeTitle
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SectionHeader
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.SuperinRefreshBox
import com.superin.platform.sdk.ui.SuperinScaffold
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.rowMotion
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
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
        // ponytail: read per recomposition, so a screen left open past midnight keeps yesterday's
        // Today/Tomorrow until its next state change; key it on a day-tick if that ever matters.
        today = LocalDate.now(),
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
    // What "Today" and "Tomorrow" mean in the day headers; the Route passes LocalDate.now(), a
    // preview or a test a fixed day. A parameter, as ExpensesScreen's, so neither reads a clock.
    today: LocalDate,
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

    // No imePadding anywhere on this screen: the accessory rides the keyboard by the union rule
    // (spec §2), and the editor is a sheet in its own window.
    SuperinScaffold(
        // The scaffold hosts this one state above the accessory: Undo and the error message
        // share it, and an error replacing a showing Undo is intended.
        snackbarHostState = snackbar,
        accessory = {
            // Present from the start, enabled once a standing Data exists to create against:
            // gated at onClick alone, a first load still in flight would offer a dead button.
            AccessoryButton(
                icon = com.superin.platform.sdk.R.drawable.superin_ic_add_circle,
                label = stringResource(R.string.reminders_add),
                onClick = { target = NEW_REMINDER },
                enabled = state is ScreenState.Data,
            )
        },
    ) { padding ->
        // ScreenContent draws Loading and Error itself and runs the slot below for Data alone, so
        // this screen cannot render its list -- or its "nothing here yet" line -- while the first
        // request is still in flight. `modifier` reaches only those two; Data pads by contentPadding.
        ScreenContent(
            state,
            onRetry = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
            title = stringResource(R.string.reminders_title),
        ) { content, _ ->
            SuperinRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                topInset = padding.calculateTopPadding(),
                modifier = Modifier.fillMaxSize(),
            ) {
                RemindersList(
                    items = content.items,
                    today = today,
                    zone = zone,
                    locale = locale,
                    resources = resources,
                    padding = padding,
                    onOpen = { target = it.id },
                    onDelete = ::delete,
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

/**
 * The loaded list under the floating chrome: the large title, then the empty state, or one inset
 * group per day, headed by that day. One list, so the title scrolls away with the rows (spec §2)
 * and every row and header moves with [rowMotion] -- an edit that moves a reminder to another day
 * slides it into that day's group.
 */
@Composable
private fun RemindersList(
    items: List<ReminderOut>,
    today: LocalDate,
    zone: ZoneId,
    locale: Locale,
    resources: Resources,
    padding: PaddingValues,
    onOpen: (ReminderOut) -> Unit,
    onDelete: (ReminderOut) -> Unit,
) {
    // The ViewModel keeps the list soonest first, so grouping by the next fire's local day keeps
    // both the days and the rows within a day in that order.
    val days = remember(items, zone) {
        items.groupBy { serverInstant(it.nextFireAt).atZone(zone).toLocalDate() }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item(key = "title") { LargeTitle(stringResource(R.string.reminders_title)) }
        if (items.isEmpty()) {
            item(key = "empty") {
                // An item, not a sibling of the list: the pull reaches it through the list's nested
                // scroll, and the empty state and the first reminder fade into each other. Centred in
                // the viewport, as the shell's empty states are -- IllustratedState is Top-arranged.
                Column(rowMotion().fillParentMaxHeight(), verticalArrangement = Arrangement.Center) {
                    IllustratedState(
                        MascotPose.Rest,
                        title = stringResource(R.string.reminders_empty),
                        body = stringResource(R.string.reminders_empty_body),
                    )
                }
            }
        }
        days.forEach { (day, rows) ->
            // "day-" so a header's key can never equal a reminder's id.
            item(key = "day-$day") { SectionHeader(dayLabel(day, today, locale), rowMotion()) }
            itemsIndexed(rows, key = { _, item -> item.id }) { index, item ->
                RemindersItemRow(
                    item = item,
                    index = index,
                    count = rows.size,
                    resources = resources,
                    zone = zone,
                    locale = locale,
                    onOpen = { onOpen(item) },
                    onDelete = { onDelete(item) },
                    modifier = rowMotion(),
                )
            }
        }
    }
}

/** A day header's words: "Today", "Tomorrow", or the medium date in the app's language. */
@Composable
private fun dayLabel(day: LocalDate, today: LocalDate, locale: Locale): String = when (day) {
    today -> stringResource(R.string.reminders_today)
    today.plusDays(1) -> stringResource(R.string.reminders_tomorrow)
    else -> day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
}

/** One reminder: a row of its day's inset group, its text and delete, its summary and next fire. */
@Composable
private fun RemindersItemRow(
    item: ReminderOut,
    index: Int,
    count: Int,
    resources: Resources,
    zone: ZoneId,
    locale: Locale,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = SuperinTheme.colors
    Column(modifier.insetGroupItem(index, count)) {
        if (index > 0) InsetSeparator()
        // Delete sits beside the whole text block, not the title line: a 48 dp button in the
        // title's row pushed the summary a button-height below its title.
        Row(
            Modifier
                .fillMaxWidth()
                // The whole row opens the editor, matching NoteCard and TodoTaskRow.
                // Role.Button, because a row is not one by shape.
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(Spacing.base),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(
                    item.text,
                    style = MaterialTheme.typography.titleSmall,
                    color = c.label,
                )
                Text(
                    item.summary(resources, zone, locale),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.label2,
                )
                // Repeating only: a one-time reminder's summary already carries its instant, so
                // a "Next:" line would say the same date-time twice.
                if (item.repeat != null) {
                    Text(
                        stringResource(R.string.reminders_next, item.nextFireText(zone, locale)),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.label2,
                    )
                }
            }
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
            today = LocalDate.of(2026, 9, 25),
        )
    }
}
