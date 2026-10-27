package com.superin.apps.habits

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.apps.habits.generated.HabitSummary
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.AccessoryButton
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.LargeTitle
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.SuperinRefreshBox
import com.superin.platform.sdk.ui.SuperinScaffold
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.rowMotion
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
import java.time.LocalDate
import com.superin.platform.sdk.R as SdkR

/** The editor's target while adding: a stored id is a Mongo ObjectId, never empty (NotesScreen's NEW_NOTE). */
private const val NEW_HABIT = ""

/**
 * Integration half: collects the ViewModel and hands its methods on, so [HabitsScreen] stays a pure
 * function of state.
 *
 * @param openHabitId comes from Habits' chat card: scroll to that habit and open it once it is listed.
 */
@Composable
fun HabitsRoute(vm: HabitsViewModel, openHabitId: String?) {
    // On arrival and on every return to the app: a list read yesterday shows yesterday's dots.
    LifecycleResumeEffect(vm) {
        vm.refreshIfUnloaded()
        onPauseOrDispose {}
    }
    // Once per arrival from a card, so a later reload does not reopen it.
    var pendingOpen by rememberSaveable(openHabitId) { mutableStateOf(openHabitId) }
    HabitsScreen(
        state = vm.state.collectAsStateWithLifecycle().value,
        openHabitId = pendingOpen,
        onOpenConsumed = { pendingOpen = null },
        onRefresh = vm::refresh,
        onToggle = vm::toggle,
        onOpenHabit = vm::openHabit,
        onCloseHabit = vm::closeHabit,
        onCreate = vm::create,
        onRename = vm::rename,
        onDelete = vm::delete,
        onPause = vm::pause,
        onResume = vm::resume,
        onErrorShown = vm::errorShown,
    )
}

/**
 * Layout A (spec §3.5, §4): the large title, how many are done today, then the habits in one inset
 * group, whose dots each toggle their day. A row opens the habit; the accessory adds one.
 *
 * @param openHabitId a habit to scroll to and open once it is listed; the Screen calls
 *   [onOpenConsumed] when it has.
 */
