package com.superin.apps.expenses

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.apps.expenses.generated.CategoryIn
import com.superin.apps.expenses.generated.CategoryOut
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.SuperinEditorSheet
import com.superin.platform.sdk.ui.SuperinInlineError
import com.superin.platform.sdk.ui.insetFieldColors
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.theme.AnimatedRow
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedEnabled
import com.superin.platform.sdk.ui.theme.rowMotion
import com.superin.platform.sdk.ui.theme.semanticsOnlyWhen
import com.superin.platform.sdk.R as SdkR

/** The add/edit page's target while adding: a stored key is never empty (`^[a-z0-9_]{1,32}$`). */
internal const val NEW_CATEGORY = ""

/** The emoji field's width: one glyph and the field's own padding, as the mockup's 40 dp tile plus air. */
internal val EmojiFieldWidth = 64.dp

/** A list row's glyph tile: the month list's 40 dp category tile, so the two read as one thing. */
private val GlyphTileSize = 40.dp

/** A sheet header's inset: the screen margin the inset groups below give themselves. */
private val SheetEdge = Modifier.padding(horizontal = Spacing.screenMargin)

/**
 * The categories sheet (spec §1.5, mockup editors.html ② ③): one sheet, two pages, cross-faded —
 * the list, and one category's edit page. Sheets never stack (the web sheet cannot nest), so
 * editing happens on the second page, not a second sheet. Delete asks first and then closes the
 * whole sheet: its Undo is the screen's snackbar, which a sheet's scrim would hide.
 *
 * Back, and the edit page's back arrow, return to the list without asking, even with unsaved
 * edits: nothing has been written, and the page is one tap away. Only leaving the whole sheet
 * (scrim, swipe) asks "Discard changes?".
 *
 * @param error a failed save, shown on the edit page; [ExpensesScreen] passes it only once Save was tried.
 * @param onPageChange called whenever the page changes, so the screen can drop the last page's error.
 * @param budgetActive whether any currency has a budget on: then Delete also says the category's
 *   limit moves to Other (spec §2.3).
 */
@Composable
internal fun CategoriesSheet(
    categories: List<CategoryOut>,
    canAdd: Boolean,
    error: UserMessage?,
    onCreate: (CategoryIn, () -> Unit) -> Unit,
    onUpdate: (String, CategoryIn, () -> Unit) -> Unit,
    onDelete: (CategoryOut) -> Unit,
    onDismiss: () -> Unit,
    onPageChange: () -> Unit,
    budgetActive: Boolean,
) {
    // null: the list; NEW_CATEGORY: the add page; else the key being edited. Saved across rotation.
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    // A failed write's error belongs to the page that tried it, so every page change drops it.
    val currentOnPageChange by rememberUpdatedState(onPageChange)
    fun go(to: String?) {
        if (to == page) return
        page = to
        currentOnPageChange()
    }
    val editing = categories.firstOrNull { it.key == page }
    // A stored category that left the list (deleted elsewhere, then reloaded) has no page to edit.
    val vanished = page != null && page != NEW_CATEGORY && editing == null
    LaunchedEffect(vanished) { if (vanished) go(null) }
    var name by rememberSaveable(page) { mutableStateOf(editing?.name.orEmpty()) }
    var emoji by rememberSaveable(page) { mutableStateOf(editing?.emoji.orEmpty()) }
    val dirty = page != null && (name != editing?.name.orEmpty() || emoji != editing?.emoji.orEmpty())
    var confirming by rememberSaveable { mutableStateOf(false) }

    SuperinEditorSheet(dirty = dirty, onDismiss = onDismiss) {
        // Back on the edit page goes back to the list, as its arrow does; on the list it closes the sheet.
        BackHandler(enabled = page != null) { go(null) }
        AnimatedContent(
            page,
            transitionSpec = { fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) },
            label = "categoriesPage",
        ) { shown ->
            // The outgoing page only fades on screen; one page is read aloud.
            val pageModifier = Modifier.semanticsOnlyWhen(shown == page)
            if (shown == null) {
                CategoryList(categories, canAdd, onOpen = ::go, modifier = pageModifier)
            } else {
                CategoryEditPage(
                    key = shown,
                    category = categories.firstOrNull { it.key == shown },
                    name = name,
                    onName = { name = it },
                    emoji = emoji,
                    onEmoji = { emoji = it },
                    error = error,
                    onBack = { go(null) },
                    onSave = {
                        val input = CategoryIn(name = name.trim().ifEmpty { null }, emoji = emoji.ifEmpty { null })
                        val isNew = shown == NEW_CATEGORY
                        if (isNew) onCreate(input) { go(null) } else onUpdate(shown, input) { go(null) }
                    },
                    onRestoreName = { name = "" },
                    onDelete = { confirming = true },
                    modifier = pageModifier,
                )
            }
        }
    }
    if (confirming && editing != null) {
        val otherName = lookOf(OTHER_KEY, categories).label
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = {
                Text(stringResource(R.string.expenses_category_delete_title, lookOf(editing.key, categories).label))
            },
            text = {
                val body = if (budgetActive) {
                    R.string.expenses_category_delete_body_budget
                } else {
                    R.string.expenses_category_delete_body
                }
                Text(stringResource(body, otherName))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onDelete(editing)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.expenses_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.expenses_cancel)) }
            },
        )
    }
}

