package com.liftr.feedback

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.SavedStateHandle
import com.liftr.domain.exercise.ExercisePhaseState
import com.liftr.domain.exercise.FormValidationResult
import com.liftr.domain.exercise.VelocityLossState
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.CalibrationQuality
import com.liftr.domain.model.FeedbackEvent
import com.liftr.domain.model.PoseResult
import com.liftr.domain.model.VelocityData
import com.liftr.domain.repository.CalibrationRepository
import com.liftr.domain.repository.SettingsRepository
import com.liftr.domain.usecase.FrameProcessingResult
import com.liftr.domain.usecase.PhaseResult
import com.liftr.domain.repository.CustomExerciseRepository
import com.liftr.domain.usecase.AnalyzeRepUseCase
import com.liftr.domain.usecase.CheckPersonalRecordsUseCase
import com.liftr.domain.usecase.LogManualSetUseCase
import com.liftr.domain.usecase.ProcessWorkoutFrameUseCase
import com.liftr.domain.usecase.SaveWorkoutUseCase
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import com.liftr.domain.vision.IPoseDetector
import com.liftr.data.export.VideoShareManager
import com.liftr.ui.screens.workout.ElapsedClock
import com.liftr.ui.screens.workout.RealTimeModeGate
import com.liftr.ui.screens.workout.WorkoutViewModel
import com.liftr.service.VideoAnalysisService
import com.liftr.vision.camera.CameraManager
import com.liftr.vision.camera.VideoRecordingManager
import com.liftr.domain.model.MovementPhase
import android.content.Context
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Integration tests verifying that [WorkoutViewModel] emits the correct
 * [FeedbackEvent]s when processing frame results.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutViewModelFeedbackTest {

    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var feedbackEmitter: FakeFeedbackEmitter
    private lateinit var processFrameUseCase: ProcessWorkoutFrameUseCase
    private lateinit var analyzeRepUseCase: AnalyzeRepUseCase
    private lateinit var saveWorkoutUseCase: SaveWorkoutUseCase
    private lateinit var checkPersonalRecordsUseCase: CheckPersonalRecordsUseCase
    private lateinit var logManualSetUseCase: LogManualSetUseCase
    private lateinit var customExerciseRepository: CustomExerciseRepository
    private lateinit var calibrationRepository: CalibrationRepository
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var videoRecordingManager: VideoRecordingManager
    private lateinit var videoShareManager: VideoShareManager
    private lateinit var cameraManager: CameraManager
    private lateinit var poseDetector: IPoseDetector
    private lateinit var context: Context
    private lateinit var logger: Logger
    private lateinit var viewModel: WorkoutViewModel

    private val allowedGate = object : RealTimeModeGate() {
        override val allowed = true
        override val repCounterAllowed = true
    }

    private val elapsedClock = object : ElapsedClock() {
        override fun nowMs() = testDispatcher.scheduler.currentTime
    }

    private val mockPoseResult = mockk<PoseResult>(relaxed = true)
    private val mockVelocityData = VelocityData(
        instantaneous = MetersPerSecond(0.80f),
        average = MetersPerSecond(0.75f),
        position = Meters(0.30f),
        timestamp = System.currentTimeMillis()
    )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        // The ViewModel collects the process-global result bus; keep it out of it.
        mockkObject(VideoAnalysisService.Companion)
        every { VideoAnalysisService.results(any()) } returns emptyFlow()

        feedbackEmitter = FakeFeedbackEmitter()
        processFrameUseCase = mockk(relaxed = true)
        analyzeRepUseCase = mockk(relaxed = true)
        saveWorkoutUseCase = mockk(relaxed = true)
        checkPersonalRecordsUseCase = mockk(relaxed = true)
        logManualSetUseCase = mockk(relaxed = true)
        customExerciseRepository = mockk()
        calibrationRepository = mockk()
        settingsRepository = mockk()
        videoRecordingManager = mockk(relaxed = true)
        videoShareManager = mockk(relaxed = true)
        cameraManager = mockk(relaxed = true)
        poseDetector = mockk(relaxed = true)
        every { poseDetector.isAvailable() } returns true
        every { poseDetector.availability } returns MutableStateFlow(true)
        context = mockk(relaxed = true)
        logger = mockk(relaxed = true)

        // Default settings flows
        every { calibrationRepository.getCalibrationData() } returns flowOf(null)
        every { settingsRepository.getBooleanSetting("vbt_zones_enabled", true) } returns flowOf(true)
        every { settingsRepository.getFloatSetting("velocity_loss_threshold", any()) } returns flowOf(0.20f)
        every { settingsRepository.getBooleanSetting("audio_feedback_enabled", true) } returns flowOf(true)
        every { settingsRepository.getBooleanSetting("haptic_feedback_enabled", true) } returns flowOf(true)
        every { settingsRepository.getBooleanSetting("rest_timer_enabled", true) } returns flowOf(true)
        every { settingsRepository.getBooleanSetting("tempo_mode_enabled", false) } returns flowOf(false)
        stubCountdownSettings()
        every { settingsRepository.getStringSetting("last_tempo_prescription", "") } returns flowOf("")
        every { settingsRepository.getStringSetting("feedback_language", any()) } returns flowOf("SYSTEM")
        every { settingsRepository.getStringSetting("feedback_verbosity", any()) } returns flowOf("MINIMAL")
        every { settingsRepository.getStringSetting("feedback_tts_engine", "") } returns flowOf("")
        every { customExerciseRepository.getExerciseNames() } returns flowOf(emptyList())

        viewModel = WorkoutViewModel(
            processFrameUseCase = processFrameUseCase,
            analyzeRepUseCase = analyzeRepUseCase,
            saveWorkoutUseCase = saveWorkoutUseCase,
            checkPersonalRecordsUseCase = checkPersonalRecordsUseCase,
            logManualSetUseCase = logManualSetUseCase,
            customExerciseRepository = customExerciseRepository,
            calibrationRepository = calibrationRepository,
            settingsRepository = settingsRepository,
            feedbackEmitter = feedbackEmitter,
            videoRecordingManager = videoRecordingManager,
            postExerciseRecorder = mockk(relaxed = true),
            videoStorageRepository = mockk(relaxed = true),
            workoutDraftRepository = mockk(relaxed = true) { coEvery { load() } returns null },
            videoShareManager = videoShareManager,
            cameraManager = cameraManager,
            poseDetector = poseDetector,
            realTimeModeGate = allowedGate,
            elapsedClock = elapsedClock,
            context = context,
            logger = logger,
            savedStateHandle = SavedStateHandle()
        )

        // Let init coroutines complete
        testDispatcher.scheduler.advanceUntilIdle()
    }

    private fun stubCountdownSettings() {
        every { settingsRepository.getBooleanSetting("auto_stop_on_target_reps", true) } returns flowOf(true)
        every { settingsRepository.getStringSetting("analysis_mode", any()) } returns flowOf("post_exercise")
        every { settingsRepository.getBooleanSetting("lightweight_rep_counter", false) } returns flowOf(false)
        every { settingsRepository.getFloatSetting("get_ready_countdown_seconds", any()) } returns flowOf(0f)
        every { settingsRepository.getFloatSetting("rest_duration_default", any()) } returns flowOf(90f)
        every { settingsRepository.getBooleanSetting("volume_key_start_stop", any()) } returns flowOf(false)
        every { settingsRepository.getBooleanSetting("calibration_is_default", any()) } returns flowOf(false)
    }

    @After
    fun tearDown() {
        unmockkAll()
        Dispatchers.resetMain()
    }

    @Test
    fun `feedback settings are loaded from repository`() {
        assertTrue(feedbackEmitter.audioEnabled)
        assertTrue(feedbackEmitter.hapticEnabled)
    }

    @Test
    fun `feedback settings disabled propagates to emitter`() = runTest(testDispatcher) {
        // Reconfigure with disabled settings
        every { settingsRepository.getBooleanSetting("audio_feedback_enabled", true) } returns flowOf(false)
        every { settingsRepository.getBooleanSetting("haptic_feedback_enabled", true) } returns flowOf(false)

        @Suppress("UNUSED_VARIABLE")
        val vm = WorkoutViewModel(
            processFrameUseCase = processFrameUseCase,
            analyzeRepUseCase = analyzeRepUseCase,
            saveWorkoutUseCase = saveWorkoutUseCase,
            checkPersonalRecordsUseCase = checkPersonalRecordsUseCase,
            logManualSetUseCase = logManualSetUseCase,
            customExerciseRepository = customExerciseRepository,
            calibrationRepository = calibrationRepository,
            settingsRepository = settingsRepository,
            feedbackEmitter = feedbackEmitter,
            videoRecordingManager = videoRecordingManager,
            postExerciseRecorder = mockk(relaxed = true),
            videoStorageRepository = mockk(relaxed = true),
            workoutDraftRepository = mockk(relaxed = true) { coEvery { load() } returns null },
            videoShareManager = videoShareManager,
            cameraManager = cameraManager,
            poseDetector = poseDetector,
            realTimeModeGate = allowedGate,
            elapsedClock = elapsedClock,
            context = context,
            logger = logger,
            savedStateHandle = SavedStateHandle()
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(feedbackEmitter.audioEnabled)
        assertFalse(feedbackEmitter.hapticEnabled)
    }

    @Test
    fun `no feedback events emitted when not recording`() {
        assertFalse(viewModel.uiState.value.isRecording)

        // A frame that counts a rep, processed by the ViewModel while no set is being recorded.
        coEvery { processFrameUseCase(any()) } returns FrameProcessingResult.Success(
            poseResult = mockPoseResult,
            velocityData = mockVelocityData,
            phaseResult = PhaseResult(
                newState = ExercisePhaseState.initial(),
                repCounted = true,
                repCount = 3,
                debugInfo = ""
            ),
            calibrationQuality = CalibrationQuality.OPTIMAL
        )
        feedbackEmitter.clear()
        viewModel.processFrame(mockk(relaxed = true))
        testDispatcher.scheduler.advanceUntilIdle()

        // The ViewModel did handle the frame (the rep count it computed is in the state) ...
        assertEquals(3, viewModel.uiState.value.repCount.value)
        // ... but, not recording, it emitted no feedback.
        assertEquals(0, feedbackEmitter.emittedEvents.size)
    }
}
