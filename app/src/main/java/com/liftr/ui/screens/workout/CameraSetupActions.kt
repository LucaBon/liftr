package com.liftr.ui.screens.workout

import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.TempoPrescription

/** What the controls of [CameraSetupPanel] do. */
data class CameraSetupActions(
    val onToggleMode: () -> Unit = {},
    val onExerciseSelected: (ExerciseType) -> Unit = {},
    val onWeightChanged: (Float) -> Unit = {},
    val onTargetRepsChanged: (Int) -> Unit = {},
    val onTempoModeChanged: (Boolean) -> Unit = {},
    val onTempoChanged: (TempoPrescription) -> Unit = {},
    val onImportVideo: () -> Unit = {},
    val onStart: () -> Unit = {}
)
