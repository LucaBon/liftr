package com.liftr.ui.screens.workout

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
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
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.PoseResult
import com.liftr.ui.common.CameraPermissionButton
import com.liftr.ui.common.DevicePermissionPromptsViewModel
import com.liftr.ui.common.HardwareKeyRouter
import com.liftr.ui.common.LocalHardwareKeyRouter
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
import com.liftr.ui.components.ManualEntryForm
import com.liftr.ui.components.PoseOverlay
import com.liftr.ui.components.PrCelebrationOverlay
import com.liftr.ui.components.RealTimeFeedbackOverlay
import com.liftr.ui.components.RecordingIndicator
import com.liftr.ui.components.RestAndCalibrationRow
import com.liftr.ui.components.TempoProgressBar
import com.liftr.ui.theme.Spacing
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

                // Control panel at bottom, never taller than the picture. Landscape caps width +
                // height. What does not fit scrolls; Start and Stop stay on screen.
                val isLandscape = !orientation.isPortrait()
                val screenHeightDp = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp
                val panelModifier = Modifier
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
                    .zIndex(10f)
                when {
                    uiState.isRecording || uiState.isVideoRecording -> RecordingPanel(
                        state = uiState,
                        onDismissAlert = { viewModel.dismissVelocityLossAlert() },
                        onStop = { viewModel.stopRecording() },
                        modifier = panelModifier
                    )
                    uiState.isManualEntryMode -> WorkoutBottomPanel(modifier = panelModifier) {
                        EntryModeChips(manual = true, onToggle = { viewModel.toggleManualEntryMode() })
                        ManualEntryForm(
                            exerciseNames = suggestedExerciseNames(
                                uiState.customExerciseNames,
                                LocalContext.current.resources
                            ),
                            onLogSet = { name, weight, reps, notes ->
                                viewModel.logManualSet(name, weight, reps, notes)
                            }
                        )
                    }
                    else -> CameraSetupPanel(
                        state = uiState,
                        highSpeedMissing = shouldWarnHighSpeedUnavailable(
                            uiState.selectedExercise,
                            if (uiState.repCounterEnabled) null else recordingFps
                        ),
                        actions = CameraSetupActions(
                            onToggleMode = { viewModel.toggleManualEntryMode() },
                            onExerciseSelected = { viewModel.setExercise(it) },
                            onWeightChanged = { viewModel.setWeight(it) },
                            onTargetRepsChanged = { viewModel.setTargetReps(it) },
                            onTempoModeChanged = { viewModel.toggleTempoMode(it) },
                            onTempoChanged = { viewModel.setTempoPrescription(it) },
                            onImportVideo = importVideo,
                            onStart = { viewModel.startRecording() }
                        ),
                        modifier = panelModifier
                    )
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
                videoActions = SummaryVideoActions(
                    onShare = { viewModel.shareAnnotatedVideo() },
                    onSave = { viewModel.saveAnnotatedVideoToGallery() },
                    onDelete = { viewModel.deleteAnnotatedVideo() }
                ),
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
            .padding(horizontal = Spacing.sm + Spacing.xs)
            .padding(top = Spacing.sm),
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

// Helper ViewModel to inject CameraManager + VideoRecordingManager
@dagger.hilt.android.lifecycle.HiltViewModel
class WorkoutCameraViewModel @Inject constructor(
    val cameraManager: CameraManager,
    val videoRecordingManager: com.liftr.vision.camera.VideoRecordingManager,
    val previewPoseSampler: PreviewPoseSampler
) : androidx.lifecycle.ViewModel()
