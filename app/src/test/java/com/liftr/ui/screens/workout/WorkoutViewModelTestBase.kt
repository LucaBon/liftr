package com.liftr.ui.screens.workout

import android.content.Context
import android.content.Intent
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.camera.video.VideoRecordEvent
import androidx.lifecycle.SavedStateHandle
import com.liftr.R
import com.liftr.data.export.VideoShareManager
import com.liftr.domain.logging.Logger
import com.liftr.domain.model.BarTrackSource
import com.liftr.domain.model.CalibrationData
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.RepQualityScore
import com.liftr.domain.model.SetSummary
import com.liftr.domain.model.TempoPrescription
import com.liftr.domain.model.Workout
import com.liftr.domain.model.WorkoutDraft
import com.liftr.domain.repository.CalibrationRepository
import com.liftr.domain.repository.CustomExerciseRepository
import com.liftr.domain.repository.SettingsRepository
import com.liftr.domain.repository.VideoStorageRepository
import com.liftr.domain.repository.WorkoutDraftRepository
import com.liftr.domain.usecase.AnalyzeRepUseCase
import com.liftr.domain.usecase.CheckPersonalRecordsUseCase
import com.liftr.domain.usecase.LogManualSetUseCase
import com.liftr.domain.usecase.ProcessWorkoutFrameUseCase
import com.liftr.domain.usecase.SaveWorkoutUseCase
import com.liftr.domain.value.Kilograms
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.RepCount
import com.liftr.domain.vision.IPoseDetector
import com.liftr.feedback.FakeFeedbackEmitter
import com.liftr.service.VideoAnalysisService
import com.liftr.service.VideoAnalysisService.AnalysisState
import com.liftr.vision.camera.CameraManager
import com.liftr.vision.camera.PostExerciseRecorder
import com.liftr.vision.camera.VideoRecordingManager
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.yield
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream

