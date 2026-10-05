package com.superin.apps.shopping

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.superin.apps.shopping.generated.ShoppingItemPatch
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.PlatformContext
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.generated.ChatCard
import com.superin.platform.sdk.toUserMessage
import com.superin.platform.sdk.ui.ActionCard
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.superin.platform.sdk.R as SdkR

/** The rows a card carries (apps/shopping/service/tools.py `CARD_ROWS`): with event and count, the 10-key cap. */
private const val CARD_ROWS = 8

/** A row is "<24-hex id>:<name>"; the name starts after the id and its ':'. */
private const val ID_CHARS = 24
private val OBJECT_ID = Regex("[0-9a-f]{$ID_CHARS}")

internal data class ShoppingCardRow(val itemId: String, val name: String)

/** What shopping.add puts in its card (apps/shopping/service/tools.py `_card`). */
internal data class ShoppingCard(
    // Added plus restored: 0 when every name was already on the list.
    val count: Int,
    val rows: List<ShoppingCardRow>,
    // The platform's id for this one card (ChatCard.id); null on cards stored before it existed.
    val cardId: String? = null,
) {
    /** Items this add put on the list beyond the rows shown: "+N more". */
    val more: Int get() = (count - rows.size).coerceAtLeast(0)
}

/** Null for anything that is not a well-formed Shopping card; the caller then draws the default card. */
internal fun shoppingCardOf(card: ChatCard): ShoppingCard? {
    val params = card.params.orEmpty()
    if (params["event"] != "added") return null
    val count = params["count"]?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
    val rows = (0 until CARD_ROWS).mapNotNull { params["i$it"] }.map { packed ->
        // Split at the id's fixed width, so a ':' in the name stays in the name.
        val id = packed.take(ID_CHARS)
        val wellFormed = OBJECT_ID.matches(id) && packed.getOrNull(ID_CHARS) == ':' && packed.length > ID_CHARS + 1
        if (!wellFormed) return null
        ShoppingCardRow(id, packed.drop(ID_CHARS + 1))
    }
    return if (rows.isEmpty()) null else ShoppingCard(count, rows, card.id)
}

/**
 * What the card draws beyond its params. A card is the state at its creation (spec §7, as Todo's):
 * every row starts unticked, since an item this add listed is one still to buy.
 */
internal data class ShoppingCardUi(
    val checked: Set<String> = emptySet(),
    val pending: Set<String> = emptySet(),
    val error: UserMessage? = null,
)

/**
 * One card's ticks. A ViewModel and not remembered state: a PATCH in flight must outlive the card
 * scrolling out of the chat's LazyColumn, which would cancel a composition-scoped job.
 */
internal class ShoppingCardViewModel(private val api: ShoppingApi) : ViewModel() {
    private val _state = MutableStateFlow(ShoppingCardUi())
    val state: StateFlow<ShoppingCardUi> = _state.asStateFlow()

    /** Ticks [itemId] off, or back on: at once on the card, then PATCH; a failure puts it back and says why. */
    fun toggle(itemId: String) {
        // One write per row: a second tap while its PATCH is in flight is dropped.
        if (itemId in _state.value.pending) return
        val target = itemId !in _state.value.checked
        _state.update {
            it.copy(checked = it.checked.toggled(itemId, target), pending = it.pending + itemId, error = null)
        }
        viewModelScope.launch {
            try {
                // The row the server answered, not the tick we sent: the card draws what came back.
                val row = api.update(itemId, ShoppingItemPatch(checked = target))
                _state.update {
                    it.copy(checked = it.checked.toggled(itemId, row.checked), pending = it.pending - itemId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        checked = it.checked.toggled(itemId, !target),
                        pending = it.pending - itemId,
                        error = e.toUserMessage(SHOPPING_MESSAGES),
                    )
                }
            }
        }
    }

    private fun Set<String>.toggled(id: String, on: Boolean) = if (on) this + id else this - id
}

@Composable
internal fun ShoppingChatCardRoute(card: ShoppingCard, platform: PlatformContext, onOpen: (() -> Unit)?) {
    // Per card (spec §1.3): two cards that list one item are two cards. Cards with no id (history from
    // before the platform stamped one) fall back to the first item, so two such cards share state.
    val vm = viewModel(key = "shopping-card:${card.cardId ?: "${card.rows.first().itemId}:added"}") {
        ShoppingCardViewModel(ShoppingApi(platform.http))
    }
    ShoppingChatCard(card, vm.state.collectAsStateWithLifecycle().value, vm::toggle, onOpen)
}

/**
 * Slide 7: "Shopping ✓ 3 items added" (or "Already on your list"), "Shopping list" and a checkbox
 * per row, "+N more", and Open, which opens the list (spec §4.3).
 */
@Composable
internal fun ShoppingChatCard(
    card: ShoppingCard,
    ui: ShoppingCardUi,
    onToggle: (String) -> Unit,
    onOpen: (() -> Unit)?,
) {
    ActionCard(
        icon = AppIcon.Drawable(R.drawable.shopping_ic_app),
        accent = AppAccent.Primary,
        appName = stringResource(R.string.shopping_title),
        event = if (card.count > 0) {
            pluralStringResource(R.plurals.shopping_card_added, card.count, card.count)
        } else {
            stringResource(R.string.shopping_card_already)
        },
        onClick = onOpen,
        actions = onOpen?.let { open ->
            { TextButton(onClick = open) { Text(stringResource(SdkR.string.superin_action_open)) } }
        },
    ) {
        Text(
            stringResource(R.string.shopping_list_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        card.rows.forEach { row ->
            val checked = row.itemId in ui.checked
            val enabled = row.itemId !in ui.pending
            // The row is the toggle, so TalkBack reads the name as the checkbox's label (as Todo's card).
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = {
                        onToggle(row.itemId)
                    }),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
                Text(
                    row.name,
                    style = MaterialTheme.typography.bodyLarge,
                    textDecoration = if (checked) TextDecoration.LineThrough else null,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (card.more > 0) {
            Text(
                pluralStringResource(R.plurals.shopping_card_more, card.more, card.more),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ui.error?.let { SuperinInlineError(it) }
    }
}

@Preview(name = "Shopping card, light", showBackground = true)
@Composable
private fun ShoppingChatCardLight() = ShoppingChatCardPreview()

@Preview(name = "Shopping card, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ShoppingChatCardDark() = ShoppingChatCardPreview()

@Composable
private fun ShoppingChatCardPreview() {
    val rows = listOf("Eggs", "Milk", "Bread").mapIndexed { n, name ->
        ShoppingCardRow("0123456789abcdef0123456$n", name)
    }
    SuperinTheme {
        Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            ShoppingChatCard(ShoppingCard(3, rows), ShoppingCardUi(), {}, {})
            ShoppingChatCard(ShoppingCard(11, rows), ShoppingCardUi(checked = setOf(rows[1].itemId)), {}, {})
            ShoppingChatCard(
                ShoppingCard(0, rows.take(1)),
                ShoppingCardUi(error = UserMessage(R.string.shopping_not_found)),
                {},
                null,
            )
        }
    }
}
