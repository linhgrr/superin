package com.superin.apps.journal

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.apps.journal.generated.EntryIn
import com.superin.apps.journal.generated.EntryOut
import com.superin.apps.journal.generated.EntryUpdate
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.AccessoryButton
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.LargeTitle
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.MonthSwitcher
import com.superin.platform.sdk.ui.RaisedCard
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.SuperinRefreshBox
import com.superin.platform.sdk.ui.SuperinScaffold
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.rowMotion
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** How much of an entry a row and a chat card show (spec §5.3, §5.4). */
internal const val ENTRY_MAX_LINES = 4

/** The editor's target while writing: a stored id is a Mongo ObjectId, never empty (NotesScreen's NEW_NOTE). */
private const val NEW_ENTRY = ""

/** A row's mood tile: AppTile's 40dp list size. */
private val RowTileSize = 40.dp

/** The rows above the first entry: the large title, the month and the trend card. */
private const val ENTRIES_FIRST_ITEM = 3

/** Where a row's text starts: the row's 16 dp inset, the mood tile, the gap. The separator lines up on it. */
private val TextIndent = Spacing.base + RowTileSize + Spacing.md

/** The trend: its plot height, the axis glyphs at its ends, and the line, dot and midline it draws. */
private val TrendHeight = 96.dp
private val AxisGlyphSize = 24.dp
private val TrendStroke = 2.dp
private val TrendDotRadius = 4.dp
private val MidlineStroke = 1.dp

/**
 * Integration half: collects the ViewModel and hands its methods on, so [JournalScreen] stays a
 * pure function of state.
 *
 * @param focusEntryId and [focusMonth] come from Journal's chat card: open that month, then scroll
 *   to that entry once it is loaded.
 */
@Composable
fun JournalRoute(vm: JournalViewModel, focusEntryId: String?, focusMonth: YearMonth?) {
    // A card's Open lands here with the entry's month; jump there once per arrival. Spent in the
    // effect and saved, so recreating the Activity does not snap the user back to it.
    var pendingMonth by rememberSaveable(focusMonth) { mutableStateOf(focusMonth?.toString()) }
    LaunchedEffect(focusMonth) {
        val month = pendingMonth
        pendingMonth = null
        if (month != null) vm.showMonth(YearMonth.parse(month)) else vm.refreshIfUnloaded()
    }
    // Saved too, and spent by the Screen once the month is in: a rotation must not scroll there again.
    var pendingFocus by rememberSaveable(focusEntryId) { mutableStateOf(focusEntryId) }
    JournalScreen(
        state = vm.state.collectAsStateWithLifecycle().value,
        today = LocalDate.now(),
        zone = ZoneId.systemDefault(),
        focusEntryId = pendingFocus,
        focusMonth = focusMonth,
        onFocusConsumed = { pendingFocus = null },
        onRefresh = vm::refresh,
        onPreviousMonth = vm::previousMonth,
        onNextMonth = vm::nextMonth,
        onCreate = vm::create,
        onUpdate = vm::update,
        onDelete = vm::delete,
        onRestore = vm::restore,
        onErrorShown = vm::errorShown,
    )
}

/**
 * Layout B (spec §5.4): the large title, the month, its mood trend, then the entries newest first. Rows open the
 * editor; the accessory writes a new entry.
 *
 * @param today what "Today" and "Yesterday" mean, a new entry's date and the picker's last day.
 * @param zone the zone a row's written time is read in.
 * @param focusEntryId an entry to scroll to once [focusMonth] is the month loaded; the Screen calls
 *   [onFocusConsumed] then, found or not, so a later reload does not scroll there again.
 */
