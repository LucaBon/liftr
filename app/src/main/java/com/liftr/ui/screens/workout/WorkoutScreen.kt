package com.liftr.ui.screens.workout

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import com.liftr.R
import com.liftr.domain.model.BarTrackSource
import com.liftr.domain.model.CameraView
import com.liftr.domain.model.CatchType
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.JumpMechanics
import com.liftr.domain.model.JumpQuality
import com.liftr.domain.model.PoseResult
import com.liftr.domain.model.RepQualityScore
import com.liftr.domain.model.ScoreBreakdown
import com.liftr.domain.model.ScoreGrade
import com.liftr.domain.model.SetSummary
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.Watts
import com.liftr.ui.common.CameraPermissionButton
import com.liftr.ui.common.DevicePermissionPromptsViewModel
import com.liftr.ui.common.HardwareKeyRouter
import com.liftr.ui.common.LocalHardwareKeyRouter
import com.liftr.ui.common.catchCountsText
import com.liftr.ui.common.depthPartLabelRes
import com.liftr.ui.common.formatKg
import com.liftr.ui.common.formatWeightInput
import com.liftr.ui.common.label
import com.liftr.ui.common.labelRes
import com.liftr.ui.common.parseTargetReps
import com.liftr.ui.common.parseWeightKg
import com.liftr.ui.common.shouldRequestNotificationPermission
import com.liftr.ui.common.weightFieldHasError
import com.liftr.ui.common.suggestedExerciseNames
import com.liftr.ui.components.AnalysisInProgressIndicator
import com.liftr.ui.components.AnalysisProgressBanner
import com.liftr.ui.components.AnalysisResultsReadyChip
import com.liftr.ui.components.BarPathOverlay
import com.liftr.ui.components.BarPathReplayCard
import com.liftr.ui.components.ManualEntryForm
import com.liftr.ui.components.OverlayCoordinateTransform
import com.liftr.ui.components.PoseOverlay
import com.liftr.ui.components.PrCelebrationOverlay
import com.liftr.ui.components.RealTimeFeedbackOverlay
import com.liftr.ui.components.RecordingIndicator
import com.liftr.ui.components.RestAndCalibrationRow
import com.liftr.ui.components.ScoreBreakdownRow
import com.liftr.ui.components.TempoInputWidget
import com.liftr.ui.components.TempoProgressBar
import com.liftr.ui.components.VelocityLossStrip
import com.liftr.ui.components.common.StatItem
import com.liftr.ui.components.common.StatRow
import com.liftr.ui.components.common.pressScale
import com.liftr.ui.theme.Spacing
import com.liftr.ui.theme.VbtStopAlert
import com.liftr.util.Constants
import com.liftr.util.Constants.TAG_WORKOUT
import com.liftr.util.findActivity
import com.liftr.util.getRotationDegrees
import com.liftr.util.isPortrait
import com.liftr.util.preferredScreenOrientation
import com.liftr.util.rememberOrientation
import com.liftr.vision.camera.CameraManager
import com.liftr.vision.camera.shouldWarnHighSpeedUnavailable
import com.liftr.vision.pose.PreviewPoseSampler
import javax.inject.Inject
import timber.log.Timber

