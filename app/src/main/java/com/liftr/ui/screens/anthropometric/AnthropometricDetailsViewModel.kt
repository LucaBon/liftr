package com.liftr.ui.screens.anthropometric

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.liftr.R
import com.liftr.domain.model.AnthropometricData
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.repository.CalibrationRepository
import com.liftr.ui.common.formatCm
import com.liftr.ui.common.formatWeightInput
import com.liftr.ui.common.parseDecimal
import com.liftr.ui.common.warningRes
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

@HiltViewModel
class AnthropometricDetailsViewModel @Inject constructor(
    private val calibrationRepository: CalibrationRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(AnthropometricDetailsState())
    val uiState: StateFlow<AnthropometricDetailsState> = _uiState.asStateFlow()

    init {
        loadAnthropometricData()
    }

    /**
     * The measurements can change while this screen waits behind the camera or the height one.
     * New ones replace what was typed here; coming back without new ones leaves it alone.
     */
    private fun loadAnthropometricData() {
        viewModelScope.launch {
            calibrationRepository.getCalibrationData().distinctUntilChanged().collect(::show)
        }
    }

    private fun show(calibrationData: CalibrationData?) {
        val anthropometricData = calibrationData?.anthropometricData
        val savedHeightCm = calibrationData?.let { formatCm(it.userHeight) }
        if (anthropometricData == null) {
            _uiState.value = AnthropometricDetailsState(savedHeightCm = savedHeightCm)
        } else if (anthropometricData != _uiState.value.originalData) {
            // Convert measurements to centimeters for user display
            val outOfRange = storedOutOfRange(anthropometricData)
            _uiState.value = AnthropometricDetailsState(
                savedHeightCm = savedHeightCm,
                userHeight = formatCm(anthropometricData.userHeight),
                neckHeight = formatCm(anthropometricData.getNeckHeight()),
                torsoHeight = formatCm(anthropometricData.getTorsoHeight()),
                upperLegHeight = formatCm(anthropometricData.getUpperLegHeight()),
                lowerLegHeight = formatCm(anthropometricData.getLowerLegHeight()),
                shoulderWidth = formatCm(anthropometricData.getShoulderWidth()),
                hipWidth = formatCm(anthropometricData.getHipWidth()),
                upperArmLength = formatCm(anthropometricData.getUpperArmLength()),
                forearmLength = formatCm(anthropometricData.getForearmLength()),
                thighLength = formatCm(anthropometricData.getThighLength()),
                shinLength = formatCm(anthropometricData.getShinLength()),
                userWeight = anthropometricData.userWeight?.let { formatWeightInput(it) } ?: "",
                hasData = true,
                captureQuality = anthropometricData.captureQuality,
                alignmentWarning = anthropometricData.alignmentIssue?.warningRes
                    ?: R.string.alignment_warning_generic.takeIf { anthropometricData.alignmentMessage != null },
                originalData = anthropometricData,
                storedOutOfRange = outOfRange,
                hints = outOfRange
            )
        }
    }

    /** Applies a text edit and recomputes the visible errors and the stored-value hints. */
    private fun edit(change: (AnthropometricDetailsState) -> AnthropometricDetailsState) {
        _uiState.update { change(it).refreshed() }
    }

    /** The field lost focus once: its blank or out of range text may now show its error. */
    fun onFieldFocusLost(field: BodyField) {
        _uiState.update { it.copy(touched = it.touched + field).refreshed() }
    }

    fun onUserHeightChanged(value: String) {
        edit { it.copy(userHeight = value) }
    }

    fun onNeckHeightChanged(value: String) {
        edit { it.copy(neckHeight = value) }
    }

    fun onTorsoHeightChanged(value: String) {
        edit { it.copy(torsoHeight = value) }
    }

    fun onUpperLegHeightChanged(value: String) {
        edit { it.copy(upperLegHeight = value) }
    }

    fun onLowerLegHeightChanged(value: String) {
        edit { it.copy(lowerLegHeight = value) }
    }

    fun onShoulderWidthChanged(value: String) {
        edit { it.copy(shoulderWidth = value) }
    }

    fun onHipWidthChanged(value: String) {
        edit { it.copy(hipWidth = value) }
    }

    fun onUpperArmLengthChanged(value: String) {
        edit { it.copy(upperArmLength = value) }
    }

    fun onForearmLengthChanged(value: String) {
        edit { it.copy(forearmLength = value) }
    }

    fun onThighLengthChanged(value: String) {
        edit { it.copy(thighLength = value) }
    }

    fun onShinLengthChanged(value: String) {
        edit { it.copy(shinLength = value) }
    }

    fun onUserWeightChanged(value: String) {
        edit { it.copy(userWeight = value) }
    }

    fun onSave(onComplete: () -> Unit) {
        viewModelScope.launch {
            val state = _uiState.value
            val originalData = state.originalData ?: return@launch

            // An invalid field refuses the save: nothing is written and no old value is kept silently.
            // Every field counts as checked from the first tap on, so all errors show.
            val errors = measurementErrors(state)
            _uiState.update { it.copy(saveAttempted = true, fieldErrors = errors) }
            if (errors.isNotEmpty()) return@launch

            try {
                // Convert centimeters back to meters. An untouched field keeps the stored
                // height: the text is rounded to 0.1 cm and must not change the value.
                val userHeight = if (state.userHeight == formatCm(originalData.userHeight)) {
                    originalData.userHeight
                } else {
                    parseDecimal(state.userHeight)?.div(CM_PER_M) ?: return@launch
                }

                val updatedData = updatedFrom(state, originalData, userHeight)

                // Save to DataStore
                val result = calibrationRepository.saveAnthropometricData(updatedData)
                if (result.isSuccess) {
                    _uiState.value = _uiState.value.copy(errorMessage = null)
                    onComplete()
                } else {
                    Timber.e(result.exceptionOrNull(), "Saving body measurements failed")
                    _uiState.value = _uiState.value.copy(errorMessage = R.string.measure_save_failed)
                }
            } catch (e: Exception) {
                Timber.e(e, "Saving body measurements failed")
                _uiState.value = _uiState.value.copy(errorMessage = R.string.measure_save_failed)
            }
        }
    }

    private fun updatedFrom(
        state: AnthropometricDetailsState,
        originalData: AnthropometricData,
        userHeight: Float
    ): AnthropometricData {
        // A field whose text is unchanged keeps its stored ratio (the text is rounded to
        // 0.1 cm and must not leak back into the data). A changed text is centimetres.
        fun ratio(text: String, storedMeters: Float, storedRatio: Float): Float {
            val unchanged = text == formatCm(storedMeters)
            return when {
                unchanged && userHeight == originalData.userHeight -> storedRatio
                unchanged -> storedMeters / userHeight
                else -> ((parseDecimal(text)?.div(CM_PER_M)) ?: storedMeters) / userHeight
            }
        }
        val shownWeight = originalData.userWeight?.let { formatWeightInput(it) }.orEmpty()
        val userWeight = if (state.userWeight == shownWeight) {
            originalData.userWeight
        } else {
            parseDecimal(state.userWeight)
        }

        // Create updated anthropometric data with new ratios
        return AnthropometricData(
            headHeightRatio = originalData.headHeightRatio, // Keep original (not editable)
            neckHeightRatio = ratio(
                state.neckHeight, originalData.getNeckHeight(), originalData.neckHeightRatio
            ),
            torsoHeightRatio = ratio(
                state.torsoHeight, originalData.getTorsoHeight(), originalData.torsoHeightRatio
            ),
            upperLegHeightRatio = ratio(
                state.upperLegHeight, originalData.getUpperLegHeight(), originalData.upperLegHeightRatio
            ),
            lowerLegHeightRatio = ratio(
                state.lowerLegHeight, originalData.getLowerLegHeight(), originalData.lowerLegHeightRatio
            ),
            footHeightRatio = originalData.footHeightRatio, // Keep original (not editable)
            shoulderWidthRatio = ratio(
                state.shoulderWidth, originalData.getShoulderWidth(), originalData.shoulderWidthRatio
            ),
            hipWidthRatio = ratio(
                state.hipWidth, originalData.getHipWidth(), originalData.hipWidthRatio
            ),
            kneeWidthRatio = originalData.kneeWidthRatio, // Keep original (not editable)
            upperArmLengthRatio = ratio(
                state.upperArmLength, originalData.getUpperArmLength(), originalData.upperArmLengthRatio
            ),
            forearmLengthRatio = ratio(
                state.forearmLength, originalData.getForearmLength(), originalData.forearmLengthRatio
            ),
            thighLengthRatio = ratio(
                state.thighLength, originalData.getThighLength(), originalData.thighLengthRatio
            ),
            shinLengthRatio = ratio(
                state.shinLength, originalData.getShinLength(), originalData.shinLengthRatio
            ),
            userWeight = userWeight,
            userHeight = userHeight,
            captureTimestamp = System.currentTimeMillis(),
            captureQuality = originalData.captureQuality // Preserve original quality
        )
    }
}

