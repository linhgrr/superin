package com.superin.app.chat

import androidx.annotation.StringRes
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.AppPrompt
import com.superin.platform.sdk.generated.StoreAppOut
import java.time.Instant
import java.time.ZoneId

// The Chat tab's rules, kept out of the composables so each has a test that fails when
// the rule breaks rather than a screenshot that drifts. The screens render these answers.

enum class PartOfDay { Morning, Afternoon, Evening }

/** Spec §2.6: 05–11 morning, 12–17 afternoon, 18–04 evening. */
fun partOfDay(hour: Int): PartOfDay = when (hour) {
    in 5..11 -> PartOfDay.Morning
    in 12..17 -> PartOfDay.Afternoon
    else -> PartOfDay.Evening
}

/** The top bar's live status line (spec §2.1), from real events only. */
sealed interface ChatStatus {
    /** Idle; [apps] is null while the installed count is not known yet, which shows no number. */
    data class Ready(val apps: Int?) : ChatStatus

    data object Thinking : ChatStatus

    /** A tool call has started and not finished; the screen names its app. */
    data class Using(val tool: String) : ChatStatus
}

fun chatStatus(state: ChatUiState, installedCount: Int?): ChatStatus {
    if (!state.streaming) return ChatStatus.Ready(installedCount)
    val running = state.messages.lastOrNull { !it.fromUser }?.steps?.lastOrNull { it.ok == null }
    return if (running != null) ChatStatus.Using(running.tool) else ChatStatus.Thinking
}

/**
 * The app a tool belongs to: the longest id the tool is prefixed by, in either the readable
 * (`todo.add`) or the wire (`todo__add`) spelling -- both reach the client. Longest, because
 * an app id may itself contain the separator (`my.notes`); `startsWith("$id.")` keeps
 * `todolist.add` from being read as the `todo` app's.
 */
fun appIdOfTool(tool: String, appIds: Collection<String>): String? {
    val name = readableToolName(tool)
    return appIds.filter { name.startsWith("$it.") }.maxByOrNull { it.length }
}

/**
 * `todo__add` -> `todo.add`, `my__notes__add` -> `my.notes.add`: the inverse of the server's
 * `wire_name`, which turns every dot into `__`, so a wire name never has a dot. A name with
 * one is already readable and is returned as is, `__` and all; so is a shell tool.
 */
fun readableToolName(tool: String): String = if ('.' in tool) tool else tool.replace("__", ".")

/** What one step reads (spec §2.3): the plugin's own label, else "Used <app>", else the raw tool. */
sealed interface StepLabel {
    data class Known(@StringRes val res: Int) : StepLabel

    data class UsedApp(val appId: String) : StepLabel

    data class Raw(val tool: String) : StepLabel
}

fun stepLabel(tool: String, bundled: Map<String, AppEntry>, catalogueIds: Collection<String>): StepLabel {
    val appId = appIdOfTool(tool, bundled.keys + catalogueIds) ?: return StepLabel.Raw(tool)
    val res = bundled[appId]?.toolLabel(readableToolName(tool))
    return if (res != null) StepLabel.Known(res) else StepLabel.UsedApp(appId)
}

/** The apps row's subjects: each step's app id -- or its raw tool when no app claims it -- distinct, in order. */
fun appsUsed(steps: List<ToolStep>, appIds: Collection<String>): List<String> =
    steps.map { appIdOfTool(it.tool, appIds) ?: it.tool }.distinct()

enum class HistoryBucket { Today, Yesterday, Previous7Days, Older }

/** Spec §2.2's groups, by calendar day in [zone]; a timestamp ahead of [now] is today. */
fun historyBucket(updatedAtMillis: Long, now: Long, zone: ZoneId): HistoryBucket {
    val day = Instant.ofEpochMilli(updatedAtMillis).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when {
        !day.isBefore(today) -> HistoryBucket.Today
        day == today.minusDays(1) -> HistoryBucket.Yesterday
        day.isAfter(today.minusDays(8)) -> HistoryBucket.Previous7Days
        else -> HistoryBucket.Older
    }
}

/** Rows grouped by bucket, buckets in [HistoryBucket] order, rows in the order given (newest first). */
fun groupHistory(
    rows: List<ConversationRow>,
    now: Long,
    zone: ZoneId,
): List<Pair<HistoryBucket, List<ConversationRow>>> = rows.groupBy {
    historyBucket(it.updatedAtMillis, now, zone)
}.toSortedMap().map { (bucket, items) -> bucket to items }

/** One empty-chat suggestion card; [appId] null for a cross-app prompt. */
data class Suggestion(
    val appId: String?,
    @StringRes val textRes: Int,
    val sendNow: Boolean,
)

/**
 * Spec §2.6: a cross-app prompt first when two or more apps are installed, then one prompt
 * per installed app; the app order and each app's prompt rotate by [dayOfYear], so the
 * screen changes day to day without randomness a test could not pin. At most four.
 */
fun suggestions(installed: List<AppEntry>, dayOfYear: Int, crossApp: List<AppPrompt>): List<Suggestion> {
    val out = mutableListOf<Suggestion>()
    if (installed.size >= 2 && crossApp.isNotEmpty()) {
        val p = crossApp[dayOfYear % crossApp.size]
        out += Suggestion(null, p.textRes, p.sendNow)
    }
    val withPrompts = installed.filter { it.prompts.isNotEmpty() }
    if (withPrompts.isNotEmpty()) {
        val shift = dayOfYear % withPrompts.size
        (withPrompts.drop(shift) + withPrompts.take(shift)).forEach { entry ->
            val p = entry.prompts[dayOfYear % entry.prompts.size]
            out += Suggestion(entry.appId, p.textRes, p.sendNow)
        }
    }
    return out.take(4)
}

/**
 * The apps Superin can use right now: entitled, bundled, in catalogue order. Null while
 * entitlement is unknown, which the screens render as "no number" rather than as zero.
 */
fun installedEntries(
    entitledAppIds: Set<String>?,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
): List<AppEntry>? = entitledAppIds?.let { ids -> apps.filter { it.id in ids }.mapNotNull { bundled[it.id] } }

/** "Superin can also…" (spec §2.6): bundled catalogue apps not installed yet, at most two. */
fun installableEntries(bundled: Map<String, AppEntry>, apps: List<StoreAppOut>): List<StoreAppOut> =
    apps.filter { !it.installed && it.id in bundled }.take(2)
