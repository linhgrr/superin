package com.superin.apps.shopping

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.superin.apps.shopping.generated.ShoppingItemOut
import com.superin.apps.shopping.generated.ShoppingItemPatch
import com.superin.platform.sdk.ui.AccessoryField
import com.superin.platform.sdk.ui.FloatingCircleButton
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.LargeTitle
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.ScreenContent
import com.superin.platform.sdk.ui.ScreenState
import com.superin.platform.sdk.ui.SuperinMessageSnackbar
import com.superin.platform.sdk.ui.SuperinRefreshBox
import com.superin.platform.sdk.ui.SuperinScaffold
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.isRefreshing
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import com.superin.platform.sdk.ui.theme.rowMotion
import kotlinx.coroutines.launch
import com.superin.platform.sdk.R as SdkR

/** A section header's glyph. */
private val HeaderIconSize = 18.dp

/** M3's Checkbox touch target, which leads every row. */
private val CheckboxTouchSize = 48.dp

/** Where a row's name starts, past the checkbox and the row's gap. The separator lines up on it. */
private val TextIndent = CheckboxTouchSize + Spacing.xs

/** The Bought header's LazyColumn key: never an aisle code, never an ObjectId. */
private const val BOUGHT_KEY = "bought"

/**
 * Integration half: collects the ViewModel and hands its methods on, so [ShoppingScreen] stays a
 * pure function of state.
 */
@Composable
fun ShoppingRoute(vm: ShoppingViewModel) {
    // On arrival, and on a return that finds the first load failed.
    LifecycleResumeEffect(vm) {
        vm.refreshIfUnloaded()
        onPauseOrDispose {}
    }
    ShoppingScreen(
        state = vm.state.collectAsStateWithLifecycle().value,
        onRefresh = vm::refresh,
        onAdd = vm::add,
        onToggle = vm::setChecked,
        onUpdate = vm::update,
        onDelete = vm::delete,
        onRestore = vm::restore,
        onClearChecked = vm::clearChecked,
        onErrorShown = vm::errorShown,
    )
}

/**
 * Layout B (spec §4.4): the large title, what is left to buy in one inset group per aisle, then
 * "Bought · N" with Clear; the "Add items…" field rides the bottom accessory. A row's checkbox ticks it, a tap opens its editor, a swipe deletes it
 * and offers Undo.
 */
