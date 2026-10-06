package com.superin.apps.todo

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.apps.todo.generated.TodoTaskOut
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.AccessoryField
import com.superin.platform.sdk.ui.CapsuleSegmentedControl
import com.superin.platform.sdk.ui.FloatingCircleButton
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.LargeTitle
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinLoadMoreRow
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.SuperinRefreshBox
import com.superin.platform.sdk.ui.SuperinScaffold
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import com.superin.platform.sdk.ui.theme.rowMotion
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
    var input by remember { mutableStateOf(TextFieldValue("")) }
    // Saveable: a rotation must not silently drop the user back to "Tất cả".
    // TodoFilter is an enum, so the default Saver handles it.
    var filter by rememberSaveable { mutableStateOf(TodoFilter.ALL) }
    var deadlineTask by remember { mutableStateOf<TodoTaskOut?>(null) }
    // Not before the first load has landed: add() applies its result through the ViewModel's
    // update(), which is deliberately a no-op while the state is still Loading, so a submit that
    // beat the first load would create a task the list then never shows.
    val canAdd = input.text.isNotBlank() && state is ScreenState.Data

    fun add() {
        // Clear the draft only once add()'s local update has actually run, so a failed add leaves the
        // typed text in place instead of silently discarding it alongside the error message.
        // A pasted multi-line title becomes one line: a task title is a single line everywhere it shows.
        if (canAdd) onAdd(input.text.trim().replace(Regex("""\s*\n\s*"""), " ")) { input = TextFieldValue("") }
    }

    // No root IME padding: the accessory rides the keyboard by the union rule, and both together would
    // float the field a tab bar's height above it (spec §2).
    SuperinScaffold(
        snackbarHostState = snackbar,
        accessory = {
            AccessoryField(
                value = input,
                onValueChange = { input = it },
                placeholder = stringResource(R.string.todo_input_placeholder),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { add() }),
                // The approved mock's "+" circle (option A) is the add control; there is no send.
                // It dims until there is a task to add, easing as FloatingCircleButton does.
                leading = {
                    FloatingCircleButton(
                        com.superin.platform.sdk.R.drawable.superin_ic_add,
                        contentDescription = stringResource(R.string.todo_cd_add),
                        onClick = ::add,
                        enabled = canAdd,
                    )
                },
            )
        },
    ) { padding ->
        // `modifier` reaches only Loading and Error; Data lays out its own list with contentPadding,
        // so the two paddings never stack.
        ScreenContent(
            state,
            onRetry = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
            title = stringResource(R.string.todo_title),
        ) { content, _ ->
            SuperinRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                topInset = padding.calculateTopPadding(),
                modifier = Modifier.fillMaxSize(),
            ) {
                TodoList(
                    content = content,
                    filter = filter,
                    onFilterChange = { filter = it },
                    highlightedTaskId = highlightedTaskId,
                    padding = padding,
                    onLoadMore = onLoadMore,
                    onToggle = onToggle,
                    onEditDeadline = { deadlineTask = it },
                    onClearDeadline = { onSetDueAt(it, null) },
                    onDelete = onDelete,
                )
            }
        }
    }
    SuperinMessageSnackbar(
        data?.error,
        snackbar,
        onShown = onErrorShown,
        onRetry = onRefresh.takeIf { data?.reloadFailed == true },
    )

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

/** The rows above the first task: the large title, the progress card and the filter. */
private const val TASKS_FIRST_ITEM = 3

private val CheckRingSize = 24.dp
private val CheckGlyphSize = 16.dp
private val CheckRingStroke = 2.dp

/** Where a task's text starts: the row's 16 dp inset, the ring, the gap. The separator and the deadline line up on it. */
private val TextIndent = Spacing.base + CheckRingSize + Spacing.md

/**
 * Everything the loaded list shows, as one LazyColumn under the floating chrome: the large title,
 * then the empty state, or the progress card, the filter and the tasks in one inset group. One
 * list, so the title scrolls away with the rows (spec §2) and every row moves with [rowMotion].
 */
@Composable
private fun TodoList(
    content: TodoContent,
    filter: TodoFilter,
    onFilterChange: (TodoFilter) -> Unit,
    highlightedTaskId: String?,
    padding: PaddingValues,
    onLoadMore: () -> Unit,
    onToggle: (TodoTaskOut) -> Unit,
    onEditDeadline: (TodoTaskOut) -> Unit,
    onClearDeadline: (TodoTaskOut) -> Unit,
    onDelete: (TodoTaskOut) -> Unit,
) {
    val tasks = content.tasks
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
    // rows index. A filter that hides the highlighted task therefore neither tints nor
    // scrolls to it, which is the same answer as "not in the loaded page" and the right
    // one: the filter is the user's own more recent choice.
    val highlightedIndex = visible.indexOfFirst { it.id == highlightedTaskId }
    LaunchedEffect(highlightedTaskId, highlightedIndex) {
        if (highlightedIndex >= 0) listState.animateScrollToItem(highlightedIndex + TASKS_FIRST_ITEM)
    }
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = padding) {
        item(key = "title") { LargeTitle(stringResource(R.string.todo_title)) }
        if (tasks.isEmpty()) {
            item(key = "empty") {
                // An item, not a sibling of the list: the pull reaches it through the list's nested
                // scroll, and the empty state and the first task fade into each other. Centred in the
                // viewport, as the shell's empty states are -- IllustratedState itself is Top-arranged.
                Column(rowMotion().fillParentMaxHeight(), verticalArrangement = Arrangement.Center) {
                    IllustratedState(
                        MascotPose.Rest,
                        title = stringResource(R.string.todo_empty),
                        body = stringResource(R.string.todo_empty_body),
                    )
                }
            }
        } else {
            item(key = "progress") {
                TodoProgressCard(doneCount, tasks.size, rowMotion().padding(horizontal = Spacing.screenMargin))
            }
            item(key = "filter") {
                // Counts stay (spec §4): on a task list they are information, not noise.
                CapsuleSegmentedControl(
                    options = listOf(
                        stringResource(R.string.todo_filter_all, tasks.size),
                        stringResource(R.string.todo_filter_open, tasks.size - doneCount),
                        stringResource(R.string.todo_filter_done, doneCount),
                    ),
                    selectedIndex = filter.ordinal,
                    onSelect = { onFilterChange(TodoFilter.entries[it]) },
                    modifier = rowMotion().padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm),
                )
            }
            itemsIndexed(visible, key = { _, task -> task.id }) { index, task ->
                TodoTaskRow(
                    task,
                    highlighted = task.id == highlightedTaskId,
                    index = index,
                    count = visible.size,
                    onToggle = { onToggle(task) },
                    onEditDeadline = { onEditDeadline(task) },
                    onClearDeadline = { onClearDeadline(task) },
                    onDelete = { onDelete(task) },
                    modifier = rowMotion(),
                )
            }
            if (content.hasMore) {
                item(key = "more") { SuperinLoadMoreRow(onLoadMore, rowMotion()) }
            }
        }
    }
}