/** One emoji: the first grapheme of [text] (BreakIterator, no dependency), so a skin tone or a flag stays whole. */
internal fun firstGrapheme(text: String): String {
    if (text.isEmpty()) return text
    val it = java.text.BreakIterator.getCharacterInstance().apply { setText(text) }
    return text.substring(0, it.next())
}

/**
 * What the emoji field keeps when the keyboard turns [old] into [typed]: the emoji just typed,
 * before or after the old one, so picking a second emoji replaces the first instead of being cut.
 */
internal fun nextEmoji(old: String, typed: String): String = firstGrapheme(typed.removePrefix(old).ifEmpty { typed })

/** "＋ Add": the plus is a symbol, the same in every language; the word is the resource. */
@Composable
internal fun addCategoryLabel(): String = "＋ " + stringResource(R.string.expenses_category_add)

/**
 * The emoji field. Android cannot force the emoji keyboard, so any text is accepted and
 * [nextEmoji] keeps one grapheme of it; the placeholder is the glyph the category falls back to.
 */
@Composable
internal fun EmojiField(emoji: String, onEmoji: (String) -> Unit, fallbackGlyph: Int, modifier: Modifier = Modifier) =
    EmojiField(
        emoji,
        onEmoji,
        placeholder = {
            Icon(
                painterResource(fallbackGlyph),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        modifier = modifier,
    )

/** The same field with any [placeholder]: an account's is its type's emoji glyph (plan 1 deviation 7). */
@Composable
internal fun EmojiField(
    emoji: String,
    onEmoji: (String) -> Unit,
    placeholder: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.expenses_category_field_emoji)
    TextField(
        value = emoji,
        onValueChange = { onEmoji(nextEmoji(emoji, it)) },
        placeholder = placeholder,
        singleLine = true,
        textStyle = MaterialTheme.typography.titleLarge,
        colors = insetFieldColors(),
        modifier = modifier.width(EmojiFieldWidth).semantics { contentDescription = description },
    )
}

@Composable
private fun CategoryList(
    categories: List<CategoryOut>,
    canAdd: Boolean,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = Spacing.xl)) {
        item(key = "header") {
            Row(
                SheetEdge.fillMaxWidth().padding(bottom = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.expenses_categories_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                // Comes and goes with the rollout switch, so it eases rather than pops.
                AnimatedVisibility(canAdd) {
                    TextButton(onClick = { onOpen(NEW_CATEGORY) }) { Text(addCategoryLabel()) }
                }
            }
        }
        itemsIndexed(categories, key = { _, it -> it.key }) { i, category ->
            CategoryRow(
                category = category,
                categories = categories,
                onClick = { onOpen(category.key) },
                separator = i > 0,
                modifier = rowMotion().insetGroupItem(i, categories.size),
            )
        }
    }
}

