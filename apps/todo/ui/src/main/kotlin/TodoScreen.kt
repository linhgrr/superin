package com.superin.apps.todo

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TimePicker
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.apps.todo.generated.TodoTaskOut
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinLoadMoreRow
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

enum class TodoFilter { ALL, OPEN, DONE }

/**
 * The tasks a chip shows.
 *
 * Client-side over what is already loaded, not a server query: the list endpoint
 * takes no `done` filter, and paging one in would mean the counts on the chips
 * described a different set from the list under them.
 */
fun visibleTasks(tasks: List<TodoTaskOut>, filter: TodoFilter): List<TodoTaskOut> = when (filter) {
    TodoFilter.ALL -> tasks
    TodoFilter.OPEN -> tasks.filter { !it.done }
    TodoFilter.DONE -> tasks.filter { it.done }
}

/**
 * Todo's integration half: the ViewModel's state in, its methods out as callbacks, so
 * [TodoScreen] stays a pure function of that state.
 *
 * @param vm built by `TodoAppEntry` with `viewModel { }`, which scopes it to this
 *   plugin's `NavBackStackEntry`. Destination-scoped is right here and wrong for the
 *   shell's own ViewModels -- see `MainActivity.openTab` for the navigation decision
 *   that forces those to be Activity-scoped instead.
 * @param highlightedTaskId see [TodoScreen].
 */
@Composable
fun TodoRoute(vm: TodoViewModel, highlightedTaskId: String? = null) {
    // Here and not in the Screen: asking for a load is integration, and a Screen that
    // fired it could not be previewed or driven from a state literal. Keyed on Unit, so
    // it runs once per entry into this destination -- see TodoViewModel.refreshIfUnloaded
    // for why that still re-runs against a ViewModel which survives the composition.
    LaunchedEffect(Unit) { vm.refreshIfUnloaded() }
    TodoScreen(
        state = vm.state.collectAsStateWithLifecycle().value,
        highlightedTaskId = highlightedTaskId,
        onRefresh = vm::refresh,
        // Two parameters, not one: `add` takes the continuation that clears the draft, so
        // the Screen keeps ownership of its own text input and this stays a method
        // reference rather than a lambda that would need the input hoisted up here.
        onAdd = vm::add,
        onToggle = vm::toggle,
        onSetDueAt = vm::setDueAt,
        onDelete = vm::remove,
        onLoadMore = vm::loadMore,
        onErrorShown = vm::errorShown,
    )
}

/**
 * @param highlightedTaskId the task a tapped chat card was about, or null when Todo
 *   was opened from the Apps tab. Tints that row and scrolls it into view once the
 *   loaded page holds it, so the user lands on the thing they asked about rather than
 *   on a list where they have to find it again. A task that is not in the loaded page
 *   is neither tinted nor scrolled to: the screen loads one page and does not page
 *   through the rest hunting for it.
 * @param onAdd the title, plus what to run only if the create succeeded -- the Screen
 *   passes its own "clear the draft", so a failed add leaves the typed text in place.
 *   `TodoViewModel.add` has exactly this shape, which is why it needs no wrapper.
 */
@Composable
fun TodoScreen(
    state: ScreenState<TodoContent>,
    highlightedTaskId: String?,
    onRefresh: () -> Unit,
    onAdd: (title: String, onSuccess: () -> Unit) -> Unit,
    onToggle: (TodoTaskOut) -> Unit,
    onSetDueAt: (TodoTaskOut, String?) -> Unit,
    onDelete: (TodoTaskOut) -> Unit,
    onLoadMore: () -> Unit,
    onErrorShown: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val data = state as? ScreenState.Data
    var input by remember { mutableStateOf("") }
    // Saveable: a rotation must not silently drop the user back to "Tất cả".
    // TodoFilter is an enum, so the default Saver handles it.
    var filter by rememberSaveable { mutableStateOf(TodoFilter.ALL) }
    var deadlineTask by remember { mutableStateOf<TodoTaskOut?>(null) }

    // Same treatment as the chat composer: the bottom-anchored TodoComposer is the
    // last child, so the root lifts over the keyboard. foundation-layout only --
    // the plugin stays isolation-clean.
    Box(Modifier.fillMaxSize().imePadding()) {
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = Spacing.screenMargin),
            ) {
                ScreenContent(state, onRetry = onRefresh, modifier = Modifier.weight(1f)) { content, _ ->
                    PullToRefreshBox(
                        isRefreshing = state.isRefreshing,
                        onRefresh = onRefresh,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    ) {
                        // A Column inside the box, not the if/else directly: BoxScope and
                        // ColumnScope both carry @LayoutScopeMarker, so the outer Column's
                        // receiver is hidden here -- and both branches below need it, the
                        // empty state for its weight and TodoListSection for being declared
                        // on ColumnScope.
                        Column(Modifier.fillMaxSize()) {
                            if (content.tasks.isEmpty()) {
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
                                        title = stringResource(R.string.todo_empty),
                                        body = stringResource(R.string.todo_empty_body),
                                    )
                                }
                            } else {
                                TodoListSection(
                                    tasks = content.tasks,
                                    filter = filter,
                                    onFilterChange = { filter = it },
                                    highlightedTaskId = highlightedTaskId,
                                    hasMore = content.hasMore,
                                    onLoadMore = onLoadMore,
                                    onToggle = onToggle,
                                    onEditDeadline = { deadlineTask = it },
                                    onClearDeadline = { onSetDueAt(it, null) },
                                    onDelete = onDelete,
                                    listModifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            TodoComposer(
                input = input,
                canAdd = state is ScreenState.Data,
                onInputChange = { input = it },
                onAdd = {
                    // Clear the draft only once add()'s local update has actually run, so a
                    // failed add leaves the typed text in place instead of silently discarding
                    // it alongside the error message.
                    onAdd(input.trim()) { input = "" }
                },
            )
        }
        SuperinMessageSnackbar(
            data?.error,
            snackbar,
            onShown = onErrorShown,
            onRetry = onRefresh.takeIf { data?.reloadFailed == true },
        )
        // Above the composer, so the snackbar never covers the input.
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = ComposerClearance))
    }

    deadlineTask?.let { task ->
        DeadlinePickerDialog(
            task = task,
            onDismiss = { deadlineTask = null },
            onSave = { dueAt ->
                onSetDueAt(task, dueAt)
                deadlineTask = null
            },
        )
    }
}