data class AnthropometricDetailsState(
    val userHeight: String = "",
    val neckHeight: String = "",
    val torsoHeight: String = "",
    val upperLegHeight: String = "",
    val lowerLegHeight: String = "",
    val shoulderWidth: String = "",
    val hipWidth: String = "",
    val upperArmLength: String = "",
    val forearmLength: String = "",
    val thighLength: String = "",
    val shinLength: String = "",
    val userWeight: String = "",
    val hasData: Boolean = false,
    /** The height in use, also when nothing else was measured; null before it is known. */
    val savedHeightCm: String? = null,
    val captureQuality: com.liftr.domain.model.CalibrationQuality = com.liftr.domain.model.CalibrationQuality.NONE,
    @StringRes val alignmentWarning: Int? = null,
    val originalData: AnthropometricData? = null,
    /** String resource of the save failure sentence, null when there is none. */
    @StringRes val errorMessage: Int? = null,
    /** The errors to show now (see [visibleErrors]). */
    val fieldErrors: Map<BodyField, FieldError> = emptyMap(),
    /** Fields that lost focus once. */
    val touched: Set<BodyField> = emptySet(),
    /** The athlete tapped Save at least once: every error shows. */
    val saveAttempted: Boolean = false,
    /** Fields whose STORED value is out of range (computed when the screen loads). */
    val storedOutOfRange: Set<BodyField> = emptySet(),
    /** Non-blocking hints: stored out of range and the text still unchanged. */
    val hints: Set<BodyField> = emptySet()
)