@OptIn(ExperimentalPermissionsApi::class, ExperimentalMaterial3Api::class)
@Composable
fun WorkoutScreen(
    onNavigateBack: () -> Unit,
    onNavigateToCalibration: () -> Unit = {},
    viewModel: WorkoutViewModel = hiltViewModel()
) {
    // BUG-D fix: create camera ViewModel inside composable body, not in parameter default
    val cameraViewModel: WorkoutCameraViewModel = hiltViewModel()
    val cameraManager = cameraViewModel.cameraManager
    val uiState by viewModel.uiState.collectAsState()
    val barPathPoints by viewModel.currentBarPathPoints.collectAsState()
    val cameraPermissionState = rememberPermissionState(Manifest.permission.CAMERA)
    val orientation = rememberOrientation()
    val view = androidx.compose.ui.platform.LocalView.current
    // The app is locked to portrait; only the workout screen rotates, and only
    // for exercises that frame better in landscape (bench press).
    val activity = LocalContext.current.findActivity()
    DisposableEffect(uiState.selectedExercise) {
        activity?.requestedOrientation = uiState.selectedExercise.preferredScreenOrientation()
        onDispose {
            activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }
    // BUG-F fix: the Activity uses configChanges="orientation|screenSize" so
    // CameraX is never re-bound with the new display rotation. Push the new
    // rotation into CameraX whenever the orientation flips — otherwise frames
    // (and therefore pose landmarks) stay locked to the original orientation
    // and the skeleton appears rotated 90° in landscape.
    LaunchedEffect(orientation) {
        cameraManager.updateTargetRotation(view.display?.rotation ?: android.view.Surface.ROTATION_0)
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val recordingFps by cameraManager.recordingFpsFlow.collectAsState()
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { viewModel.importVideo(it) }
    }
    val importVideo = {
        videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }
    // The notification permission is offered once per device, after the first analysis was handed
    // over: the analysis never waits for the answer, and the prompt neither opens over a recording
    // nor from the background. The ViewModel hears about it when the answer comes back.
    val prompts: DevicePermissionPromptsViewModel = hiltViewModel()
    val notificationAsked by prompts.notificationAsked.collectAsState()
    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            prompts.markNotificationAsked()
            viewModel.onNotificationPermissionHandled()
        }
    val notificationContext = LocalContext.current
    val screenResumed by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    LaunchedEffect(uiState.notificationPromptDue, screenResumed) {
        if (!uiState.notificationPromptDue || !screenResumed.isAtLeast(Lifecycle.State.RESUMED)) {
            return@LaunchedEffect
        }
        val permission = Manifest.permission.POST_NOTIFICATIONS
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(notificationContext, permission) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (shouldRequestNotificationPermission(android.os.Build.VERSION.SDK_INT, granted, notificationAsked)) {
            notificationPermissionLauncher.launch(permission)
        } else {
            viewModel.onNotificationPermissionHandled()
        }
    }
    // The camera is in use for the whole time this screen is composed.
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // The volume-down key and the get-ready countdown follow the screen's lifecycle: the key
    // is the screen's only while it is resumed, and a countdown never outlives the screen.
    val lifecycleOwner = LocalLifecycleOwner.current
    val keyRouter = LocalHardwareKeyRouter.current
    val cameraGranted = cameraPermissionState.status.isGranted
    DisposableEffect(lifecycleOwner, keyRouter, cameraGranted) {
        val handler = HardwareKeyRouter.VolumeDownHandler { viewModel.onVolumeKey() }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    // The countdown's own wake-up can lag after the phone slept.
                    viewModel.refreshRestTimer()
                    if (cameraGranted) keyRouter?.register(handler)
                }
                Lifecycle.Event.ON_PAUSE -> keyRouter?.unregister(handler)
                Lifecycle.Event.ON_STOP -> viewModel.cancelCountdown()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            keyRouter?.unregister(handler)
        }
    }

    // Back asks first whenever something would be lost. Which question is asked is
    // derived from the live state: a recording that ends on its own turns the stop
    // question into the analyzing one, the last analysis ending turns it into Save.
    var leaveRequested by remember { mutableStateOf(false) }
    val leaveDialog = uiState.leaveDialog
    LaunchedEffect(leaveDialog) {
        if (leaveDialog == LeaveDialog.NONE) leaveRequested = false
    }
    val onBackRequested = {
        when {
            uiState.countdownSecondsLeft != null -> viewModel.cancelCountdown()
            leaveDialog == LeaveDialog.NONE -> onNavigateBack()
            else -> leaveRequested = true
        }
    }
    // Finish asks the same questions as Back, but never just leaves: with a set logged there
    // is always one to ask. The get-ready countdown ends first, or a set would start behind it.
    val onFinishRequested = {
        viewModel.cancelCountdown()
        leaveRequested = true
    }
    // Discards what is in flight only; completed sets still get their Save question.
    val onDiscardInFlight = {
        viewModel.abandonInFlightWork()
        if (viewModel.uiState.value.leaveDialog == LeaveDialog.NONE) {
            leaveRequested = false
            onNavigateBack()
        }
    }
    // The toolbar arrow and system back both prompt, otherwise gesture/hardware back
    // destroys the ViewModel and silently throws away the whole session.
    BackHandler(enabled = leaveDialog != LeaveDialog.NONE) { onBackRequested() }
    // Declared last, so it wins: Back during the countdown cancels it and asks nothing.
    BackHandler(enabled = uiState.countdownSecondsLeft != null) { viewModel.cancelCountdown() }

    if (leaveRequested) {
        when (leaveDialog) {
            LeaveDialog.STOP_RECORDING -> AlertDialog(
                onDismissRequest = { leaveRequested = false },
                title = { Text(stringResource(R.string.recording_leave_title)) },
                text = { Text(stringResource(R.string.recording_leave_message)) },
                confirmButton = {
                    TextButton(onClick = { leaveRequested = false }) {
                        Text(stringResource(R.string.recording_leave_keep))
                    }
                },
                dismissButton = {
                    DestructiveTextButton(stringResource(R.string.recording_leave_discard), onDiscardInFlight)
                }
            )
            LeaveDialog.WAIT_FOR_ANALYSIS -> AlertDialog(
                onDismissRequest = { leaveRequested = false },
                title = { Text(stringResource(R.string.analyzing_leave_title)) },
                text = {
                    Text(
                        pluralStringResource(
                            R.plurals.analyzing_leave_message,
                            uiState.analysesInFlight,
                            uiState.analysesInFlight
                        )
                    )
                },
                confirmButton = {
                    TextButton(onClick = { leaveRequested = false }) {
                        Text(stringResource(R.string.analyzing_leave_wait))
                    }
                },
                dismissButton = {
                    DestructiveTextButton(stringResource(R.string.analyzing_leave_discard), onDiscardInFlight)
                }
            )
            LeaveDialog.SAVE -> FinishWorkoutDialog(
                completedSets = uiState.completedSetCount,
                onSave = {
                    viewModel.saveWorkout()
                    // An analysis that started in the instant before the tap makes
                    // saveWorkout() a no-op: stay, the dialog turns into the wait question.
                    if (viewModel.uiState.value.analysesInFlight == 0) {
                        leaveRequested = false
                        onNavigateBack()
                    }
                },
                onContinue = { leaveRequested = false },
                onDiscard = {
                    viewModel.discardSession()
                    leaveRequested = false
                    onNavigateBack()
                }
            )
            LeaveDialog.NONE -> Unit
        }
    }

    uiState.recoveredSession?.let { recovered ->
        val message = pluralStringResource(
            if (recovered.savedToHistory) R.plurals.session_recovered_to_history else R.plurals.session_recovered,
            recovered.sets,
            recovered.sets
        )
        LaunchedEffect(recovered) {
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Long)
            viewModel.dismissRecoveredSession()
        }
    }

    LoggedSetMessage(
        loggedSet = uiState.loggedSet,
        clear = !uiState.isSummaryOpen && !uiState.setRunningOrStarting,
        announced = uiState.analysisCompleteMessage != null,
        snackbarHostState = snackbarHostState,
        onShown = viewModel::dismissLoggedSet
    )

    // Handle errors via Snackbar
    val errorText = uiState.error?.let { stringResource(it.textRes) }.orEmpty()
    val errorActionLabel = (uiState.error as? com.liftr.ui.common.UiError.Recoverable)
        ?.let { stringResource(it.action.labelRes) }
    LaunchedEffect(uiState.error) {
        uiState.error?.let { error ->
            when (error) {
                is com.liftr.ui.common.UiError.Message -> {
                    snackbarHostState.showSnackbar(
                        message = errorText,
                        duration = SnackbarDuration.Short
                    )
                    viewModel.clearError()
                }
                is com.liftr.ui.common.UiError.Recoverable -> {
                    val result = snackbarHostState.showSnackbar(
                        message = errorText,
                        actionLabel = errorActionLabel,
                        duration = SnackbarDuration.Long
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        error.action.onClick()
                    }
                    viewModel.clearError()
                }
            }
        }
    }

    Scaffold(
        topBar = {
            WorkoutTopBar(
                completedSets = uiState.completedSetCount,
                onBack = { onBackRequested() },
                onFinish = onFinishRequested
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .consumeWindowInsets(paddingValues)
        ) {
            if (cameraPermissionState.status.isGranted) {
                val postExerciseMode = uiState.analysisMode == AnalysisMode.POST_EXERCISE
                // Camera preview
                CameraPreview(
                    cameraManager = cameraManager,
                    onFrameAnalyzed = { imageProxy ->
                        // Always process frames to show pose overlay
                        viewModel.processFrame(imageProxy)
                    },
                    modifier = Modifier.fillMaxSize(),
                    recordingMode = postExerciseMode,
                    repCounterEnabled = uiState.repCounterEnabled,
                    isVideoRecording = uiState.isVideoRecording,
                    failedRecordings = uiState.failedRecordings,
                    videoRecordingManager = cameraViewModel.videoRecordingManager,
                    preferHighSpeed = Constants.HIGH_SPEED_RECORDING && uiState.selectedExercise.isFastMovement(),
                    // Sets must be filmed side-on. With no live pose stream
                    // (high-speed recording), check snapshots of the preview.
                    previewPoseSampler = cameraViewModel.previewPoseSampler,
                    onPreviewPose = if (
                        uiState.selectedExercise.canJudgeCameraView() && postExerciseMode &&
                        !uiState.repCounterEnabled && !uiState.isVideoRecording
                    ) {
                        { pose -> viewModel.onViewSample(pose) }
                    } else null
                )

                // Pose overlay
                PoseOverlay(
                    poseResult = uiState.poseResult,
                    imageWidth = uiState.poseResult?.imageWidth ?: 640,
                    imageHeight = uiState.poseResult?.imageHeight ?: 480,
                    modifier = Modifier.fillMaxSize(),
                    rotationDegrees = orientation.getRotationDegrees(),
                    isFrontCamera = cameraManager.isFrontCamera()
                )

                // Bar path overlay (between pose skeleton and feedback HUD)
                if (uiState.isRecording && !uiState.isVideoRecording && barPathPoints.isNotEmpty()) {
                    BarPathOverlay(
                        barPathPoints = barPathPoints,
                        imageWidth = uiState.poseResult?.imageWidth ?: 640,
                        imageHeight = uiState.poseResult?.imageHeight ?: 480,
                        modifier = Modifier.fillMaxSize(),
                        rotationDegrees = orientation.getRotationDegrees(),
                        isFrontCamera = cameraManager.isFrontCamera()
                    )
                }

                // Primary HUD strip (rep count + velocity). Portrait: top-center.
                // Landscape: top-start so it doesn't cover the preview center.
                if (uiState.isRecording) {
                    RealTimeFeedbackOverlay(
                        velocityData = uiState.velocityData,
                        repCount = uiState.repCount,
                        targetReps = uiState.targetReps,
                        targetVelocityRange = uiState.targetVelocityRange,
                        modifier = Modifier.align(
                            if (orientation.isPortrait()) Alignment.TopCenter else Alignment.TopStart
                        ),
                        vbtZone = uiState.vbtZone,
                        vbtZonesEnabled = uiState.vbtZonesEnabled,
                        lastRepDepthOk = uiState.lastRepDepthOk,
                        isJump = uiState.selectedExercise.isJumpExercise(),
                        lastJumpHeight = uiState.lastJumpHeight,
                        countOnly = uiState.isVideoRecording
                    )

                    // Tempo progress bar overlay
                    val currentTempoState = uiState.tempoState
                    val currentTempoCue = uiState.tempoCue
                    if (uiState.tempoModeEnabled && currentTempoState != null && currentTempoCue != null) {
                        TempoProgressBar(
                            tempoState = currentTempoState,
                            tempoCue = currentTempoCue,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 100.dp)
                        )
                    }
                }

                // Post-exercise recording indicator (pulsing dot + elapsed time)
                if (uiState.isVideoRecording) {
                    RecordingIndicator(
                        elapsedSeconds = uiState.recordingElapsedSeconds,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 16.dp)
                    )
                }

                // The calibration pill and the rest timer chip live in the top stack below.

                uiState.countdownSecondsLeft?.takeIf { !uiState.isManualEntryMode }?.let { secondsLeft ->
                    CountdownOverlay(secondsLeft = secondsLeft, onCancel = { viewModel.cancelCountdown() })
                }

                // Camera switch button (top right) - only show when not recording
                if (!uiState.isRecording && !uiState.isVideoRecording) {
                    FloatingActionButton(
                        onClick = { cameraManager.switchCamera() },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(16.dp),
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Cameraswitch,
                            contentDescription = stringResource(R.string.content_desc_switch_camera)
                        )
                    }
                }

                // Control panel at bottom. Landscape caps width + height and
                // becomes scrollable when the setup panel exceeds the cap,
                // while still wrapping content so the recording stop button
                // sits at the true bottom of the screen (via align BottomCenter).
                val isLandscape = !orientation.isPortrait()
                val screenHeightDp = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .then(
                            if (isLandscape) {
                                Modifier
                                    .widthIn(max = 520.dp)
                                    .heightIn(max = screenHeightDp * 0.85f)
                            } else {
                                Modifier.fillMaxWidth()
                            }
                        )
                        .imePadding()
                        .padding(Spacing.md)
                        .verticalScroll(rememberScrollState())
                        .zIndex(10f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    if (!uiState.isRecording && !uiState.isVideoRecording) {
                        EntryModeChips(
                            manual = uiState.isManualEntryMode,
                            onToggle = { viewModel.toggleManualEntryMode() }
                        )

                        if (uiState.isManualEntryMode) {
                            // Manual entry form
                            ManualEntryForm(
                                exerciseNames = suggestedExerciseNames(
                                    uiState.customExerciseNames,
                                    LocalContext.current.resources
                                ),
                                onLogSet = { name, weight, reps, notes ->
                                    viewModel.logManualSet(name, weight, reps, notes)
                                }
                            )
                        } else {
                            // Camera setup panel — exercise, weight, reps
                            WorkoutSetupPanel(
                                selectedExercise = uiState.selectedExercise,
                                weight = uiState.weight.value,
                                targetReps = uiState.targetReps.value,
                                onExerciseSelected = { viewModel.setExercise(it) },
                                onWeightChanged = { viewModel.setWeight(it) },
                                onTargetRepsChanged = { viewModel.setTargetReps(it) }
                            )

                            // Tempo mode toggle and input
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                                        RoundedCornerShape(12.dp)
                                    )
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.tempo_mode_enabled),
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f)
                                )
                                Switch(
                                    checked = uiState.tempoModeEnabled,
                                    onCheckedChange = { viewModel.toggleTempoMode(it) }
                                )
                            }

                            if (uiState.tempoModeEnabled) {
                                TempoInputWidget(
                                    prescription = uiState.tempoPrescription,
                                    onPrescriptionChanged = { viewModel.setTempoPrescription(it) },
                                    modifier = Modifier
                                        .background(
                                            MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                                            RoundedCornerShape(12.dp)
                                        )
                                        .padding(Spacing.sm + Spacing.xs)
                                )
                            }

                            // Analysis-mode hint — helps a new user understand
                            // what happens after they hit record.
                            AnalysisModeHint(mode = uiState.analysisMode)

                            CameraViewHint(
                                frontViewDetected = uiState.cameraViewWarning,
                                exercise = uiState.selectedExercise
                            )

                            HighSpeedHint(
                                visible = shouldWarnHighSpeedUnavailable(
                                    uiState.selectedExercise,
                                    if (uiState.repCounterEnabled) null else recordingFps
                                ),
                                onImport = importVideo
                            )

                            val startInteractionSource = remember { MutableInteractionSource() }
                            Button(
                                onClick = { viewModel.startRecording() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .pressScale(startInteractionSource),
                                interactionSource = startInteractionSource
                            ) {
                                Text(
                                    if (uiState.countdownSecondsLeft != null) {
                                        stringResource(R.string.countdown_cancel)
                                    } else if (uiState.analysisMode == AnalysisMode.POST_EXERCISE) {
                                        stringResource(R.string.start_recording) + " \u25CF"
                                    } else {
                                        stringResource(R.string.start_recording)
                                    }
                                )
                            }

                            // The import is analyzed as the exercise selected above: say which.
                            TextButton(onClick = importVideo) {
                                Text(stringResource(R.string.import_video_as, uiState.selectedExercise.label()))
                            }
                        }
                    } else {
                        // Velocity-loss strip (peripheral, above controls).
                        // Only visible from rep 2 onwards when VBT tracking is on.
                        // Real-time only — post-exercise has no live velocity.
                        if (!uiState.isVideoRecording) {
                            VelocityLossStrip(
                                velocityLossState = uiState.velocityLossState,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        // Velocity-loss stop alert: non-modal toast above the
                        // Stop button. Slides in when the threshold is crossed
                        // and can be dismissed so it stops covering the preview.
                        AnimatedVisibility(
                            visible = !uiState.isVideoRecording &&
                                uiState.velocityLossState.shouldStop &&
                                !uiState.velocityLossAlertDismissed,
                            enter = slideInVertically { it } + fadeIn(),
                            exit = slideOutVertically { it } + fadeOut()
                        ) {
                            VelocityLossStopAlert(
                                thresholdPercent = (uiState.velocityLossState.threshold * 100).toInt(),
                                onDismiss = { viewModel.dismissVelocityLossAlert() },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        // Compact info chip during recording
                        WorkoutInfoChip(
                            exerciseName = uiState.selectedExercise.label(),
                            weight = uiState.weight.value.takeIf { uiState.selectedExercise.hasExternalLoad() },
                            targetReps = uiState.targetReps.value
                        )

                        val stopInteractionSource = remember { MutableInteractionSource() }
                        Button(
                            onClick = { viewModel.stopRecording() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .pressScale(stopInteractionSource),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error
                            ),
                            interactionSource = stopInteractionSource
                        ) {
                            Text(
                                if (uiState.isVideoRecording) {
                                    stringResource(R.string.stop_and_analyze)
                                } else {
                                    stringResource(R.string.stop_recording)
                                }
                            )
                        }
                    }
                }
            } else {
                // No camera: sets can still be logged by hand.
                NoCameraPanel(
                    manual = uiState.isManualEntryMode,
                    onToggleMode = { viewModel.toggleManualEntryMode() },
                    manualEntry = {
                        ManualEntryForm(
                            exerciseNames = suggestedExerciseNames(
                                uiState.customExerciseNames,
                                LocalContext.current.resources
                            ),
                            onLogSet = { name, weight, reps, notes ->
                                viewModel.logManualSet(name, weight, reps, notes)
                            }
                        )
                    },
                    permissionButton = { CameraPermissionButton(cameraPermissionState, viewModel = prompts) }
                )
            }

            // Top stack, below the camera-switch button (16 dp + 56 dp) and the REC indicator;
            // in portrait during the debug rep counter also below the HUD (8 + 96 + 8 dp), in
            // landscape the HUD is at the start corner and 72 dp is kept. One column so the
            // pieces stack: first line = rest timer chip and calibration pill (the pill drops
            // to its own line when both do not fit), only when one of them is shown; then the
            // analysis banner or results chip. While a recording runs the stack sits BELOW the
            // control panel (zIndex 10), so it can never cover Stop; otherwise it is above it.
            val restChipVisible = uiState.restTimerState?.let { !it.isComplete } == true
            val pillVisible = cameraPermissionState.status.isGranted &&
                uiState.calibrationQuality.shouldShowWarning()
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(
                        top = if (uiState.isRecording && orientation.isPortrait()) 112.dp else 72.dp,
                        start = 16.dp,
                        end = 16.dp
                    )
                    .zIndex(if (uiState.setRunningOrStarting) 5f else 15f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (restChipVisible || pillVisible) {
                    RestAndCalibrationRow(
                        restTimerState = uiState.restTimerState?.takeIf { !it.isComplete },
                        calibrationQuality = uiState.calibrationQuality.takeIf { pillVisible },
                        onSkipRest = { viewModel.skipRest() },
                        onExtendRest = { viewModel.extendRest() }
                    )
                }

                // Non-blocking analysis banner — dismissible; analysis keeps running
                // in the foreground service while the athlete starts the next set.
                // One decision for what the stack says about analyses (WorkoutState.analysisNotice).
                when (uiState.analysisNotice) {
                    AnalysisNotice.BANNER -> uiState.analysisProgress?.let {
                        AnalysisProgressBanner(
                            progress = it,
                            onDismiss = { viewModel.dismissAnalysisProgress() }
                        )
                    }
                    // Persistent counterpart to the completion snackbar: a queued analysis can
                    // finish long after a transient snackbar has gone.
                    AnalysisNotice.RESULTS_CHIP -> AnalysisResultsReadyChip(
                        count = uiState.unseenAnalysisCount,
                        onClick = { viewModel.showPendingAnalysisResults() }
                    )
                    AnalysisNotice.INDICATOR -> AnalysisInProgressIndicator(
                        count = uiState.analysisIndicatorCount,
                        onClick = { viewModel.showAnalysisProgress() }
                    )
                    AnalysisNotice.NONE -> Unit
                }
                // Persistent: a failure is not only a snackbar. Not tied to the analysis banner.
                if (uiState.failedAnalyses.isNotEmpty()) {
                    FailedAnalysisRow(
                        failed = uiState.failedAnalyses,
                        onRetry = viewModel::retryFailedAnalysis,
                        onDiscard = viewModel::dismissFailedAnalysis
                    )
                }
                if (uiState.showDefaultHeightBanner) {
                    DefaultHeightBanner(
                        onSetHeight = if (uiState.canSetHeightFromBanner) onNavigateToCalibration else null,
                        onDismiss = { viewModel.dismissDefaultHeightBanner() }
                    )
                }
            }
        }
    }

    // Surface analysis errors via the snackbar.
    LaunchedEffect(uiState.analysisError) {
        uiState.analysisError?.let { message ->
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Long)
            viewModel.clearAnalysisError()
        }
    }

    // Transient video action feedback (save-to-gallery result).
    LaunchedEffect(uiState.videoMessage) {
        uiState.videoMessage?.let { message ->
            snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
            viewModel.clearVideoMessage()
        }
    }

    val viewResultsLabel = stringResource(R.string.analysis_view_results)

    // Background analysis finished while the banner was dismissed.
    LaunchedEffect(uiState.analysisCompleteMessage, viewResultsLabel) {
        uiState.analysisCompleteMessage?.let { message ->
            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = viewResultsLabel,
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.showPendingAnalysisResults()
            }
            viewModel.clearAnalysisCompleteMessage()
        }
    }

    // Post-set summary sheet (includes set video playback when present)
    if (uiState.isSetSummaryVisible) {
        uiState.lastSetSummary?.let { summary ->
            val closeGuard = rememberSummaryCloseGuard(
                videoAtRisk = uiState.unsavedAnnotatedVideo,
                onSaveAndClose = { viewModel.saveVideoAndDismissSummary() },
                onClose = { viewModel.dismissSummary() }
            )
            SetSummarySheet(
                summary = summary,
                sheetState = closeGuard.sheetState,
                annotatedVideo = uiState.annotatedVideo,
                playbackIsAnnotated = uiState.playbackIsAnnotated,
                plateReanalysis = uiState.plateReanalysis,
                loadPlateFrame = viewModel::loadPlateFrame,
                onPlateTapped = viewModel::reanalyzeWithPlateTap,
                onShareVideo = { viewModel.shareAnnotatedVideo() },
                onSaveVideo = { viewModel.saveAnnotatedVideoToGallery() },
                onDeleteVideo = { viewModel.deleteAnnotatedVideo() },
                onDismiss = closeGuard.requestClose
            )
        }
    }

    // PR celebration: a top-level window, so above the set summary sheet. Not composed while
    // a recording runs: a window takes the touch, and the first tap on Stop would only close
    // it. The records stay in the state, so the card shows (and its 5 s start) when the
    // recording stops.
    if (!uiState.isRecording && !uiState.isVideoRecording && uiState.countdownSecondsLeft == null) {
        PrCelebrationOverlay(
            records = uiState.newPersonalRecords,
            onDismiss = { viewModel.dismissPRCelebration() }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetSummarySheet(
    summary: SetSummary,
    onDismiss: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(),
    annotatedVideo: AnnotatedVideoInfo? = null,
    playbackIsAnnotated: Boolean = false,
    plateReanalysis: PlateReanalysis? = null,
    loadPlateFrame: suspend (String) -> android.graphics.Bitmap? = { null },
    onPlateTapped: (Pair<Float, Float>) -> Unit = {},
    onShareVideo: () -> Unit = {},
    onSaveVideo: () -> Unit = {},
    onDeleteVideo: () -> Unit = {}
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .padding(horizontal = Spacing.md)
                .padding(bottom = Spacing.lg)
                .verticalScroll(rememberScrollState())
        ) {
            // Header
            Text(
                text = stringResource(R.string.set_summary_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            val isJump = summary.exerciseType.isJumpExercise()
            val showWeight = summary.exerciseType.hasExternalLoad()
            Text(
                text = summary.exerciseType.label() +
                    (if (showWeight) " \u00B7 ${formatKg(summary.weight.value)}" else "") + " \u00B7 " +
                    pluralStringResource(
                        R.plurals.set_summary_reps_format,
                        summary.targetReps.value,
                        summary.completedReps.value,
                        summary.targetReps.value
                    ),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(Spacing.md))

            // Annotated video preview (Feature 09) — shareable clip with the
            // skeleton + velocity + rep counter burned in.
            annotatedVideo?.let { video ->
                com.liftr.ui.components.VideoPreviewCard(
                    videoPath = video.path,
                    sizeBytes = video.sizeBytes,
                    isAnnotated = playbackIsAnnotated,
                    savedToGallery = video.savedToGallery,
                    onShare = onShareVideo,
                    onSaveToGallery = onSaveVideo,
                    onDelete = onDeleteVideo
                )
                Spacer(modifier = Modifier.height(Spacing.md))
            }

            // Quality scoring rates depth, bar path and tempo, which don't
            // apply to jumps; jumps list each height instead.
            if (summary.cameraView == CameraView.FRONT) {
                Text(
                    text = stringResource(
                        if (isJump) R.string.jump_filmed_from_front else R.string.lift_filmed_from_front
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = Spacing.sm)
                        .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
            if (summary.headOutOfFrame) {
                Text(
                    text = stringResource(R.string.jump_head_out_of_frame),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = Spacing.sm)
                        .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
            if (summary.videoSpeedSuspect) {
                Text(
                    text = stringResource(R.string.video_speed_suspect),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = Spacing.sm)
                        .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
            if (isJump && summary.allJumpsSuspect) {
                Text(
                    text = stringResource(R.string.jump_all_suspect),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = Spacing.sm)
                        .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
            if (summary.completedReps.value == 0) {
                Text(
                    text = stringResource(R.string.set_summary_no_reps),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = Spacing.md)
                )
            } else if (isJump) {
                JumpHeightList(
                    heights = summary.repJumpHeights,
                    apexHeights = summary.repApexHeights,
                    velocities = summary.repVelocities,
                    powers = summary.repPeakPowers,
                    suspect = { summary.jumpQuality(it) == JumpQuality.SUSPECT },
                    excludedCount = summary.excludedJumpCount,
                    mechanics = summary.repMechanics,
                    contactTimesMs = summary.repContactTimesMs,
                    rsis = summary.repReactiveStrengthIndices
                )
            } else {
                // Overall score bar
                ScoreBar(score = summary.overallScore, grade = summary.overallGrade)
                Spacer(modifier = Modifier.height(Spacing.sm))
                ScoreBreakdown.of(summary.repScores.map { it.parts })?.let { ScoreBreakdownRow(it, summary.exerciseType) }

                Spacer(modifier = Modifier.height(Spacing.md))
            }

            // What to correct comes before the numbers.
            FormIssuesSection(summary.aggregateFormIssues)

            // Per-rep score table
            if (!isJump && summary.repScores.isNotEmpty()) {
                RepScoreTable(
                    scores = summary.repScores,
                    exerciseType = summary.exerciseType,
                    velocities = summary.repVelocities,
                    bestIndex = summary.bestRepIndex,
                    worstIndex = summary.worstRepIndex,
                    catchTypes = summary.repCatchTypes
                )
                summary.catchCounts.takeIf { it.isNotEmpty() }?.let {
                    Text(
                        text = "${stringResource(R.string.set_summary_catch_header)}: ${it.catchCountsText()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Spacing.xs)
                    )
                }
            }

            if (!isJump && summary.hasPlateRepMetrics) {
                Spacer(modifier = Modifier.height(Spacing.md))
                PlateRepMetricsTable(summary)
            }

            if (!isJump && summary.exerciseType.tracksBarPlate() && summary.barTrackSource == BarTrackSource.LANDMARKS) {
                PlateNotFoundNotice(plateReanalysis, loadPlateFrame, onPlateTapped)
            }

            // Bar path replay card
            if (summary.repBarPaths.isNotEmpty() && summary.exerciseType.hasBarPath()) {
                Spacer(modifier = Modifier.height(Spacing.md))
                BarPathReplayCard(
                    repBarPaths = summary.repBarPaths,
                    title = if (isJump) stringResource(R.string.center_of_mass_path_title)
                    else stringResource(R.string.bar_path_title),
                )
            }

            Spacer(modifier = Modifier.height(Spacing.md))

            // Stats row
            StatRow {
                if (isJump) {
                    StatItem(
                        label = stringResource(R.string.set_summary_best_jump),
                        value = summary.bestJumpHeight?.let { jumpHeights(it, summary.bestApexHeight) } ?: "–"
                    )
                    StatItem(
                        label = stringResource(R.string.set_summary_avg_jump),
                        value = summary.avgJumpHeight?.let { jumpHeights(it, summary.avgApexHeight) } ?: "–"
                    )
                } else {
                    StatItem(
                        label = stringResource(R.string.set_summary_avg_velocity),
                        value = "%.2f m/s".format(summary.avgVelocity.value)
                    )
                }
                if (isJump) {
                    summary.setRsi?.let { rsi ->
                        StatItem(
                            label = stringResource(
                                if (summary.bestFiveMeanRsi != null) R.string.set_summary_rsi_best_five
                                else R.string.set_summary_best_rsi
                            ),
                            value = "%.2f".format(rsi)
                        )
                    }
                }
                StatItem(
                    label = stringResource(R.string.set_summary_velocity_loss),
                    value = "${(summary.velocityLossPercent * 100).toInt()}%"
                )
            }

            Spacer(modifier = Modifier.height(Spacing.md))

            // Dismiss button
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.set_summary_dismiss))
            }
        }
    }
}

/**
 * One row per jump: height, takeoff velocity and, with a body mass, peak power.
 * Jumps that failed the free-fall check stay listed, so the lifter sees every
 * jump, but are dimmed and marked: their numbers don't count toward best and
 * average, and [excludedCount] says how many were left out.
 */
@Composable
private fun JumpHeightList(
    heights: List<Meters>,
    apexHeights: List<Meters?>,
    velocities: List<MetersPerSecond>,
    powers: List<Watts?>,
    suspect: (Int) -> Boolean,
    excludedCount: Int,
    mechanics: List<JumpMechanics?>,
    contactTimesMs: List<Float?>,
    rsis: List<Float?>
) {
    Column {
        if (apexHeights.any { it != null }) {
            Text(
                text = stringResource(R.string.jump_heights_legend),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        heights.forEachIndexed { index, height ->
            val isSuspect = suspect(index)
            val color = if (isSuspect) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            else Color.Unspecified
            val contactMs = contactTimesMs.getOrNull(index)
            val rsi = rsis.getOrNull(index)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = Spacing.xs),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.set_summary_jump_number, index + 1) +
                        (if (isSuspect) "  \u26A0" else ""),
                    style = MaterialTheme.typography.bodyMedium,
                    color = color
                )
                Text(
                    text = jumpHeights(height, apexHeights.getOrNull(index)) +
                        (velocities.getOrNull(index)?.let { "  \u00B7  %.2f m/s".format(it.value) } ?: "") +
                        (powers.getOrNull(index)?.let { "  \u00B7  %.0f W".format(it.value) } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isSuspect) FontWeight.Normal else FontWeight.SemiBold,
                    color = color
                )
            }
            mechanics.getOrNull(index)?.let {
                Text(
                    text = stringResource(
                        R.string.jump_push_off_summary,
                        it.pushOffM * 100f, it.meanForceN, it.meanVelocity, it.meanPowerW
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.End
                )
            }
            // Rebound jumps: the ground contact before the takeoff, and RSI.
            if (contactMs != null && rsi != null) {
                Text(
                    text = stringResource(R.string.jump_contact_rsi, contactMs, rsi),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.End
                )
            }
        }
        if (excludedCount > 0) {
            Text(
                text = "\u26A0 " + pluralStringResource(R.plurals.jump_suspect_excluded, excludedCount, excludedCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    Spacer(modifier = Modifier.height(Spacing.md))
}

/** Flight-time height, then the takeoff-to-apex one when measured: "42 / 40 cm". */
@Composable
private fun jumpHeights(flight: Meters, apex: Meters?): String =
    if (apex != null) stringResource(R.string.jump_heights_cm, flight.value * 100, apex.value * 100)
    else stringResource(R.string.jump_height_cm, flight.value * 100)

@Composable
fun ScoreBar(score: Int, grade: ScoreGrade) {
    val gradeColor = Color(grade.colorHex)

    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "$score/100",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = gradeColor
            )
            Text(
                text = stringResource(grade.labelRes),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = gradeColor
            )
        }
        Spacer(modifier = Modifier.height(Spacing.xs))
        LinearProgressIndicator(
            progress = { score / 100f },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp),
            color = gradeColor,
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
    }
}

@Composable
fun RepScoreTable(
    scores: List<RepQualityScore>,
    exerciseType: ExerciseType,
    velocities: List<com.liftr.domain.value.MetersPerSecond>,
    bestIndex: Int,
    worstIndex: Int,
    catchTypes: List<CatchType?> = emptyList()
) {
    val showCatch = catchTypes.any { it != null }
    // The score comes first: with long words or large text the last columns are reached by scrolling.
    val headers = listOfNotNull(
        stringResource(R.string.set_summary_rep_header),
        stringResource(R.string.set_summary_score_header),
        withSpeedUnit(R.string.set_summary_vel_header),
        stringResource(exerciseType.depthPartLabelRes).takeIf { exerciseType.scoresDepth() },
        stringResource(R.string.set_summary_bar_path_header).takeIf { exerciseType.scoresBarPath() },
        stringResource(R.string.set_summary_tempo_header),
        stringResource(R.string.set_summary_form_header),
        stringResource(R.string.set_summary_catch_header).takeIf { showCatch }
    )
    val rows = scores.mapIndexed { index, score ->
        val marker = when (index) {
            bestIndex -> " \u2605" // star
            worstIndex -> " \u25BC" // down triangle
            else -> ""
        }
        listOfNotNull(
            SummaryCell("${index + 1}"),
            SummaryCell("${score.totalScore}$marker", Color(score.grade.colorHex)),
            SummaryCell(velocities.getOrNull(index)?.let { "%.2f".format(it.value) } ?: "-"),
            SummaryCell("${score.depthScore}" + if (score.depthAchieved) " \u2713" else "")
                .takeIf { exerciseType.scoresDepth() },
            SummaryCell("${score.barPathScore}").takeIf { exerciseType.scoresBarPath() },
            SummaryCell("${score.tempoScore}"),
            SummaryCell("${score.formScore}"),
            SummaryCell(catchTypes.getOrNull(index)?.label() ?: "-").takeIf { showCatch }
        )
    }
    SummaryTable(headers, rows)
}

/** "Average up (m/s)": the header of a column of speeds, whose cells are bare numbers. */
@Composable
private fun withSpeedUnit(@StringRes label: Int): String =
    stringResource(R.string.speed_column_header, stringResource(label))

/** Plate-tracked video analyses fill the phase lists; other lifts leave them empty. */
private val SetSummary.hasPlateRepMetrics: Boolean
    get() = repEccentricVelocities.isNotEmpty() || repPauseMs.isNotEmpty()

@Composable
private fun PlateRepMetricsTable(summary: SetSummary) {
    val showRom = summary.repRangeOfMotion.isNotEmpty()
    val headers = listOfNotNull(
        stringResource(R.string.set_summary_rep_header),
        withSpeedUnit(summary.exerciseType.concentricMeanHeaderRes()),
        withSpeedUnit(summary.exerciseType.concentricPeakHeaderRes()),
        withSpeedUnit(summary.exerciseType.eccentricHeaderRes()),
        stringResource(summary.exerciseType.pauseLabelRes()),
        stringResource(R.string.set_summary_rom_header).takeIf { showRom }
    )
    fun speed(value: MetersPerSecond?) = SummaryCell(value?.let { "%.2f".format(it.value) } ?: "-")
    val reps = maxOf(summary.repEccentricVelocities.size, summary.repPauseMs.size, summary.repVelocities.size)
    val rows = (0 until reps).map { index ->
        listOfNotNull(
            SummaryCell("${index + 1}"),
            speed(summary.repVelocities.getOrNull(index)),
            speed(summary.repPeakVelocities.getOrNull(index)),
            speed(summary.repEccentricVelocities.getOrNull(index)),
            SummaryCell(summary.repPauseMs.getOrNull(index)?.let { "%.1f s".format(it / 1000f) } ?: "-"),
            SummaryCell(summary.repRangeOfMotion.getOrNull(index)?.let { "%.0f cm".format(it.value * 100) } ?: "-")
                .takeIf { showRom }
        )
    }
    SummaryTable(headers, rows)
}

// Uses shared StatItem from com.liftr.ui.components.common

@Composable
fun CameraPreview(
    cameraManager: CameraManager,
    onFrameAnalyzed: (androidx.camera.core.ImageProxy) -> Unit,
    modifier: Modifier = Modifier,
    // Feature 17: choose CameraX binding based on the analysis pipeline.
    recordingMode: Boolean = false,
    repCounterEnabled: Boolean = false,
    isVideoRecording: Boolean = false,
    failedRecordings: Int = 0,
    videoRecordingManager: com.liftr.vision.camera.VideoRecordingManager? = null,
    preferHighSpeed: Boolean = false,
    previewPoseSampler: PreviewPoseSampler? = null,
    onPreviewPose: ((PoseResult) -> Unit)? = null
) {
    val lifecycleOwner = LocalLifecycleOwner.current

    // Create PreviewView only once
    val previewView = remember {
        mutableStateOf<PreviewView?>(null)
    }

    // Only log on first composition and key changes
    LaunchedEffect(Unit) {
        Timber.tag(TAG_WORKOUT).d("CameraPreview composable created")
    }

    AndroidView(
        factory = { ctx ->
            Timber.tag(TAG_WORKOUT).d("Creating PreviewView")
            PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FIT_CENTER
                previewView.value = this
            }
        },
        modifier = modifier,
        update = { /* No updates needed */ }
    )

    // (Re)bind the camera when the view is ready or the binding changes, never mid-recording.
    // The gate keeps it open when a set ends: isVideoRecording is a key only so that a change
    // made during the recording is applied after it.
    val bindingGate = remember(cameraManager) { CameraBindingGate() }
    val binding = previewView.value?.let { view ->
        CameraBinding(view to lifecycleOwner, recordingMode, repCounterEnabled, preferHighSpeed, failedRecordings)
    }
    LaunchedEffect(bindingGate, binding, isVideoRecording) {
        previewView.value?.let { view ->
            // A rebind keeps the lens the athlete switched to. The first bind of the screen is
            // always the back camera, whatever another screen left selected.
            val useFrontCamera = bindingGate.hasBound && cameraManager.isFrontCamera()
            if (binding == null || !bindingGate.shouldBind(binding, isVideoRecording)) return@LaunchedEffect
            cameraManager.stopCamera()
            if (recordingMode && videoRecordingManager != null) {
                Timber.tag(TAG_WORKOUT).i("Starting camera in RECORDING mode (repCounter=$repCounterEnabled)")
                cameraManager.startCameraForRecording(
                    lifecycleOwner = lifecycleOwner,
                    previewView = view,
                    videoRecordingManager = videoRecordingManager,
                    withRepCounter = repCounterEnabled,
                    onFrameAnalyzed = if (repCounterEnabled) onFrameAnalyzed else null,
                    useFrontCamera = useFrontCamera,
                    preferHighSpeed = preferHighSpeed
                )
            } else {
                Timber.tag(TAG_WORKOUT).i("Starting camera in ANALYSIS_ONLY mode")
                cameraManager.startCamera(
                    lifecycleOwner = lifecycleOwner,
                    previewView = view,
                    onFrameAnalyzed = onFrameAnalyzed,
                    useFrontCamera = useFrontCamera
                )
            }
        } ?: Timber.tag(TAG_WORKOUT).w("LaunchedEffect: PreviewView is null")
    }

    val sampling = onPreviewPose != null
    val currentOnPreviewPose by rememberUpdatedState(onPreviewPose)
    LaunchedEffect(previewView.value, previewPoseSampler, sampling) {
        val view = previewView.value ?: return@LaunchedEffect
        if (!sampling || previewPoseSampler == null) return@LaunchedEffect
        previewPoseSampler.sample(view) { pose -> currentOnPreviewPose?.invoke(pose) }
    }

    DisposableEffect(Unit) {
        Timber.tag(TAG_WORKOUT).d("DisposableEffect: CameraPreview created")
        onDispose {
            Timber.tag(TAG_WORKOUT).i("DisposableEffect: CameraPreview disposing, stopping camera")
            cameraManager.stopCamera()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExerciseSelector(
    selectedExercise: com.liftr.domain.model.ExerciseType,
    onExerciseSelected: (com.liftr.domain.model.ExerciseType) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = modifier
    ) {
        OutlinedTextField(
            value = selectedExercise.label(),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.exercise_label)) },
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
            },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                unfocusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
            )
        )

        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            ExerciseType.entries.forEach { exercise ->
                DropdownMenuItem(
                    text = { Text(exercise.label()) },
                    onClick = {
                        onExerciseSelected(exercise)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
fun WorkoutSetupPanel(
    selectedExercise: com.liftr.domain.model.ExerciseType,
    weight: Float,
    targetReps: Int,
    onExerciseSelected: (com.liftr.domain.model.ExerciseType) -> Unit,
    onWeightChanged: (Float) -> Unit,
    onTargetRepsChanged: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    // Keyed on the exercise, not on the weight: the weight changes with every keystroke
    // and would rewrite what the user is typing ("102," would turn into "102").
    var weightText by remember(selectedExercise) {
        mutableStateOf(formatWeightInput(weight))
    }
    var weightEdited by remember(selectedExercise) { mutableStateOf(false) }
    var repsText by remember(targetReps) {
        mutableStateOf(targetReps.toString())
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                RoundedCornerShape(16.dp)
            )
            .padding(Spacing.sm + Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        ExerciseSelector(
            selectedExercise = selectedExercise,
            onExerciseSelected = onExerciseSelected,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            // Bodyweight exercises (vertical jump) take no weight.
            val hasLoad = selectedExercise.hasExternalLoad()
            OutlinedTextField(
                value = if (hasLoad) weightText else "",
                onValueChange = { text ->
                    weightText = text
                    weightEdited = true
                    parseWeightKg(text)?.let { onWeightChanged(it) }
                },
                enabled = hasLoad,
                // Blank or invalid text keeps the last valid weight and is flagged.
                isError = hasLoad && weightFieldHasError(weightText, weightEdited),
                label = { Text(stringResource(if (hasLoad) R.string.weight_label else R.string.bodyweight_only)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
                )
            )
            OutlinedTextField(
                value = repsText,
                onValueChange = { text ->
                    repsText = text
                    parseTargetReps(text)?.let { onTargetRepsChanged(it) }
                },
                // Blank or invalid text keeps the last valid target and is flagged.
                isError = parseTargetReps(repsText) == null,
                label = { Text(stringResource(R.string.target_reps)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
                )
            )
        }
    }
}

@Composable
fun WorkoutInfoChip(
    exerciseName: String,
    weight: Float?,
    targetReps: Int,
    modifier: Modifier = Modifier
) {
    Text(
        text = exerciseName + (weight?.let { " \u00B7 ${formatKg(it)}" } ?: "") + " \u00B7 " +
            pluralStringResource(R.plurals.reps_count, targetReps, targetReps),
        style = MaterialTheme.typography.labelLarge,
        color = Color.White,
        modifier = modifier
            .background(
                Color.Black.copy(alpha = 0.6f),
                RoundedCornerShape(20.dp)
            )
            .padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

@Composable
fun VelocityLossStopAlert(
    thresholdPercent: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .background(VbtStopAlert.copy(alpha = 0.95f), RoundedCornerShape(12.dp))
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.vbt_stop_alert_title, thresholdPercent),
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.vbt_stop_alert_message),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.9f)
            )
        }
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.content_desc_dismiss),
                tint = Color.White
            )
        }
    }
}

