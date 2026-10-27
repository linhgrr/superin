package com.superin.apps.habits

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ActionCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.CardAction
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal enum class HabitCardEvent { CheckedIn, Created, Renamed, Paused, Resumed }

/** Only a check-in or created card has a check-in to undo or make; Paused, Resumed and Renamed come from habits.update. */
private val HabitCardEvent.offersCheckIn: Boolean
    get() = this == HabitCardEvent.CheckedIn || this == HabitCardEvent.Created

/** What habits.check_in, habits.create and habits.update put in their card (apps/habits/service/tools.py `_card`). */
internal data class HabitCard(
    val habitId: String,
    val name: String,
    // The check-in day, and the last dot's.
    val day: LocalDate,
    val streak: Int,
    // Seven booleans, oldest first, ending at day.
    val week: List<Boolean>,
    val event: HabitCardEvent,
    // The platform's id for this one card (ChatCard.id); null on cards stored before it existed.
    val cardId: String? = null,
    // Aligned with week, true where the day was paused; all false on cards stored before plan 2c.
    val weekPaused: List<Boolean> = NOT_PAUSED,
)

private val WEEK_BITS = Regex("[01]{7}")

/** Null for anything that is not a well-formed Habits card; the caller then draws the default card. */
internal fun habitCardOf(card: ChatCard): HabitCard? {
    val params = card.params.orEmpty()
    val event = when (params["event"]) {
        "checked_in" -> HabitCardEvent.CheckedIn
        "created" -> HabitCardEvent.Created
        "renamed" -> HabitCardEvent.Renamed
        "paused" -> HabitCardEvent.Paused
        "resumed" -> HabitCardEvent.Resumed
        else -> return null
    }
    val week = params["week"]?.takeIf { WEEK_BITS.matches(it) } ?: return null
    // Missing is all false (Fable gate 2c item 5); present and malformed is as bad as a malformed week.
    val weekPaused = params["week_paused"]?.let { bits -> bits.takeIf { WEEK_BITS.matches(it) } ?: return null }
    return HabitCard(
        habitId = params["habitId"] ?: return null,
        name = card.title,
        day = params["day"]?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null,
        streak = params["streak"]?.toIntOrNull() ?: return null,
        week = week.map { it == '1' },
        event = event,
        cardId = card.id,
        weekPaused = weekPaused?.map { it == '1' } ?: NOT_PAUSED,
    )
}

/**
 * What the card draws: the state at its creation (spec §7, as Todo's) until an action, then the
 * HabitSummary that came back (spec §3.4) for every day the two weeks share.
 */
internal data class HabitCardUi(
    val streak: Int,
    val week: List<Boolean>,
    val pending: Boolean = false,
    val error: UserMessage? = null,
) {
    /** Whether the card's own day is checked in: what Undo or Check in acts on. */
    val checked: Boolean get() = week.last()
}

/**
 * One card's Undo / Check in. A ViewModel and not remembered state: a write in flight must outlive
 * the card scrolling out of the chat's LazyColumn, which would cancel a composition-scoped job.
 */