/** The editable fields of the screen. */
enum class BodyField { HEIGHT, WEIGHT, NECK, TORSO, UPPER_LEG, LOWER_LEG, SHOULDER_WIDTH, HIP_WIDTH,
    UPPER_ARM, FOREARM, THIGH, SHIN }

/** Why a field's text is refused; the screen maps each to a message. */
enum class FieldError { NOT_A_NUMBER, HEIGHT_RANGE, WEIGHT_RANGE, SHOULDER_RANGE, NOT_POSITIVE, TOO_LONG_FOR_HEIGHT }

// Same rule as the calibration screen's height field.
private const val MIN_HEIGHT_CM = 100f
private const val MAX_HEIGHT_CM = 250f

// Body weight is optional; a human range, narrower than the 1000 kg the weight parser caps at.
private const val MIN_BODY_WEIGHT_KG = 20f
private const val MAX_BODY_WEIGHT_KG = 500f

// Same limits as the calibration screen's shoulder width (CalibrationViewModel, 20-80 cm); its
// literals are private to that file, so they are mirrored here.
private const val MIN_SHOULDER_CM = 20f
private const val MAX_SHOULDER_CM = 80f

// Loose on purpose: they catch typing errors (a 180 cm forearm), they are not anthropometric limits.
private const val MAX_WIDTH_FRACTION_OF_HEIGHT = 0.4f
private const val MAX_LENGTH_FRACTION_OF_HEIGHT = 0.5f

private const val CM_PER_M = 100f

private val SEGMENTS = listOf(
    BodyField.NECK, BodyField.TORSO, BodyField.UPPER_LEG, BodyField.LOWER_LEG, BodyField.SHOULDER_WIDTH,
    BodyField.HIP_WIDTH, BodyField.UPPER_ARM, BodyField.FOREARM, BodyField.THIGH, BodyField.SHIN
)

private fun AnthropometricDetailsState.textOf(field: BodyField): String = when (field) {
    BodyField.HEIGHT -> userHeight
    BodyField.WEIGHT -> userWeight
    BodyField.NECK -> neckHeight
    BodyField.TORSO -> torsoHeight
    BodyField.UPPER_LEG -> upperLegHeight
    BodyField.LOWER_LEG -> lowerLegHeight
    BodyField.SHOULDER_WIDTH -> shoulderWidth
    BodyField.HIP_WIDTH -> hipWidth
    BodyField.UPPER_ARM -> upperArmLength
    BodyField.FOREARM -> forearmLength
    BodyField.THIGH -> thighLength
    BodyField.SHIN -> shinLength
}

/** The stored length of a segment, in metres. */
private fun AnthropometricData.segmentMeters(field: BodyField): Float = when (field) {
    BodyField.NECK -> getNeckHeight()
    BodyField.TORSO -> getTorsoHeight()
    BodyField.UPPER_LEG -> getUpperLegHeight()
    BodyField.LOWER_LEG -> getLowerLegHeight()
    BodyField.SHOULDER_WIDTH -> getShoulderWidth()
    BodyField.HIP_WIDTH -> getHipWidth()
    BodyField.UPPER_ARM -> getUpperArmLength()
    BodyField.FOREARM -> getForearmLength()
    BodyField.THIGH -> getThighLength()
    BodyField.SHIN -> getShinLength()
    else -> 0f
}

private fun AnthropometricDetailsState.refreshed(): AnthropometricDetailsState {
    val original = originalData
    return copy(
        fieldErrors = visibleErrors(this),
        hints = if (original == null) emptySet() else storedOutOfRange.filterTo(mutableSetOf()) {
            textOf(it) == shownText(original, it)
        }
    )
}

