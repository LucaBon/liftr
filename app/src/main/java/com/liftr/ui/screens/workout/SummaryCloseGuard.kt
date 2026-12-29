package com.liftr.ui.screens.workout

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.liftr.R
import kotlinx.coroutines.launch

/** The summary's sheet state, and the close request that asks first when a video would be lost. */
@OptIn(ExperimentalMaterial3Api::class)
class SummaryCloseGuard(val sheetState: SheetState, val requestClose: () -> Unit)

/**
 * Closing the summary deletes its video. While [videoAtRisk], every way of closing it asks
 * whether to save the video first. A swipe has already hidden the sheet when the question
 * comes up, so the answers that do not close the summary bring it back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberSummaryCloseGuard(
    videoAtRisk: Boolean,
    onSaveAndClose: () -> Unit,
    onClose: () -> Unit
): SummaryCloseGuard {
    // Opened in full: half of it would hide the thing to correct and the close button.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    val backToSummary: () -> Unit = {
        asking = false
        scope.launch { if (!sheetState.isVisible) sheetState.show() }
    }

    if (asking) {
        AlertDialog(
            onDismissRequest = backToSummary,
            title = { Text(stringResource(R.string.video_unsaved_title)) },
            text = { Text(stringResource(R.string.video_unsaved_message)) },
            confirmButton = {
                TextButton(onClick = {
                    // Shown while the copy runs: if it fails, the video is still there.
                    backToSummary()
                    onSaveAndClose()
                }) {
                    Text(stringResource(R.string.video_unsaved_save))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    asking = false
                    onClose()
                }) {
                    Text(
                        text = stringResource(R.string.video_unsaved_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        )
    }
    return SummaryCloseGuard(sheetState) { if (videoAtRisk) asking = true else onClose() }
}
