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
import com.superin.platform.sdk.ui.AccentColors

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
 * A mood's tile colours (plan Ruling 8, after the brainstorm mock's tiles). The `*Fixed` pairs are
 * the ones `AppAccent.colors()` uses: the same in light and dark, and checked at AA.
 */
@Composable
internal fun Mood.colors(): AccentColors {
    val scheme = MaterialTheme.colorScheme
    return when (this) {
        Mood.Great -> AccentColors(scheme.tertiaryFixed, scheme.onTertiaryFixed)
        Mood.Good -> AccentColors(scheme.primaryFixed, scheme.onPrimaryFixed)
        Mood.Okay -> AccentColors(scheme.surfaceContainerHighest, scheme.onSurfaceVariant)
        Mood.Low -> AccentColors(scheme.errorContainer, scheme.onErrorContainer)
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
