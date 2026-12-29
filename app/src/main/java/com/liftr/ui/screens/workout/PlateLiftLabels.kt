package com.liftr.ui.screens.workout

import androidx.annotation.StringRes
import com.liftr.R
import com.liftr.domain.model.ExerciseType

/** The rest at the turnaround of a plate-tracked lift, named for the lift. */
@StringRes
fun ExerciseType.pauseLabelRes(): Int = when (this) {
    ExerciseType.BENCH_PRESS -> R.string.pause_label_chest
    ExerciseType.DEADLIFT -> R.string.pause_label_floor
    else -> R.string.pause_label_bottom
}

/** Average speed of the way up: a deadlift's is the pull. */
@StringRes
fun ExerciseType.concentricMeanHeaderRes(): Int =
    if (this == ExerciseType.DEADLIFT) R.string.speed_pull_average else R.string.speed_up_average

/** Highest speed of the way up. */
@StringRes
fun ExerciseType.concentricPeakHeaderRes(): Int =
    if (this == ExerciseType.DEADLIFT) R.string.speed_pull_fastest else R.string.speed_up_fastest

/** Average speed of the way down. */
@StringRes
fun ExerciseType.eccentricHeaderRes(): Int =
    if (this == ExerciseType.DEADLIFT) R.string.speed_lowering_average else R.string.speed_down_average
