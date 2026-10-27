package com.superin.apps.reminders

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.apps.reminders.generated.ReminderIn
import com.superin.apps.reminders.generated.ReminderOut
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.generated.Repeat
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

internal data class CardRepeat(
    val every: Repeat.Every,
    val interval: Int,
    val weekdays: List<Int>,
    val monthDay: Int?,
    val time: String,
    // The repeat's last day (the card's `until` param); null for no end, and on older cards.
    val until: LocalDate? = null,
)

/**
 * Whether the card is about a new reminder or a changed one (the card's `event` param). A card stored before the
 * param existed, or one with an event this build does not know, reads as [Added]: the headline it always had.
 */
internal enum class ReminderCardEvent { Added, Updated }

/** What reminders.add and reminders.update put in their card (apps/reminders/service/tools.py `_card`). */
internal data class ReminderCard(
    val reminderId: String,
    val text: String,
    val nextFireAt: Long,
    val repeat: CardRepeat?,
    val event: ReminderCardEvent = ReminderCardEvent.Added,
    // The platform's id for this one card (ChatCard.id); null on cards stored before it existed.
    val cardId: String? = null,
)

internal fun reminderCardOf(card: ChatCard): ReminderCard? {
    val params = card.params.orEmpty()
    val id = params["reminderId"] ?: return null
    val next = params["nextFireAt"]?.toLongOrNull() ?: return null
    val repeat = params["every"]?.let { every ->
        val kind = Repeat.Every.entries.firstOrNull { it.name == every } ?: return@let null
        CardRepeat(
            every = kind,
            interval = params["interval"]?.toIntOrNull() ?: 1,
            weekdays = params["weekdays"]?.split(",")?.mapNotNull { it.toIntOrNull() }.orEmpty(),
            monthDay = params["monthDay"]?.toIntOrNull(),
            time = params["time"] ?: return@let null,
            // An end that does not parse is dropped, not the card: the repeat line still reads true.
            until = params["until"]?.let(::isoDateOrNull),
        )
    }
    val event = if (params["event"] == "updated") ReminderCardEvent.Updated else ReminderCardEvent.Added
    return ReminderCard(id, card.title, next, repeat, event, card.id)
}

private fun isoDateOrNull(text: String): LocalDate? = try {
    LocalDate.parse(text)
} catch (e: DateTimeParseException) {
    null
}

internal data class ReminderCardUi(
    val id: String,
    val deleted: Boolean = false,
    val canUndo: Boolean = false,
    val pending: Boolean = false,
    val error: UserMessage? = null,
)

/**
 * One card's reminder: delete it, and put it back. Delete reads the reminder first because
 * Undo must re-create it exactly -- `at`, or the whole Repeat with its start and zone -- and
 * the card's params do not carry those. It comes back under its own id, so Edit and a card
 * reloaded from history still name it.
 */
internal class ReminderCardViewModel(private val api: RemindersApi, reminderId: String) : ViewModel() {
    private val _state = MutableStateFlow(ReminderCardUi(reminderId))
    val state: StateFlow<ReminderCardUi> = _state.asStateFlow()
    private var removed: ReminderOut? = null

    fun delete() = launchGuarded {
        val id = _state.value.id
        // The whole list: there is no GET-by-id, and the list is unpaginated by design, bounded by
        // SCHEDULE_MAX_PER_APP server-side.
        val item = api.list().items.firstOrNull { it.id == id }
        if (item != null) api.delete(id)
        removed = item
        _state.value = ReminderCardUi(id, deleted = true, canUndo = item != null)
    }

    fun undo() {
        val item = removed ?: return
        launchGuarded {
            val restored = api.restore(item.id, ReminderIn(text = item.text, at = item.at, repeat = item.repeat))
            removed = null
            _state.value = ReminderCardUi(restored.id)
        }
    }

    // The pending guard, not a disabled button, absorbs a repeat tap: the card never flashes disabled.
    private fun launchGuarded(block: suspend () -> Unit) {
        if (_state.value.pending) return
        _state.update { it.copy(pending = true, error = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(pending = false, error = e.toUserMessage(REMINDERS_MESSAGES)) }
            }
        }
    }
}