/** A SettingsRow-shaped line with a leading glyph: the label, a hint for custom ones and for Other, a chevron. */
@Composable
private fun CategoryRow(
    category: CategoryOut,
    categories: List<CategoryOut>,
    onClick: () -> Unit,
    separator: Boolean,
    modifier: Modifier = Modifier,
) {
    val look = lookOf(category.key, categories)
    val hint = when {
        category.key == OTHER_KEY -> stringResource(R.string.expenses_category_locked_hint)
        !category.isDefault -> stringResource(R.string.expenses_category_custom)
        else -> null
    }
    Column(modifier) {
        if (separator) InsetSeparator(startIndent = Spacing.base + GlyphTileSize + Spacing.md)
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = Spacing.base, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Box(
                Modifier
                    .size(GlyphTileSize)
                    .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                CategoryGlyph(look, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    look.label,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (hint != null) {
                    Text(
                        hint,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Icon(
                painterResource(SdkR.drawable.superin_ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * One category's page, or a new one's ([key] == [NEW_CATEGORY], [category] null). A default may
 * have a blank name, which means its default label: the name field says that label under it,
 * and "Restore default name" blanks it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryEditPage(
    key: String,
    category: CategoryOut?,
    name: String,
    onName: (String) -> Unit,
    emoji: String,
    onEmoji: (String) -> Unit,
    error: UserMessage?,
    onBack: () -> Unit,
    onSave: () -> Unit,
    onRestoreName: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isNew = key == NEW_CATEGORY
    val titleRes = if (isNew) R.string.expenses_category_new else R.string.expenses_category_edit
    val isDefault = category?.isDefault == true
    val canSave = isDefault || name.isNotBlank()
    val default = DefaultCategory.of(key)
    // Other is where a deleted category's expenses go, so it stays.
    val canDelete = !isNew && category != null && key != OTHER_KEY
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            // Kept: the sheet is its own window, outside the accessory's union rule (spec §2).
            .imePadding()
            .padding(bottom = Spacing.xl),
    ) {
        Row(Modifier.fillMaxWidth().padding(end = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(
                    painterResource(SdkR.drawable.superin_ic_chevron_left),
                    contentDescription = stringResource(SdkR.string.superin_cd_back),
                )
            }
            Text(
                stringResource(titleRes),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            TextButton(
                onClick = onSave,
                enabled = canSave,
                colors = ButtonDefaults.textButtonColors().animatedEnabled(canSave),
            ) { Text(stringResource(R.string.expenses_save)) }
        }

        InsetGroup(Modifier.padding(top = Spacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                EmojiField(emoji, onEmoji, (default ?: DefaultCategory.Other).icon)
                TextField(
                    value = name,
                    onValueChange = onName,
                    label = { Text(stringResource(R.string.expenses_category_field_name)) },
                    // A default's blank name is its default label. Said under the field, not as a
                    // placeholder: M3 shows one only while focused, so a restored blank name read "Name".
                    supportingText = default?.let {
                        { Text(stringResource(R.string.expenses_category_default_name, stringResource(it.label))) }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    colors = insetFieldColors(),
                    modifier = Modifier.weight(1f),
                )
            }
        }

        AnimatedRow(Unit.takeIf { isDefault && name.isNotEmpty() }, topGap = Spacing.sm) {
            TextButton(onClick = onRestoreName, modifier = SheetEdge) {
                Text(stringResource(R.string.expenses_category_restore_name))
            }
        }
        AnimatedRow(error, topGap = Spacing.md) { SuperinInlineError(it, SheetEdge) }

        if (canDelete) {
            TextButton(
                onClick = onDelete,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = SheetEdge.padding(top = Spacing.lg),
            ) { Text(stringResource(R.string.expenses_category_delete)) }
        }
    }
}

private val PREVIEW_CATEGORIES = listOf(
    CategoryOut("food", "Eating out", "🍜", true),
    CategoryOut("transport", null, null, true),
    CategoryOut("bills", null, null, true),
    CategoryOut("c1a2b3c4", "Coffee", "☕", false),
    CategoryOut("other", null, null, true),
)

@Preview(name = "Categories list, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun CategoryListPreviewLight() = CategoryListPreview(darkTheme = false)

@Preview(name = "Categories list, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun CategoryListPreviewDark() = CategoryListPreview(darkTheme = true)

@Composable
private fun CategoryListPreview(darkTheme: Boolean) {
    SuperinTheme(darkTheme = darkTheme) {
        Surface(color = SuperinTheme.colors.groupedBackground) {
            CategoryList(PREVIEW_CATEGORIES, canAdd = true, onOpen = {})
        }
    }
}

@Preview(name = "Category edit, light", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun CategoryEditPreviewLight() = CategoryEditPreview(darkTheme = false)

@Preview(name = "Category edit, dark", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun CategoryEditPreviewDark() = CategoryEditPreview(darkTheme = true)

/** A renamed default: its own name over the default's label, Restore and Delete below, a failed save. */
@Composable
private fun CategoryEditPreview(darkTheme: Boolean) {
    SuperinTheme(darkTheme = darkTheme) {
        Surface(color = SuperinTheme.colors.groupedBackground) {
            CategoryEditPage(
                key = "food",
                category = PREVIEW_CATEGORIES[0],
                name = "Eating out",
                onName = {},
                emoji = "🍜",
                onEmoji = {},
                error = UserMessage(R.string.expenses_category_limit),
                onBack = {},
                onSave = {},
                onRestoreName = {},
                onDelete = {},
            )
        }
    }
}
