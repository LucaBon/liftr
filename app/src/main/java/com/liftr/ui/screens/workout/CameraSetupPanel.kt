package com.liftr.ui.screens.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.liftr.R
import com.liftr.domain.model.ExerciseType
import com.liftr.ui.common.label
import com.liftr.ui.components.TempoInputWidget
import com.liftr.ui.components.common.ExpandableHeader
import com.liftr.ui.components.common.pressScale
import com.liftr.ui.theme.Spacing

/**
 * The panel at the bottom of the workout screen. [content] scrolls when there is no room for all
 * of it; [pinned], the main button, never leaves the screen.
 */
@Composable
fun WorkoutBottomPanel(
    modifier: Modifier = Modifier,
    pinned: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            content = content
        )
        pinned()
    }
}

/**
 * What to set before a set is filmed: exercise, weight and reps. The rest waits under "Options",
 * and how to film is one line, so that most of the screen is left to the camera picture, where
 * the athlete has to fit.
 */
@Composable
fun CameraSetupPanel(
    state: WorkoutState,
    highSpeedMissing: Boolean,
    actions: CameraSetupActions,
    modifier: Modifier = Modifier
) {
    WorkoutBottomPanel(
        modifier = modifier,
        pinned = { StartButton(state, actions.onStart) }
    ) {
        EntryModeChips(manual = false, onToggle = actions.onToggleMode)
        FilmingHint(
            frontViewDetected = state.cameraViewWarning,
            exercise = state.selectedExercise,
            mode = state.analysisMode,
            highSpeedMissing = highSpeedMissing,
            onImport = actions.onImportVideo
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f), RoundedCornerShape(16.dp))
        ) {
            WorkoutSetupPanel(
                selectedExercise = state.selectedExercise,
                weight = state.weight.value,
                targetReps = state.targetReps.value,
                onExerciseSelected = actions.onExerciseSelected,
                onWeightChanged = actions.onWeightChanged,
                onTargetRepsChanged = actions.onTargetRepsChanged
            )
            SetupOptions(state, actions)
        }
    }
}

/** Tempo and video import, closed by default. A tempo that is on is named on the closed row. */
@Composable
private fun SetupOptions(state: WorkoutState, actions: CameraSetupActions) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    ExpandableHeader(
        title = stringResource(R.string.setup_options),
        detail = if (state.tempoModeEnabled) {
            stringResource(R.string.setup_options_tempo, state.tempoPrescription.toDisplayString())
        } else null,
        expanded = expanded,
        onToggle = { expanded = !expanded },
        modifier = Modifier.padding(horizontal = PANEL_PADDING)
    )
    if (!expanded) return
    Column(modifier = Modifier.padding(horizontal = PANEL_PADDING).padding(bottom = PANEL_PADDING)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = state.tempoModeEnabled,
                    role = Role.Switch,
                    onValueChange = actions.onTempoModeChanged
                )
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Text(
                text = stringResource(R.string.tempo_mode_enabled),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f)
            )
            Switch(checked = state.tempoModeEnabled, onCheckedChange = null)
        }
        if (state.tempoModeEnabled) {
            TempoInputWidget(
                prescription = state.tempoPrescription,
                onPrescriptionChanged = actions.onTempoChanged,
                modifier = Modifier.padding(vertical = Spacing.sm)
            )
        }
        // The import is analyzed as the exercise selected above: say which.
        TextButton(onClick = actions.onImportVideo) {
            Text(stringResource(R.string.import_video_as, state.selectedExercise.label()))
        }
    }
}

@Composable
private fun StartButton(state: WorkoutState, onStart: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    Button(
        onClick = onStart,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .pressScale(interactionSource),
        interactionSource = interactionSource
    ) {
        Text(
            when {
                state.countdownSecondsLeft != null -> stringResource(R.string.countdown_cancel)
                state.analysisMode == AnalysisMode.POST_EXERCISE -> stringResource(R.string.start_recording) + " \u25CF"
                else -> stringResource(R.string.start_recording)
            }
        )
    }
}

/**
 * One line on how to film, which opens the whole explanation. While the camera sees the athlete
 * from the front it gives way to the warning, in full: that set would be measured wrong.
 */
@Composable
fun FilmingHint(
    frontViewDetected: Boolean,
    exercise: ExerciseType,
    mode: AnalysisMode,
    highSpeedMissing: Boolean,
    onImport: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showHelp by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val background = if (frontViewDetected) colors.errorContainer else colors.surface
    val textColor = if (frontViewDetected) colors.onErrorContainer else colors.onSurface
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(background.copy(alpha = 0.92f))
            .clickable(role = Role.Button) { showHelp = true }
            .heightIn(min = 48.dp)
            .padding(horizontal = PANEL_PADDING, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        Text(
            text = stringResource(
                when {
                    frontViewDetected && exercise.isJumpExercise() -> R.string.jump_front_view_warning
                    frontViewDetected -> R.string.lift_front_view_warning
                    highSpeedMissing -> R.string.filming_hint_slow_motion
                    exercise == ExerciseType.BENCH_PRESS -> R.string.filming_hint_bench
                    else -> R.string.filming_hint_side
                }
            ),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (frontViewDetected) FontWeight.SemiBold else FontWeight.Normal,
            color = textColor,
            modifier = Modifier.weight(1f)
        )
        Icon(
            Icons.AutoMirrored.Filled.HelpOutline,
            contentDescription = stringResource(R.string.filming_help_title),
            tint = if (frontViewDetected) textColor else colors.primary
        )
    }
    if (showHelp) {
        FilmingHelpDialog(exercise, mode, highSpeedMissing, onImport, onDismiss = { showHelp = false })
    }
}

/** How a set is filmed and what happens to it; for fast lifts also where slow motion comes from. */
@Composable
private fun FilmingHelpDialog(
    exercise: ExerciseType,
    mode: AnalysisMode,
    highSpeedMissing: Boolean,
    onImport: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.filming_help_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                Text(stringResource(exercise.sideViewHintRes()))
                Text(
                    stringResource(
                        if (mode == AnalysisMode.POST_EXERCISE) R.string.analysis_mode_post_subtitle
                        else R.string.analysis_mode_realtime_subtitle
                    )
                )
                if (highSpeedMissing) Text(stringResource(R.string.high_speed_unavailable_hint))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.filming_help_close)) } },
        dismissButton = if (highSpeedMissing) {
            {
                TextButton(onClick = {
                    onDismiss()
                    onImport()
                }) { Text(stringResource(R.string.import_video)) }
            }
        } else null
    )
}

private fun ExerciseType.sideViewHintRes(): Int = when {
    this == ExerciseType.APPROACH_JUMP -> R.string.jump_approach_side_view_hint
    isJumpExercise() -> R.string.jump_side_view_hint
    this == ExerciseType.BENCH_PRESS -> R.string.bench_side_view_hint
    else -> R.string.lift_side_view_hint
}

private val PANEL_PADDING = Spacing.sm + Spacing.xs
