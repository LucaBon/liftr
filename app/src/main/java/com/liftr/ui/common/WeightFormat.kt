package com.liftr.ui.common

import java.math.BigDecimal
import java.math.RoundingMode

private const val MAX_DECIMALS = 2

private const val MAX_WEIGHT_KG = 1000f

private const val TENTHS = 10f

private fun decimalPattern(maxDecimals: Int) =
    Regex("""\d+(?:[.,]\d{0,$maxDecimals})?|[.,]\d{1,$maxDecimals}""")

private val DEFAULT_PATTERN = decimalPattern(MAX_DECIMALS)

/**
 * Parses a typed decimal. Accepts a comma or a dot as separator (the keyboard locale
 * decides which one the user gets), ignores surrounding spaces. Strict: only digits and
 * one separator, at most [maxDecimals] decimals ("5", "5.", ".5", "52,25"). Returns null
 * for empty, malformed (signs, exponents, suffixes, thousands separators) or non finite
 * text. No range check: the caller owns the limits.
 */
fun parseDecimal(text: String, maxDecimals: Int = MAX_DECIMALS): Float? {
    require(maxDecimals >= 1) { "maxDecimals must be at least 1, was $maxDecimals" }
    val trimmed = text.trim()
    val pattern = if (maxDecimals == MAX_DECIMALS) DEFAULT_PATTERN else decimalPattern(maxDecimals)
    if (!pattern.matches(trimmed)) return null
    return trimmed.replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() }
}

/**
 * Parses a typed weight: [parseDecimal] with at most 2 decimals and at most 1000 kg.
 * Returns null for empty, malformed or out of range text.
 */
fun parseWeightKg(text: String): Float? = parseDecimal(text)?.takeIf { it <= MAX_WEIGHT_KG }

/** Parses a typed rep target: a whole number from 1 up, or null (blank, zero, signs, other text). */
fun parseTargetReps(text: String): Int? =
    text.trim().takeIf { t -> t.all { it.isDigit() } }?.toIntOrNull()?.takeIf { it >= 1 }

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

/**
 * "142.4 kg": an estimate (a regression result), rounded to 0.1 kg so it does not claim
 * more precision than it has. Same locale-independent text as [formatKg].
 */
fun formatEstimatedKg(kg: Float): String =
    if (kg.isFinite()) formatKg(Math.round(kg * TENTHS) / TENTHS) else formatKg(kg)

/** Initial text for a weight field: the plain number, empty for zero. */
fun formatWeightInput(kg: Float): String = if (kg > 0f) plainWeight(kg) else ""