@Composable
fun JournalScreen(
    // The whole ScreenState: ScreenContent below is the one place that matches on it.
    state: ScreenState<JournalContent>,
    today: LocalDate,
    zone: ZoneId,
    focusEntryId: String?,
    focusMonth: YearMonth?,
    onFocusConsumed: () -> Unit,
    onRefresh: () -> Unit,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onCreate: (EntryIn, () -> Unit) -> Unit,
    onUpdate: (String, EntryUpdate, () -> Unit) -> Unit,
    onDelete: (EntryOut, (EntryOut) -> Unit) -> Unit,
    onRestore: (EntryOut) -> Unit,
    onErrorShown: () -> Unit,
) {
    val data = state as? ScreenState.Data
    val loaded = data?.value
    val listState = rememberLazyListState()

    // The editor's own state, saved across a rotation, as ExpensesScreen's: which entry is open,
    // what it opened with (the dirty check) and what has been typed since.
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var seed by rememberSaveable { mutableStateOf<EntryDraft?>(null) }
    var draft by rememberSaveable { mutableStateOf<EntryDraft?>(null) }
    // Whether this editor tried a save or a delete; only then is the standing error its own.
    var actionAttempted by rememberSaveable(target) { mutableStateOf(false) }
    val inlineError = target != null && actionAttempted

    fun openEditor(entry: EntryOut?) {
        val start = entry?.let(EntryDraft::of) ?: EntryDraft.blank(today)
        target = entry?.id ?: NEW_ENTRY
        seed = start
        draft = start
    }

    // Closing forgets an attempt's failure, so it does not resurface as a snackbar; a failed
    // refresh's Retry was never shown inline and survives.
    fun closeEditor() {
        target = null
        seed = null
        draft = null
        if (actionAttempted) onErrorShown()
    }

    LaunchedEffect(focusEntryId, loaded) {
        val id = focusEntryId ?: return@LaunchedEffect
        val shown = loaded ?: return@LaunchedEffect
        // Until the card's month is in, the list may still be the month shown before the jump
        // (clamped to the current month, as the ViewModel clamps it).
        if (focusMonth != null && shown.month != minOf(focusMonth, shown.currentMonth)) return@LaunchedEffect
        val index = shown.entries.indexOfFirst { it.id == id }
        // Past the title, the month and the trend card.
        if (index >= 0) listState.animateScrollToItem(index + ENTRIES_FIRST_ITEM)
        // Spent either way: an entry deleted since the card must not linger across reloads (HabitsScreen).
        onFocusConsumed()
    }

    // Delete at once, then offer Undo, as ExpensesScreen; only on success.
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val deletedText = stringResource(R.string.journal_deleted)
    val undoLabel = stringResource(R.string.journal_undo)
    fun delete(entry: EntryOut) {
        actionAttempted = true
        onDelete(entry) { removed ->
            closeEditor()
            scope.launch {
                // Replace rather than queue, and Long explicitly: M3 makes an action snackbar Indefinite.
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(deletedText, undoLabel, duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) onRestore(removed)
            }
        }
    }

    // The accessory rides the keyboard by the union rule (spec §2), so this screen pads no ime. It is
    // present from the first frame and enabled once a month is in, its colour easing (AccessoryButton).
    SuperinScaffold(
        snackbarHostState = snackbar,
        accessory = {
            AccessoryButton(
                com.superin.platform.sdk.R.drawable.superin_ic_add_circle,
                stringResource(R.string.journal_add),
                onClick = { openEditor(null) },
                enabled = state is ScreenState.Data,
            )
        },
    ) { padding ->
        // `modifier` reaches only Loading and Error; Data lays out its own list with contentPadding.
        ScreenContent(
            state,
            onRetry = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
            title = stringResource(R.string.journal_title),
        ) { content, _ ->
            SuperinRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                topInset = padding.calculateTopPadding(),
                modifier = Modifier.fillMaxSize(),
            ) {
                JournalList(content, today, zone, listState, padding, onPreviousMonth, onNextMonth, ::openEditor)
            }
        }
    }
    // The scaffold hosts Undo and errors alike, above the accessory.
    SuperinMessageSnackbar(
        data?.error.takeUnless { inlineError },
        snackbar,
        onShown = onErrorShown,
        onRetry = onRefresh.takeIf { data?.reloadFailed == true },
    )

    val id = target
    val open = draft
    if (id != null && open != null) {
        val entry = loaded?.entries?.find { it.id == id }
        EntryEditorSheet(
            editing = id != NEW_ENTRY,
            draft = open,
            onDraft = { draft = it },
            dirty = open != seed,
            today = today,
            // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
            error = if (actionAttempted) data?.error else null,
            // Save is enabled only for a valid draft (EntryEditorSheet).
            onSave = {
                actionAttempted = true
                if (id == NEW_ENTRY) {
                    onCreate(open.toInput()) { closeEditor() }
                } else {
                    onUpdate(id, open.toUpdate()) { closeEditor() }
                }
            },
            // Only an entry still in the loaded month can be deleted and put back.
            onDelete = entry?.let { { delete(it) } },
            onDismiss = ::closeEditor,
        )
    }
}

