package com.superin.app.store

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.superin.app.R
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing

/** The "Premium" badge on an app that needs the plan; one palette pair wherever it appears. */
@Composable
internal fun PremiumPill(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.store_badge_premium),
        maxLines = 1,
        softWrap = false,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onTertiaryFixed,
        modifier = modifier
            .background(MaterialTheme.colorScheme.tertiaryFixed, PillShape)
            .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
    )
}