@Composable
fun HabitsScreen(
    // The whole ScreenState: ScreenContent below is the one place that matches on it.
    state: ScreenState<HabitsContent>,
    openHabitId: String?,
    onOpenConsumed: () -> Unit,
    onRefresh: () -> Unit,
    onToggle: (String, LocalDate, Boolean) -> Unit,
    onOpenHabit: (String) -> Unit,
    onCloseHabit: () -> Unit,
    onCreate: (String, () -> Unit) -> Unit,
    onRename: (String, String, () -> Unit) -> Unit,
    onDelete: (String) -> Unit,
    // Answers whether the write started (HabitsViewModel.pause).
    onPause: (String, LocalDate?, () -> Unit) -> Boolean,
    onResume: (String) -> Unit,
    onErrorShown: () -> Unit,
) {
    val data = state as? ScreenState.Data
    val habits = data?.value?.habits
    val listState = rememberLazyListState()

    // The name editor, saved across a rotation as NotesScreen's: which habit (NEW_HABIT to add),
    // the name it opened with (the dirty check) and what has been typed since.
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var seed by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    // Whether this editor tried a save; only then is the standing error its own.
    var editAttempted by rememberSaveable(target) { mutableStateOf(false) }
    // The open sheet (the ViewModel's), and whether it tried a Delete or a Resume: the same rule.
    val detail = data?.value?.detail
    val sheetHabit = habits?.find { it.id == detail?.habitId }
    var sheetAttempted by rememberSaveable(detail?.habitId) { mutableStateOf(false) }
    // The pause sheet's habit, and whether it tried a pause: the same rule again.
    var pausing by rememberSaveable { mutableStateOf<String?>(null) }
    val pauseHabit = habits?.find { it.id == pausing }
    var pauseAttempted by rememberSaveable(pausing) { mutableStateOf(false) }
    // The choice whose write is in flight. A refusal ends it: the error it raised stands instead.
    var pauseChoice by rememberSaveable(pausing) { mutableStateOf<PauseChoice?>(null) }
    val inlineError = (target != null && editAttempted) ||
        (sheetHabit != null && sheetAttempted) ||
        (pauseHabit != null && pauseAttempted)

    fun openEditor(id: String, start: String) {
        target = id
        seed = start
        name = start
    }

    // Closing forgets a failed save's error, so it does not resurface as a snackbar.
    fun closeEditor() {
        target = null
        if (editAttempted) onErrorShown()
    }

    fun closeSheet() {
        onCloseHabit()
        if (sheetAttempted) onErrorShown()
    }

    fun closePause() {
        pausing = null
        if (pauseAttempted) onErrorShown()
    }

    LaunchedEffect(openHabitId, habits) {
        val id = openHabitId ?: return@LaunchedEffect
        val index = habits.orEmpty().indexOfFirst { it.id == id }
        if (index < 0) {
            // Loaded and not listed (deleted since the card): drop the id, or it lingers across reloads.
            if (habits != null) onOpenConsumed()
            return@LaunchedEffect
        }
        listState.animateScrollToItem(index + HABITS_FIRST_ITEM)
        onOpenHabit(id)
        onOpenConsumed()
    }

    val snackbar = remember { SnackbarHostState() }
    SuperinScaffold(
        snackbarHostState = snackbar,
        accessory = {
            AccessoryButton(
                SdkR.drawable.superin_ic_add_circle,
                label = stringResource(R.string.habits_add),
                onClick = { openEditor(NEW_HABIT, "") },
                // There from the start, live once the first load lands: a create's result goes into the loaded list.
                enabled = state is ScreenState.Data,
            )
        },
    ) { padding ->
        // `modifier` reaches only Loading and Error; Data lays out its own list with contentPadding,
        // so the two paddings never stack.
        ScreenContent(
            state,
            onRetry = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
            title = stringResource(R.string.habits_title),
        ) { content, _ ->
            SuperinRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                topInset = padding.calculateTopPadding(),
                modifier = Modifier.fillMaxSize(),
            ) {
                HabitList(content, listState, padding, onOpenHabit, onToggle, onResume)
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
        HabitNameEditor(
            editing = id != NEW_HABIT,
            name = name,
            dirty = name != seed,
            // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
            error = if (editAttempted) data?.error else null,
            onNameChange = { name = it },
            onSave = {
                editAttempted = true
                val trimmed = name.trim()
                if (id == NEW_HABIT) onCreate(trimmed, ::closeEditor) else onRename(id, trimmed, ::closeEditor)
            },
            onDismiss = ::closeEditor,
        )
    }

    if (data != null && detail != null && sheetHabit != null) {
        HabitSheet(
            habit = sheetHabit,
            detail = detail,
            today = data.value.today,
            error = if (sheetAttempted) data.error else null,
            // Hands over to the pause sheet, as Rename to the editor, rather than stacking a second sheet.
            onPause = {
                closeSheet()
                pausing = sheetHabit.id
            },
            onResume = {
                sheetAttempted = true
                onResume(sheetHabit.id)
            },
            // Hands over to the name editor rather than stacking a second sheet on this one.
            onRename = {
                closeSheet()
                openEditor(sheetHabit.id, sheetHabit.name)
            },
            onDelete = {
                sheetAttempted = true
                onDelete(sheetHabit.id)
            },
            onDismiss = ::closeSheet,
        )
    }

    if (data != null && pauseHabit != null) {
        PauseSheet(
            name = pauseHabit.name,
            today = data.value.today,
            pending = pauseChoice.takeIf { data.error == null },
            error = if (pauseAttempted) data.error else null,
            onPause = { choice, back ->
                // A standing error (a refused try, or one from before) is cleared first, so a refusal of
                // this try is the one that shows, and the progress shows until it lands.
                if (data.error != null) onErrorShown()
                pauseAttempted = true
                // Busy only once the write started. One dropped behind another write on this habit (a
                // check-in still landing) sent nothing: the rows stay usable, so a second tap goes through.
                pauseChoice = choice.takeIf { onPause(pauseHabit.id, back, ::closePause) }
            },
            onDismiss = ::closePause,
        )
    }
}

/** The rows above the first habit: the large title and the done-today line. */
private const val HABITS_FIRST_ITEM = 2

/**
 * The loaded list as one LazyColumn under the floating chrome: the large title, then the empty
 * state, or the done-today line and the habits in one inset group. One list, so the title scrolls
 * away with the rows (spec §2) and every row moves with [rowMotion].
 */
@Composable
private fun HabitList(
    content: HabitsContent,
    listState: LazyListState,
    padding: PaddingValues,
    onOpenHabit: (String) -> Unit,
    onToggle: (String, LocalDate, Boolean) -> Unit,
    onResume: (String) -> Unit,
) {
    val habits = content.habits
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = padding) {
        item(key = "title") { LargeTitle(stringResource(R.string.habits_title)) }
        if (habits.isEmpty()) {
            item(key = "empty") {
                // An item, not a sibling of the list: the pull reaches it through the list's nested
                // scroll, and the empty state and the first habit fade into each other. Centred in the
                // viewport; IllustratedState itself is Top-arranged.
                Column(rowMotion().fillParentMaxHeight(), verticalArrangement = Arrangement.Center) {
                    IllustratedState(
                        MascotPose.Rest,
                        title = stringResource(R.string.habits_empty_title),
                        body = stringResource(R.string.habits_empty_body),
                    )
                }
            }
        } else {
            item(key = "done") {
                // Paused habits are out of both numbers. With every habit paused there is no line, never
                // "0 of 0" (Fable gate 2c item 8): it shrinks away showing the last count it had.
                val active = content.activeCount
                val line = if (active > 0) {
                    pluralStringResource(R.plurals.habits_done_today, active, content.doneToday, active)
                } else {
                    null
                }
                AnimatedRow(line, rowMotion()) { shown ->
                    // A check-in changes the count: the line cross-fades rather than snapping, and only the
                    // incoming count is spoken.
                    Crossfade(
                        shown,
                        Modifier.padding(horizontal = Spacing.screenMargin, vertical = Spacing.md),
                        animationSpec = Motion.fast(),
                        label = "doneToday",
                    ) {
                        Text(it, Modifier.semanticsOnlyWhen(it == shown), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            itemsIndexed(habits, key = { _, habit -> habit.id }) { index, habit ->
                HabitRow(
                    habit,
                    content.today,
                    index = index,
                    count = habits.size,
                    onOpen = { onOpenHabit(habit.id) },
                    onToggle = { day, on -> onToggle(habit.id, day, on) },
                    onResume = { onResume(habit.id) },
                    modifier = rowMotion(),
                )
            }
        }
    }
}

/** One habit: a row of its inset group. The row opens the habit; each dot inside it is its own toggle. */
@Composable
private fun HabitRow(
    habit: HabitSummary,
    today: LocalDate,
    index: Int,
    count: Int,
    onOpen: () -> Unit,
    onToggle: (LocalDate, Boolean) -> Unit,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Role.Button, as the card this replaces announced itself; clipped by the group, so the ripple keeps its corners.
    Column(modifier.insetGroupItem(index, count).clickable(role = Role.Button, onClick = onOpen)) {
        if (index > 0) InsetSeparator()
        // Paused: dimmed, its subtitle under the name, Resume trailing the streak. The dots stay
        // toggleable, since a check-in on a paused day counts (Fable gate 2c item 3).
        HabitBody(
            habit.name,
            habit.streak,
            habit.week,
            today,
            Modifier.padding(Spacing.base),
            weekPaused = habit.weekPaused,
            pausedLabel = pausedSubtitle(habit),
            onResume = onResume,
            onToggle = onToggle,
        )
    }
}

private val PREVIEW_HABITS = listOf(
    HabitSummary(
        id = "1",
        name = "Drink 8 glasses of water",
        streak = 12,
        checkedToday = true,
        week = List(7) {
            true
        },
        paused = false,
        resumeOn = null,
        weekPaused = List(7) { false },
    ),
    HabitSummary(
        id = "2",
        name = "Read 20 minutes",
        streak = 0,
        checkedToday = false,
        week = listOf(true, false, true, true, false, false, false),
        paused = false,
        resumeOn = null,
        weekPaused = List(7) { false },
    ),
    HabitSummary(
        id = "3",
        name = "Meditate",
        streak = 2,
        checkedToday = false,
        week = listOf(false, false, false, false, true, true, false),
        paused = true,
        resumeOn = "2026-10-12",
        weekPaused = listOf(false, false, false, false, false, true, true),
    ),
)

@Preview(name = "Habits, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun HabitsScreenPreviewLight() = HabitsScreenPreview(darkTheme = false)

@Preview(name = "Habits, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun HabitsScreenPreviewDark() = HabitsScreenPreview(darkTheme = true)

@Preview(name = "Habits, empty", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun HabitsScreenPreviewEmpty() = HabitsScreenPreview(darkTheme = false, empty = true)

@Preview(name = "Habits, empty, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun HabitsScreenPreviewEmptyDark() = HabitsScreenPreview(darkTheme = true, empty = true)

/** A failed write standing over the list it failed on. */
@Preview(name = "Habits, error over content", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun HabitsScreenPreviewFailing() =
    HabitsScreenPreview(darkTheme = false, error = UserMessage(R.string.habits_limit_reached))

@Preview(name = "Habits, error over content, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun HabitsScreenPreviewFailingDark() =
    HabitsScreenPreview(darkTheme = true, error = UserMessage(R.string.habits_limit_reached))

@Composable
private fun HabitsScreenPreview(darkTheme: Boolean, empty: Boolean = false, error: UserMessage? = null) {
    SuperinTheme(darkTheme = darkTheme) {
        HabitsScreen(
            state = ScreenState.Data(
                HabitsContent(if (empty) emptyList() else PREVIEW_HABITS, LocalDate.of(2026, 10, 5)),
                error = error,
            ),
            openHabitId = null,
            onOpenConsumed = {},
            onRefresh = {},
            onToggle = { _, _, _ -> },
            onOpenHabit = {},
            onCloseHabit = {},
            onCreate = { _, _ -> },
            onRename = { _, _, _ -> },
            onDelete = {},
            onPause = { _, _, _ -> true },
            onResume = {},
            onErrorShown = {},
        )
    }
}
