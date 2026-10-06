package com.superin.app.store

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.superin.app.PremiumPill
import com.superin.app.R
import com.superin.app.StoreAction
import com.superin.app.StoreActionButton
import com.superin.app.grayCapsuleColors
import com.superin.app.storeAction
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.accentOf
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.appNameOf
import com.superin.platform.sdk.ui.insetGroupItem
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

private val RowTileSize = 52.dp

/** Where a row's text starts inside the card, so the separator under it starts there too. */
private val RowTextIndent = Spacing.base + RowTileSize + Spacing.md

/**
 * One app in an inset group: the Store's "All apps" and My apps' "Suggested" (spec §3). A 52 dp
 * squircle, the name in Headline with a Premium badge, the description in Footnote (two lines at
 * most), and a gray capsule.
 *
 * A bundled app's row opens its detail sheet. One this build does not bundle is inert, says to
 * update, and has no button: installing would grant an entitlement for code the user does not
 * have. It is dropped rather than disabled, because a disabled Install reads as "try later".
 */
@Composable
internal fun StoreAppRow(
    app: StoreAppOut,
    bundled: Map<String, AppEntry>,
    index: Int,
    count: Int,
    busy: Boolean,
    onOpenDetails: () -> Unit,
    onAction: (StoreAction) -> Unit,
    modifier: Modifier = Modifier,
    popKey: String? = null,
    onPopped: () -> Unit = {},
) {
    val c = SuperinTheme.colors
    val entry = bundled[app.id]
    // The tap opens Details; say so, so TalkBack does not just announce "double tap to activate".
    val detailsLabel = stringResource(R.string.apps_action_details)
    Column(modifier.insetGroupItem(index, count)) {
        if (index > 0) InsetSeparator(startIndent = RowTextIndent)
        Row(
            Modifier
                .fillMaxWidth()
                .then(
                    if (entry != null) {
                        Modifier.clickable(onClickLabel = detailsLabel, role = Role.Button, onClick = onOpenDetails)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = Spacing.base, vertical = Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PoppingAppTile(
                appIconOf(app.id, bundled, app.icon),
                accentOf(app.id, bundled),
                RowTileSize,
                popKey,
                onPopped = onPopped,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                // Wrapping, not sharing: the name keeps the whole line and the badge drops under it
                // when the two do not fit (F-B2, F-Q2). The ellipsis only guards a name wider than the row.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        appNameOf(app.id, bundled, app.name),
                        style = MaterialTheme.typography.titleMedium,
                        color = c.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (app.premium) PremiumPill()
                }
                Text(
                    stringResource(entry?.descriptionRes ?: R.string.store_needs_update),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.label2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            storeAction(app, bundled = entry != null)?.let { action ->
                StoreActionButton(action, busy, onAction, colors = grayCapsuleColors())
            }
        }
    }
}

/** "All apps", "Suggested": a Title 2 heading over an inset group, aligned with the large title. */
@Composable
internal fun StoreSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier
            .fillMaxWidth()
            .padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.lg, bottom = Spacing.sm)
            .semantics { heading() },
        style = MaterialTheme.typography.headlineMedium,
        color = SuperinTheme.colors.label,
    )
}
