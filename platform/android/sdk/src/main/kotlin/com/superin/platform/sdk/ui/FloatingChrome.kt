package com.superin.platform.sdk.ui

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetState
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.superin.platform.sdk.R
import com.superin.platform.sdk.ui.theme.LargeCorner
import com.superin.platform.sdk.ui.theme.LocalSuperinColors
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import com.superin.platform.sdk.ui.theme.animatedColor
import kotlin.math.max
import kotlin.math.roundToInt

/** A floating circle's visible size. */
val FloatingCircleSize = 44.dp
private val LightShadow = 1.dp

/** A floating control's touch box: M3's minimum interactive size, the circles' and every pill row's. */
val FloatingTouchHeight = 48.dp
private val TrackHeight = 34.dp

/** The track's gap above and below in the 48 dp row; a wrapped label grows the track, not this. */
private val TrackInset = (FloatingTouchHeight - TrackHeight) / 2
private val SegmentInset = 2.dp
private const val FADE_STRENGTH = 0.985f

/** M3's disabled content alpha. */
private const val DISABLED_ALPHA = 0.38f

/** Where a swapped-in trailing control grows from, and a swapped-out one shrinks to. */
private const val SWAP_SCALE = 0.8f

/** The top fade holds solid behind tall chrome (Chat's avatar + pill) and dissolves over this last stretch. */
private val FadeRamp = 32.dp

/**
 * The floating chrome's surface (spec §1/§2): near-opaque frosted fill, a 1 px hairline, and in
 * light only a barely-there shadow. No blur: the same on every API level.
 */
@Composable
fun Modifier.frosted(shape: Shape): Modifier {
    val c = SuperinTheme.colors
    val light = c.groupedBackground.luminance() > 0.5f
    return this
        .then(if (light) Modifier.shadow(LightShadow, shape) else Modifier)
        .background(c.frosted, shape)
        .border(Dp.Hairline, c.hairline, shape)
}

/** A 44 dp frosted circle in a 48 dp touch target, holding anything (an icon, the avatar). */
@Composable
fun FloatingCircle(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .semantics { this.contentDescription = contentDescription }
            // Unbounded and circle-sized: the touch target is 48 dp, but the ripple follows the 44 dp circle.
            .clickable(
                interactionSource = null,
                indication = ripple(bounded = false, radius = FloatingCircleSize / 2),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .minimumInteractiveComponentSize(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(FloatingCircleSize).frosted(CircleShape).clip(CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

/** [FloatingCircle] with a 24 dp icon; the icon eases to 38% when disabled, as M3 icon buttons dim. */
@Composable
fun FloatingCircleButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    FloatingCircle(onClick, contentDescription, modifier, enabled) {
        val tint = SuperinTheme.colors.label
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = animatedColor(if (enabled) tint else tint.copy(alpha = DISABLED_ALPHA)),
        )
    }
}

/** The 34 sp large title: the first item of a screen's list, scrolling away with it. */
@Composable
fun LargeTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.fillMaxWidth().padding(
            horizontal = Spacing.lg,
        ).padding(top = Spacing.xs, bottom = Spacing.sm).semantics {
            heading()
        },
        style = MaterialTheme.typography.displaySmall,
        color = SuperinTheme.colors.label,
    )
}

/**
 * iOS's segmented control: a gray capsule track, the selected segment a raised thumb that slides
 * between segments. Each segment is a Tab in one selectable group, or a RadioButton when [role] says
 * the control is a form choice (Reminders' repeat, Journal's mood), 48 dp tall for touch; the 34 dp
 * visual is drawn inside. A label never ellipsizes: the labels shrink together toward labelSmall,
 * one size for the whole control, until every one fits on one line; past that they wrap to two, and
 * the track and thumb grow with them.
 */
