package com.liftr.ui.screens.calibration

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.liftr.R
import com.liftr.ui.components.common.BackTopBar

/**
 * The height, asked once at the start and changed later. [onNavigateBack] is there when another
 * screen opened this one: it then has a title and a way back, and leaving it changes nothing.
 */
@Composable
fun CalibrationScreen(
    onCalibrationComplete: () -> Unit,
    onNavigateBack: (() -> Unit)? = null,
    viewModel: CalibrationViewModel = hiltViewModel()
) {
    if (onNavigateBack == null) {
        CalibrationForm(viewModel, onCalibrationComplete, modifier = Modifier.safeDrawingPadding())
        return
    }
    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.settings_recalibrate), onNavigateBack) }
    ) { paddingValues ->
        CalibrationForm(
            viewModel = viewModel,
            onCalibrationComplete = onCalibrationComplete,
            onCancel = onNavigateBack,
            modifier = Modifier.padding(paddingValues).consumeWindowInsets(paddingValues).imePadding()
        )
    }
}

@Composable
private fun CalibrationForm(
    viewModel: CalibrationViewModel,
    onCalibrationComplete: () -> Unit,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)? = null
) {
    val uiState by viewModel.uiState.collectAsState()

    // The modifier leaves out the system bars and the keyboard. The column is at least as
    // tall as the screen so Arrangement.Center still centres it, and it scrolls when the
    // keyboard or a large font leaves less room than the content needs.
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (onCancel == null) Arrangement.Center else Arrangement.Top
        ) {
            if (onCancel == null) {
                Text(
                    text = stringResource(R.string.calibration_title),
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(16.dp))
            }

            Text(
                text = stringResource(R.string.calibration_description),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(32.dp))

            // Height input
            OutlinedTextField(
                value = uiState.height,
                onValueChange = { viewModel.onHeightChanged(it) },
                label = { Text(stringResource(R.string.height_label)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                isError = uiState.heightError != null,
                supportingText = uiState.heightError?.let { { Text(stringResource(it)) } },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Shoulder width input (optional)
            OutlinedTextField(
                value = uiState.shoulderWidth,
                onValueChange = { viewModel.onShoulderWidthChanged(it) },
                label = { Text(stringResource(R.string.calibration_shoulder_width_label_optional)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                isError = uiState.shoulderWidthError != null,
                supportingText = uiState.shoulderWidthError?.let { { Text(stringResource(it)) } },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(32.dp))

            // Continue/Save button
            Button(
                onClick = { viewModel.onContinue(onCalibrationComplete) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    stringResource(
                        if (onCancel != null) R.string.capture_save else R.string.continue_button
                    )
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Skipping sets a usual height, so that the app works; cancelling leaves things as they are.
            TextButton(
                onClick = { onCancel?.invoke() ?: viewModel.onSkip(onCalibrationComplete) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(if (onCancel != null) R.string.action_cancel else R.string.skip_button))
            }
        }
    }
}