@Composable
fun ShoppingScreen(
    // The whole ScreenState: ScreenContent below is the one place that matches on it.
    state: ScreenState<ShoppingContent>,
    onRefresh: () -> Unit,
    onAdd: (String, () -> Unit) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onUpdate: (String, ShoppingItemPatch, () -> Unit) -> Unit,
    onDelete: (ShoppingItemOut, (ShoppingItemOut) -> Unit) -> Unit,
    onRestore: (ShoppingItemOut) -> Unit,
    onClearChecked: () -> Unit,
    onErrorShown: () -> Unit,
) {
    val data = state as? ScreenState.Data

    // The editor's own state, saved across a rotation, as ExpensesScreen's: which item is open, what
    // it opened with (the dirty check) and what has been typed since.
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var seed by rememberSaveable { mutableStateOf<ItemDraft?>(null) }
    var draft by rememberSaveable { mutableStateOf<ItemDraft?>(null) }
    // Whether this editor tried a save; only then is the standing error its own.
    var saveAttempted by rememberSaveable(target) { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }

    fun openEditor(item: ShoppingItemOut) {
        val start = ItemDraft.of(item)
        target = item.id
        seed = start
        draft = start
    }

    // Closing forgets a save's failure, so it does not resurface as a snackbar.
    fun closeEditor() {
        target = null
        seed = null
        draft = null
        if (saveAttempted) onErrorShown()
    }

    // Delete at once, then offer Undo, as ExpensesScreen. Undo restores the row DELETE returned.
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val deletedText = stringResource(R.string.shopping_deleted)
    val undoLabel = stringResource(R.string.shopping_undo)
    fun delete(item: ShoppingItemOut) = onDelete(item) { removed ->
        scope.launch {
            // Replace rather than queue, and Long explicitly: M3 makes an action snackbar Indefinite.
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(deletedText, undoLabel, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) onRestore(removed)
        }
    }

    // No imePadding: the accessory rides the keyboard by the union rule, and both together would
    // float the field a tab bar's height above it (spec §2).
    SuperinScaffold(
        snackbarHostState = snackbar,
        accessory = { ShoppingAddField(onAdd, canSubmit = data != null) },
    ) { padding ->
        // `modifier` reaches only Loading and Error; Data lays out its own list with contentPadding,
        // so the two paddings never stack.
        ScreenContent(
            state,
            onRetry = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
            title = stringResource(R.string.shopping_title),
        ) { content, _ ->
            SuperinRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                topInset = padding.calculateTopPadding(),
                modifier = Modifier.fillMaxSize(),
            ) {
                ShoppingList(content, padding, onToggle, ::openEditor, ::delete, onClear = { confirmClear = true })
            }
        }
    }
    // One host for Undo and errors: the scaffold's, above the accessory.
    SuperinMessageSnackbar(
        data?.error.takeUnless { target != null && saveAttempted },
        snackbar,
        onShown = onErrorShown,
        onRetry = onRefresh.takeIf { data?.reloadFailed == true },
    )

    val id = target
    val open = draft
    if (id != null && open != null) {
        ShoppingItemEditor(
            draft = open,
            onDraft = { draft = it },
            dirty = open != seed,
            // Read off the state: the sheet's scrim hides the snackbar, and a failed save never closes it.
            error = if (saveAttempted) data?.error else null,
            onSave = {
                saveAttempted = true
                onUpdate(id, open.toPatch()) { closeEditor() }
            },
            onDismiss = ::closeEditor,
        )
    }

    if (confirmClear) {
        val count = data?.value?.bought?.size ?: 0
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(pluralStringResource(R.plurals.shopping_clear_title, count, count)) },
            text = { Text(stringResource(R.string.shopping_clear_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClearChecked()
                }) { Text(stringResource(R.string.shopping_clear_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.shopping_cancel)) }
            },
        )
    }
}

/**
 * The "Add items…" accessory: one item per comma or line, into aisle Other; cleared once the add
 * lands, kept on a failure. Not before the first load has landed ([canSubmit]): an add applies its
 * result through the ViewModel's update, a no-op while the list is still Loading.
 */
@Composable
private fun ShoppingAddField(onAdd: (String, () -> Unit) -> Unit, canSubmit: Boolean) {
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    val canAdd = canSubmit && splitItems(text.text).isNotEmpty()
    fun submit() {
        if (canAdd) onAdd(text.text) { text = TextFieldValue("") }
    }
    AccessoryField(
        value = text,
        onValueChange = { text = it },
        placeholder = stringResource(R.string.shopping_add_hint),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        // The "+" circle is the add control, as Todo's (the approved mock, option A); there is no send.
        leading = {
            FloatingCircleButton(
                SdkR.drawable.superin_ic_add,
                contentDescription = stringResource(R.string.shopping_add),
                onClick = ::submit,
                enabled = canAdd,
            )
        },
    )
}

/**
 * Everything the loaded list shows, as one LazyColumn under the floating chrome: the large title,
 * then the empty state, or each aisle's header over its rows as one inset group, then "Bought · N"
 * with Clear over the bought rows. One list, so the title scrolls away with the rows (spec §2) and
 * every row moves with [rowMotion] -- a ticked item fades out of its aisle and into Bought.
 */