@Composable
fun CapsuleSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    role: Role = Role.Tab,
) {
    val c = SuperinTheme.colors
    val labelStyle = MaterialTheme.typography.labelLarge
    val minSize = MaterialTheme.typography.labelSmall.fontSize
    val measurer = rememberTextMeasurer()
    // One instance for every segment, so each finds the same size (carry 6).
    val autoSize = remember(options, minSize, labelStyle, measurer) {
        ShrinkThenWrap(minSize, labelStyle.fontSize, options.map(::AnnotatedString), labelStyle, measurer)
    }
    // The 34 dp track is drawn behind, centred in the 48 dp row, so each segment's own
    // selectable box can span the full touch height. One thumb under the row, not one per
    // segment, so it can slide.
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = FloatingTouchHeight)
            .drawBehind {
                val inset = TrackInset.toPx()
                val h = max(TrackHeight.toPx(), size.height - 2 * inset)
                drawRoundRect(
                    c.grayFill,
                    topLeft = Offset(0f, inset),
                    size = Size(size.width, h),
                    cornerRadius = CornerRadius(
                        h / 2,
                    ),
                )
            }
            .padding(horizontal = SegmentInset)
            .selectableGroup(),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (selectedIndex in options.indices) {
            // The row's height less the track's gap and the thumb's own inset: 30 dp at rest, taller
            // with a wrapped label. matchParentSize, so the thumb follows the row and never sizes it.
            Box(
                Modifier
                    .matchParentSize()
                    .padding(vertical = TrackInset + SegmentInset)
                    .wrapContentWidth(Alignment.Start)
                    .fillMaxWidth(1f / options.size)
                    .thumbAt(selectedIndex)
                    .background(c.segmentThumb, PillShape)
                    .border(Dp.Hairline, c.hairline, PillShape),
            )
        }
        EqualSegments(options.size) {
            options.forEachIndexed { index, label ->
                Box(
                    Modifier
                        .heightIn(min = FloatingTouchHeight)
                        .selectable(selected = index == selectedIndex, role = role, onClick = { onSelect(index) })
                        // Inside the touch box: a wrapped label stays within the thumb.
                        .padding(vertical = TrackInset + SegmentInset),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = labelStyle,
                        color = c.label,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        autoSize = autoSize,
                    )
                }
            }
        }
    }
}

/**
 * The segments side by side, each exactly as wide as the thumb (a weighted Row hands its leftover
 * pixels to some segments), so every label sizes itself against one width.
 */
@Composable
private fun EqualSegments(count: Int, content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxWidth()) { measurables, constraints ->
        // The thumb's own rounding (fillMaxWidth(1 / count)), so each segment sits under it.
        val width = (constraints.maxWidth * (1f / count)).roundToInt()
        val segments = measurables.map { it.measure(constraints.copy(minWidth = width, maxWidth = width)) }
        val height = segments.maxOf { it.height }
        layout(constraints.maxWidth, height) {
            segments.forEachIndexed { index, segment ->
                segment.placeRelative(
                    index * width,
                    (height - segment.height) / 2,
                )
            }
        }
    }
}

/**
 * Carry 6's order, one size for a whole control: the largest size from [max] down to [min] at which
 * every one of [labels] fits on one line, else [min] wrapped to the Text's maxLines. One size, so no
 * label renders smaller than its neighbours and the segments keep one height. StepBased with two
 * lines would wrap first, at full size, so a label that only needed a smaller size would grow the
 * control at rest.
 *
 * The labels are measured with [measurer] in [style]: the scope's own performLayout lays out only
 * its node's text, whatever text it is given. Every segment is as wide as the next ([EqualSegments])
 * and shares this instance, so the first to measure finds the size and the rest reuse it.
 */
private data class ShrinkThenWrap(
    val min: TextUnit,
    val max: TextUnit,
    val labels: List<AnnotatedString>,
    val style: TextStyle,
    val measurer: TextMeasurer,
) : TextAutoSize {
    // The last width's answer. Declared in the body, so it stays out of equals: a cache, not identity.
    private var memo: Pair<Int, TextUnit>? = null

    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        val width = constraints.maxWidth
        memo?.let { (memoWidth, size) -> if (memoWidth == width) return size }
        var size = max
        while (size > min && !labels.all { fits(it, size, width) }) size = (size.value - SHRINK_STEP_SP).sp
        // ponytail: past two lines at [min] the Text clips; grow maxLines if a real label ever needs it.
        val fitted = if (size > min) size else min
        memo = width to fitted
        return fitted
    }

    // Its own width, not just one line: the platform's line breaker keeps a label a fraction of a
    // pixel wider than its segment on one line, so one line alone does not mean it fits.
    private fun fits(label: AnnotatedString, size: TextUnit, width: Int): Boolean {
        val layout = measurer.measure(label, style.copy(fontSize = size), constraints = Constraints(maxWidth = width))
        return layout.lineCount == 1 && layout.multiParagraph.intrinsics.maxIntrinsicWidth <= width
    }
}