/** Progress card, chips and the paged task list -- everything shown once at least one task is loaded. */
@Composable
private fun ColumnScope.TodoListSection(
    tasks: List<TodoTaskOut>,
    filter: TodoFilter,
    onFilterChange: (TodoFilter) -> Unit,
    highlightedTaskId: String?,
    hasMore: Boolean,
    onLoadMore: () -> Unit,
    onToggle: (TodoTaskOut) -> Unit,
    onEditDeadline: (TodoTaskOut) -> Unit,
    onClearDeadline: (TodoTaskOut) -> Unit,
    onDelete: (TodoTaskOut) -> Unit,
    listModifier: Modifier = Modifier,
) {
    val doneCount = tasks.count { it.done }
    val visible = visibleTasks(tasks, filter)
    val listState = rememberLazyListState()
    // Keyed on the resolved index, not the id alone: `tasks` arrives after the first
    // frame, and the index is -1 both then and for a task on a page this screen never
    // loaded, so one guard covers both. It scrolls when the row appears, and again only
    // if the row moves -- deleting a task above it keeps it in view. Animated so the
    // move is legible rather than looking like the row simply rendered at the top.
    //
    // Resolved against the *visible* list rather than `tasks`, because that is what the
    // LazyColumn indexes. A chip that filters the highlighted task out therefore neither
    // tints nor scrolls to it, which is the same answer as "not in the loaded page" and
    // the right one: the filter is the user's own more recent choice.
    val highlightedIndex = visible.indexOfFirst { it.id == highlightedTaskId }
    LaunchedEffect(highlightedTaskId, highlightedIndex) {
        if (highlightedIndex >= 0) listState.animateScrollToItem(highlightedIndex)
    }

    TodoProgressCard(doneCount = doneCount, total = tasks.size)
    Spacer(Modifier.size(Spacing.base))
    TodoFilterChips(
        filter = filter,
        total = tasks.size,
        openCount = tasks.size - doneCount,
        doneCount = doneCount,
        onFilterChange = onFilterChange,
    )
    Spacer(Modifier.size(Spacing.sm))
    LazyColumn(
        modifier = listModifier,
        state = listState,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        items(visible, key = { it.id }) { task ->
            TodoTaskRow(
                task,
                highlighted = task.id == highlightedTaskId,
                onToggle = { onToggle(task) },
                onEditDeadline = { onEditDeadline(task) },
                onClearDeadline = { onClearDeadline(task) },
                onDelete = { onDelete(task) },
            )
        }
        if (hasMore) {
            item { SuperinLoadMoreRow(onLoadMore) }
        }
    }
}

private val ProgressRingSize = 56.dp
private val ComposerFieldMinHeight = 56.dp
private val AddButtonSize = 44.dp
private val ComposerClearance = ComposerFieldMinHeight + Spacing.screenMargin * 2

