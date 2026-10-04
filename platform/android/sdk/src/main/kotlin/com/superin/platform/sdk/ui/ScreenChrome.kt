package com.superin.platform.sdk.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import com.superin.platform.sdk.R
import com.superin.platform.sdk.UserMessage
import com.superin.platform.sdk.resolve
import com.superin.platform.sdk.ui.theme.Spacing

@Composable
fun SuperinLoading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(Spacing.xxl), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

/**
 * A first load that produced nothing to keep: the message replaces the content,
 * and the button is the only way back, so it is a filled [Button] rather than a
 * text one.
 */
@Composable
fun SuperinErrorRetry(message: UserMessage, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(vertical = Spacing.base),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.superin_error_prefix, message.resolve()),
            color = MaterialTheme.colorScheme.error,
        )
        Button(onClick = onRetry) { Text(stringResource(R.string.superin_action_retry)) }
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
 * @param onRetry non-null only where the failure was a *load* that no visible control
 *   repeats. A failed action leaves its own control on screen, so passing this there
 *   would offer a second, ambiguous affordance. Where a screen also has pull-to-refresh
 *   this button is the WCAG 2.5.1 single-pointer equivalent of that gesture, not a
 *   duplicate of it.
 */
// ModifierParameter (lint): onRetry before modifier is settled, matching SuperinErrorRetry above --
// unlike there, onRetry here is defaulted, so it (not modifier) is the first optional parameter.
@Composable
fun SuperinInlineError(message: UserMessage, onRetry: (() -> Unit)? = null, modifier: Modifier = Modifier) {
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
        // weight, so a long message wraps instead of pushing the button off-screen.
        Text(message.resolve(), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
        if (onRetry != null) {
            TextButton(onClick = onRetry) { Text(stringResource(R.string.superin_action_retry)) }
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