/**
 * The loaded month as one LazyColumn under the floating chrome: the large title, the month, then
 * the empty state, or the mood card and the month's entries in one inset group. One list, so the
 * title scrolls away with the rows (spec §2) and every row moves with [rowMotion]: a month step
 * fades one month's rows out and the next one's in.
 */
@Composable
private fun JournalList(
    content: JournalContent,
    today: LocalDate,
    zone: ZoneId,
    state: LazyListState,
    padding: PaddingValues,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onOpen: (EntryOut) -> Unit,
) {
    val entries = content.entries
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = padding) {
        item(key = "title") { LargeTitle(stringResource(R.string.journal_title)) }
        item(key = "month") {
            MonthSwitcher(
                content.month,
                onPreviousMonth,
                onNextMonth,
                content.canGoNext,
                rowMotion().padding(horizontal = Spacing.screenMargin),
            )
        }
        if (entries.isEmpty()) {
            item(key = "empty") {
                // An item, not a sibling of the list: the pull reaches it through the list's nested
                // scroll, and it fades with the rows. Centred in the viewport, as the shell's are.
                Column(rowMotion().fillParentMaxHeight(), verticalArrangement = Arrangement.Center) {
                    IllustratedState(
                        MascotPose.Rest,
                        title = stringResource(R.string.journal_empty_title),
                        body = stringResource(R.string.journal_empty_body),
                    )
                }
            }
        } else {
            item(key = "trend") {
                MoodTrendCard(
                    content,
                    rowMotion().padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm),
                )
            }
            // Ids are ObjectIds, so none collides with the keys above.
            itemsIndexed(entries, key = { _, entry -> entry.id }) { index, entry ->
                EntryRow(entry, index, entries.size, today, zone, { onOpen(entry) }, rowMotion())
            }
        }
    }
}

/**
 * The month's mood line (spec §5.4), drawn on a Canvas with no chart library, read to TalkBack as
 * one sentence: "3 days logged · mostly great".
 */
@Composable
private fun MoodTrendCard(content: JournalContent, modifier: Modifier = Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    val points = remember(content.entries) { trendPoints(content.entries) }
    val mostly = remember(content.entries) { dominantMood(content.entries) }
    val mood = mostly?.let { stringResource(it.label).lowercase(locale) }.orEmpty()
    val summary = pluralStringResource(R.plurals.journal_trend_summary, points.size, points.size, mood)
    RaisedCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(stringResource(R.string.journal_mood_trend), style = MaterialTheme.typography.titleSmall)
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(TrendHeight)
                    .clearAndSetSemantics { contentDescription = summary },
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                // The y axis's ends: great at the top, bad at the bottom.
                Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                    Icon(
                        painterResource(Mood.Great.icon),
                        contentDescription = null,
                        modifier = Modifier.size(AxisGlyphSize),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Icon(
                        painterResource(Mood.Bad.icon),
                        contentDescription = null,
                        modifier = Modifier.size(AxisGlyphSize),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // Inside the Row's cleared semantics, so TalkBack still reads the one summary.
                Crossfade(
                    points to content.month.lengthOfMonth(),
                    Modifier.weight(1f).fillMaxHeight(),
                    animationSpec = Motion.fast(),
                    label = "moodLine",
                ) { (shown, days) ->
                    MoodLine(shown, days, Modifier.fillMaxSize())
                }
            }
        }
    }
}

/** x = day of the month, y = score; a dashed line at Okay; one dot per point. */
@Composable
private fun MoodLine(points: List<Pair<Int, Float>>, daysInMonth: Int, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.primary
    val midline = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier) {
        val dot = TrendDotRadius.toPx()
        // Great and bad sit level with the axis glyphs' centres.
        val edge = AxisGlyphSize.toPx() / 2
        val range = Mood.Great.score - Mood.Bad.score

        fun x(day: Int) = dot + (size.width - 2 * dot) * (day - 1) / (daysInMonth - 1)

        fun y(score: Float) = edge + (size.height - 2 * edge) * (Mood.Great.score - score) / range

        val okay = y(Mood.Okay.score.toFloat())
        drawLine(
            midline,
            Offset(0f, okay),
            Offset(size.width, okay),
            strokeWidth = MidlineStroke.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dot, dot)),
        )
        val path = Path()
        points.forEachIndexed { i, (day, score) ->
            if (i == 0) path.moveTo(x(day), y(score)) else path.lineTo(x(day), y(score))
        }
        drawPath(path, line, style = Stroke(TrendStroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        points.forEach { (day, score) -> drawCircle(line, dot, Offset(x(day), y(score))) }
    }
}