@Composable
private fun TodoProgressCard(doneCount: Int, total: Int) {
    // Guarded even though the caller never shows this card for an empty list:
    // a fraction is cheap to make safe and this is the one place it is computed.
    val fraction = if (total > 0) doneCount / total.toFloat() else 0f
    // Resolved in composition, not inside the semantics lambda: that lambda runs outside
    // composition, so a Context read there survives a locale change and would go on
    // announcing the old language. This string is the card's whole accessibility label,
    // so stale is the one thing it cannot be.
    //
    // `total` is the quantity, not `doneCount`: the noun that inflects is "tasks", which
    // agrees with the total, so a one-task list has to read "0 of 1 task done".
    val progressDescription = pluralStringResource(R.plurals.todo_progress_cd, total, doneCount, total)

    RaisedCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { contentDescription = progressDescription },
    ) {
        Column(Modifier.padding(Spacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.todo_progress, doneCount, total),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f),
                )
                CircularProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.size(ProgressRingSize).clearAndSetSemantics {},
                )
            }
            Spacer(Modifier.size(Spacing.md))
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
            )
        }
    }
}

@Composable
private fun TodoFilterChips(
    filter: TodoFilter,
    total: Int,
    openCount: Int,
    doneCount: Int,
    onFilterChange: (TodoFilter) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        FilterChip(
            selected = filter == TodoFilter.ALL,
            onClick = { onFilterChange(TodoFilter.ALL) },
            label = { Text(stringResource(R.string.todo_filter_all, total)) },
            modifier = Modifier.minimumInteractiveComponentSize(),
        )
        FilterChip(
            selected = filter == TodoFilter.OPEN,
            onClick = { onFilterChange(TodoFilter.OPEN) },
            label = { Text(stringResource(R.string.todo_filter_open, openCount)) },
            modifier = Modifier.minimumInteractiveComponentSize(),
        )
        FilterChip(
            selected = filter == TodoFilter.DONE,
            onClick = { onFilterChange(TodoFilter.DONE) },
            label = { Text(stringResource(R.string.todo_filter_done, doneCount)) },
            modifier = Modifier.minimumInteractiveComponentSize(),
        )
    }
}

@Composable
private fun TodoTaskRow(
    task: TodoTaskOut,
    highlighted: Boolean,
    onToggle: () -> Unit,
    onEditDeadline: () -> Unit,
    onClearDeadline: () -> Unit,
    onDelete: () -> Unit,
) {
    RaisedCard(
        // The card already owns this row's background, so the highlight is its
        // container colour rather than a Modifier.background underneath it --
        // two backgrounds would leave the tint clipped to the card's corners.
        containerColor = if (highlighted) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLowest
        },
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = task.done, role = Role.Checkbox, onValueChange = { onToggle() })
                    .padding(Spacing.base),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The row above is what toggles (and what TalkBack announces as the
                // checkbox), so the checkbox itself takes no click of its own.
                Checkbox(checked = task.done, onCheckedChange = null)
                Text(
                    task.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (task.done) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                    textDecoration = if (task.done) TextDecoration.LineThrough else null,
                    modifier = Modifier.weight(1f).padding(start = Spacing.sm),
                )
                IconButton(onClick = onDelete) {
                    Icon(
                        painterResource(com.superin.platform.sdk.R.drawable.superin_ic_delete),
                        contentDescription = stringResource(R.string.todo_cd_delete, task.title),
                    )
                }
            }
            TodoDeadlineRow(task, onEditDeadline, onClearDeadline)
        }
    }
}

@Composable
private fun TodoDeadlineRow(task: TodoTaskOut, onEdit: () -> Unit, onClear: () -> Unit) {
    val dueMillis = remember(task.dueAt) {
        task.dueAt?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
    }
    val overdue = !task.done && dueMillis != null && dueMillis < System.currentTimeMillis()
    val deadlineColor = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val label = dueMillis?.let { formattedDeadline(it) } ?: stringResource(R.string.todo_set_deadline)

    Row(
        Modifier.fillMaxWidth().padding(start = Spacing.xl, end = Spacing.base, bottom = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = onEdit,
            colors = ButtonDefaults.textButtonColors(contentColor = deadlineColor),
            modifier = Modifier.weight(1f),
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
        if (task.dueAt != null) {
            TextButton(onClick = onClear) {
                Text(stringResource(R.string.todo_clear_deadline))
            }
        }
    }
}

@Composable
internal fun formattedDeadline(dueMillis: Long): String {
    val context = LocalContext.current
    val formatted = remember(context, dueMillis) {
        DateUtils.formatDateTime(
            context,
            dueMillis,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
        )
    }
    return stringResource(R.string.todo_due_at, formatted)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeadlinePickerDialog(task: TodoTaskOut, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val context = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    val initial = remember(task.dueAt, zone) {
        task.dueAt?.let { runCatching { Instant.parse(it).atZone(zone) }.getOrNull() }
            ?: Instant.now().atZone(zone)
    }
    val dateState = androidx.compose.material3.rememberDatePickerState(
        initialSelectedDateMillis = initial
            .toLocalDate()
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli(),
    )
    val timeState = androidx.compose.material3.rememberTimePickerState(
        initialHour = initial.hour,
        initialMinute = initial.minute,
        is24Hour = DateFormat.is24HourFormat(context),
    )
    var choosingTime by remember(task.id, task.dueAt) { mutableStateOf(false) }

    if (!choosingTime) {
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(
                    onClick = { choosingTime = true },
                    enabled = dateState.selectedDateMillis != null,
                ) {
                    Text(stringResource(R.string.todo_action_next))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.todo_action_cancel)) }
            },
        ) {
            DatePicker(
                state = dateState,
                title = {
                    Text(stringResource(R.string.todo_choose_date), modifier = Modifier.padding(Spacing.xl))
                },
            )
        }
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.todo_choose_time)) },
            text = { TimePicker(state = timeState) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val selectedDate = Instant.ofEpochMilli(requireNotNull(dateState.selectedDateMillis))
                            .atZone(ZoneOffset.UTC)
                            .toLocalDate()
                        val dueAt = selectedDate
                            .atTime(timeState.hour, timeState.minute)
                            .atZone(zone)
                            .toInstant()
                            .toString()
                        onSave(dueAt)
                    },
                ) {
                    Text(stringResource(R.string.todo_action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.todo_action_cancel)) }
            },
        )
    }
}