@Composable
internal fun ReminderChatCardRoute(card: ReminderCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
    val vm = viewModel(key = "reminders-card:${card.cardId ?: card.reminderId}") {
        ReminderCardViewModel(RemindersApi(platform.http), card.reminderId)
    }
    ReminderChatCard(
        card,
        vm.state.collectAsStateWithLifecycle().value,
        System.currentTimeMillis(),
        onOpen,
        vm::delete,
        vm::undo,
    )
}

@Composable
internal fun ReminderChatCard(
    card: ReminderCard,
    ui: ReminderCardUi,
    now: Long,
    onEdit: (() -> Unit)?,
    onDelete: () -> Unit,
    onUndo: () -> Unit,
) {
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.reminders_ic_app),
        accent = REMINDERS_ACCENT,
        appName = stringResource(R.string.reminders_title),
        event = stringResource(
            when (card.event) {
                ReminderCardEvent.Added -> R.string.reminders_card_set
                ReminderCardEvent.Updated -> R.string.reminders_card_updated
            },
        ),
        onClick = onEdit.takeUnless { ui.deleted },
        actions = if (ui.deleted) {
            if (ui.canUndo) {
                { CardAction(stringResource(R.string.reminders_undo), onUndo) }
            } else {
                null
            }
        } else {
            {
                onEdit?.let { edit -> CardAction(stringResource(R.string.reminders_card_edit), edit) }
                CardAction(stringResource(R.string.reminders_card_delete), onDelete, destructive = true)
            }
        },
    ) {
        Text(card.text, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (ui.deleted) {
            CardLine(stringResource(R.string.reminders_deleted))
        } else {
            val context = LocalContext.current
            CardLine(
                stringResource(
                    R.string.reminders_card_when,
                    // A moment already past (a card reopened from history) reads as its date,
                    // not as "3 days ago" under a label that says it is next.
                    if (card.nextFireAt < now) {
                        DateUtils.formatDateTime(
                            context,
                            card.nextFireAt,
                            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL,
                        )
                    } else {
                        DateUtils.getRelativeTimeSpanString(
                            card.nextFireAt,
                            now,
                            DateUtils.DAY_IN_MILLIS,
                            DateUtils.FORMAT_ABBREV_ALL,
                        )
                    },
                    DateUtils.formatDateTime(context, card.nextFireAt, DateUtils.FORMAT_SHOW_TIME),
                ),
            )
            card.repeat?.let {
                CardLine(
                    repeatSummary(
                        context.resources,
                        it.every,
                        it.interval,
                        it.weekdays,
                        it.monthDay,
                        it.time,
                        LocalConfiguration.current.locales[0],
                        it.until,
                        // "This year" for the end's date, by the same clock the card's "when" line uses.
                        Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate(),
                    ),
                )
            }
        }
        ui.error?.let { SuperinInlineError(it) }
    }
}

@Composable
private fun CardLine(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Preview(name = "Reminder card, light", showBackground = true)
@Composable
private fun ReminderChatCardLight() = ReminderChatCardPreview()

@Preview(name = "Reminder card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ReminderChatCardDark() = ReminderChatCardPreview()

@Composable
private fun ReminderChatCardPreview() {
    val next = 1_789_291_800_000
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            ReminderChatCard(ReminderCard("1", PREVIEW_TEXT, next, null), ReminderCardUi("1"), next, {}, {}, {})
            ReminderChatCard(
                ReminderCard(
                    "2",
                    PREVIEW_TEXT,
                    next,
                    CardRepeat(Repeat.Every.week, 1, listOf(0, 2), null, "07:00", LocalDate.of(2026, 10, 31)),
                ),
                ReminderCardUi("2"),
                next,
                {},
                {},
                {},
            )
            ReminderChatCard(
                ReminderCard("3", PREVIEW_TEXT, next, null),
                ReminderCardUi("3", deleted = true, canUndo = true),
                next,
                {},
                {},
                {},
            )
        }
    }
}

private const val PREVIEW_TEXT = "Take pills"