/**
 * Compact banner explaining the active analysis mode so a first-time user knows
 * what to expect when they tap record.
 */
@Composable
fun AnalysisModeHint(
    mode: AnalysisMode,
    modifier: Modifier = Modifier
) {
    val (title, subtitle) = when (mode) {
        AnalysisMode.POST_EXERCISE ->
            stringResource(R.string.analysis_mode_post_title) to
                stringResource(R.string.analysis_mode_post_subtitle)
        AnalysisMode.REAL_TIME ->
            stringResource(R.string.analysis_mode_realtime_title) to
                stringResource(R.string.analysis_mode_realtime_subtitle)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                RoundedCornerShape(12.dp)
            )
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onPrimaryContainer
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
        )
    }
}

/** Compact, dismissible pointer to slow-motion import for the session. */
@Composable
fun HighSpeedHint(
    visible: Boolean,
    onImport: () -> Unit,
    modifier: Modifier = Modifier
) {
    var dismissed by rememberSaveable { mutableStateOf(false) }
    if (!visible || dismissed) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.92f),
                RoundedCornerShape(12.dp)
            )
            .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.high_speed_unavailable_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
            TextButton(onClick = onImport) { Text(stringResource(R.string.import_video)) }
        }
        IconButton(onClick = { dismissed = true }) {
            Icon(
                Icons.Default.Close,
                contentDescription = stringResource(R.string.high_speed_hint_dismiss)
            )
        }
    }
}