@Composable
private fun ShoppingList(
    content: ShoppingContent,
    padding: PaddingValues,
    onToggle: (String, Boolean) -> Unit,
    onOpen: (ShoppingItemOut) -> Unit,
    onDelete: (ShoppingItemOut) -> Unit,
    onClear: () -> Unit,
) {
    val bought = content.bought
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        item(key = "title") { LargeTitle(stringResource(R.string.shopping_title)) }
        if (content.items.isEmpty()) {
            item(key = "empty") {
                // An item, not a sibling of the list: the pull reaches it through the list's nested
                // scroll, and the empty state and the first item fade into each other. Centred in the
                // viewport -- IllustratedState itself is Top-arranged.
                Column(rowMotion().fillParentMaxHeight(), verticalArrangement = Arrangement.Center) {
                    IllustratedState(
                        MascotPose.Rest,
                        title = stringResource(R.string.shopping_empty_title),
                        body = stringResource(R.string.shopping_empty_body),
                    )
                }
            }
        }
        content.toBuy.forEach { (aisle, rows) ->
            // An aisle's code is never an ObjectId, so it cannot collide with a row's key.
            item(key = aisle.wire) { ListHeader(stringResource(aisle.label), rowMotion(), aisle.icon) }
            itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                ItemRow(row, index, rows.size, {
                    onToggle(row.id, it)
                }, { onOpen(row) }, { onDelete(row) }, rowMotion())
            }
        }
        if (bought.isNotEmpty()) {
            item(key = BOUGHT_KEY) {
                val clearDescription = stringResource(R.string.shopping_cd_clear)
                ListHeader(stringResource(R.string.shopping_bought, bought.size), rowMotion()) {
                    TextButton(
                        onClick = onClear,
                        modifier = Modifier.semantics {
                            contentDescription = clearDescription
                        },
                    ) {
                        Text(stringResource(R.string.shopping_clear))
                    }
                }
            }
            itemsIndexed(bought, key = { _, row -> row.id }) { index, row ->
                ItemRow(row, index, bought.size, {
                    onToggle(row.id, it)
                }, { onOpen(row) }, { onDelete(row) }, rowMotion())
            }
        }
    }
}

/**
 * An aisle's or Bought's header over its inset group: glyph and uppercase label at SectionHeader's
 * metrics, as the mock's "DAIRY & EGGS". Not SectionHeader itself, which has no glyph and no action slot.
 */
@Composable
private fun ListHeader(
    text: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val locale = LocalConfiguration.current.locales[0]
    Row(
        modifier.fillMaxWidth().padding(
            start = Spacing.screenMargin + Spacing.base,
            end = Spacing.screenMargin,
            top = Spacing.lg,
            bottom = Spacing.sm,
        ),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let {
            Icon(
                painterResource(it),
                contentDescription = null,
                modifier = Modifier.size(HeaderIconSize),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text.uppercase(locale),
            // Shown in capitals, spoken as written: a screen reader can spell an all-caps word out.
            modifier = Modifier.weight(1f).clearAndSetSemantics {
                heading()
                this.text = AnnotatedString(text)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        action?.invoke()
    }
}

/** One item: a row of its group, its checkbox, name and quantity; a swipe left deletes it. */
@Composable
private fun ItemRow(
    item: ShoppingItemOut,
    index: Int,
    count: Int,
    onToggle: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val threshold = SwipeToDismissBoxDefaults.positionalThreshold
    // Plain remember, not rememberSwipeToDismissBoxState (saveable): a row whose DELETE failed comes
    // back with the reload and must come back in place, not swiped away.
    val swipe = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold) }
    val scope = rememberCoroutineScope()
    val deleteLabel = stringResource(R.string.shopping_delete)
    // SwipeToDismissBox re-runs its effect when the onDismiss instance changes, so keep one instance.
    val currentOnDelete by rememberUpdatedState(onDelete)
    val onDismiss: (SwipeToDismissBoxValue) -> Unit = remember(swipe, scope) {
        {
            currentOnDelete()
            // Back in place should the row stay: the ViewModel drops a delete while a write on it is in flight.
            scope.launch { swipe.reset() }
        }
    }
    // The group clips the swipe's red to its corners; the separator stays put while the row slides.
    Column(modifier.insetGroupItem(index, count)) {
        if (index > 0) InsetSeparator(startIndent = TextIndent)
        SwipeToDismissBox(
            state = swipe,
            backgroundContent = { DeleteBackground() },
            enableDismissFromStartToEnd = false,
            onDismiss = onDismiss,
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    // Opaque, so the delete red shows only where the row has slid away from it.
                    .background(SuperinTheme.colors.card)
                    .clickable(role = Role.Button, onClick = onOpen)
                    // TalkBack has no swipe: Delete is also a custom action on the row.
                    .semantics {
                        customActions = listOf(
                            CustomAccessibilityAction(deleteLabel) {
                                onDelete()
                                true
                            },
                        )
                    }
                    .padding(end = Spacing.sm),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Its own target, labelled by the name: the row's tap opens the editor.
                Checkbox(
                    checked = item.checked,
                    onCheckedChange = onToggle,
                    modifier = Modifier.semantics { contentDescription = item.name },
                )
                Text(
                    item.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    color = animatedColor(
                        if (item.checked) SuperinTheme.colors.label2 else SuperinTheme.colors.label,
                        "itemName",
                    ),
                    textDecoration = if (item.checked) TextDecoration.LineThrough else null,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                item.quantity?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = SuperinTheme.colors.label2,
                    )
                }
            }
        }
    }
}

