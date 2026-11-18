package com.liftr.domain.calculator

import com.liftr.domain.exercise.ExerciseThresholds
import com.liftr.domain.model.JumpMechanics
import kotlin.math.sqrt

/**
 * Push-off mechanics of a jump [jumpHeightM] high, pushed off over
 * [pushOffM], by a system of [systemMassKg]. Null when any input is
 * missing or not positive, or when the push-off is outside
 * [ExerciseThresholds.Jump.MIN_PUSH_OFF_M]..[ExerciseThresholds.Jump.MAX_PUSH_OFF_M]:
 * no number beats a wrong one.
 */
fun JumpMechanics.Companion.of(jumpHeightM: Float, pushOffM: Float, systemMassKg: Float): JumpMechanics? {
    if (jumpHeightM <= 0f || systemMassKg <= 0f) return null
    if (pushOffM !in ExerciseThresholds.Jump.MIN_PUSH_OFF_M..ExerciseThresholds.Jump.MAX_PUSH_OFF_M) return null
    val force = systemMassKg * JumpMechanics.G * (jumpHeightM / pushOffM + 1f)
    val velocity = sqrt(JumpMechanics.G * jumpHeightM / 2f)
    return JumpMechanics(pushOffM, force, velocity, force * velocity, systemMassKg)
}
