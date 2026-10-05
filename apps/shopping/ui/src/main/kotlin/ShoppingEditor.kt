package com.superin.apps.shopping

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.superin.apps.shopping.generated.ShoppingItemOut
import com.superin.apps.shopping.generated.ShoppingItemPatch
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import java.io.Serializable

/** The longest quantity the server takes (apps/shopping/service/models.py `Quantity`). */
private const val QUANTITY_MAX = 40

/**
 * What the editor's fields hold, as typed. [Serializable] so [ShoppingScreen] keeps it across a
 * rotation with a plain `rememberSaveable`: every field is a String or an enum.
 */
internal data class ItemDraft(
    val name: String,
    val quantity: String,
    val aisle: ShoppingAisle,
) : Serializable {
    // The server's bounds (apps/shopping/service/models.py): a 1..80 name, a quantity of at most 40.
    val canSave: Boolean get() = name.trim().length in 1..ITEM_NAME_MAX && quantity.trim().length <= QUANTITY_MAX

    /** Every field, so an edit is one PATCH. A blank quantity goes as "", which the server stores as none. */
    fun toPatch() = ShoppingItemPatch(
        name = name.trim(),
        quantity = quantity.trim(),
        aisle = ShoppingItemPatch.Aisle.entries.first { it.value == aisle.wire },
    )

    companion object {
        fun of(item: ShoppingItemOut) =
            ItemDraft(item.name, item.quantity.orEmpty(), ShoppingAisle.of(item.aisle.value))
    }
}

/**
 * The item editor (spec §4.4): name, quantity and aisle chips. The draft lives in [ShoppingScreen],
 * which decides what Save calls.
 *
 * @param error the failure standing over the list, drawn here because the scrim hides the screen's
 *   own snackbar. [ShoppingScreen] passes it only once Save was tried.
 */
@Composable
internal fun ShoppingItemEditor(
    draft: ItemDraft,
    onDraft: (ItemDraft) -> Unit,
    dirty: Boolean,
    error: UserMessage?,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    SuperinEditorSheet(dirty = dirty, onDismiss = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = Spacing.screenMargin)
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(
                stringResource(R.string.shopping_editor_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            OutlinedTextField(
                value = draft.name,
                onValueChange = { onDraft(draft.copy(name = it)) },
                label = { Text(stringResource(R.string.shopping_field_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.quantity,
                onValueChange = { onDraft(draft.copy(quantity = it)) },
                label = { Text(stringResource(R.string.shopping_field_quantity)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(R.string.shopping_field_aisle), style = MaterialTheme.typography.labelLarge)
            // Wrapping, not scrolling, as ExpenseEditorSheet's categories: ten never hide off-screen.
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                ShoppingAisle.entries.forEach { aisle ->
                    FilterChip(
                        selected = draft.aisle == aisle,
                        onClick = { onDraft(draft.copy(aisle = aisle)) },
                        label = { Text(stringResource(aisle.label)) },
                        leadingIcon = {
                            Icon(
                                painterResource(aisle.icon),
                                contentDescription = null,
                                Modifier.size(FilterChipDefaults.IconSize),
                            )
                        },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    )
                }
            }
            error?.let { SuperinInlineError(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(onClick = onSave, enabled = draft.canSave, shape = PillShape) {
                    Text(stringResource(R.string.shopping_save))
                }
            }
        }
    }
}
