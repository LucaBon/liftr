package com.liftr.ui.common

import android.content.res.Resources
import com.liftr.R

/** The built-in suggestions, which are stored in English, and their names in the app's language. */
internal val ACCESSORY_NAMES: Map<String, Int> = mapOf(
    "Barbell Curl" to R.string.accessory_barbell_curl,
    "Dumbbell Curl" to R.string.accessory_dumbbell_curl,
    "Hammer Curl" to R.string.accessory_hammer_curl,
    "Lat Pulldown" to R.string.accessory_lat_pulldown,
    "Cable Row" to R.string.accessory_cable_row,
    "Dumbbell Row" to R.string.accessory_dumbbell_row,
    "Dumbbell Press" to R.string.accessory_dumbbell_press,
    "Overhead Press" to R.string.accessory_overhead_press,
    "Lateral Raise" to R.string.accessory_lateral_raise,
    "Tricep Extension" to R.string.accessory_tricep_extension,
    "Tricep Pushdown" to R.string.accessory_tricep_pushdown,
    "Leg Press" to R.string.accessory_leg_press,
    "Leg Curl" to R.string.accessory_leg_curl,
    "Leg Extension" to R.string.accessory_leg_extension,
    "Calf Raise" to R.string.accessory_calf_raise,
    "Romanian Deadlift" to R.string.accessory_romanian_deadlift,
    "Hip Thrust" to R.string.accessory_hip_thrust,
    "Face Pull" to R.string.accessory_face_pull,
    "Pull Up" to R.string.accessory_pull_up,
    "Dip" to R.string.accessory_dip
)

/**
 * [names] as they are suggested to the athlete: the built-in ones in the app's language, those
 * the athlete typed as they are. A name that is in the list twice, stored and translated, is
 * suggested once.
 */
fun suggestedExerciseNames(names: List<String>, resources: Resources): List<String> =
    names.map { name -> ACCESSORY_NAMES[name]?.let { resources.getString(it) } ?: name }
        .distinctBy { it.lowercase() }