@Composable
private fun DeleteBackground() {
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = Spacing.base),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Icon(
            painterResource(SdkR.drawable.superin_ic_delete),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

private fun previewItem(
    id: String,
    name: String,
    aisle: ShoppingItemOut.Aisle,
    quantity: String? = null,
    checked: Boolean = false,
) = ShoppingItemOut(
    id = id,
    name = name,
    quantity = quantity,
    aisle = aisle,
    checked = checked,
    createdAt = "2026-10-06T09:00:00Z",
)

private val PREVIEW_ITEMS = listOf(
    previewItem("1", "Bananas", ShoppingItemOut.Aisle.produce),
    previewItem("2", "Eggs", ShoppingItemOut.Aisle.dairy_eggs, quantity = "2 dozen"),
    previewItem("3", "Milk", ShoppingItemOut.Aisle.dairy_eggs),
    previewItem("4", "Sourdough", ShoppingItemOut.Aisle.bakery),
    previewItem("5", "Coffee", ShoppingItemOut.Aisle.pantry, checked = true),
    previewItem("6", "Rice", ShoppingItemOut.Aisle.pantry, quantity = "1 kg", checked = true),
)

@Preview(name = "Shopping, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun ShoppingScreenPreviewLight() = ShoppingScreenPreview(darkTheme = false)

@Preview(name = "Shopping, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun ShoppingScreenPreviewDark() = ShoppingScreenPreview(darkTheme = true)

@Preview(name = "Shopping, empty", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun ShoppingScreenPreviewEmpty() = ShoppingScreenPreview(darkTheme = false, items = emptyList())

@Preview(name = "Shopping, empty, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun ShoppingScreenPreviewEmptyDark() = ShoppingScreenPreview(darkTheme = true, items = emptyList())

@Composable
private fun ShoppingScreenPreview(darkTheme: Boolean, items: List<ShoppingItemOut> = PREVIEW_ITEMS) {
    SuperinTheme(darkTheme = darkTheme) {
        ShoppingScreen(
            state = ScreenState.Data(ShoppingContent(items)),
            onRefresh = {},
            onAdd = { _, _ -> },
            onToggle = { _, _ -> },
            onUpdate = { _, _, _ -> },
            onDelete = { _, _ -> },
            onRestore = {},
            onClearChecked = {},
            onErrorShown = {},
        )
    }
}