private const val SHRINK_STEP_SP = 0.5f

/**
 * A thumb one segment wide -- its own width is the segment's -- placed under equal segment
 * [index], sliding there with [Motion.medium] when it changes: the segmented control's thumb and
 * the tab bar's lit pill. Equal segments only; weighted ones would need measured positions.
 */
@Composable
fun Modifier.thumbAt(index: Int): Modifier {
    val position by animateFloatAsState(index.toFloat(), Motion.medium(), label = "thumb")
    // Read in placement, so a frame of the slide re-places the thumb and recomposes nothing.
    // placeRelative mirrors it in RTL, where segment 0 is the rightmost.
    return layout { measurable, constraints ->
        val thumb = measurable.measure(constraints)
        layout(thumb.width, thumb.height) { thumb.placeRelative((position * thumb.width).roundToInt(), 0) }
    }
}

/**
 * One row of an inset group inside a LazyColumn (spec §2): card fill, 24 dp corners on the
 * group's first and last row, inset 16 dp from the screen edge. Put an [InsetSeparator] at the
 * top of the row's own content for every row but the first, so it sits on the card.
 *
 * The corners ease with [Motion.medium] when the row's place in its group changes -- a row
 * inserted under it, the row below deleted, the row moving into another group -- so a corner
 * rounds or squares off as the rows settle instead of in one frame.
 */
@Composable
fun Modifier.insetGroupItem(index: Int, count: Int): Modifier {
    val top by animateDpAsState(
        if (index == 0) LargeCorner else 0.dp,
        Motion.medium(Dp.VisibilityThreshold),
        label = "groupTop",
    )
    val bottom by animateDpAsState(
        if (index == count - 1) LargeCorner else 0.dp,
        Motion.medium(Dp.VisibilityThreshold),
        label = "groupBottom",
    )
    val shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
    return this.padding(horizontal = Spacing.screenMargin).background(SuperinTheme.colors.card, shape).clip(shape)
}

/** The hairline between two rows of a group, inset from the leading edge (iOS's inset separator). */
@Composable
fun InsetSeparator(startIndent: Dp = Spacing.base) {
    HorizontalDivider(
        Modifier.padding(start = startIndent),
        thickness = Dp.Hairline,
        color = SuperinTheme.colors.hairline,
    )
}

/**
 * A non-lazy inset group: a card around its children (Profile, sheets). A [ColumnScope] slot
 * cannot interleave its children, so the caller puts an [InsetSeparator] between rows.
 */
@Composable
fun InsetGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.screenMargin)
            .background(SuperinTheme.colors.card, MaterialTheme.shapes.large)
            .clip(MaterialTheme.shapes.large),
        content = content,
    )
}

/**
 * Colours for an M3 TextField inside an [InsetGroup] (spec §4 editor sheets: fields in inset groups
 * with no outline): no container of its own, since the group is the card, and no indicator line.
 * The floating label stays, so the field keeps its name once it holds text (WCAG 3.3.2).
 */
@Composable
fun insetFieldColors(): TextFieldColors = TextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    disabledContainerColor = Color.Transparent,
    errorContainerColor = Color.Transparent,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
    // Not transparent: in error the line comes back in the error colour, so the state has a shape as
    // well as a colour (WCAG 1.4.1). A field in error should still say why in supportingText.
    errorIndicatorColor = MaterialTheme.colorScheme.error,
)

/**
 * What the floating chrome covers, provided by the shell (spec §2). Top: the status bar plus the
 * gap the shell's floating controls need -- 8 dp on a tab root, where the one circle shares the
 * large title's row (F4 adds plugin routes' row). Bottom: the navigation bar plus the tab bar's
 * clearance. A WindowInsets, not PaddingValues, so the accessory can take `ime.union(...)` -- the
 * larger of keyboard and tab bar, never their sum. Zero by default: previews and tests have no shell.
 */
val LocalChromeInsets = staticCompositionLocalOf { WindowInsets(0, 0, 0, 0) }

/**
 * A screen on the grouped background under floating chrome (spec §2). The [accessory] is the
 * inner Scaffold's bottomBar, so content padding includes it and the snackbar lands above it;
 * it rides above the keyboard by the union rule. Edge fades sit under the top and bottom chrome
 * so scrolled content dissolves instead of cutting.
 *
 * A migrated screen drops its own root `imePadding()`: the accessory already handles the IME,
 * and both would float it a tab bar's height above the keyboard.
 */
