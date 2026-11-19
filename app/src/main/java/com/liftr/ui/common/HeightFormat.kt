package com.liftr.ui.common

import kotlin.math.roundToInt

private const val CM_PER_M = 100f
private const val TENTHS = 10f

/**
 * Meters to the text of a centimetre field: rounded to 0.1 cm, no trailing ".0"
 * (1.755 m shows "175.5", 1.80 m shows "180"). Rounding, not truncating, because
 * a float32 height such as 1.06 m is 105.99999 cm.
 * A non finite input gives an empty field.
 */
fun formatCm(meters: Float): String {
    if (!meters.isFinite()) return ""
    val cm = (meters * CM_PER_M * TENTHS).roundToInt() / TENTHS
    return if (cm == cm.roundToInt().toFloat()) cm.roundToInt().toString() else cm.toString()
}
