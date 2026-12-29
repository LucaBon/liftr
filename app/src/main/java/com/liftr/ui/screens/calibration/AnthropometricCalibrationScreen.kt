package com.liftr.ui.screens.calibration

import android.Manifest
import androidx.annotation.StringRes
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import com.liftr.R
import com.liftr.domain.model.CalibrationQuality
import com.liftr.ui.common.CameraPermissionButton
import com.liftr.ui.common.labelRes
import com.liftr.ui.components.CenterAlignmentGuide
import com.liftr.util.OrientationMode
import com.liftr.util.rememberOrientation
import com.liftr.vision.camera.CameraManager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/**
 * Screen for capturing anthropometric measurements using camera
 *
 * Guides user to stand in frontal pose and automatically measures body proportions
 */
@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun AnthropometricCalibrationScreen(
    onComplete: () -> Unit,
    onSkip: () -> Unit,
    viewModel: AnthropometricCalibrationViewModel = hiltViewModel(),
    cameraManager: CameraManager = hiltViewModel<AnthropometricCameraViewModel>().cameraManager
) {
    val uiState by viewModel.uiState.collectAsState()
    val cameraPermissionState = rememberPermissionState(Manifest.permission.CAMERA)

    // The camera is in use for the whole time this screen is composed.
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    Scaffold {  paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            if (cameraPermissionState.status.isGranted) {
                // Camera preview with pose overlay
                CameraPreviewWithGuide(
                    cameraManager = cameraManager,
                    uiState = uiState,
                    onFrameAnalyzed = { imageProxy ->
                        viewModel.processFrame(imageProxy)
                    }
                )

                // Instruction overlay
                CalibrationInstructionOverlay(
                    calibrationQuality = uiState.calibrationQuality,
                    isCapturing = uiState.isCapturing,
                    countdown = uiState.captureCountdown,
                    errorMessage = uiState.errorMessage,
                    isFrontCamera = cameraManager.isFrontCamera(),
                    modifier = Modifier.align(Alignment.TopCenter)
                )

                // Center alignment guide (to minimize lens distortion)
                if (!uiState.isCapturing && uiState.poseResult != null) {
                    CenterAlignmentGuide(
                        bodyCenterX = uiState.bodyCenterX,
                        showInstructions = true,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Body outline guide
                if (!uiState.isCapturing) {
                    val orientation = rememberOrientation()
                    BodyOutlineGuide(
                        orientation = orientation,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Camera switch button (top right)
                if (!uiState.isCapturing) {
                    FloatingActionButton(
                        onClick = { cameraManager.switchCamera() },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(16.dp),
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Cameraswitch,
                            contentDescription = stringResource(R.string.content_desc_switch_camera)
                        )
                    }
                }

                // Action buttons
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Capture button - always show when not capturing (for solo front camera mode)
                    if (!uiState.isCapturing) {
                        Button(
                            onClick = { viewModel.startCapture() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !uiState.isCapturing,
                            colors = if (uiState.calibrationQuality == CalibrationQuality.OPTIMAL) {
                                ButtonDefaults.buttonColors()
                            } else {
                                ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.tertiary
                                )
                            }
                        ) {
                            Text(
                                if (uiState.calibrationQuality == CalibrationQuality.OPTIMAL) {
                                    stringResource(R.string.capture_button)
                                } else {
                                    stringResource(R.string.capture_button_not_framed)
                                }
                            )
                        }
                    }

                    // Skip button
                    if (!uiState.isCapturing) {
                        TextButton(
                            onClick = onSkip,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.skip_button))
                        }
                    }
                }

                // Success dialog
                if (uiState.captureComplete) {
                    CaptureSuccessDialog(
                        anthropometricData = uiState.anthropometricData,
                        onContinue = {
                            viewModel.saveMeasurements()
                            onComplete()
                        },
                        onRetry = {
                            viewModel.resetCapture()
                        }
                    )
                }
            } else {
                // Permission request
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = stringResource(R.string.capture_camera_needed),
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    CameraPermissionButton(cameraPermissionState)

                    Spacer(modifier = Modifier.height(8.dp))

                    TextButton(onClick = onSkip) {
                        Text(stringResource(R.string.skip_button))
                    }
                }
            }
        }
    }
}

