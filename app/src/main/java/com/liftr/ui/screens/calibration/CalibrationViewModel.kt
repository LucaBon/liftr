package com.liftr.ui.screens.calibration

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.repository.CalibrationRepository
import com.liftr.ui.common.formatCm
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CalibrationViewModel @Inject constructor(
    private val calibrationRepository: CalibrationRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(CalibrationState())
    val uiState: StateFlow<CalibrationState> = _uiState.asStateFlow()

    init {
        // Load existing calibration data if available
        viewModelScope.launch {
            calibrationRepository.getCalibrationData().collect { existingData ->
                if (existingData != null && _uiState.value.height.isEmpty()) {
                    // Pre-fill with existing values
                    _uiState.value = _uiState.value.copy(
                        height = formatCm(existingData.userHeight),
                        shoulderWidth = formatCm(existingData.shoulderWidth),
                        isRecalibrating = true
                    )
                }
            }
        }
    }

    fun onHeightChanged(height: String) {
        _uiState.value = _uiState.value.copy(
            height = height,
            heightError = null
        )
    }

    fun onShoulderWidthChanged(width: String) {
        _uiState.value = _uiState.value.copy(
            shoulderWidth = width,
            shoulderWidthError = null
        )
    }

    fun onContinue(onComplete: () -> Unit) {
        val height = _uiState.value.height.toFloatOrNull()
        val shoulderWidth = _uiState.value.shoulderWidth.toFloatOrNull()

        // Validation
        if (height == null || height !in MIN_HEIGHT_CM..MAX_HEIGHT_CM) {
            _uiState.value = _uiState.value.copy(
                heightError = "Please enter a valid height (100-250 cm)"
            )
            return
        }

        if (shoulderWidth != null && (shoulderWidth < 20 || shoulderWidth > 80)) {
            _uiState.value = _uiState.value.copy(
                shoulderWidthError = "Please enter a valid shoulder width (20-80 cm)"
            )
            return
        }

        // Save calibration
        val calibrationData = CalibrationData.fromUserInput(
            heightCm = height,
            shoulderWidthCm = shoulderWidth
        )

        viewModelScope.launch {
            calibrationRepository.saveCalibration(calibrationData, isDefault = false)
            onComplete()
        }
    }

    fun onSkip(onComplete: () -> Unit) {
        viewModelScope.launch {
            // Check if we're recalibrating (existing data available)
            val existingData = calibrationRepository.getCalibrationData().first()

            if (existingData != null) {
                // Keep existing calibration data when skipping during recalibration
                onComplete()
            } else {
                // Use default values only for initial setup
                val calibrationData = CalibrationData.fromUserInput(
                    heightCm = 170f, // Default height
                    shoulderWidthCm = null // Will use default shoulder width
                )
                calibrationRepository.saveCalibration(calibrationData, isDefault = true)
                onComplete()
            }
        }
    }
}

private const val MIN_HEIGHT_CM = 100f
private const val MAX_HEIGHT_CM = 250f

data class CalibrationState(
    val height: String = "",
    val shoulderWidth: String = "",
    val heightError: String? = null,
    val shoulderWidthError: String? = null,
    val isRecalibrating: Boolean = false
)