@Composable
fun SuperinScaffold(
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState? = null,
    accessory: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val c = SuperinTheme.colors
    val chrome = LocalChromeInsets.current
    Scaffold(
        modifier,
        containerColor = c.groupedBackground,
        contentWindowInsets = chrome,
        bottomBar = {
            if (accessory != null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.ime.union(chrome.only(WindowInsetsSides.Bottom)))
                        .padding(horizontal = Spacing.screenMargin, vertical = Spacing.sm),
                ) { accessory() }
            }
        },
        snackbarHost = {
            if (snackbarHostState != null) {
                SnackbarHost(snackbarHostState) { data -> Snackbar(data, shape = PillShape) }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            content(padding)
            val fade = c.groupedBackground
            val top = padding.calculateTopPadding()
            // Solid down to the last FadeRamp, then to clear: a 32 dp band (Store) is one plain ramp.
            val hold = if (top > FadeRamp) 1f - FadeRamp / top else 0f
            Box(
                Modifier.fillMaxWidth().height(top)
                    .background(
                        Brush.verticalGradient(
                            0f to fade.copy(alpha = FADE_STRENGTH),
                            hold to fade.copy(alpha = FADE_STRENGTH),
                            1f to fade.copy(alpha = 0f),
                        ),
                    ),
            )
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(padding.calculateBottomPadding())
                    .background(
                        Brush.verticalGradient(listOf(fade.copy(alpha = 0f), fade.copy(alpha = FADE_STRENGTH))),
                    ),
            )
        }
    }
}

/**
 * Pull-to-refresh for a screen under the floating chrome (spec §2): the indicator drops from under
 * the top chrome -- [topInset], the scaffold's top padding -- not from under the status bar, where
 * the floating circles would cover it. Pass the scaffold's `padding.calculateTopPadding()` as [topInset].
 *
 * The content must be scrollable: a [PullToRefreshBox] only sees nested-scroll events, so a static
 * empty state swallows the pull. Give it a `verticalScroll` column instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuperinRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    topInset: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        state = state,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = state,
                isRefreshing = isRefreshing,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset),
            )
        },
        content = content,
    )
}

@Preview(name = "Refresh box, light", widthDp = 360, heightDp = 240, showBackground = true)
@Composable
private fun RefreshBoxLight() = RefreshBoxPreview(darkTheme = false)

@Preview(name = "Refresh box, dark", widthDp = 360, heightDp = 240, showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun RefreshBoxDark() = RefreshBoxPreview(darkTheme = true)

@Composable
private fun RefreshBoxPreview(darkTheme: Boolean) {
    SuperinTheme(darkTheme = darkTheme) {
        SuperinRefreshBox(isRefreshing = true, onRefresh = {}, topInset = Spacing.xxl) {
            LazyColumn(Modifier.fillMaxSize().background(SuperinTheme.colors.groupedBackground)) {
                item { LargeTitle("Todo") } // noqa: i18n
            }
        }
    }
}

/**
 * The bottom accessory as one action: "⊕ Add expense" in a frosted capsule, tint text, 48 dp
 * tall. Disabled, the icon and text ease to 38%.
 */
@Composable
fun AccessoryButton(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val tint = SuperinTheme.colors.tint.let { animatedColor(if (enabled) it else it.copy(alpha = DISABLED_ALPHA)) }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = FloatingTouchHeight)
            .frosted(PillShape)
            .clip(PillShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.base + Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = tint)
        Text(label, style = MaterialTheme.typography.titleMedium, color = tint)
    }
}

/**
 * The bottom accessory as a field (spec §2): an optional [leading] circle outside the capsule
 * (Chat's "+"), the capsule field growing to six lines, and a [trailing] slot riding its last
 * line (send). While the field is blank an [emptyTrailing] (the mic), when given, takes that
 * slot instead; the two swap with a fade and a scale. The caller owns the text, focus and key
 * handling through [fieldModifier].
 *
 * A [BasicTextField], not M3's TextField: that one is at least 56 dp, so a 48 dp circle beside it
 * could never share its midline. Here one line is exactly the 48 dp touch height, and the leading
 * and trailing 48 dp boxes centre on it; a grown field keeps them on its last line.
 */