/** The text the field showed when the screen loaded. */
private fun shownText(original: AnthropometricData, field: BodyField): String = when (field) {
    BodyField.HEIGHT -> formatCm(original.userHeight)
    BodyField.WEIGHT -> original.userWeight?.let { formatWeightInput(it) }.orEmpty()
    else -> formatCm(original.segmentMeters(field))
}

/**
 * The errors to show now. Malformed (non blank) text shows at once; a blank field, a range error
 * and a too long segment show after the field lost focus once or after a Save attempt, so typing
 * "185" does not flash an error at "1".
 */
internal fun visibleErrors(state: AnthropometricDetailsState): Map<BodyField, FieldError> =
    measurementErrors(state).filter { (field, error) ->
        state.saveAttempted || field in state.touched ||
            (error == FieldError.NOT_A_NUMBER && state.textOf(field).isNotBlank())
    }

/** The fields whose stored value is out of range: shown as a hint, never as a blocking error. */
internal fun storedOutOfRange(original: AnthropometricData): Set<BodyField> {
    val heightCm = original.userHeight * CM_PER_M
    val result = mutableSetOf<BodyField>()
    if (heightError(heightCm) != null) result += BodyField.HEIGHT
    original.userWeight?.takeIf { it > 0f }?.let { if (weightError(it) != null) result += BodyField.WEIGHT }
    val knownHeight = heightCm.takeIf { heightError(it) == null }
    for (field in SEGMENTS) {
        if (segmentError(field, original.segmentMeters(field) * CM_PER_M, knownHeight) != null) result += field
    }
    return result
}

/**
 * Every invalid field of [state] and why (see [visibleErrors] for the ones to show). An untouched
 * text is never checked on its own: it keeps the stored value. A changed text must be a plain
 * number within the field's limits: height 100-250 cm, body weight 20-500 kg (blank clears it),
 * a segment above 0 and within a fraction of the height (the typed one, else the stored one, else
 * 250 cm), the shoulder width 20-80 cm. A blank segment is an error, not "keep".
 */
internal fun measurementErrors(state: AnthropometricDetailsState): Map<BodyField, FieldError> {
    val original = state.originalData ?: return emptyMap()
    val errors = mutableMapOf<BodyField, FieldError>()

    val heightUnchanged = state.userHeight == formatCm(original.userHeight)
    val heightCm = if (heightUnchanged) original.userHeight * CM_PER_M else parseDecimal(state.userHeight)
    if (!heightUnchanged) heightError(heightCm)?.let { errors[BodyField.HEIGHT] = it }
    val knownHeight = heightCm?.takeIf { heightError(it) == null }

    if (state.userWeight != shownText(original, BodyField.WEIGHT) && state.userWeight.isNotBlank()) {
        weightError(parseDecimal(state.userWeight))?.let { errors[BodyField.WEIGHT] = it }
    }

    for (field in SEGMENTS) {
        val text = state.textOf(field)
        val stored = original.segmentMeters(field)
        val unchanged = text == formatCm(stored)
        if (unchanged && heightUnchanged) continue
        val cm = if (unchanged) stored * CM_PER_M else parseDecimal(text)
        segmentError(field, cm, knownHeight)?.let { errors[field] = it }
    }
    return errors
}

private fun heightError(cm: Float?): FieldError? = when {
    cm == null -> FieldError.NOT_A_NUMBER
    cm !in MIN_HEIGHT_CM..MAX_HEIGHT_CM -> FieldError.HEIGHT_RANGE
    else -> null
}

private fun weightError(kg: Float?): FieldError? = when {
    kg == null -> FieldError.NOT_A_NUMBER
    kg !in MIN_BODY_WEIGHT_KG..MAX_BODY_WEIGHT_KG -> FieldError.WEIGHT_RANGE
    else -> null
}

private fun segmentError(field: BodyField, cm: Float?, knownHeightCm: Float?): FieldError? {
    val fraction = if (field == BodyField.HIP_WIDTH) MAX_WIDTH_FRACTION_OF_HEIGHT else MAX_LENGTH_FRACTION_OF_HEIGHT
    return when {
        cm == null -> FieldError.NOT_A_NUMBER
        cm <= 0f -> FieldError.NOT_POSITIVE
        field == BodyField.SHOULDER_WIDTH ->
            if (cm in MIN_SHOULDER_CM..MAX_SHOULDER_CM) null else FieldError.SHOULDER_RANGE
        cm > (knownHeightCm ?: MAX_HEIGHT_CM) * fraction -> FieldError.TOO_LONG_FOR_HEIGHT
        else -> null
    }
}
