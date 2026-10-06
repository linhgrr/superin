package com.superin.apps.journal

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import com.superin.apps.journal.generated.EntryOut
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.ui.AccentColors
import com.superin.platform.sdk.ui.colors

/**
 * The server's mood codes (apps/journal/service/models.py `Mood`), best first: the score the trend
 * plots (bad 1 … great 5, spec §5.4), and the words and glyph each one shows (spec §5.3).
 */
internal enum class Mood(
    val wire: String,
    val score: Int,
    @StringRes val label: Int,
    @StringRes val heading: Int,
    @StringRes val subline: Int,
    @DrawableRes val icon: Int,
) {
    Great(
        "great",
        5,
        R.string.journal_mood_great,
        R.string.journal_heading_great,
        R.string.journal_subline_great,
        R.drawable.journal_ic_great,
    ),
    Good(
        "good",
        4,
        R.string.journal_mood_good,
        R.string.journal_heading_good,
        R.string.journal_subline_good,
        R.drawable.journal_ic_good,
    ),
    Okay(
        "okay",
        3,
        R.string.journal_mood_okay,
        R.string.journal_heading_okay,
        R.string.journal_subline_okay,
        R.drawable.journal_ic_okay,
    ),
    Low(
        "low",
        2,
        R.string.journal_mood_low,
        R.string.journal_heading_low,
        R.string.journal_subline_low,
        R.drawable.journal_ic_low,
    ),
    Bad(
        "bad",
        1,
        R.string.journal_mood_bad,
        R.string.journal_heading_bad,
        R.string.journal_subline_bad,
        R.drawable.journal_ic_bad,
    ),
    ;

    companion object {
        /** Null for a code this build does not know: the chat card falls back rather than draw another mood. */
        fun of(wire: String): Mood? = entries.firstOrNull { it.wire == wire }

        /** Total: the generated enum is closed over the same five codes. */
        fun of(entry: EntryOut): Mood = entries.first { it.wire == entry.mood.value }
    }
}

/**
 * A mood's tile colours: two hues for the good end, the neutral container for Okay, a hue and
 * the error red for the bad end. Each hue is checked at 3:1 for its white glyph by the SDK's
 * contrast test; Okay is the onSurface/surfaceContainerHighest pair, also checked.
 */
@Composable
internal fun Mood.colors(): AccentColors {
    val scheme = MaterialTheme.colorScheme
    return when (this) {
        Mood.Great -> AppAccent.Green.colors()
        Mood.Good -> AppAccent.Sky.colors()
        Mood.Okay -> AccentColors(scheme.surfaceContainerHighest, scheme.onSurface)
        Mood.Low -> AppAccent.Orange.colors()
        Mood.Bad -> AccentColors(scheme.error, scheme.onError)
    }
}

/** A mood's glyph on its colour. Decorative: the heading beside it names the mood. */
@Composable
internal fun MoodTile(mood: Mood, size: Dp, modifier: Modifier = Modifier) {
    val colors = mood.colors()
    Box(
        modifier.size(size).background(colors.container, MaterialTheme.shapes.medium),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(mood.icon), contentDescription = null, tint = colors.onContainer)
    }
}
