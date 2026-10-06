package com.superin.app.store

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.app.StoreAction
import com.superin.app.StoreActionButton
import com.superin.app.storeAction
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.AppGlyph
import com.superin.platform.sdk.ui.appIconOf
import com.superin.platform.sdk.ui.appNameOf
import com.superin.platform.sdk.ui.colors
import com.superin.platform.sdk.ui.theme.AppIconShape
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing

internal const val STORE_FEATURED_TAG = "store_featured"

/** The prompt chip's white wash on Iris: 4.69:1 with white text (FeaturedCardTest). */
internal const val FEATURED_CHIP_ALPHA = 0.12f

private val FeaturedArtSize = 78.dp

/**
 * The first catalogue app this build bundles and the user has not installed (spec §3), or null.
 * Uninstalled only, so its action is always Install: the spec's Upgrade case cannot occur here.
 */
internal fun featuredApp(apps: List<StoreAppOut>, bundled: Map<String, AppEntry>): StoreAppOut? =
    apps.firstOrNull { !it.installed && it.id in bundled }

/** White capsule, Iris text -- the same pair busy, so the capsule does not fade into the card. */
@Composable
internal fun featuredCapsuleColors(): ButtonColors {
    val hue = AppAccent.Iris.colors()
    return ButtonDefaults.buttonColors(
        containerColor = hue.onContainer,
        contentColor = hue.container,
        disabledContainerColor = hue.onContainer,
        disabledContentColor = hue.container,
    )
}

/**
 * The Store's Featured card (spec §3): on the Iris hue in both themes, with white text, the eyebrow
 * "FEATURED", the app's name in Title 2, its store description, its first prompt as a quoted chip,
 * a white capsule, and a 78 dp white squircle holding the glyph in Iris. It needs no per-plugin
 * strings. Its tap opens the detail sheet, as a row's does.
 */
@Composable
internal fun FeaturedCard(
    app: StoreAppOut,
    entry: AppEntry,
    bundled: Map<String, AppEntry>,
    busy: Boolean,
    onOpenDetails: () -> Unit,
    onAction: (StoreAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hue = AppAccent.Iris.colors()
    val type = MaterialTheme.typography
    val eyebrow = stringResource(R.string.store_featured)
    val locale = LocalConfiguration.current.locales[0]
    Column(
        modifier
            .padding(horizontal = Spacing.screenMargin)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(hue.container)
            .clickable(
                onClickLabel = stringResource(R.string.apps_action_details),
                role = Role.Button,
                onClick = onOpenDetails,
            )
            .testTag(STORE_FEATURED_TAG)
            .padding(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(
                    eyebrow.uppercase(locale),
                    // Read in its own case, as SectionHeader is.
                    Modifier.clearAndSetSemantics { text = AnnotatedString(eyebrow) },
                    style = type.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = hue.onContainer,
                )
                Text(appNameOf(app.id, bundled, app.name), style = type.headlineMedium, color = hue.onContainer)
                Text(stringResource(entry.descriptionRes), style = type.bodyMedium, color = hue.onContainer)
            }
            Box(
                Modifier.padding(start = Spacing.md).size(FeaturedArtSize).background(hue.onContainer, AppIconShape),
                contentAlignment = Alignment.Center,
            ) {
                AppGlyph(
                    appIconOf(app.id, bundled, app.icon),
                    tint = hue.container,
                    style = type.headlineLarge,
                    modifier = Modifier.size(FeaturedArtSize * 0.5f),
                )
            }
        }
        // SpaceBetween, not a Spacer, so the chip can take every dp the button leaves (a Spacer's
        // weight would split it 50/50 and ellipsize the chip on a 360 dp phone).
        Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            val prompt = entry.prompts.firstOrNull()
            if (prompt == null) {
                // No chip to push the capsule right.
                Spacer(Modifier.weight(1f))
            } else {
                Text(
                    stringResource(R.string.store_prompt_quoted, stringResource(prompt.textRes)),
                    Modifier
                        .weight(1f, fill = false)
                        .background(hue.onContainer.copy(alpha = FEATURED_CHIP_ALPHA), PillShape)
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    style = type.bodyMedium,
                    color = hue.onContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Bundled by construction (featuredApp), so the rule never returns null here.
            storeAction(app, bundled = true)?.let { action ->
                StoreActionButton(
                    action,
                    busy,
                    onAction,
                    Modifier.padding(start = Spacing.sm),
                    colors = featuredCapsuleColors(),
                )
            }
        }
    }
}
