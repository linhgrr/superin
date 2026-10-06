package com.superin.apps.shopping

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.ui.unit.IntSize
import com.superin.apps.shopping.generated.ShoppingItemOut
import com.superin.apps.shopping.generated.ShoppingItemPatch
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.CapsuleChip
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.insetFieldColors
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import java.io.Serializable

/** The longest quantity the server takes (apps/shopping/service/models.py `Quantity`). */
private const val QUANTITY_MAX = 40

/** A sheet row's inset: the screen margin an InsetGroup gives itself, so rows and groups line up. */
private val ScreenEdge = Modifier.padding(horizontal = Spacing.screenMargin)

/** A row that comes and goes (the inline error) eases in and out with the app's motion. */
private val RowEnter = fadeIn(Motion.fast()) + expandVertically(Motion.medium(IntSize.VisibilityThreshold))
private val RowExit = fadeOut(Motion.fast()) + shrinkVertically(Motion.medium(IntSize.VisibilityThreshold))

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
        // No horizontal padding of its own: the inset group pads the screen margin itself.
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                // Kept: the sheet is its own window, outside the accessory's union rule (spec §2).
                .imePadding()
                .padding(bottom = Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(
                stringResource(R.string.shopping_editor_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = ScreenEdge.semantics { heading() },
            )
            // Fields inside an inset group with no outline (spec §4 editor sheets).
            InsetGroup {
                TextField(
                    value = draft.name,
                    onValueChange = { onDraft(draft.copy(name = it)) },
                    label = { Text(stringResource(R.string.shopping_field_name)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Next,
                    ),
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                InsetSeparator()
                TextField(
                    value = draft.quantity,
                    onValueChange = { onDraft(draft.copy(quantity = it)) },
                    label = { Text(stringResource(R.string.shopping_field_quantity)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    colors = insetFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(
                stringResource(R.string.shopping_field_aisle),
                style = MaterialTheme.typography.labelLarge,
                modifier = ScreenEdge,
            )
            // Wrapping, not scrolling, as ExpenseEditorSheet's categories: ten never hide off-screen.
            FlowRow(
                ScreenEdge.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                // Kept, so two wrapped rows of capsules never touch, whatever the chip's touch box does.
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                ShoppingAisle.entries.forEach { aisle ->
                    CapsuleChip(
                        selected = draft.aisle == aisle,
                        onClick = { onDraft(draft.copy(aisle = aisle)) },
                        label = stringResource(aisle.label),
                        leadingIcon = {
                            Icon(
                                painterResource(aisle.icon),
                                contentDescription = null,
                                Modifier.size(FilterChipDefaults.IconSize),
                            )
                        },
                    )
                }
            }
            AnimatedVisibility(error != null, enter = RowEnter, exit = RowExit) {
                error?.let { SuperinInlineError(it, ScreenEdge) }
            }
            Row(ScreenEdge.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(onClick = onSave, enabled = draft.canSave, shape = PillShape) {
                    Text(stringResource(R.string.shopping_save))
                }
            }
        }
    }
}
