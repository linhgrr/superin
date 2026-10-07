package com.superin.platform.sdk.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import com.superin.platform.sdk.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.resolve
import com.superin.platform.sdk.ui.theme.Motion
import com.superin.platform.sdk.ui.theme.Spacing

@Composable
fun SuperinLoading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(Spacing.xxl), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

/**
 * A first load that produced nothing to keep (spec section 9 Feedback): the Oops illustration
 * replaces the content, centred in the space it is given like the empty states, and the
 * button is the only way back, so it is a filled [Button] rather than a text one.
 */
@Composable
fun SuperinErrorRetry(message: UserMessage, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    // Centred by the Box, scrolled by the Column: in a slot shorter than the illustration (large font,
    // landscape) Retry stays reachable. A scrolling Column that centred itself would get infinite
    // max height, no free space, and top-align.
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            IllustratedState(
                MascotPose.Oops,
                title = message.resolve(),
                action = { Button(onClick = onRetry) { Text(stringResource(R.string.superin_action_retry)) } },
            )
        }
    }
}

/**
 * The inline surfaces of spec §9 Feedback (sheet, dialog, editor, chat card, failed chat turn).
 * The icon is the non-colour cue, so the meaning is never colour-only.
 *
 * A live region because nothing else changes when it appears -- the content the user
 * is reading is still there, so silence would read as the action having worked.
 * Polite rather than Assertive: whatever is being read matters more than this row.
 *
 * @param onRetry a trailing "Try again", for the one failure nothing else on screen can redo
 *   (a chat turn whose answer was lost). Null for everything else: a failed action leaves its
 *   own control on screen, and a failed reload is a snackbar ([SuperinMessageSnackbar]) whose
 *   action is the single-pointer equivalent of pull-to-refresh. The button eases in and out as
 *   it turns non-null and back, and stays its own node: a clickable merges its own descendants,
 *   so the row's merge stops at it and the live region reads the message, not the button.
 */
@Composable
fun SuperinInlineError(message: UserMessage, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.sm)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.superin_ic_error),
            contentDescription = stringResource(R.string.superin_cd_error),
            tint = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.width(Spacing.sm))
        Text(message.resolve(), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
        AnimatedVisibility(
            visible = onRetry != null,
            enter = fadeIn(Motion.fast()) + expandIn(Motion.medium(IntSize.VisibilityThreshold), Alignment.CenterEnd),
            exit = fadeOut(Motion.fast()) + shrinkOut(Motion.medium(IntSize.VisibilityThreshold), Alignment.CenterEnd),
        ) {
            TextButton(onClick = { onRetry?.invoke() }) { Text(stringResource(R.string.superin_action_retry)) }
        }
    }
}

/** The caller owns the copy: "no tasks yet" and "no apps yet" are different sentences. */
@Composable
fun SuperinEmpty(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(Spacing.xxl), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun SuperinLoadMoreRow(onLoadMore: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        TextButton(onClick = onLoadMore) {
            Text(stringResource(R.string.superin_action_load_more))
        }
    }
}

/**
 * Shows [message] once in [hostState]'s snackbar (spec §9 Feedback), then reports it shown.
 * Replace, never queue. Long, explicitly: M3 defaults an action snackbar to Indefinite.
 * [onRetry] non-null only for a failed reload; a failed action keeps its own control.
 */
@Composable
fun SuperinMessageSnackbar(
    message: UserMessage?,
    hostState: SnackbarHostState,
    onShown: () -> Unit,
    onRetry: (() -> Unit)? = null,
) {
    val text = message?.resolve()
    val retryLabel = stringResource(R.string.superin_action_retry)
    val latestOnShown by rememberUpdatedState(onShown)
    val latestOnRetry by rememberUpdatedState(onRetry)
    LaunchedEffect(message) {
        if (text == null) return@LaunchedEffect
        hostState.currentSnackbarData?.dismiss()
        val retry = latestOnRetry
        val result = hostState.showSnackbar(
            message = text,
            actionLabel = retryLabel.takeIf { retry != null },
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) retry?.invoke()
        latestOnShown()
    }
}
