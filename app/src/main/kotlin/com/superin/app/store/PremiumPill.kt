package com.superin.app.store

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.superin.app.R
import com.superin.platform.sdk.ui.StatusPill
import com.superin.platform.sdk.ui.StatusTone

/** The "Premium" badge on an app that needs the plan; one palette pair wherever it appears. */
@Composable
internal fun PremiumPill(modifier: Modifier = Modifier) {
    StatusPill(stringResource(R.string.store_badge_premium), StatusTone.Positive, modifier)
}