@Composable
fun AccessoryField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    emptyTrailing: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val c = SuperinTheme.colors
    val style = MaterialTheme.typography.bodyLarge
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        leading?.invoke()
        Row(
            Modifier.weight(1f).heightIn(min = FloatingTouchHeight).frosted(MaterialTheme.shapes.large),
            verticalAlignment = Alignment.Bottom,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                // The placeholder is a sibling Text, not the field's own label: name the field for
                // TalkBack, as CapsuleSearchField does.
                modifier = fieldModifier.weight(1f).semantics { contentDescription = placeholder },
                enabled = enabled,
                // Disabled text dims as M3's does (38%), easing rather than snapping as a turn starts.
                textStyle = style.copy(
                    color = animatedColor(if (enabled) c.label else c.label.copy(alpha = DISABLED_ALPHA)),
                ),
                cursorBrush = SolidColor(c.tint),
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                maxLines = 6,
                decorationBox = { field ->
                    Box(
                        Modifier
                            .heightIn(min = FloatingTouchHeight)
                            .padding(horizontal = Spacing.base, vertical = Spacing.md),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.text.isEmpty()) Text(placeholder, style = style, color = c.label2, maxLines = 1)
                        field()
                    }
                },
            )
            if (trailing != null || emptyTrailing != null) {
                AnimatedContent(
                    targetState = emptyTrailing != null && value.text.isBlank(),
                    transitionSpec = {
                        (fadeIn(Motion.fast()) + scaleIn(Motion.fast(), SWAP_SCALE)) togetherWith
                            (fadeOut(Motion.fast()) + scaleOut(Motion.fast(), SWAP_SCALE)) using
                            SizeTransform { _, _ -> Motion.medium(IntSize.VisibilityThreshold) }
                    },
                    contentAlignment = Alignment.Center,
                    label = "trailing",
                ) { empty ->
                    Box(Modifier.heightIn(min = FloatingTouchHeight), contentAlignment = Alignment.Center) {
                        (if (empty) emptyTrailing else trailing)?.invoke()
                    }
                }
            }
        }
    }
}

/**
 * Every bottom sheet (spec §2): sheetSurface, 28 dp top corners, and an elevated card colour
 * for what sits inside -- in dark the sheet and a card would otherwise be the same #1C1C1F.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuperinSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = SuperinTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        // Shape left to BottomSheetDefaults.ExpandedShape: shapes.extraLarge, top corners only (28 dp).
        containerColor = c.sheetSurface,
    ) {
        CompositionLocalProvider(LocalSuperinColors provides c.copy(card = c.elevatedCard)) { content() }
    }
}

@Preview(name = "Chrome kit, light", widthDp = 360, showBackground = true)
@Composable
private fun ChromeKitLight() = ChromeKitPreview()

@Preview(name = "Chrome kit, dark", widthDp = 360, showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ChromeKitDark() = ChromeKitPreview()

@Composable
private fun ChromeKitPreview() {
    val rows = listOf("Privacy policy", "Terms of use", "Delete account")
    SuperinTheme {
        Column(
            Modifier.background(SuperinTheme.colors.groupedBackground).padding(vertical = Spacing.base),
            verticalArrangement = Arrangement.spacedBy(Spacing.base),
        ) {
            Row(
                Modifier.padding(horizontal = Spacing.screenMargin),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                FloatingCircleButton(R.drawable.superin_ic_search, "Search", onClick = {})
                FloatingCircleButton(R.drawable.superin_ic_more_horiz, "More", onClick = {}, enabled = false)
            }
            LargeTitle("Store")
            CapsuleSegmentedControl(listOf("All", "Installed"), selectedIndex = 0, onSelect = {
            }, modifier = Modifier.padding(horizontal = Spacing.screenMargin))
            // Lazy form: each row carries its own corners and its own leading separator.
            Column {
                rows.forEachIndexed { i, label ->
                    Column(Modifier.insetGroupItem(i, rows.size)) {
                        if (i > 0) InsetSeparator()
                        Text(label, Modifier.fillMaxWidth().padding(Spacing.base), color = SuperinTheme.colors.label)
                    }
                }
            }
            // Non-lazy form: one card, the caller interleaves the separators.
            InsetGroup {
                rows.forEachIndexed { i, label ->
                    if (i > 0) InsetSeparator()
                    Text(label, Modifier.fillMaxWidth().padding(Spacing.base), color = SuperinTheme.colors.label)
                }
                InsetSeparator()
                TextField("Lunch", {}, label = { Text("What for") }, colors = insetFieldColors()) // noqa: i18n
            }
        }
    }
}

@Preview(name = "Scaffold, light", widthDp = 360, heightDp = 640)
@Composable
private fun ScaffoldLight() = ScaffoldPreview()

@Preview(name = "Scaffold, dark", widthDp = 360, heightDp = 640, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ScaffoldDark() = ScaffoldPreview()

@Composable
private fun ScaffoldPreview() {
    SuperinTheme {
        SuperinScaffold(accessory = {
            AccessoryButton(R.drawable.superin_ic_add_circle, "Add expense", onClick = {})
        }) { padding ->
            LazyColumn(contentPadding = padding) {
                item { LargeTitle("Expenses") }
                items(20) {
                    Text( // noqa: i18n
                        "Row $it",
                        Modifier.fillMaxWidth().padding(Spacing.base),
                        color = SuperinTheme.colors.label,
                    )
                }
            }
        }
    }
}

/** Blank, so the [AccessoryField] shows its emptyTrailing mic; with words, its send. */
@Preview(name = "Accessory field, empty", widthDp = 360, showBackground = true)
@Composable
private fun AccessoryFieldEmpty() = AccessoryFieldPreview("")