/** One entry: a row of the month's inset group. The whole row opens the editor. */
@Composable
private fun EntryRow(
    entry: EntryOut,
    index: Int,
    count: Int,
    today: LocalDate,
    zone: ZoneId,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val mood = Mood.of(entry)
    Column(modifier.insetGroupItem(index, count)) {
        if (index > 0) InsetSeparator(startIndent = TextIndent)
        Row(
            Modifier
                .fillMaxWidth()
                // The whole row opens the editor, this screen's route to editing and deleting.
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(horizontal = Spacing.base, vertical = Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            MoodTile(mood, RowTileSize)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(stringResource(mood.heading), style = MaterialTheme.typography.titleSmall)
                Text(
                    dayLine(entry, today, zone),
                    style = MaterialTheme.typography.bodySmall,
                    color = SuperinTheme.colors.label2,
                )
                Text(
                    entry.text,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = ENTRY_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** "Today · 9:40 PM", or the day alone when the entry was written on another day (spec §5.4). */
@Composable
private fun dayLine(entry: EntryOut, today: LocalDate, zone: ZoneId): String {
    val locale = LocalConfiguration.current.locales[0]
    val day = dayLabel(LocalDate.parse(entry.day), today, locale)
    val time = shownTime(entry, zone)
    return if (time == null) {
        day
    } else {
        stringResource(
            R.string.journal_day_time,
            day,
            time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)),
        )
    }
}

@Composable
internal fun dayLabel(day: LocalDate, today: LocalDate, locale: Locale): String = when (relativeDay(day, today)) {
    RelativeDay.Today -> stringResource(R.string.journal_today)
    RelativeDay.Yesterday -> stringResource(R.string.journal_yesterday)
    RelativeDay.Other -> day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
}

private fun previewEntry(id: String, text: String, mood: EntryOut.Mood, day: String, createdAt: String) =
    EntryOut(id = id, text = text, mood = mood, day = day, createdAt = createdAt, updatedAt = createdAt)

private val PREVIEW_ENTRIES = listOf(
    previewEntry(
        "1",
        "Great day — finished the project and went for a run. Dinner with the team after.",
        EntryOut.Mood.great,
        "2026-10-05",
        "2026-10-05T14:40:00Z",
    ),
    previewEntry("2", "Hôm nay mệt quá, họp cả ngày.", EntryOut.Mood.low, "2026-10-04", "2026-10-04T15:10:00Z"),
    previewEntry("3", "Coffee with Lan.", EntryOut.Mood.good, "2026-10-02", "2026-10-05T01:00:00Z"),
    previewEntry("4", "Quiet Sunday.", EntryOut.Mood.okay, "2026-09-28", "2026-09-28T12:00:00Z"),
)

@Preview(name = "Journal, light", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun JournalScreenPreviewLight() = JournalScreenPreview(darkTheme = false)

@Preview(name = "Journal, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun JournalScreenPreviewDark() = JournalScreenPreview(darkTheme = true)

@Preview(name = "Journal, empty month", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun JournalScreenPreviewEmpty() = JournalScreenPreview(darkTheme = false, empty = true)

@Preview(name = "Journal, empty month, dark", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun JournalScreenPreviewEmptyDark() = JournalScreenPreview(darkTheme = true, empty = true)

/** A failed mutation standing over the month it failed on. */
@Preview(name = "Journal, error over content", showBackground = true, widthDp = 360, heightDp = 720)
@Composable
private fun JournalScreenPreviewFailing() =
    JournalScreenPreview(darkTheme = false, error = UserMessage(R.string.journal_not_found))

@Composable
private fun JournalScreenPreview(darkTheme: Boolean, empty: Boolean = false, error: UserMessage? = null) {
    val october = YearMonth.of(2026, 10)
    SuperinTheme(darkTheme = darkTheme) {
        JournalScreen(
            state = ScreenState.Data(
                JournalContent(october, october, if (empty) emptyList() else PREVIEW_ENTRIES.take(3)),
                error = error,
            ),
            today = LocalDate.of(2026, 10, 5),
            zone = ZoneOffset.UTC,
            focusEntryId = null,
            focusMonth = null,
            onFocusConsumed = {},
            onRefresh = {},
            onPreviousMonth = {},
            onNextMonth = {},
            onCreate = { _, _ -> },
            onUpdate = { _, _, _ -> },
            onDelete = { _, _ -> },
            onRestore = {},
            onErrorShown = {},
        )
    }
}