@Composable
private fun TodoProgressCard(doneCount: Int, total: Int, modifier: Modifier = Modifier) {
    // Guarded even though the caller never shows this card for an empty list:
    // a fraction is cheap to make safe and this is the one place it is computed.
    val fraction = if (total > 0) doneCount / total.toFloat() else 0f
    // A check-off moves the bar rather than snapping it.
    val shown by animateFloatAsState(fraction, Motion.medium(), label = "progress")
    // Resolved in composition, not inside the semantics lambda: that lambda runs outside
    // composition, so a Context read there survives a locale change and would go on
    // announcing the old language. This string is the card's whole accessibility label,
    // so stale is the one thing it cannot be.
    //
    // `total` is the quantity, not `doneCount`: the noun that inflects is "tasks", which
    // agrees with the total, so a one-task list has to read "0 of 1 task done".
    val progressDescription = pluralStringResource(R.plurals.todo_progress_cd, total, doneCount, total)

    RaisedCard(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { contentDescription = progressDescription },
    ) {
        // The approved mock (option A): "2 / 5 done" over a bar. The 56 dp ring is gone.
        Column(Modifier.padding(Spacing.base)) {
            Text(stringResource(R.string.todo_progress, doneCount, total), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.size(Spacing.sm))
            LinearProgressIndicator(
                progress = { shown },
                modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
            )
        }
    }
}

/** One task: a row of its inset group, its ring, title and delete, then its deadline line. */
@Composable
private fun TodoTaskRow(
    task: TodoTaskOut,
    highlighted: Boolean,
    index: Int,
    count: Int,
    onToggle: () -> Unit,
    onEditDeadline: () -> Unit,
    onClearDeadline: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = SuperinTheme.colors
    // The task a chat card was about, tinted under the group's clip so the tint keeps the row's corners.
    val tint = animatedColor(if (highlighted) c.tintSoft else c.tintSoft.copy(alpha = 0f), "highlight")
    Column(modifier.insetGroupItem(index, count).background(tint)) {
        if (index > 0) InsetSeparator(startIndent = TextIndent)
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(value = task.done, role = Role.Checkbox, onValueChange = { onToggle() })
                // The 48 dp delete button sets the height; no padding on top of it (carry 10).
                .padding(start = Spacing.base),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The row is what toggles (and what TalkBack announces as the checkbox), so the
            // ring itself takes no click of its own.
            CheckRing(task.done)
            Text(
                task.title,
                style = MaterialTheme.typography.titleMedium,
                color = animatedColor(if (task.done) c.label2 else c.label, "taskTitle"),
                textDecoration = if (task.done) TextDecoration.LineThrough else null,
                modifier = Modifier.weight(1f).padding(start = Spacing.md),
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

/**
 * The tint check ring (spec §4 Todo): an `outline` ring that fills with tint and shows its check
 * when the task is done. Decorative: the row is the checkbox.
 */
@Composable
private fun CheckRing(checked: Boolean) {
    val c = SuperinTheme.colors
    val fill = animatedColor(if (checked) c.tint else c.tint.copy(alpha = 0f), "ringFill")
    val ring = animatedColor(if (checked) c.tint else c.outline, "ring")
    Box(
        Modifier.size(CheckRingSize).background(fill, CircleShape).border(CheckRingStroke, ring, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedVisibility(
            visible = checked,
            enter = fadeIn(Motion.fast()) + scaleIn(Motion.fast()),
            exit = fadeOut(Motion.fast()) + scaleOut(Motion.fast()),
        ) {
            Icon(
                painterResource(com.superin.platform.sdk.R.drawable.superin_ic_check),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(CheckGlyphSize),
            )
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
        // Right under the title row: the button's own 48 dp is the gap.
        Modifier.fillMaxWidth().padding(start = TextIndent - Spacing.md, end = Spacing.base, bottom = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = onEdit,
            colors = ButtonDefaults.textButtonColors(contentColor = deadlineColor),
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
        // The label starts under the title; a weighted button centred it across the row.
        Spacer(Modifier.weight(1f))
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
 * The whole screen rather than the list alone, which is what this replaced: the
 * Screen is a pure function now, so previewing it costs the same and also covers the
 * accessory, the empty branch and the inline error -- three things a section preview cannot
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