@Composable
fun CalibrationInstructionOverlay(
    calibrationQuality: CalibrationQuality,
    isCapturing: Boolean,
    countdown: Int?,
    @StringRes errorMessage: Int?,
    isFrontCamera: Boolean,
    modifier: Modifier = Modifier
) {
    // Opaque fills with text that meets WCAG AA (4.5:1): white on dark green 5.1:1, dark on
    // orange 8.7:1, white on red 5.0:1. A translucent fill over the camera picture cannot promise that.
    val (bannerFill, bannerText) = when (calibrationQuality) {
        CalibrationQuality.OPTIMAL -> Color(0xFF2E7D32) to Color.White
        CalibrationQuality.ESTIMATED -> Color(0xFFFF9800) to Color(0xFF1A1100)
        else -> Color(0xFFD32F2F) to Color.White
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp),
        shape = MaterialTheme.shapes.medium,
        color = bannerFill,
        shadowElevation = 4.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Status icon
            Icon(
                imageVector = if (calibrationQuality == CalibrationQuality.OPTIMAL)
                    Icons.Default.Check else Icons.Default.Close,
                contentDescription = null,
                tint = bannerText,
                modifier = Modifier.size(32.dp)
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Instructions based on state
            Text(
                text = when {
                    errorMessage != null -> stringResource(errorMessage)
                    countdown != null -> pluralStringResource(R.plurals.capture_countdown, countdown, countdown)
                    isCapturing -> stringResource(R.string.capture_hold_still)
                    calibrationQuality == CalibrationQuality.OPTIMAL ->
                        stringResource(R.string.capture_ready)
                    else -> stringResource(R.string.capture_step_back)
                },
                style = MaterialTheme.typography.titleMedium,
                color = bannerText,
                textAlign = TextAlign.Center
            )

            if (!isCapturing && calibrationQuality != CalibrationQuality.OPTIMAL) {
                Text(
                    text = stringResource(R.string.capture_head_and_feet),
                    style = MaterialTheme.typography.bodySmall,
                    color = bannerText,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun BodyOutlineGuide(
    orientation: OrientationMode,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val centerX = size.width / 2
        val centerY = size.height / 2
        val guideColor = Color.White.copy(alpha = 0.3f)
        val strokeWidth = 2f

        // Body should fill most of the height
        // Use height as reference for scaling (body fills ~80% of frame height)
        val bodyHeight = size.height * 0.80f
        val headRadius = bodyHeight * 0.06f

        // Calculate positions from top to bottom
        val headY = centerY - bodyHeight * 0.40f  // Head near top
        val shouldersY = headY + headRadius * 2.5f
        val hipsY = centerY + bodyHeight * 0.05f
        val kneesY = hipsY + bodyHeight * 0.20f
        val feetY = centerY + bodyHeight * 0.40f

        // Widths - scale based on orientation
        // Portrait: narrower proportions relative to height
        // Landscape: wider proportions relative to height
        val widthMultiplier = if (orientation == OrientationMode.PORTRAIT) 0.30f else 0.25f
        val shoulderWidth = bodyHeight * widthMultiplier
        val hipWidth = bodyHeight * (widthMultiplier * 0.80f)
        val legSpacing = bodyHeight * 0.08f

        // Head circle
        drawCircle(
            color = guideColor,
            radius = headRadius,
            center = Offset(centerX, headY),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokeWidth)
        )

        // Shoulders line
        drawLine(
            color = guideColor,
            start = Offset(centerX - shoulderWidth / 2, shouldersY),
            end = Offset(centerX + shoulderWidth / 2, shouldersY),
            strokeWidth = strokeWidth
        )

        // Torso (neck to hips)
        drawLine(
            color = guideColor,
            start = Offset(centerX, shouldersY),
            end = Offset(centerX, hipsY),
            strokeWidth = strokeWidth
        )

        // Hips line
        drawLine(
            color = guideColor,
            start = Offset(centerX - hipWidth / 2, hipsY),
            end = Offset(centerX + hipWidth / 2, hipsY),
            strokeWidth = strokeWidth
        )

        // Left leg
        drawLine(
            color = guideColor,
            start = Offset(centerX - legSpacing, hipsY),
            end = Offset(centerX - legSpacing, kneesY),
            strokeWidth = strokeWidth
        )
        drawLine(
            color = guideColor,
            start = Offset(centerX - legSpacing, kneesY),
            end = Offset(centerX - legSpacing, feetY),
            strokeWidth = strokeWidth
        )

        // Right leg
        drawLine(
            color = guideColor,
            start = Offset(centerX + legSpacing, hipsY),
            end = Offset(centerX + legSpacing, kneesY),
            strokeWidth = strokeWidth
        )
        drawLine(
            color = guideColor,
            start = Offset(centerX + legSpacing, kneesY),
            end = Offset(centerX + legSpacing, feetY),
            strokeWidth = strokeWidth
        )

        // Knees markers
        drawCircle(
            color = guideColor,
            radius = 3f,
            center = Offset(centerX - legSpacing, kneesY),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokeWidth)
        )
        drawCircle(
            color = guideColor,
            radius = 3f,
            center = Offset(centerX + legSpacing, kneesY),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokeWidth)
        )
    }
}

