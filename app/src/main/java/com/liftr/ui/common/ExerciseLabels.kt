package com.liftr.ui.common

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.liftr.R
import com.liftr.domain.model.CatchType
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.Set
import com.liftr.domain.value.MetersPerSecond
import java.util.Locale

/** Localized name of the exercise, for display. */
@get:StringRes
val ExerciseType.labelRes: Int
    get() = when (this) {
        ExerciseType.FRONT_SQUAT -> R.string.exercise_front_squat
        ExerciseType.BACK_SQUAT -> R.string.exercise_back_squat
        ExerciseType.AIR_SQUAT -> R.string.exercise_air_squat
        ExerciseType.BENCH_PRESS -> R.string.exercise_bench_press
        ExerciseType.DEADLIFT -> R.string.exercise_deadlift
        ExerciseType.CLEAN -> R.string.exercise_clean
        ExerciseType.SNATCH -> R.string.exercise_snatch
        ExerciseType.VERTICAL_JUMP -> R.string.exercise_vertical_jump
        ExerciseType.LOADED_JUMP -> R.string.exercise_loaded_jump
        ExerciseType.APPROACH_JUMP -> R.string.exercise_approach_jump
    }

@Composable
fun ExerciseType.label(): String = stringResource(labelRes)

/** Name of the score's depth part: a deadlift has no depth, so it scores its lockout there. */
@get:StringRes
val ExerciseType.depthPartLabelRes: Int
    get() = if (this == ExerciseType.DEADLIFT) R.string.score_part_lockout else R.string.set_summary_depth_header

/** Localized name of how the bar was caught. */
@Composable
fun CatchType.label(): String = stringResource(
    when (this) {
        CatchType.MUSCLE -> R.string.catch_muscle
        CatchType.POWER -> R.string.catch_power
        CatchType.SQUAT -> R.string.catch_squat
    }
)

/** "3 power, 1 muscle": reps per catch type. */
@Composable
fun Map<CatchType, Int>.catchCountsText(): String =
    entries.map { (type, count) -> "$count ${type.label().lowercase()}" }.joinToString(", ")

/** The set's custom name for manual entries, otherwise the localized exercise name. */
@Composable
fun Set.label(): String = exerciseName ?: exerciseType.label()

/** A mean or peak velocity for a stat tile: "0.52 m/s", or "-" when nothing was measured. */
fun formatVelocity(velocity: MetersPerSecond): String =
    if (velocity.value > 0f) "%.2f m/s".format(velocity.value) else "-"

/**
 * One-line description of a set for workout lists: load, reps and velocity, best height
 * for jumps, or load, reps and notes for a manual set, which measured no velocity.
 */
@Composable
fun Set.summaryLine(setNumber: Int): String {
    // Snatch and clean reps also say how the bar was caught.
    val catches = reps.mapNotNull { it.catchType }.groupingBy { it }.eachCount().toSortedMap(compareBy { it.ordinal })
    return summaryText(
        LocalContext.current.resources,
        setNumber,
        label(),
        if (catches.isEmpty()) null else catches.catchCountsText()
    )
}

/**
 * The text of [summaryLine] once the localized pieces are known. Its numbers have a dot in
 * every language, like the loads next to them (see [formatKg]).
 */
internal fun Set.summaryText(resources: Resources, setNumber: Int, label: String, catchText: String?): String {
    val count = completedReps.value
    val reps = resources.getQuantityString(R.plurals.reps_count, count, count)
    val height = jumpHeight
    val parts = when {
        isManual -> listOf("${formatKg(weight.value)} x $reps", notes)
        exerciseType.isJumpExercise() && height != null -> listOf(
            resources.getQuantityString(R.plurals.jumps_count, count, count),
            if (exerciseType == ExerciseType.LOADED_JUMP) formatKg(weight.value) else "",
            resources.getString(R.string.set_line_best_jump, "%.0f".format(Locale.ROOT, height.value * 100))
        )
        else -> listOf(
            "${formatKg(weight.value)} x $reps",
            resources.getString(R.string.set_line_average_speed, "%.2f".format(Locale.ROOT, avgVelocity.value)),
            catchText.orEmpty()
        )
    }
    return resources.getString(R.string.set_line_title, setNumber, label) + " - " +
        parts.filter { it.isNotBlank() }.joinToString(" \u00B7 ")
}
