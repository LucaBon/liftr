package com.liftr.ui.common

import java.math.BigDecimal
import java.math.RoundingMode

private const val MAX_DECIMALS = 2

/**
 * Parses a typed weight. Accepts a comma or a dot as decimal separator (the keyboard
 * locale decides which one the user gets), ignores surrounding spaces. Returns null for
 * empty, malformed, negative or non finite text.
 */
fun parseWeightKg(text: String): Float? =
    text.trim().replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() && it >= 0f }

/**
 * Plain number for a weight: at most 2 decimals, no trailing zeros, never scientific
 * notation. Always uses a dot: the output is built with BigDecimal, not with the default
 * locale, so it is the same on every phone. Non finite values print as "0".
 */
private fun plainWeight(kg: Float): String {
    if (!kg.isFinite()) return "0"
    return BigDecimal(kg.toString())
        .setScale(MAX_DECIMALS, RoundingMode.HALF_UP)
        .stripTrailingZeros()
        .toPlainString()
}

/** "102.5 kg", "100 kg". */
fun formatKg(kg: Float): String = "${plainWeight(kg)} kg"

/** Initial text for a weight field: the plain number, empty for zero. */
fun formatWeightInput(kg: Float): String = if (kg > 0f) plainWeight(kg) else ""