@Composable
fun CaptureSuccessDialog(
    anthropometricData: com.liftr.domain.model.AnthropometricData?,
    onContinue: () -> Unit,
    onRetry: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { },
        icon = {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = Color(0xFF4CAF50),
                modifier = Modifier.size(48.dp)
            )
        },
        title = {
            Text(stringResource(R.string.capture_done_title))
        },
        text = {
            Column {
                Text(stringResource(R.string.capture_done_text))

                Spacer(modifier = Modifier.height(12.dp))

                anthropometricData?.let { data ->
                    MeasurementRow(stringResource(R.string.capture_height), "${(data.userHeight * 100).toInt()} cm")
                    MeasurementRow(
                        stringResource(R.string.body_shoulder_width),
                        "${(data.getShoulderWidth() * 100).toInt()} cm"
                    )
                    MeasurementRow(stringResource(R.string.body_torso), "${(data.getTorsoHeight() * 100).toInt()} cm")
                    MeasurementRow(
                        stringResource(R.string.capture_leg_length),
                        "${((data.getUpperLegHeight() + data.getLowerLegHeight()) * 100).toInt()} cm"
                    )

                    // Show quality indicator
                    if (data.captureQuality == CalibrationQuality.OPTIMAL && data.measurementIssues.isEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.capture_quality_high),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF4CAF50)
                        )
                    }

                    // Show measurement issues if any
                    if (data.measurementIssues.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.capture_notes),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFF9800)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        data.measurementIssues.forEach { issue ->
                            Text(
                                text = "\u2022 " +
                                    (issue.kind?.let { stringResource(it.labelRes) }
                                        ?: "${issue.measurement}: ${issue.issue}"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onContinue) {
                Text(stringResource(R.string.capture_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.capture_retake))
            }
        }
    )
}

@Composable
fun MeasurementRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
fun CameraPreviewWithGuide(
    cameraManager: CameraManager,
    uiState: AnthropometricCalibrationState,
    onFrameAnalyzed: (androidx.camera.core.ImageProxy) -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current

    // Create PreviewView only once
    val previewView = remember {
        mutableStateOf<PreviewView?>(null)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Camera preview
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    // FIT_CENTER shows the entire camera frame without cropping
                    // This ensures what you see matches exactly what MediaPipe analyzes
                    scaleType = PreviewView.ScaleType.FIT_CENTER
                    previewView.value = this
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Start camera after view is created (with high resolution for calibration)
        LaunchedEffect(previewView.value, cameraManager, lifecycleOwner) {
            previewView.value?.let { view ->
                cameraManager.startCamera(
                    lifecycleOwner = lifecycleOwner,
                    previewView = view,
                    onFrameAnalyzed = onFrameAnalyzed,
                    useHighResolution = true  // Use high resolution for better landmark detection
                )
            }
        }

        // Skeleton overlay removed - only show body outline guide instead

        DisposableEffect(Unit) {
            onDispose {
                cameraManager.stopCamera()
            }
        }
    }
}

// Helper ViewModel to inject CameraManager
@HiltViewModel
class AnthropometricCameraViewModel @Inject constructor(
    val cameraManager: CameraManager
) : ViewModel()
