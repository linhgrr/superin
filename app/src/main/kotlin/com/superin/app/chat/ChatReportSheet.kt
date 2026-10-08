package com.superin.app.chat

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import com.superin.app.R
import com.superin.app.RadioChoiceRow
import com.superin.platform.sdk.generated.ReportRequest
import com.superin.platform.sdk.ui.SuperinSheet
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.launch

/** The server's `ReportRequest.note` max_length; longer input is cut here rather than rejected there. */
private const val NOTE_MAX_CHARS = 500

/**
 * Reports one assistant reply (Play's AI-content policy): a reason, an optional note, Send.
 * Fully expanded from the start: it is a form, and a half-open sheet would hide Send behind the keyboard.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReportReplySheet(onSend: (ReportRequest.Reason, note: String) -> Unit, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var reason by rememberSaveable { mutableStateOf<ReportRequest.Reason?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    SuperinSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        ReportReplyContent(
            reason = reason,
            note = note,
            onReason = { reason = it },
            onNote = { note = it.take(NOTE_MAX_CHARS) },
            onSend = {
                val picked = reason ?: return@ReportReplyContent
                // Slide shut first, as ChatAppsSheet does: an immediate close drops the window mid-frame.
                scope.launch { sheetState.hide() }.invokeOnCompletion { onSend(picked, note) }
            },
        )
    }
}

@Composable
private fun ReportReplyContent(
    reason: ReportRequest.Reason?,
    note: String,
    onReason: (ReportRequest.Reason) -> Unit,
    onNote: (String) -> Unit,
    onSend: () -> Unit,
) {
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.screenMargin)
            .padding(bottom = Spacing.base),
        verticalArrangement = Arrangement.spacedBy(Spacing.base),
    ) {
        Text(
            stringResource(R.string.chat_report_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        Column(Modifier.selectableGroup()) {
            ReportRequest.Reason.entries.forEach { option ->
                RadioChoiceRow(stringResource(option.labelRes), option == reason) { onReason(option) }
            }
        }
        OutlinedTextField(
            value = note,
            onValueChange = onNote,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.chat_report_note)) },
            minLines = 2,
            maxLines = 5,
        )
        Button(onClick = onSend, enabled = reason != null, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.chat_report_send))
        }
    }
}

private val ReportRequest.Reason.labelRes
    get() = when (this) {
        ReportRequest.Reason.offensive -> R.string.chat_report_reason_offensive
        ReportRequest.Reason.misleading -> R.string.chat_report_reason_misleading
        ReportRequest.Reason.other -> R.string.chat_report_reason_other
    }

@Preview(name = "Report sheet", showBackground = true, widthDp = 360)
@Preview(name = "Report sheet, dark", showBackground = true, widthDp = 360, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ReportReplyContentPreview() = SuperinTheme {
    Surface { ReportReplyContent(ReportRequest.Reason.misleading, "", {}, {}, {}) }
}
