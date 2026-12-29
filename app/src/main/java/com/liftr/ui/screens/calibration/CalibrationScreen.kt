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

@Composable
fun CalibrationScreen(
    onCalibrationComplete: () -> Unit,
    viewModel: CalibrationViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()

    // safeDrawingPadding covers the status/navigation bars and the keyboard. The column
    // is at least as tall as the screen so Arrangement.Center still centres it, and it
    // scrolls when the keyboard or a large font leaves less room than the content needs.
    BoxWithConstraints(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Only show welcome title for initial calibration
            if (!uiState.isRecalibrating) {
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

            // Continue/Update button
            Button(
                onClick = { viewModel.onContinue(onCalibrationComplete) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    stringResource(
                        if (uiState.isRecalibrating) R.string.calibration_update_button
                        else R.string.continue_button
                    )
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Skip button
            TextButton(
                onClick = { viewModel.onSkip(onCalibrationComplete) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.skip_button))
            }
        }
    }
}
