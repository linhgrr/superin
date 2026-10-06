package com.superin.platform.sdk.ui

import android.animation.ValueAnimator
import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.superin.platform.sdk.R
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme

/** The Pocket bot's poses, one raster each in res/drawable-nodpi (design/mascot/README.md). */
enum class MascotPose(@DrawableRes val res: Int) {
    Idle(R.drawable.superin_mascot_idle),
    Listen(R.drawable.superin_mascot_listen),
    Think(R.drawable.superin_mascot_think),
    Happy(R.drawable.superin_mascot_happy),
    Present(R.drawable.superin_mascot_present),
    Oops(R.drawable.superin_mascot_oops),
    Rest(R.drawable.superin_mascot_rest),
}

/**
 * A full-body pose for onboarding, empty and error states. Decorative by default; a caller
 * that shows the mascot as the screen's only content passes a [contentDescription]. Callers
 * size it: with no size modifier it measures at the bitmap's intrinsic size (nodpi art,
 * 345-626 px, so that many dp).
 */
@Composable
fun MascotArt(pose: MascotPose, modifier: Modifier = Modifier, contentDescription: String? = null) {
    Image(
        painterResource(pose.res),
        contentDescription,
        modifier,
        contentScale = ContentScale.Fit,
    )
}

/**
 * The agent's face beside its turns in chat. While [thinking] it bobs +/-2 dp, unless
 * [animate] is off (reduced motion, previews, tests), in which case the still art is drawn.
 * The bob's value is read inside `graphicsLayer`, so it moves the layer without recomposing.
 * Pass a null [contentDescription] when a visible label beside it already says "Superin", or
 * when the enclosing button supplies the name. Otherwise TalkBack reads it as the speaker,
 * "Superin" -- not "Superin, image", which is what an Image with a description announces --
 * and as one node, even mid-crossfade while two poses are drawn.
 */
@Composable
fun AgentAvatar(
    thinking: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    animate: Boolean = ValueAnimator.areAnimatorsEnabled(),
    contentDescription: String? = stringResource(R.string.superin_agent_name),
) {
    val bob = if (thinking && animate) {
        rememberInfiniteTransition(label = "avatarBob").animateFloat(
            initialValue = -BOB_DP,
            targetValue = BOB_DP,
            animationSpec = infiniteRepeatable(tween(BOB_MILLIS, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "avatarBobOffset",
        )
    } else {
        null
    }
    val named = contentDescription?.let { name -> Modifier.clearAndSetSemantics { this.contentDescription = name } }
    Crossfade(
        thinking,
        modifier.size(size).then(named ?: Modifier),
        animationSpec = if (animate) Motion.fast() else snap(),
        label = "avatarThink",
    ) { isThinking ->
        Image(
            painterResource(
                if (isThinking) R.drawable.superin_mascot_avatar_think else R.drawable.superin_mascot_avatar,
            ),
            contentDescription = null,
            modifier = Modifier.size(size).graphicsLayer { translationY = (bob?.value ?: 0f) * density },
            contentScale = ContentScale.Fit,
        )
    }
}

private const val BOB_DP = 2f
private const val BOB_MILLIS = 800

@Preview(name = "Poses, light", showBackground = true)
@Composable
private fun MascotPosesLight() = PosesPreview()

@Preview(name = "Poses, dark", showBackground = true, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun MascotPosesDark() = PosesPreview()

@Composable
private fun PosesPreview() {
    SuperinTheme {
        Row(
            Modifier.background(MaterialTheme.colorScheme.surface).padding(Spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            MascotPose.entries.forEach { MascotArt(it, Modifier.size(96.dp)) }
        }
    }
}

@Preview(name = "Avatar, idle vs thinking", showBackground = true)
@Composable
private fun AgentAvatarPreview() {
    SuperinTheme {
        Column(
            Modifier.background(MaterialTheme.colorScheme.surface).padding(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            listOf(32.dp, 48.dp).forEach { s ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AgentAvatar(thinking = false, size = s)
                    AgentAvatar(thinking = true, size = s, animate = false)
                }
            }
        }
    }
}
