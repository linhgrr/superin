package com.superin.platform.sdk.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.superin.platform.sdk.R

/**
 * A full-height editor sheet that asks before an implicit dismissal throws away an edit.
 *
 * A scrim tap, a swipe down or system back on a [dirty] sheet opens "Discard changes?"
 * instead of closing it; on a clean one they close it as a plain `ModalBottomSheet` would.
 * An explicit Cancel inside [content] should call [onDismiss] itself: that button is the
 * user saying so, and asks nothing.
 *
 * In the SDK rather than in each editor because the mechanism is coupled to the M3 version
 * (1.4.0, pinned by the Compose BOM): each of the three dismissal paths needs its own guard,
 * for its own reason, given below. A copy per plugin would be one M3 bump away from
 * guarding a path that no longer exists and missing a new one.
 *
 * @param dirty whether the draft differs from what the sheet opened with. The caller
 *   decides what counts; the sheet only reads it.
 * @param onDismiss called once the sheet should leave the composition: a clean implicit
 *   dismissal, or Discard. The caller drops the sheet from composition in response.
 * @param content the sheet's body, in the sheet's own column. Straight to full height
 *   (`skipPartiallyExpanded`): an editor has more fields than fit a half-height sheet, which
 *   would open with most of them off-screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuperinEditorSheet(dirty: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val currentDirty by rememberUpdatedState(dirty)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        // The scrim tap and the swipe both ask this before hiding. Remembered once: the
        // sheet's saved state is keyed on this lambda, so a fresh one per recomposition would
        // rebuild the sheet -- hence `dirty` read through rememberUpdatedState, not captured.
        confirmValueChange = remember {
            { value: SheetValue ->
                val veto = value == SheetValue.Hidden && currentDirty
                if (veto) confirmDiscard = true
                !veto
            }
        },
    )

    ModalBottomSheet(
        // Checked again because M3 1.4.0 calls this unconditionally after a hide() the veto
        // above stopped: from its own back callback, and from the dialog window's
        // touch-outside path, which neither the veto nor the BackHandler below sees.
        onDismissRequest = { if (currentDirty) confirmDiscard = true else onDismiss() },
        sheetState = sheetState,
    ) {
        // While dirty, back is ours, not M3's: its predictive-back callback shrinks the sheet
        // as the gesture runs and never restores it after a vetoed hide. Composed inside the
        // sheet, so it lands on the sheet dialog's own dispatcher, after M3's callback, and
        // wins. `shouldDismissOnBackPress` cannot do this: M3 1.4.0 reads it once, when the
        // dialog is built. A clean draft keeps M3's animated predictive dismissal.
        BackHandler(enabled = currentDirty) { confirmDiscard = true }
        content()
    }

    if (confirmDiscard) {
        AlertDialog(
            // Back or a tap outside this dialog reads as Keep editing, not as Discard.
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.superin_discard_title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDiscard = false
                        onDismiss()
                    },
                ) { Text(stringResource(R.string.superin_action_discard)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) {
                    Text(stringResource(R.string.superin_action_keep_editing))
                }
            },
        )
    }
}