/**
 * Every exercise is measured correctly only when filmed side-on: says so, and
 * turns into a warning while the camera sees the athlete from the front.
 */
@Composable
fun CameraViewHint(
    frontViewDetected: Boolean,
    exercise: ExerciseType,
    modifier: Modifier = Modifier
) {
    val (background, content) = if (frontViewDetected) {
        MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    }
    Text(
        text = stringResource(
            when {
                frontViewDetected && exercise.isJumpExercise() -> R.string.jump_front_view_warning
                frontViewDetected -> R.string.lift_front_view_warning
                exercise == ExerciseType.APPROACH_JUMP -> R.string.jump_approach_side_view_hint
                exercise.isJumpExercise() -> R.string.jump_side_view_hint
                exercise == ExerciseType.BENCH_PRESS -> R.string.bench_side_view_hint
                else -> R.string.lift_side_view_hint
            }
        ),
        style = MaterialTheme.typography.bodySmall,
        fontWeight = if (frontViewDetected) FontWeight.SemiBold else FontWeight.Normal,
        color = content,
        modifier = modifier
            .fillMaxWidth()
            .background(background.copy(alpha = 0.92f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    )
}

// Helper ViewModel to inject CameraManager + VideoRecordingManager
@dagger.hilt.android.lifecycle.HiltViewModel
class WorkoutCameraViewModel @Inject constructor(
    val cameraManager: CameraManager,
    val videoRecordingManager: com.liftr.vision.camera.VideoRecordingManager,
    val previewPoseSampler: PreviewPoseSampler
) : androidx.lifecycle.ViewModel()

/** Says the speeds are estimated (the plate was not found) and offers the tap fallback while the recording is kept. */
@Composable
private fun PlateNotFoundNotice(
    plateReanalysis: PlateReanalysis?,
    loadPlateFrame: suspend (String) -> android.graphics.Bitmap?,
    onPlateTapped: (Pair<Float, Float>) -> Unit
) {
    var showTapDialog by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm)) {
        Text(
            text = stringResource(
                if (plateReanalysis?.tapped == true) R.string.set_summary_bar_still_estimated_hint
                else R.string.set_summary_bar_estimated_hint
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (plateReanalysis != null && java.io.File(plateReanalysis.videoPath).exists()) {
            TextButton(onClick = { showTapDialog = true }) {
                Text(stringResource(R.string.set_summary_tap_plate))
            }
        }
    }
    if (showTapDialog && plateReanalysis != null) {
        TapPlateDialog(
            videoPath = plateReanalysis.videoPath,
            loadFrame = loadPlateFrame,
            onTap = { seed ->
                showTapDialog = false
                onPlateTapped(seed)
            },
            onDismiss = { showTapDialog = false }
        )
    }
}

/** The first decoded frame, shown fitted; a tap becomes normalized frame coordinates. */
@Composable
private fun TapPlateDialog(
    videoPath: String,
    loadFrame: suspend (String) -> android.graphics.Bitmap?,
    onTap: (Pair<Float, Float>) -> Unit,
    onDismiss: () -> Unit
) {
    var frame by remember(videoPath) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var failed by remember(videoPath) { mutableStateOf(false) }
    LaunchedEffect(videoPath) {
        val loaded = loadFrame(videoPath)
        frame = loaded
        failed = loaded == null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tap_plate_dialog_title)) },
        text = {
            Column {
                Text(
                    text = stringResource(
                        if (failed) R.string.tap_plate_frame_failed else R.string.tap_plate_dialog_hint
                    ),
                    style = MaterialTheme.typography.bodySmall
                )
                frame?.let { bitmap ->
                    Spacer(modifier = Modifier.height(Spacing.sm))
                    var boxSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 480.dp)
                            .onSizeChanged { boxSize = it }
                            .pointerInput(bitmap) {
                                detectTapGestures { tap ->
                                    val scaling = OverlayCoordinateTransform.calculateScaling(
                                        bitmap.width, bitmap.height,
                                        boxSize.width.toFloat(), boxSize.height.toFloat(), 0
                                    )
                                    val (x, y) = OverlayCoordinateTransform.fromCanvasOffset(tap.x, tap.y, scaling)
                                    // Taps on the letterbox bars are not on the frame.
                                    if (x in 0f..1f && y in 0f..1f) onTap(Pair(x, y))
                                }
                            }
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}
