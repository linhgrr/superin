package com.superin.app.store

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import com.superin.platform.sdk.AppAccent
import com.superin.platform.sdk.ui.AppIcon
import com.superin.platform.sdk.ui.AppTile
import com.superin.platform.sdk.ui.colors
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin
import com.superin.platform.sdk.R as SdkR

/** A pop plays for a new key only while the system's "remove animations" is off. */
internal fun shouldPlay(animatorsEnabled: Boolean, popKey: Any?) = popKey != null && animatorsEnabled

private val BURST_ANGLES = listOf(-90.0, 30.0, 150.0)

/**
 * An [AppTile] that pops (0.85 -> 1.06 -> 1) with a three-sparkle burst each time [popKey]
 * changes to a non-null value -- the moment an app is installed. Null, an unchanged key, or
 * animators off leave a plain tile. The sparkles are decorative and take no layout space.
 */
@Composable
internal fun PoppingAppTile(
    icon: AppIcon,
    accent: AppAccent,
    size: Dp,
    popKey: Any?,
    modifier: Modifier = Modifier,
    onPopped: () -> Unit = {},
) {
    val scale = remember { Animatable(1f) }
    val burst = remember { Animatable(0f) }
    LaunchedEffect(popKey) {
        // Another tile for the same app (card and sheet hero) may finish first and clear the key
        // under this one: settle at rest rather than freeze mid-pop.
        scale.snapTo(1f)
        burst.snapTo(0f)
        if (popKey == null) return@LaunchedEffect
        if (!shouldPlay(ValueAnimator.areAnimatorsEnabled(), popKey)) return@LaunchedEffect onPopped()
        burst.snapTo(0f)
        scale.snapTo(0.85f)
        // The burst rides alongside the pop; the pop owns this coroutine.
        launch { burst.animateTo(1f, tween(BURST_MILLIS)) }
        scale.animateTo(1.06f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow))
        scale.animateTo(1f, spring(stiffness = Spring.StiffnessMedium))
        onPopped()
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        AppTile(
            icon,
            accent,
            size,
            Modifier.graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            },
        )
        val progress = burst.value
        if (progress > 0f && progress < 1f) {
            val tint = accent.colors().onContainer
            // The tag is the only handle on these decorative sparkles, which have no semantics.
            Box(Modifier.testTag(SPARKLES_TAG)) {
                BURST_ANGLES.forEach { degrees ->
                    val radians = Math.toRadians(degrees)
                    Icon(
                        painterResource(SdkR.drawable.superin_ic_auto_awesome),
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier
                            .wrapContentSize(unbounded = true)
                            .size(size * 0.3f)
                            .offset(
                                size * 0.6f * progress * cos(radians).toFloat(),
                                size * 0.6f * progress * sin(radians).toFloat(),
                            )
                            .graphicsLayer { alpha = 1f - progress },
                    )
                }
            }
        }
    }
}

internal const val SPARKLES_TAG = "install_sparkles"

private const val BURST_MILLIS = 500
