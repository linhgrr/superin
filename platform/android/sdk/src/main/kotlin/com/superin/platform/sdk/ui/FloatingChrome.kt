package com.superin.platform.sdk.ui

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.R
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

private val CircleSize = 44.dp
private val GroupCorner = 24.dp
private val LightShadow = 1.dp
private val TouchHeight = 48.dp
private val TrackHeight = 34.dp
private val SegmentInset = 2.dp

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
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .minimumInteractiveComponentSize(),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(CircleSize).frosted(CircleShape).clip(CircleShape), contentAlignment = Alignment.Center) {
            content()
        }
    }
}

/** [FloatingCircle] with a 24 dp icon; the icon dims to 38% when disabled, as M3 icon buttons do. */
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
        Icon(painterResource(icon), contentDescription = null, tint = if (enabled) tint else tint.copy(alpha = 0.38f))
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
 * iOS's segmented control: a gray capsule track, the selected segment a raised thumb. Each
 * segment is a Tab in one selectable group, 48 dp tall for touch; the 34 dp visual is drawn inside.
 */
@Composable
fun CapsuleSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = SuperinTheme.colors
    // The 34 dp track is drawn behind, centred in the 48 dp row, so each segment's own
    // selectable box can span the full touch height.
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = TouchHeight)
            .drawBehind {
                val inset = (size.height - TrackHeight.toPx()) / 2
                val h = size.height - 2 * inset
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
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = TouchHeight)
                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(index) }),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(TrackHeight - SegmentInset * 2)
                        .then(
                            if (selected) {
                                Modifier.background(
                                    c.segmentThumb,
                                    PillShape,
                                ).border(Dp.Hairline, c.hairline, PillShape)
                            } else {
                                Modifier
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = c.label,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * One row of an inset group inside a LazyColumn (spec §2): card fill, 24 dp corners on the
 * group's first and last row, inset 16 dp from the screen edge. Put an [InsetSeparator] at the
 * top of the row's own content for every row but the first, so it sits on the card.
 */
@Composable
fun Modifier.insetGroupItem(index: Int, count: Int): Modifier {
    val shape = insetGroupShape(index, count)
    return this.padding(horizontal = Spacing.screenMargin).background(SuperinTheme.colors.card, shape).clip(shape)
}

/** 24 dp on the group's first and last row, square between; a lone row is a full card. */
internal fun insetGroupShape(index: Int, count: Int): RoundedCornerShape {
    val top = if (index == 0) GroupCorner else 0.dp
    val bottom = if (index == count - 1) GroupCorner else 0.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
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
            .background(SuperinTheme.colors.card, RoundedCornerShape(GroupCorner))
            .clip(RoundedCornerShape(GroupCorner)),
        content = content,
    )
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
            }
        }
    }
}
