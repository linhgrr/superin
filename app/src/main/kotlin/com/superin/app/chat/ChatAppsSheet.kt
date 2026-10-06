package com.superin.app.chat

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.superin.app.AppTile
import com.superin.app.R
import com.superin.platform.sdk.AppEntry
import com.superin.platform.sdk.generated.StoreAppOut
import com.superin.platform.sdk.ui.IllustratedState
import com.superin.platform.sdk.ui.InsetGroup
import com.superin.platform.sdk.ui.InsetSeparator
import com.superin.platform.sdk.ui.MascotPose
import com.superin.platform.sdk.ui.SuperinSheet
import com.superin.platform.sdk.ui.theme.PillShape
import com.superin.platform.sdk.ui.theme.Spacing
import com.superin.platform.sdk.ui.theme.SuperinTheme
import kotlinx.coroutines.launch
import com.superin.platform.sdk.R as SdkR

private val SheetTileSize = 40.dp
private val RowMinHeight = 48.dp

/**
 * The composer's `+` sheet (spec §3): each installed app with its first two prompts as
 * chips, then a way to the Store. [onPrompt] gets the resolved text; the sheet closes itself
 * through [onDismiss] after any choice. While a turn is [streaming], the chips that would send
 * wait it out; the ones that only fill the draft stay live.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ChatAppsSheet(
    installed: List<AppEntry>,
    bundled: Map<String, AppEntry>,
    apps: List<StoreAppOut>,
    streaming: Boolean,
    onPrompt: (text: String, sendNow: Boolean) -> Unit,
    onBrowseStore: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    // Every close the sheet itself causes slides it shut first, then does its work: an immediate
    // onDismiss would drop the window mid-frame, and a prompt's focus request belongs to the
    // composer once the sheet is gone.
    val closeThen = { action: () -> Unit -> scope.launch { sheetState.hide() }.invokeOnCompletion { action() } }
    SuperinSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        if (installed.isEmpty()) {
            IllustratedState(
                MascotPose.Present,
                stringResource(R.string.chat_apps_empty_title),
                body = stringResource(R.string.chat_apps_empty_body),
                artSize = 96.dp,
                action = {
                    Button(onClick = {
                        closeThen {
                            onBrowseStore()
                            onDismiss()
                        }
                    }) { Text(stringResource(R.string.chat_browse_store)) }
                },
            )
        } else {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(bottom = Spacing.base),
                verticalArrangement = Arrangement.spacedBy(Spacing.base),
            ) {
                Text(
                    stringResource(R.string.chat_apps_sheet_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = Spacing.screenMargin).semantics { heading() },
                )
                // Spec §3: one inset group of apps, each with its first two prompts as tinted capsules.
                InsetGroup {
                    installed.forEachIndexed { i, entry ->
                        if (i > 0) InsetSeparator()
                        Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppTile(entry.appId, bundled, apps, SheetTileSize)
                                Text(entryLabel(entry), style = MaterialTheme.typography.titleSmall)
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                            ) {
                                entry.prompts.take(2).forEach { prompt ->
                                    val text = stringResource(prompt.textRes)
                                    FilledTonalButton(
                                        onClick = {
                                            closeThen {
                                                onPrompt(text, prompt.sendNow)
                                                onDismiss()
                                            }
                                        },
                                        enabled = !(streaming && prompt.sendNow),
                                        shape = PillShape,
                                    ) { Text(text) }
                                }
                            }
                        }
                    }
                }
                InsetGroup {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = RowMinHeight)
                            .clickable(role = Role.Button) {
                                closeThen {
                                    onBrowseStore()
                                    onDismiss()
                                }
                            }
                            .padding(horizontal = Spacing.base, vertical = Spacing.md),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val tint = SuperinTheme.colors.tint
                        Icon(
                            painterResource(SdkR.drawable.superin_ic_storefront),
                            contentDescription = null,
                            tint = tint,
                        )
                        Text(
                            stringResource(R.string.chat_browse_store),
                            style = MaterialTheme.typography.titleSmall,
                            color = tint,
                        )
                    }
                }
            }
        }
    }
}

@Preview(name = "Apps sheet", showBackground = true, widthDp = 360, heightDp = 640)
@Preview(name = "Apps sheet, dark", showBackground = true, widthDp = 360, heightDp = 640, uiMode = UI_MODE_NIGHT_YES)
@Composable
private fun ChatAppsSheetPreview() = SuperinTheme {
    Surface {
        ChatAppsSheet(PREVIEW_BUNDLED.values.take(2).toList(), PREVIEW_BUNDLED, PREVIEW_APPS, false, { _, _ ->
        }, {}, {})
    }
}

@Preview(name = "Apps sheet, empty", showBackground = true, widthDp = 360, heightDp = 640)
@Preview(
    name = "Apps sheet, empty, dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 640,
    uiMode = UI_MODE_NIGHT_YES,
)
@Composable
private fun ChatAppsSheetEmptyPreview() = SuperinTheme {
    Surface { ChatAppsSheet(emptyList(), emptyMap(), emptyList(), false, { _, _ -> }, {}, {}) }
}
