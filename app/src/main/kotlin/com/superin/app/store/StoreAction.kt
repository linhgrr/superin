package com.superin.app.store

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.superin.app.R
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.SuperinTheme

internal enum class StoreAction { Install, Open, Upgrade }

/** The button label, and the click label TalkBack reads for a card whose tap does the same. */
@get:StringRes
internal val StoreAction.labelRes: Int
    get() = when (this) {
        StoreAction.Install -> R.string.action_install
        StoreAction.Open -> R.string.action_open
        StoreAction.Upgrade -> R.string.action_upgrade
    }

/**
 * The one rule the Store card, the detail sheet and the chat suggestion card share for
 * what an app's primary button does. `null` = nothing to offer: this build does not
 * bundle the app, so it needs an update first.
 */
internal fun storeAction(app: StoreAppOut, bundled: Boolean): StoreAction? = when {
    !bundled -> null
    app.installed && app.entitled == true -> StoreAction.Open
    app.installed -> StoreAction.Upgrade
    else -> StoreAction.Install
}

private val SpinnerSize = 20.dp

/**
 * Every Store capsule: one label, busy state and shape wherever it sits. The inset list passes
 * [grayCapsuleColors], the Featured card passes a white capsule, and the detail sheet passes null,
 * which is a tint capsule (tonal for Open).
 *
 * While busy a spinner is drawn over the label, which stays laid out (invisible, and out of the
 * semantics) so the button keeps its width; the button keeps the name for TalkBack instead.
 */
@Composable
internal fun StoreActionButton(
    action: StoreAction,
    busy: Boolean,
    onAction: (StoreAction) -> Unit,
    modifier: Modifier = Modifier,
    colors: ButtonColors? = null,
) {
    val name = stringResource(action.labelRes)
    Button(
        onClick = { onAction(action) },
        enabled = !busy,
        shape = PillShape,
        colors = colors ?: if (action == StoreAction.Open) {
            ButtonDefaults.filledTonalButtonColors()
        } else {
            ButtonDefaults.buttonColors()
        },
        modifier = modifier.semantics { if (busy) contentDescription = name },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(name, if (busy) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier)
            if (busy) {
                CircularProgressIndicator(
                    Modifier.size(SpinnerSize),
                    color = LocalContentColor.current,
                    strokeWidth = 2.dp,
                )
            }
        }
    }
}

/** The inset list's capsule (spec §3): gray fill, tint text -- pinned on card in ColorSchemeContrastTest. */
@Composable
internal fun grayCapsuleColors(): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = SuperinTheme.colors.grayFill,
    contentColor = SuperinTheme.colors.tint,
    // Busy keeps the capsule: the M3 disabled pair would dim it to onSurface at 12%.
    disabledContainerColor = SuperinTheme.colors.grayFill,
    disabledContentColor = SuperinTheme.colors.tint,
)