@Preview(name = "Accessory field, two lines", widthDp = 360, showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun AccessoryFieldTwoLines() = AccessoryFieldPreview("Buy milk\nand bread")

@Composable
private fun AccessoryFieldPreview(text: String) {
    SuperinTheme {
        Box(Modifier.background(SuperinTheme.colors.groupedBackground).padding(Spacing.screenMargin)) {
            AccessoryField(
                TextFieldValue(text),
                onValueChange = {},
                placeholder = "Message",
                leading = { FloatingCircleButton(R.drawable.superin_ic_add, "Add", onClick = {}) },
                trailing = { FloatingCircleButton(R.drawable.superin_ic_send, "Send", onClick = {}) },
                emptyTrailing = { FloatingCircleButton(R.drawable.superin_ic_mic, "Dictate", onClick = {}) },
            )
        }
    }
}

private val SearchIconSize = 20.dp

/**
 * iOS's search field (spec §3 Store, §4 Notes): a gray capsule with a magnifier and a placeholder,
 * one line, with Search as the IME action. The caller owns the text and the focus: [modifier]
 * lands on the field itself, so `focusRequester` works. Meant for the grouped background, where
 * label2 on grayFill clears AA (pinned in ColorSchemeContrastTest).
 */
@Composable
fun CapsuleSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val c = SuperinTheme.colors
    val style = MaterialTheme.typography.bodyLarge
    val keyboard = LocalSoftwareKeyboardController.current
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        // The placeholder is a sibling Text, not the field's own label: name the field for TalkBack.
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = FloatingTouchHeight)
            .semantics { contentDescription = placeholder },
        singleLine = true,
        textStyle = style.copy(color = c.label),
        cursorBrush = SolidColor(c.tint),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        // Results update as the user types, so Search only puts the keyboard away.
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        decorationBox = { field ->
            Row(
                Modifier.fillMaxWidth().background(c.grayFill, PillShape).padding(horizontal = Spacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Icon(
                    painterResource(R.drawable.superin_ic_search),
                    contentDescription = null,
                    tint = c.label2,
                    modifier = Modifier.size(SearchIconSize),
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = style, color = c.label2, maxLines = 1)
                    field()
                }
            }
        },
    )
}

@Preview(name = "Search field, light", widthDp = 360, showBackground = true)
@Composable
private fun SearchFieldLight() = SearchFieldPreview(darkTheme = false)

@Preview(name = "Search field, dark", widthDp = 360, showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun SearchFieldDark() = SearchFieldPreview(darkTheme = true)

@Composable
private fun SearchFieldPreview(darkTheme: Boolean) {
    SuperinTheme(darkTheme = darkTheme) {
        Column(
            Modifier.background(SuperinTheme.colors.groupedBackground).padding(Spacing.screenMargin),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            CapsuleSearchField("", {}, placeholder = "Search apps") // noqa: i18n
            CapsuleSearchField("notes", {}, placeholder = "Search apps") // noqa: i18n
        }
    }
}