/**
 * @param canAdd false until the first load has landed: add() applies its result through the
 *   ViewModel's update(), which is deliberately a no-op while the state is still Loading, so
 *   a submit that beat the first load would create a task the list then never shows.
 */
@Composable
private fun TodoComposer(input: String, canAdd: Boolean, onInputChange: (String) -> Unit, onAdd: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(Spacing.screenMargin),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Surface(
            modifier = Modifier.weight(1f).heightIn(min = ComposerFieldMinHeight),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
        ) {
            TextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.todo_input_placeholder)) },
                singleLine = true,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
            )
        }
        FilledIconButton(
            onClick = onAdd,
            enabled = input.isNotBlank() && canAdd,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
            // 44dp is the design's visual size, not the touch target -- see the
            // same treatment on the chat composer's send button.
            modifier = Modifier.size(AddButtonSize).minimumInteractiveComponentSize(),
        ) {
            Icon(
                painterResource(com.superin.platform.sdk.R.drawable.superin_ic_send),
                contentDescription = stringResource(R.string.todo_cd_add),
            )
        }
    }
}

private val PREVIEW_TASKS = listOf(
    TodoTaskOut(
        id = "1",
        title = "Mua sữa",
        done = false,
        dueAt = "2026-09-13T09:00:00Z",
        createdAt = "2026-09-06T09:00:00Z",
    ),
    TodoTaskOut(
        id = "2",
        title = "Gửi báo cáo",
        done = true,
        dueAt = null,
        createdAt = "2026-09-06T09:00:00Z",
    ),
    TodoTaskOut(
        id = "3",
        title = "Tập thể dục",
        done = false,
        dueAt = null,
        createdAt = "2026-09-06T09:00:00Z",
    ),
)

@Preview(name = "Todo, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun TodoScreenPreviewLight() = TodoScreenPreview(darkTheme = false)

@Preview(name = "Todo, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun TodoScreenPreviewDark() = TodoScreenPreview(darkTheme = true)

/** A failed mutation standing over the list it failed on -- what launchGuarded's catch produces. */
@Preview(name = "Todo, error over content", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun TodoScreenPreviewFailing() = TodoScreenPreview(
    darkTheme = false,
    error = UserMessage(R.string.todo_task_not_found),
)

/** The branch the loaded previews cannot show, and the one whose scrollability the pull needs. */
@Preview(name = "Todo, empty", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun TodoScreenPreviewEmpty() = TodoScreenPreview(darkTheme = false, tasks = emptyList())

/**
 * The whole screen rather than [TodoListSection] alone, which is what this replaced: the
 * Screen is a pure function now, so previewing it costs the same and also covers the
 * composer, the empty branch and the inline error -- three things a section preview cannot
 * reach. The section previews carried one thing this keeps: a non-null `highlightedTaskId`,
 * so the tint a chat card produces stays visible without a device.
 */
@Composable
private fun TodoScreenPreview(
    darkTheme: Boolean,
    tasks: List<TodoTaskOut> = PREVIEW_TASKS,
    error: UserMessage? = null,
) {
    SuperinTheme(darkTheme = darkTheme) {
        TodoScreen(
            state = ScreenState.Data(TodoContent(tasks, hasMore = tasks.isNotEmpty()), error = error),
            highlightedTaskId = "2",
            onRefresh = {},
            onAdd = { _, _ -> },
            onToggle = {},
            onSetDueAt = { _, _ -> },
            onDelete = {},
            onLoadMore = {},
            onErrorShown = {},
        )
    }
}
