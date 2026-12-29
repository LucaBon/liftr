package com.liftr.ui.screens.workout

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.liftr.R
import com.liftr.ui.common.formatKg
import com.liftr.ui.common.label
import com.liftr.ui.components.VelocityLossStrip
import com.liftr.ui.components.common.pressScale
import com.liftr.ui.theme.VbtStopAlert

/** The bottom panel while a set is recorded: which set it is, and Stop. */
@Composable
fun RecordingPanel(
    state: WorkoutState,
    onDismissAlert: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    WorkoutBottomPanel(
        modifier = modifier,
        pinned = { StopButton(analyzes = state.isVideoRecording, onStop = onStop) }
    ) {
        // Velocity-loss strip (peripheral, above controls).
        // Only visible from rep 2 onwards when VBT tracking is on.
        // Real-time only: a filmed set has no live velocity.
        if (!state.isVideoRecording) {
            VelocityLossStrip(
                velocityLossState = state.velocityLossState,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Velocity-loss stop alert: non-modal toast above the Stop button. Slides in when the
        // threshold is crossed and can be dismissed so it stops covering the preview.
        AnimatedVisibility(
            visible = !state.isVideoRecording &&
                state.velocityLossState.shouldStop &&
                !state.velocityLossAlertDismissed,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut()
        ) {
            VelocityLossStopAlert(
                thresholdPercent = (state.velocityLossState.threshold * 100).toInt(),
                onDismiss = onDismissAlert,
                modifier = Modifier.fillMaxWidth()
            )
        }

        WorkoutInfoChip(
            exerciseName = state.selectedExercise.label(),
            weight = state.weight.value.takeIf { state.selectedExercise.hasExternalLoad() },
            targetReps = state.targetReps.value
        )
    }
}

@Composable
private fun StopButton(analyzes: Boolean, onStop: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    Button(
        onClick = onStop,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .pressScale(interactionSource),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
        interactionSource = interactionSource
    ) {
        Text(stringResource(if (analyzes) R.string.stop_and_analyze else R.string.stop_recording))
    }
}

@Composable
fun WorkoutInfoChip(
    exerciseName: String,
    weight: Float?,
    targetReps: Int,
    modifier: Modifier = Modifier
) {
    Text(
        text = exerciseName + (weight?.let { " \u00B7 ${formatKg(it)}" } ?: "") + " \u00B7 " +
            pluralStringResource(R.plurals.reps_count, targetReps, targetReps),
        style = MaterialTheme.typography.labelLarge,
        color = Color.White,
        modifier = modifier
            .background(
                Color.Black.copy(alpha = 0.6f),
                RoundedCornerShape(20.dp)
            )
            .padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

@Composable
fun VelocityLossStopAlert(
    thresholdPercent: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .background(VbtStopAlert.copy(alpha = 0.95f), RoundedCornerShape(12.dp))
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.vbt_stop_alert_title, thresholdPercent),
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.vbt_stop_alert_message),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.9f)
            )
        }
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.content_desc_dismiss),
                tint = Color.White
            )
        }
    }
}
