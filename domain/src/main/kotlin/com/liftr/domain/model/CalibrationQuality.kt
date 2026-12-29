package com.liftr.domain.model

import kotlinx.serialization.Serializable

/**
 * Represents the quality of the current calibration based on body visibility
 */
@Serializable
enum class CalibrationQuality {
    /** Full body visible (head to ankles) - optimal calibration */
    OPTIMAL,

    /** Partial body visible (torso or legs only) - estimated calibration */
    ESTIMATED,

    /** No valid body segments detected - using stored fallback */
    FALLBACK,

    /** No calibration data available */
    NONE;

    fun shouldShowWarning(): Boolean = this != OPTIMAL
}
