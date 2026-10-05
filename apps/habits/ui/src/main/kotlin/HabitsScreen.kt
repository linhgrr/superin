package com.superin.apps.habits

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.apps.habits.generated.HabitSummary
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.time.LocalDate
import com.superin.platform.sdk.R as SdkR

/** The editor's target while adding: a stored id is a Mongo ObjectId, never empty (NotesScreen's NEW_NOTE). */
private const val NEW_HABIT = ""

/** The FAB's band, as RemindersScreen: 56dp is M3's FloatingActionButton, which has no public token. */
private val FabSize = 56.dp
private val FabClearance = FabSize + Spacing.screenMargin * 2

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
        onErrorShown = vm::errorShown,
    )
}

/**
 * Layout A (spec §3.5): how many are done today, then a card per habit whose dots each toggle their
 * day. A card opens the habit; the FAB adds one.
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
    // The open sheet (the ViewModel's), and whether it tried a Delete: the same rule.
    val detail = data?.value?.detail
    val sheetHabit = habits?.find { it.id == detail?.habitId }
    var deleteAttempted by rememberSaveable(detail?.habitId) { mutableStateOf(false) }
    val inlineError = (target != null && editAttempted) || (sheetHabit != null && deleteAttempted)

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
        if (deleteAttempted) onErrorShown()
    }

    LaunchedEffect(openHabitId, habits) {
        val id = openHabitId ?: return@LaunchedEffect
        val index = habits.orEmpty().indexOfFirst { it.id == id }
        if (index < 0) {
            // Loaded and not listed (deleted since the card): drop the id, or it lingers across reloads.
            if (habits != null) onOpenConsumed()
            return@LaunchedEffect
        }
        listState.animateScrollToItem(index)
        onOpenHabit(id)
        onOpenConsumed()
    }

    val snackbar = remember { SnackbarHostState() }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = Spacing.screenMargin)) {
            ScreenContent(state, onRetry = onRefresh, modifier = Modifier.weight(1f)) { content, _ ->
                if (content.habits.isNotEmpty()) {
                    Text(
                        pluralStringResource(
                            R.plurals.habits_done_today,
                            content.habits.size,
                            content.doneToday,
                            content.habits.size,
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(vertical = Spacing.md),
                    )
                }
                PullToRefreshBox(
                    isRefreshing = state.isRefreshing,
                    onRefresh = onRefresh,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    // A Column, so both branches get ColumnScope's weight (see NotesScreen).
                    Column(Modifier.fillMaxSize()) {
                        if (content.habits.isEmpty()) {
                            // Scrollable, so the pull has something to dispatch to; centred.
                            Column(
                                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                IllustratedState(
                                    MascotPose.Rest,
                                    title = stringResource(R.string.habits_empty_title),
                                    body = stringResource(R.string.habits_empty_body),
                                )
                            }
                        } else {
                            LazyColumn(
                                Modifier.weight(1f),
                                state = listState,
                                contentPadding = PaddingValues(bottom = FabClearance),
                                verticalArrangement = Arrangement.spacedBy(Spacing.md),
                            ) {
                                items(content.habits, key = { it.id }) { habit ->
                                    HabitRow(habit, content.today, onOpen = { onOpenHabit(habit.id) }) { day, on ->
                                        onToggle(habit.id, day, on)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Only over a standing list: a first load in flight shows no dead-looking FAB.
        if (state is ScreenState.Data) {
            FloatingActionButton(
                onClick = { openEditor(NEW_HABIT, "") },
                modifier = Modifier.align(Alignment.BottomEnd).padding(Spacing.screenMargin),
            ) {
                Icon(
                    painterResource(SdkR.drawable.superin_ic_add),
                    contentDescription = stringResource(R.string.habits_add),
                )
            }
        }

        SuperinMessageSnackbar(
            data?.error.takeUnless { inlineError },
            snackbar,
            onShown = onErrorShown,
            onRetry = onRefresh.takeIf { data?.reloadFailed == true },
        )
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = FabClearance))
    }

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
            error = if (deleteAttempted) data.error else null,
            // Hands over to the name editor rather than stacking a second sheet on this one.
            onRename = {
                closeSheet()
                openEditor(sheetHabit.id, sheetHabit.name)
            },
            onDelete = {
                deleteAttempted = true
                onDelete(sheetHabit.id)
            },
            onDismiss = ::closeSheet,
        )
    }
}

@Composable
private fun HabitRow(
    habit: HabitSummary,
    today: LocalDate,
    onOpen: () -> Unit,
    onToggle: (LocalDate, Boolean) -> Unit,
) {
    // The card opens the habit; each dot inside it is its own toggle.
    RaisedCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        HabitBody(habit.name, habit.streak, habit.week, today, Modifier.padding(Spacing.base), onToggle)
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
    ),
    HabitSummary(
        id = "2",
        name = "Read 20 minutes",
        streak = 0,
        checkedToday = false,
        week = listOf(true, false, true, true, false, false, false),
    ),
    HabitSummary(
        id = "3",
        name = "Meditate",
        streak = 2,
        checkedToday = false,
        week = listOf(false, false, false, false, true, true, false),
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
            onErrorShown = {},
        )
    }
}