internal class HabitCardViewModel(
    private val api: HabitsApi,
    private val card: HabitCard,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {
    private val _state = MutableStateFlow(HabitCardUi(card.streak, card.week))
    val state: StateFlow<HabitCardUi> = _state.asStateFlow()

    /** Undo when the card's day is checked in, Check in when it is not: both on the card's own day. */
    fun toggle() {
        val before = _state.value
        if (before.pending) return
        val target = !before.checked
        _state.value = before.copy(pending = true, error = null)
        viewModelScope.launch {
            try {
                val row = if (target) {
                    api.checkIn(card.habitId, card.day, today())
                } else {
                    api.undoCheckIn(card.habitId, card.day, today())
                }
                // row.week ends today, the card's week ends at card.day: shift it over, and keep the
                // days before today - 6 that the server did not send.
                val shift = ChronoUnit.DAYS.between(card.day, today()).toInt()
                val week = before.week.mapIndexed { i, bit -> row.week.getOrElse(i - shift) { bit } }
                _state.value = HabitCardUi(row.streak, week)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = before.copy(error = e.toUserMessage(HABITS_MESSAGES))
            }
        }
    }
}

@Composable
internal fun HabitsChatCardRoute(card: HabitCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
    // Per card, not per habit: two cards about one habit are two cards (spec §1.3).
    val vm = viewModel(key = "habits-card:${card.cardId ?: "${card.habitId}:${card.event}"}") {
        HabitCardViewModel(HabitsApi(platform.http), card)
    }
    HabitsChatCard(card, vm.state.collectAsStateWithLifecycle().value, LocalDate.now(), vm::toggle, onOpen)
}

/**
 * Slide 6: "Habits ✓ Check-in logged" (or "Habit created"), the habit with its streak and seven
 * dots, and Undo, or Check in once undone. The whole card opens the habit (spec §3.4).
 *
 * Paused, resumed and renamed cards offer no check-in action: Undo there would delete today's check-in.
 *
 * @param today a card whose day is before today - 6 offers no action: the server would refuse it
 *   with habits_bad_day.
 */
@Composable
internal fun HabitsChatCard(
    card: HabitCard,
    ui: HabitCardUi,
    today: LocalDate,
    onToggle: () -> Unit,
    onOpen: (() -> Unit)?,
) {
    // Undo and Check in act on a check-in: a paused, resumed or renamed card has none to undo.
    val actionable = card.event.offersCheckIn && !card.day.isBefore(today.minusDays(6))
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.habits_ic_app),
        accent = HABITS_ACCENT,
        appName = stringResource(R.string.habits_title),
        event = stringResource(
            when (card.event) {
                HabitCardEvent.CheckedIn -> R.string.habits_card_checked_in
                HabitCardEvent.Created -> R.string.habits_card_created
                HabitCardEvent.Renamed -> R.string.habits_card_renamed
                HabitCardEvent.Paused -> R.string.habits_card_paused
                HabitCardEvent.Resumed -> R.string.habits_card_resumed
            },
        ),
        onClick = onOpen,
        actions = if (actionable) {
            {
                CardAction(
                    stringResource(if (ui.checked) R.string.habits_undo else R.string.habits_check_in),
                    onToggle,
                    enabled = !ui.pending,
                )
            }
        } else {
            null
        },
    ) {
        // A card's paused days are fixed at its creation: a check-in does not change them.
        HabitBody(card.name, ui.streak, ui.week, card.day, weekPaused = card.weekPaused)
        ui.error?.let { SuperinInlineError(it) }
    }
}

@Preview(name = "Habit card, light", showBackground = true)
@Composable
private fun HabitsChatCardLight() = HabitsChatCardPreview()

@Preview(name = "Habit card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun HabitsChatCardDark() = HabitsChatCardPreview()

@Composable
private fun HabitsChatCardPreview() {
    val today = LocalDate.of(2026, 10, 5)
    val logged = HabitCard("1", "Drink 8 glasses of water", today, 12, List(7) { true }, HabitCardEvent.CheckedIn)
    val created = HabitCard("2", "Meditate", today, 0, List(7) { false }, HabitCardEvent.Created)
    val paused = HabitCard(
        "3",
        "Run",
        today,
        4,
        listOf(true, true, true, true, false, false, false),
        HabitCardEvent.Paused,
        weekPaused = listOf(false, false, false, false, false, false, true),
    )
    SuperinTheme {
        Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            HabitsChatCard(logged, HabitCardUi(logged.streak, logged.week), today, {}, {})
            HabitsChatCard(logged, HabitCardUi(11, List(6) { true } + false), today, {}, {})
            HabitsChatCard(paused, HabitCardUi(paused.streak, paused.week), today, {}, {})
            HabitsChatCard(
                created,
                HabitCardUi(0, created.week, error = UserMessage(R.string.habits_not_found)),
                today,
                {},
                {},
            )
        }
    }
}
