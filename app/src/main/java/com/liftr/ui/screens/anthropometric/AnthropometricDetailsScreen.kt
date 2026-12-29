package com.liftr.ui.screens.anthropometric

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Height
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.liftr.R
import com.liftr.ui.components.common.BackTopBar
import com.liftr.ui.components.common.SettingsLinkCard

@Composable
fun AnthropometricDetailsScreen(
    onNavigateBack: () -> Unit,
    onEnterHeight: () -> Unit = {},
    onMeasureWithCamera: () -> Unit = {},
    viewModel: AnthropometricDetailsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()

    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.body_title), onNavigateBack) }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 24.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(modifier = Modifier.height(16.dp))

            if (!uiState.hasData) {
                SettingsLinkCard(
                    icon = Icons.Default.Height,
                    title = stringResource(R.string.settings_recalibrate),
                    description = uiState.savedHeightCm?.let { stringResource(R.string.body_height_value, it) }
                        ?: stringResource(R.string.settings_recalibrate_desc),
                    onClick = onEnterHeight
                )
                Spacer(modifier = Modifier.height(12.dp))
                MeasureWithCameraCard(onMeasureWithCamera)
                Text(
                    text = stringResource(R.string.body_none_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            } else {
                MeasureWithCameraCard(onMeasureWithCamera)
                Spacer(modifier = Modifier.height(12.dp))

                // Quality indicator
                QualityCard(quality = uiState.captureQuality)

                Spacer(modifier = Modifier.height(8.dp))

                // Alignment warning if present
                uiState.alignmentWarning?.let { message ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
                        )
                    ) {
                        Text(
                            text = "\u26A0\uFE0F " + stringResource(message),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                Spacer(modifier = Modifier.height(16.dp))

                // User height and weight
                Text(
                    text = stringResource(R.string.body_section_general),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                OutlinedTextField(
                    value = uiState.userHeight,
                    onValueChange = { viewModel.onUserHeightChanged(it) },
                    label = { Text(stringResource(R.string.body_height_cm)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = BodyField.HEIGHT in uiState.fieldErrors,
                    supportingText = fieldSupport(uiState, BodyField.HEIGHT),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().onBlur { viewModel.onFieldFocusLost(BodyField.HEIGHT) }
                )

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = uiState.userWeight,
                    onValueChange = { viewModel.onUserWeightChanged(it) },
                    label = { Text(stringResource(R.string.body_weight_kg)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = BodyField.WEIGHT in uiState.fieldErrors,
                    supportingText = fieldSupport(uiState, BodyField.WEIGHT),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().onBlur { viewModel.onFieldFocusLost(BodyField.WEIGHT) }
                )

                Spacer(modifier = Modifier.height(24.dp))

                // Vertical segments
                Text(
                    text = stringResource(R.string.body_section_heights),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                MeasurementField(
                    stringResource(R.string.body_neck),
                    uiState.neckHeight,
                    uiState,
                    BodyField.NECK,
                    { viewModel.onFieldFocusLost(BodyField.NECK) }
                ) { viewModel.onNeckHeightChanged(it) }
                MeasurementField(
                    stringResource(R.string.body_torso),
                    uiState.torsoHeight,
                    uiState,
                    BodyField.TORSO,
                    { viewModel.onFieldFocusLost(BodyField.TORSO) }
                ) { viewModel.onTorsoHeightChanged(it) }
                MeasurementField(
                    stringResource(R.string.body_upper_leg),
                    uiState.upperLegHeight,
                    uiState,
                    BodyField.UPPER_LEG,
                    { viewModel.onFieldFocusLost(BodyField.UPPER_LEG) }
                ) { viewModel.onUpperLegHeightChanged(it) }
                MeasurementField(
                    stringResource(R.string.body_lower_leg),
                    uiState.lowerLegHeight,
                    uiState,
                    BodyField.LOWER_LEG,
                    { viewModel.onFieldFocusLost(BodyField.LOWER_LEG) }
                ) { viewModel.onLowerLegHeightChanged(it) }

                Spacer(modifier = Modifier.height(24.dp))

                // Widths
                Text(
                    text = stringResource(R.string.body_section_widths),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                MeasurementField(
                    stringResource(R.string.body_shoulder_width),
                    uiState.shoulderWidth,
                    uiState,
                    BodyField.SHOULDER_WIDTH,
                    { viewModel.onFieldFocusLost(BodyField.SHOULDER_WIDTH) }
                ) { viewModel.onShoulderWidthChanged(it) }
                MeasurementField(
                    stringResource(R.string.body_hip_width),
                    uiState.hipWidth,
                    uiState,
                    BodyField.HIP_WIDTH,
                    { viewModel.onFieldFocusLost(BodyField.HIP_WIDTH) }
                ) { viewModel.onHipWidthChanged(it) }

                Spacer(modifier = Modifier.height(24.dp))

                // Limb lengths
                Text(
                    text = stringResource(R.string.body_section_limbs),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                MeasurementField(
                    stringResource(R.string.body_upper_arm),
                    uiState.upperArmLength,
                    uiState,
                    BodyField.UPPER_ARM,
                    { viewModel.onFieldFocusLost(BodyField.UPPER_ARM) }
                ) { viewModel.onUpperArmLengthChanged(it) }
                MeasurementField(
                    stringResource(R.string.body_forearm),
                    uiState.forearmLength,
                    uiState,
                    BodyField.FOREARM,
                    { viewModel.onFieldFocusLost(BodyField.FOREARM) }
                ) { viewModel.onForearmLengthChanged(it) }
                MeasurementField(
                    stringResource(R.string.body_thigh),
                    uiState.thighLength,
                    uiState,
                    BodyField.THIGH,
                    { viewModel.onFieldFocusLost(BodyField.THIGH) }
                ) { viewModel.onThighLengthChanged(it) }
                MeasurementField(
                    stringResource(R.string.body_shin),
                    uiState.shinLength,
                    uiState,
                    BodyField.SHIN,
                    { viewModel.onFieldFocusLost(BodyField.SHIN) }
                ) { viewModel.onShinLengthChanged(it) }

                Spacer(modifier = Modifier.height(32.dp))

                // Save button
                Button(
                    onClick = { viewModel.onSave(onNavigateBack) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.body_save))
                }

                if (uiState.saveAttempted && uiState.fieldErrors.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.measure_fix_fields),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }

                uiState.errorMessage?.let { message ->
                    Text(
                        text = stringResource(message),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Info text
                Text(
                    text = stringResource(R.string.body_info),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 16.dp)
                )
            }
        }
    }
}

@Composable
private fun MeasureWithCameraCard(onClick: () -> Unit) {
    SettingsLinkCard(
        icon = Icons.Default.PhotoCamera,
        title = stringResource(R.string.body_measure_with_camera),
        description = stringResource(R.string.settings_capture_body_desc),
        onClick = onClick
    )
}

@Composable
private fun MeasurementField(
    label: String,
    value: String,
    state: AnthropometricDetailsState,
    field: BodyField,
    onBlur: () -> Unit,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        isError = field in state.fieldErrors,
        supportingText = fieldSupport(state, field),
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .onBlur(onBlur)
    )
}

/** Calls [onBlur] when the field loses focus after having had it (not on the first composition). */
private fun Modifier.onBlur(onBlur: () -> Unit): Modifier = composed {
    var hadFocus by remember { mutableStateOf(false) }
    onFocusChanged {
        if (hadFocus && !it.isFocused) onBlur()
        hadFocus = it.isFocused
    }
}

/** The error under a field, else the non-blocking hint about its stored value, else nothing. */
@Composable
private fun fieldSupport(state: AnthropometricDetailsState, field: BodyField): (@Composable () -> Unit)? {
    val error = errorText(state.fieldErrors[field])
    val hint = stringResource(R.string.measure_hint_stored)
    val hintColor = MaterialTheme.colorScheme.tertiary
    return error ?: if (field in state.hints) ({ Text(hint, color = hintColor) }) else null
}

/** The message under a field, or null when the field is valid. */
@Composable
private fun errorText(error: FieldError?): (@Composable () -> Unit)? {
    if (error == null) return null
    val message = stringResource(
        when (error) {
            FieldError.NOT_A_NUMBER -> R.string.measure_error_number
            FieldError.HEIGHT_RANGE -> R.string.measure_error_height
            FieldError.WEIGHT_RANGE -> R.string.measure_error_weight
            FieldError.SHOULDER_RANGE -> R.string.measure_error_shoulder
            FieldError.NOT_POSITIVE -> R.string.measure_error_not_positive
            FieldError.TOO_LONG_FOR_HEIGHT -> R.string.measure_error_too_long
        }
    )
    return { Text(message) }
}

@Composable
private fun QualityCard(quality: com.liftr.domain.model.CalibrationQuality) {
    val (text, color) = when (quality) {
        com.liftr.domain.model.CalibrationQuality.OPTIMAL ->
            stringResource(R.string.body_quality_optimal) to MaterialTheme.colorScheme.primary
        com.liftr.domain.model.CalibrationQuality.ESTIMATED ->
            stringResource(R.string.body_quality_estimated) to MaterialTheme.colorScheme.tertiary
        com.liftr.domain.model.CalibrationQuality.FALLBACK ->
            stringResource(R.string.body_quality_fallback) to MaterialTheme.colorScheme.error
        com.liftr.domain.model.CalibrationQuality.NONE ->
            stringResource(R.string.body_quality_none) to MaterialTheme.colorScheme.error
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.1f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = color,
            modifier = Modifier.padding(16.dp)
        )
    }
}