/**
 * Shared harness of the ViewModel session tests: a real [WorkoutViewModel] over mocked
 * collaborators, with the analysis service replaced by flows the test controls, one per owner.
 */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class WorkoutViewModelTestBase {

    @get:Rule val instantExecutorRule = InstantTaskExecutorRule()
    @get:Rule val temp = TemporaryFolder()

    protected val testDispatcher = StandardTestDispatcher()
    protected val analysisMode = MutableStateFlow("post_exercise")
    /** The stored live rep counter setting. */
    protected val repCounterSetting = MutableStateFlow(false)
    /** The stored "rest timer" setting. */
    protected val restTimerSetting = MutableStateFlow(true)
    /** The stored get-ready countdown in seconds; 0 here so the older tests start at once. */
    protected val countdownSetting = MutableStateFlow(0f)
    /** The stored "volume-down starts and stops" setting. */
    protected val volumeKeySetting = MutableStateFlow(false)
    /** The stored "the height is the skip default" flag. */
    protected val calibrationIsDefault = MutableStateFlow(false)
    /** What [WorkoutState.notificationPromptPending] was each time an analysis was handed to the service. */
    protected val promptPendingAtHandOver = mutableListOf<Boolean>()

    /** What the (mocked) pose detector reports through [com.liftr.domain.vision.IPoseDetector.availability]. */
    protected val poseAvailability = MutableStateFlow(true)
    protected val poseUnavailableText = "pose detection unavailable"
    /** Whether the build allows real-time mode; tests run as a debug build by default. */
    protected var realTimeAllowed = true
    /** Whether the build allows the live rep counter; tests run as a debug build by default. */
    protected var repCounterAllowed = true
    protected val realTimeModeGate = object : RealTimeModeGate() {
        override val allowed: Boolean get() = realTimeAllowed
        override val repCounterAllowed: Boolean get() = this@WorkoutViewModelTestBase.repCounterAllowed
    }
    protected val processFrameUseCase = mockk<ProcessWorkoutFrameUseCase>(relaxed = true)
    protected val analyzeRepUseCase = mockk<AnalyzeRepUseCase>(relaxed = true)
    protected val feedbackEmitter = FakeFeedbackEmitter()
    /** One result flow per owner, as the bus has: a result for an old owner reaches nobody. */
    protected val resultFlows = mutableMapOf<String, MutableSharedFlow<AnalysisState>>()

    /** Owners the ViewModel subscribed to, oldest first; the last one is the current owner. */
    protected val subscribedOwners = mutableListOf<String>()

    /** Owners handed to [VideoAnalysisService.createIntent], one per analysis handed over. */
    protected val handedOverOwners = mutableListOf<String>()

    /** What each analysis handed to the service was asked to analyze, oldest first. */
    protected data class HandedOver(
        val file: java.io.File,
        val exercise: ExerciseType,
        val weight: Kilograms,
        val targetReps: Int,
        val calibration: CalibrationData,
        val tempo: TempoPrescription?,
        val captureFps: Int?,
        val plateSeed: Pair<Float, Float>?
    )
    protected val handedOverRequests = mutableListOf<HandedOver>()

    /** The stored calibration; a test can change it after a set was handed over. */
    protected val calibration = MutableStateFlow<CalibrationData?>(
        CalibrationData(pixelsPerMeter = 500f, userHeight = 1.8f, shoulderWidth = 0.45f)
    )
    protected val tempoEnabled = MutableStateFlow(false)
    protected val tempoNotation = MutableStateFlow("")
    protected val cameraManager = mockk<CameraManager>(relaxed = true)

    protected val videoShareManager = mockk<VideoShareManager>(relaxed = true)

    /** The event callback of every recording started, oldest first. */
    protected val recordingCallbacks = mutableListOf<(VideoRecordEvent) -> Unit>()
    protected val releasedOwners = mutableListOf<String>()

    /** The recordings each release asked to keep, oldest first. */
    protected val keptOnRelease = mutableListOf<kotlin.collections.Set<String>>()

    /** What the service says it is still working on. */
    protected val recordingsInUse = MutableStateFlow<Map<String, Int>>(emptyMap())
    protected val checkPersonalRecordsUseCase = mockk<CheckPersonalRecordsUseCase>(relaxed = true)

    /** Virtual time, plus what the phone [slept]: time that passes without any coroutine running. */
    protected var slept = 0L
    protected val elapsedClock = object : ElapsedClock() {
        override fun nowMs() = testDispatcher.scheduler.currentTime + slept
    }
    protected val currentOwner get() = subscribedOwners.last()

    protected lateinit var saveWorkoutUseCase: SaveWorkoutUseCase
    protected lateinit var videoRecordingManager: VideoRecordingManager
    protected lateinit var postExerciseRecorder: PostExerciseRecorder
    protected lateinit var videoStorageRepository: VideoStorageRepository
    protected lateinit var context: Context
    protected lateinit var viewModel: WorkoutViewModel

    /** The draft on the phone's disk: it outlives a ViewModel. */
    protected class FakeWorkoutDraftRepository : WorkoutDraftRepository {
        var stored: WorkoutDraft? = null
        override suspend fun load(): WorkoutDraft? = stored
        override suspend fun save(draft: WorkoutDraft) { stored = draft }
        override suspend fun clear() { stored = null }
    }
    protected val draftRepository = FakeWorkoutDraftRepository()

    /** The stored default rest duration in seconds. */
    protected val restDurationSetting = MutableStateFlow(90f)
    protected val logManualSetUseCase = mockk<LogManualSetUseCase>(relaxed = true)
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var calibrationRepository: CalibrationRepository
    private lateinit var customExerciseRepository: CustomExerciseRepository
    private lateinit var poseDetector: IPoseDetector

    /** Every workout handed to the (mocked) persistence, in call order. */
    protected val savedWorkouts = mutableListOf<Workout>()

    /** Stubs the process-global service companion: results per owner, intents, releases. */
    protected fun stubAnalysisService() {
        every { VideoAnalysisService.results(any()) } answers {
            val owner = firstArg<String>()
            subscribedOwners += owner
            resultFlows.getOrPut(owner) { MutableSharedFlow(extraBufferCapacity = 16) }
        }
        every { VideoAnalysisService.release(any(), any()) } answers {
            releasedOwners += firstArg<String>()
            keptOnRelease += secondArg<kotlin.collections.Set<String>>()
        }
        every { VideoAnalysisService.recordingsInUse } returns recordingsInUse
        // The companion is a spy: stub what would otherwise leave static state behind.
        every { VideoAnalysisService.setRecordingActive(any()) } just Runs
        every {
            VideoAnalysisService.createIntent(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } answers {
            handedOverOwners += secondArg<String>()
            promptPendingAtHandOver += viewModel.uiState.value.notificationPromptPending
            handedOverRequests += HandedOver(
                file = thirdArg(),
                exercise = arg(3),
                // A value class may arrive boxed or as its raw float.
                weight = arg<Any>(4).let { it as? Kilograms ?: Kilograms(it as Float) },
                targetReps = arg(5),
                calibration = arg(6),
                tempo = arg(7),
                captureFps = arg(8),
                plateSeed = arg(9)
            )
            mockk<Intent>(relaxed = true)
        }
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        mockkObject(VideoAnalysisService.Companion)
        stubAnalysisService()
        saveWorkoutUseCase = mockk(relaxed = true)
        coEvery { saveWorkoutUseCase(any()) } coAnswers {
            savedWorkouts += firstArg<SaveWorkoutUseCase.Params>().workout
            // mockk hands a Result back unboxed unless the answer suspends once.
            yield()
            Result.success(1L)
        }
        videoRecordingManager = mockk(relaxed = true)
        postExerciseRecorder = mockk()
        videoStorageRepository = mockk(relaxed = true)
        context = mockk(relaxed = true)
        every { context.getString(R.string.pose_detection_unavailable) } returns poseUnavailableText
        val capture = mockk<PostExerciseRecorder.Capture>()
        every { capture.start(any(), capture(recordingCallbacks)) } returns true
        every { postExerciseRecorder.acquire() } returns capture

        settingsRepository = mockk<SettingsRepository>()
        every { settingsRepository.getBooleanSetting(any(), any()) } answers { flowOf(secondArg<Boolean>()) }
        every { settingsRepository.getFloatSetting(any(), any()) } answers { flowOf(secondArg<Float>()) }
        every { settingsRepository.getStringSetting(any(), any()) } answers { flowOf(secondArg<String>()) }
        every { settingsRepository.getStringSetting("analysis_mode", any()) } returns analysisMode
        every { settingsRepository.getBooleanSetting("lightweight_rep_counter", any()) } returns repCounterSetting
        every { settingsRepository.getBooleanSetting("tempo_mode_enabled", any()) } returns tempoEnabled
        every { settingsRepository.getBooleanSetting("rest_timer_enabled", any()) } returns restTimerSetting
        every { settingsRepository.getFloatSetting("get_ready_countdown_seconds", any()) } returns countdownSetting
        stubPanelSettings(settingsRepository)
        every { settingsRepository.getStringSetting("last_tempo_prescription", any()) } returns tempoNotation
        calibrationRepository = mockk<CalibrationRepository>()
        every { calibrationRepository.getCalibrationData() } returns calibration
        customExerciseRepository = mockk<CustomExerciseRepository>()
        every { customExerciseRepository.getExerciseNames() } returns flowOf(emptyList())
        poseDetector = mockk<IPoseDetector>(relaxed = true)
        every { poseDetector.isAvailable() } returns true
        every { poseDetector.availability } returns poseAvailability

        openScreen()
    }

    /** Opens the workout screen: a new ViewModel over the same phone. */
    protected fun openScreen() {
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
            postExerciseRecorder = postExerciseRecorder,
            videoStorageRepository = videoStorageRepository,
            workoutDraftRepository = draftRepository,
            videoShareManager = videoShareManager,
            cameraManager = cameraManager,
            poseDetector = poseDetector,
            realTimeModeGate = realTimeModeGate,
            elapsedClock = elapsedClock,
            context = context,
            logger = mockk<Logger>(relaxed = true),
            savedStateHandle = SavedStateHandle()
        )
        testDispatcher.scheduler.advanceUntilIdle()
    }

    /** The volume-key and default-height settings. */
    private fun stubPanelSettings(settingsRepository: SettingsRepository) {
        coEvery { settingsRepository.saveBooleanSetting(any(), any()) } returns Result.success(Unit)
        every { settingsRepository.getBooleanSetting("volume_key_start_stop", any()) } returns volumeKeySetting
        every { settingsRepository.getFloatSetting("rest_duration_default", any()) } returns restDurationSetting
        every { settingsRepository.getBooleanSetting("calibration_is_default", any()) } returns calibrationIsDefault
    }

    @After
    fun tearDown() {
        unmockkAll()
        Dispatchers.resetMain()
    }

    protected val state get() = viewModel.uiState.value

    protected fun idle() = testDispatcher.scheduler.advanceUntilIdle()

    /** Runs what is due now; unlike [idle] it ends while the recording timer is ticking. */
    protected fun settle() = testDispatcher.scheduler.runCurrent()

    protected fun score() = RepQualityScore(
        totalScore = 80, depthScore = 24, barPathScore = 16, tempoScore = 16, formScore = 24,
        depthAchieved = true, formIssues = emptyList()
    )

    /** A finished analysis of a set of [reps] reps; the weight tells sets apart. */
    protected fun summary(
        weight: Float,
        reps: Int = 5,
        exercise: ExerciseType = ExerciseType.BACK_SQUAT,
        barTrackSource: BarTrackSource? = null
    ) = SetSummary(
        exerciseType = exercise,
        weight = Kilograms(weight),
        targetReps = RepCount(5),
        completedReps = RepCount(reps),
        repScores = List(reps) { score() },
        repVelocities = List(reps) { MetersPerSecond(0.5f) },
        avgVelocity = MetersPerSecond(0.5f),
        peakVelocity = MetersPerSecond(0.7f),
        velocityLossPercent = 0f,
        overallScore = 80,
        bestRepIndex = 0,
        worstRepIndex = 0,
        aggregateFormIssues = emptyList(),
        barTrackSource = barTrackSource
    )

    protected fun finishAnalysis(
        summary: SetSummary,
        sourceVideoPath: String? = null,
        recordedVideoPath: String = "/nonexistent/playback.mp4",
        owner: String = currentOwner
    ) = publish(AnalysisState.Complete(summary, recordedVideoPath, null, sourceVideoPath), owner)

    /** The service delivers [result] to [owner]; only the owner the ViewModel listens to hears it. */
    protected fun publish(result: AnalysisState, owner: String = currentOwner) {
        val flow = resultFlows.getOrPut(owner) { MutableSharedFlow(extraBufferCapacity = 16) }
        assertTrue(flow.tryEmit(result))
        settle()
    }

    protected fun openSummaryWeight() = state.lastSetSummary?.weight?.value

    /** Records a set and stops it; the file write ends when [gate] is completed. */
    protected fun recordAndStop(gate: CompletableDeferred<Unit>? = null) {
        val file = temp.newFile("set_${System.nanoTime()}.mp4").also { it.writeBytes(ByteArray(8)) }
        coEvery { videoRecordingManager.stopRecording() } coAnswers {
            gate?.await()
            file
        }
        viewModel.startRecording()
        settle()
        viewModel.stopRecording()
        idle()
    }

    /** A session with one finished set and its summary dismissed: the screen stays alive. */
    protected fun sessionWithOneSet() {
        finishAnalysis(summary(weight = 100f))
        viewModel.dismissSummary()
    }

    /** Records a set whose analysis is handed to the service; returns the owner it belongs to. */
    protected fun handOverSet(): String {
        recordAndStop()
        return currentOwner
    }

    protected fun appliedWeights() = savedWeightsAfterSave()

    protected fun savedWeightsAfterSave(): List<Float> {
        savedWorkouts.clear()
        viewModel.saveWorkout()
        idle()
        return savedWorkouts.singleOrNull()?.sets?.map { it.weight.value } ?: emptyList()
    }

    /** The import copies on Dispatchers.IO: wait for the real thread, then let the ViewModel resume. */
    protected fun awaitIo(done: () -> Boolean) {
        repeat(500) {
            settle()
            if (done()) return
            Thread.sleep(10)
        }
        settle()
    }
}
