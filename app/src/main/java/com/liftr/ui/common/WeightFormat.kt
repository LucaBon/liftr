package com.liftr.ui.common

import java.math.BigDecimal
import java.math.RoundingMode

private const val MAX_DECIMALS = 2

private const val MAX_WEIGHT_KG = 1000f

// Digits with at most one separator and at most 2 decimals: "5", "5.", ".5", "52,25".
private val WEIGHT_TEXT = Regex("""\d+(?:[.,]\d{0,2})?|[.,]\d{1,2}""")

/**
 * Parses a typed weight. Accepts a comma or a dot as decimal separator (the keyboard
 * locale decides which one the user gets), ignores surrounding spaces. Strict: only
 * digits and one separator, at most 2 decimals, at most 1000 kg. Returns null for empty,
 * malformed (signs, exponents, suffixes, thousands separators), or out of range text.
 */
fun parseWeightKg(text: String): Float? {
    val trimmed = text.trim()
    if (!WEIGHT_TEXT.matches(trimmed)) return null
    return trimmed.replace(',', '.').toFloatOrNull()?.takeIf { it <= MAX_WEIGHT_KG }
}

/**
 * Whether a weight field shows its error state. Invalid text is always an error; blank
 * text is one only after the athlete edited the field (a fresh, untouched field is empty
 * without being wrong, a cleared one silently keeps the previous weight).
 */
fun weightFieldHasError(text: String, edited: Boolean): Boolean =
    if (text.isBlank()) edited else parseWeightKg(text) == null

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
