package com.liftr.ui.screens.anthropometric

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.liftr.domain.model.AnthropometricData
import com.liftr.domain.repository.CalibrationRepository
import com.liftr.ui.common.formatCm
import com.liftr.ui.common.formatWeightInput
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AnthropometricDetailsViewModel @Inject constructor(
    private val calibrationRepository: CalibrationRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(AnthropometricDetailsState())
    val uiState: StateFlow<AnthropometricDetailsState> = _uiState.asStateFlow()

    init {
        loadAnthropometricData()
    }

    private fun loadAnthropometricData() {
        viewModelScope.launch {
            val calibrationData = calibrationRepository.getCalibrationData().first()
            val anthropometricData = calibrationData?.anthropometricData

            if (anthropometricData != null) {
                // Convert measurements to centimeters for user display
                _uiState.value = _uiState.value.copy(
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
                    alignmentMessage = anthropometricData.alignmentMessage,
                    originalData = anthropometricData
                )
            } else {
                // No anthropometric data available
                _uiState.value = _uiState.value.copy(hasData = false)
            }
        }
    }

    fun onUserHeightChanged(value: String) {
        _uiState.value = _uiState.value.copy(userHeight = value)
    }

    fun onNeckHeightChanged(value: String) {
        _uiState.value = _uiState.value.copy(neckHeight = value)
    }

    fun onTorsoHeightChanged(value: String) {
        _uiState.value = _uiState.value.copy(torsoHeight = value)
    }

    fun onUpperLegHeightChanged(value: String) {
        _uiState.value = _uiState.value.copy(upperLegHeight = value)
    }

    fun onLowerLegHeightChanged(value: String) {
        _uiState.value = _uiState.value.copy(lowerLegHeight = value)
    }

    fun onShoulderWidthChanged(value: String) {
        _uiState.value = _uiState.value.copy(shoulderWidth = value)
    }

    fun onHipWidthChanged(value: String) {
        _uiState.value = _uiState.value.copy(hipWidth = value)
    }

    fun onUpperArmLengthChanged(value: String) {
        _uiState.value = _uiState.value.copy(upperArmLength = value)
    }

    fun onForearmLengthChanged(value: String) {
        _uiState.value = _uiState.value.copy(forearmLength = value)
    }

    fun onThighLengthChanged(value: String) {
        _uiState.value = _uiState.value.copy(thighLength = value)
    }

    fun onShinLengthChanged(value: String) {
        _uiState.value = _uiState.value.copy(shinLength = value)
    }

    fun onUserWeightChanged(value: String) {
        _uiState.value = _uiState.value.copy(userWeight = value)
    }

    fun onSave(onComplete: () -> Unit) {
        viewModelScope.launch {
            val state = _uiState.value
            val originalData = state.originalData ?: return@launch

            try {
                // Convert centimeters back to meters. An untouched field keeps the stored
                // height: the text is rounded to 0.1 cm and must not change the value.
                val userHeight = if (state.userHeight == formatCm(originalData.userHeight)) {
                    originalData.userHeight
                } else {
                    state.userHeight.toFloatOrNull()?.div(100) ?: originalData.userHeight
                }

                // IMPROVE-8: Validate userHeight > 0 to prevent division by zero
                if (userHeight <= 0f) {
                    _uiState.value = _uiState.value.copy(errorMessage = "Height must be greater than zero")
                    return@launch
                }

                val updatedData = updatedFrom(state, originalData, userHeight)

                // Save to DataStore
                val result = calibrationRepository.saveAnthropometricData(updatedData)
                if (result.isSuccess) {
                    _uiState.value = _uiState.value.copy(errorMessage = null)
                    onComplete()
                } else {
                    _uiState.value = _uiState.value.copy(
                        errorMessage = "Failed to save: ${result.exceptionOrNull()?.message ?: "Unknown error"}"
                    )
                }
            } catch (e: Exception) {
                // IMPROVE-8: Surface error to UI instead of silently swallowing
                _uiState.value = _uiState.value.copy(
                    errorMessage = "Failed to save: ${e.message ?: "Unknown error"}"
                )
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
                else -> (text.toFloatOrNull()?.div(100) ?: storedMeters) / userHeight
            }
        }
        val shownWeight = originalData.userWeight?.let { formatWeightInput(it) }.orEmpty()
        val userWeight = if (state.userWeight == shownWeight) {
            originalData.userWeight
        } else {
            state.userWeight.toFloatOrNull()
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
    val captureQuality: com.liftr.domain.model.CalibrationQuality = com.liftr.domain.model.CalibrationQuality.NONE,
    val alignmentMessage: String? = null,
    val originalData: AnthropometricData? = null,
    val errorMessage: String? = null
)
