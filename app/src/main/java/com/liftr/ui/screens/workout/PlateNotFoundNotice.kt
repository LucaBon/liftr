package com.liftr.ui.screens.workout

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.liftr.R
import com.liftr.ui.components.OverlayCoordinateTransform
import com.liftr.ui.theme.Spacing
import java.io.File

/** Says the speeds are estimated (the plate was not found) and offers the tap fallback while the recording is kept. */
@Composable
fun PlateNotFoundNotice(
    plateReanalysis: PlateReanalysis?,
    loadPlateFrame: suspend (String) -> Bitmap?,
    onPlateTapped: (Pair<Float, Float>) -> Unit
) {
    var showTapDialog by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(
                if (plateReanalysis?.tapped == true) R.string.set_summary_bar_still_estimated_hint
                else R.string.set_summary_bar_estimated_hint
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (plateReanalysis != null && File(plateReanalysis.videoPath).exists()) {
            TextButton(onClick = { showTapDialog = true }) {
                Text(stringResource(R.string.set_summary_tap_plate))
            }
        }
    }
    if (showTapDialog && plateReanalysis != null) {
        TapPlateDialog(
            videoPath = plateReanalysis.videoPath,
            loadFrame = loadPlateFrame,
            onTap = { seed ->
                showTapDialog = false
                onPlateTapped(seed)
            },
            onDismiss = { showTapDialog = false }
        )
    }
}

/** The first decoded frame, shown fitted; a tap becomes normalized frame coordinates. */
@Composable
private fun TapPlateDialog(
    videoPath: String,
    loadFrame: suspend (String) -> Bitmap?,
    onTap: (Pair<Float, Float>) -> Unit,
    onDismiss: () -> Unit
) {
    var frame by remember(videoPath) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(videoPath) { mutableStateOf(false) }
    LaunchedEffect(videoPath) {
        val loaded = loadFrame(videoPath)
        frame = loaded
        failed = loaded == null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tap_plate_dialog_title)) },
        text = {
            Column {
                Text(
                    text = stringResource(
                        if (failed) R.string.tap_plate_frame_failed else R.string.tap_plate_dialog_hint
                    ),
                    style = MaterialTheme.typography.bodySmall
                )
                frame?.let { bitmap ->
                    Spacer(modifier = Modifier.height(Spacing.sm))
                    var boxSize by remember { mutableStateOf(IntSize.Zero) }
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 480.dp)
                            .onSizeChanged { boxSize = it }
                            .pointerInput(bitmap) {
                                detectTapGestures { tap ->
                                    val scaling = OverlayCoordinateTransform.calculateScaling(
                                        bitmap.width, bitmap.height,
                                        boxSize.width.toFloat(), boxSize.height.toFloat(), 0
                                    )
                                    val (x, y) = OverlayCoordinateTransform.fromCanvasOffset(tap.x, tap.y, scaling)
                                    // Taps on the letterbox bars are not on the frame.
                                    if (x in 0f..1f && y in 0f..1f) onTap(Pair(x, y))
                                }
                            }
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}
