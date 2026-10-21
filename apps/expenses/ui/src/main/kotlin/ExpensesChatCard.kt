package com.superin.apps.expenses

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.apps.expenses.generated.ExpenseOut
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ActionCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.CardAction
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class ExpenseCardEvent { Logged, Updated }

/** What expenses.log / expenses.update put in their card (apps/expenses/service/tools.py `_card`). */
internal data class ExpenseCard(
    val expenseId: String,
    val title: String,
    val amount: String,
    val currency: String,
    val categoryKey: String,
    // The user's name and emoji for it, from the card; null on a default they never renamed or on a
    // card stored before categories were the user's (the client localizes by key then).
    val categoryName: String? = null,
    val categoryEmoji: String? = null,
    val spentOn: LocalDate,
    val monthTotal: String,
    val event: ExpenseCardEvent,
    // The platform's id for this one card (ChatCard.id); null on cards stored before it existed.
    val cardId: String? = null,
)

internal fun expenseCardOf(card: ChatCard): ExpenseCard? {
    val p = card.params.orEmpty()
    return ExpenseCard(
        expenseId = p["expenseId"] ?: return null,
        title = card.title,
        amount = p["amount"]?.takeIf { it.toBigDecimalOrNull() != null } ?: return null,
        currency = p["currency"] ?: return null,
        categoryKey = p["category"] ?: return null,
        categoryName = p["categoryName"]?.ifEmpty { null },
        categoryEmoji = p["categoryEmoji"]?.ifEmpty { null },
        spentOn = p["spentOn"]?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null,
        monthTotal = p["monthTotal"]?.takeIf { it.toBigDecimalOrNull() != null } ?: return null,
        event = if (p["event"] == "updated") ExpenseCardEvent.Updated else ExpenseCardEvent.Logged,
        cardId = card.id,
    )
}

internal data class ExpenseCardUi(
    val deleted: Boolean = false,
    val pending: Boolean = false,
    val error: UserMessage? = null,
)

/**
 * One card's expense: delete it and put it back. The card's params are display data and are never
 * sent back: the expense may have been edited since the chat logged it, so Undo restores the row
 * DELETE returned, under the same id. A ViewModel, not remembered state, so that a request in
 * flight outlives the card scrolling away.
 */
internal class ExpenseCardViewModel(private val api: ExpensesApi, private val card: ExpenseCard) : ViewModel() {
    private val _state = MutableStateFlow(ExpenseCardUi())
    val state: StateFlow<ExpenseCardUi> = _state.asStateFlow()

    private var removed: ExpenseOut? = null

    fun delete() = launchGuarded {
        removed = api.delete(card.expenseId)
        _state.value = ExpenseCardUi(deleted = true)
    }

    fun undo() = launchGuarded {
        val row = removed ?: return@launchGuarded
        api.restore(row.id, row.toInput())
        removed = null
        _state.value = ExpenseCardUi()
    }

    // The pending guard, not a disabled button, absorbs a repeat tap: a write is never doubled.
    private fun launchGuarded(block: suspend () -> Unit) {
        if (_state.value.pending) return
        _state.update { it.copy(pending = true, error = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(pending = false, error = e.toUserMessage(EXPENSES_MESSAGES)) }
            }
        }
    }
}

@Composable
internal fun ExpensesChatCardRoute(card: ExpenseCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
    // Per card, not per expense: two cards about one expense are two cards (AGENTS.md).
    val vm = viewModel(key = "expenses-card:${card.cardId ?: "${card.expenseId}:${card.event}"}") {
        ExpenseCardViewModel(ExpensesApi(platform.http), card)
    }
    ExpensesChatCard(card, vm.state.collectAsStateWithLifecycle().value, LocalDate.now(), onOpen, vm::delete, vm::undo)
}

@Composable
internal fun ExpensesChatCard(
    card: ExpenseCard,
    ui: ExpenseCardUi,
    today: LocalDate,
    onOpen: (() -> Unit)?,
    onDelete: () -> Unit,
    onUndo: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.expenses_ic_app),
        accent = EXPENSES_ACCENT,
        appName = stringResource(R.string.expenses_title),
        event = stringResource(
            if (card.event ==
                ExpenseCardEvent.Updated
            ) {
                R.string.expenses_card_updated
            } else {
                R.string.expenses_card_logged
            },
        ),
        onClick = onOpen.takeUnless { ui.deleted },
        actions = if (ui.deleted) {
            { CardAction(stringResource(R.string.expenses_undo), onUndo) }
        } else {
            {
                onOpen?.let { open -> CardAction(stringResource(R.string.expenses_card_edit), open) }
                CardAction(stringResource(R.string.expenses_delete), onDelete, destructive = true)
            }
        },
    ) {
        Text(formatMoney(card.amount, card.currency, locale), style = MaterialTheme.typography.headlineSmall)
        Text(card.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val category = card.categoryName ?: defaultLabel(card.categoryKey)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            // The emoji the user gave the category, before its name; a default has none.
            Pill(listOfNotNull(card.categoryEmoji?.takeIf { it.isNotBlank() }, category).joinToString(" "))
            Pill(dayLabel(card.spentOn, today, locale))
        }
        Text(
            if (ui.deleted) stringResource(R.string.expenses_deleted) else monthLine(card, today, category, locale),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ui.error?.let { SuperinInlineError(it) }
    }
}

@Composable
private fun monthLine(card: ExpenseCard, today: LocalDate, category: String, locale: Locale): String {
    val total = formatMoney(card.monthTotal, card.currency, locale)
    val label = category.lowercase(locale)
    return if (YearMonth.from(card.spentOn) == YearMonth.from(today)) {
        stringResource(R.string.expenses_card_this_month, label, total)
    } else {
        val month = DateTimeFormatter.ofPattern("LLLL", locale).format(card.spentOn)
            .replaceFirstChar { it.titlecase(locale) }
        stringResource(R.string.expenses_card_month, month, label, total)
    }
}

@Composable
private fun Pill(text: String) = Text(
    text,
    style = MaterialTheme.typography.labelMedium,
    modifier = Modifier
        .background(SuperinTheme.colors.grayFill, PillShape)
        .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
)

@Preview(name = "Expense card, light", showBackground = true)
@Composable
private fun ExpensesChatCardLight() = ExpensesChatCardPreview()

@Preview(name = "Expense card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ExpensesChatCardDark() = ExpensesChatCardPreview()

@Composable
private fun ExpensesChatCardPreview() {
    val today = LocalDate.of(2026, 10, 5)
    val logged = ExpenseCard(
        expenseId = "1",
        title = "Lunch",
        amount = "14",
        currency = "USD",
        categoryKey = "food",
        spentOn = today,
        monthTotal = "326.50",
        event = ExpenseCardEvent.Logged,
    )
    SuperinTheme {
        Column(Modifier.padding(Spacing.base)) {
            ExpensesChatCard(logged, ExpenseCardUi(), today, {}, {}, {})
            ExpensesChatCard(logged.copy(event = ExpenseCardEvent.Updated), ExpenseCardUi(), today, {}, {}, {})
            ExpensesChatCard(logged, ExpenseCardUi(deleted = true), today, {}, {}, {})
            ExpensesChatCard(
                logged,
                ExpenseCardUi(deleted = true, error = UserMessage(R.string.expenses_not_found)),
                today,
                {},
                {},
                {},
            )
        }
    }
}
