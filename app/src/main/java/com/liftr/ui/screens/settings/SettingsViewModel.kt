package com.liftr.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.liftr.data.export.FileExporter
import com.liftr.domain.exercise.VelocityLossState
import com.liftr.domain.feedback.FeedbackLanguage
import com.liftr.domain.feedback.FeedbackVerbosity
import com.liftr.domain.feedback.IFeedbackEmitter
import com.liftr.domain.feedback.TtsEngineInfo
import com.liftr.domain.model.ExportConfig
import com.liftr.domain.model.FeedbackEvent
import com.liftr.domain.model.SquatDepthType
import com.liftr.domain.repository.SettingsKeys
import com.liftr.domain.repository.SettingsRepository
import com.liftr.domain.repository.countdownSecondsFrom
import com.liftr.domain.usecase.GenerateExportUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.liftr.ui.screens.workout.RealTimeModeGate
import javax.inject.Inject

/** What the "Test voice" row shows after the last tap. */
enum class VoiceTestState { IDLE, SPOKEN, AUDIO_OFF, VOICE_MISSING }

/**
 * ViewModel for the Settings screen.
 * Manages user preferences including squat depth configurations and VBT settings.
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val feedbackEmitter: IFeedbackEmitter,
    private val generateExportUseCase: GenerateExportUseCase,
    private val fileExporter: FileExporter,
    realTimeModeGate: RealTimeModeGate
) : ViewModel() {

    private val _exportEvents = MutableSharedFlow<ExportEvent>(extraBufferCapacity = 4)
    val exportEvents: SharedFlow<ExportEvent> = _exportEvents.asSharedFlow()

    private val _isExporting = MutableStateFlow(false)
    val isExporting: StateFlow<Boolean> = _isExporting.asStateFlow()

    private val _backSquatDepthType = MutableStateFlow(SquatDepthType.DEFAULT)
    val backSquatDepthType: StateFlow<SquatDepthType> = _backSquatDepthType.asStateFlow()

    private val _frontSquatDepthType = MutableStateFlow(SquatDepthType.DEFAULT)
    val frontSquatDepthType: StateFlow<SquatDepthType> = _frontSquatDepthType.asStateFlow()

    private val _airSquatDepthType = MutableStateFlow(SquatDepthType.DEFAULT)
    val airSquatDepthType: StateFlow<SquatDepthType> = _airSquatDepthType.asStateFlow()

    private val _vbtZonesEnabled = MutableStateFlow(true)
    val vbtZonesEnabled: StateFlow<Boolean> = _vbtZonesEnabled.asStateFlow()

    private val _velocityLossThreshold = MutableStateFlow(VelocityLossState.DEFAULT_THRESHOLD)
    val velocityLossThreshold: StateFlow<Float> = _velocityLossThreshold.asStateFlow()

    private val _plateDiameterM = MutableStateFlow(SettingsKeys.DEFAULT_PLATE_DIAMETER_M)
    val plateDiameterM: StateFlow<Float> = _plateDiameterM.asStateFlow()

    private val _audioFeedbackEnabled = MutableStateFlow(true)
    val audioFeedbackEnabled: StateFlow<Boolean> = _audioFeedbackEnabled.asStateFlow()

    private val _getReadyCountdown = MutableStateFlow(SettingsKeys.DEFAULT_GET_READY_COUNTDOWN_SECONDS)
    val getReadyCountdown: StateFlow<Int> = _getReadyCountdown.asStateFlow()

    private val _volumeKeyStartStop = MutableStateFlow(false)
    val volumeKeyStartStop: StateFlow<Boolean> = _volumeKeyStartStop.asStateFlow()

    private val _hapticFeedbackEnabled = MutableStateFlow(true)
    val hapticFeedbackEnabled: StateFlow<Boolean> = _hapticFeedbackEnabled.asStateFlow()

    private val _feedbackLanguage = MutableStateFlow(FeedbackLanguage.DEFAULT)
    val feedbackLanguage: StateFlow<FeedbackLanguage> = _feedbackLanguage.asStateFlow()

    private val _feedbackVerbosity = MutableStateFlow(FeedbackVerbosity.DEFAULT)
    val feedbackVerbosity: StateFlow<FeedbackVerbosity> = _feedbackVerbosity.asStateFlow()

    private val _ttsEngine = MutableStateFlow<String?>(null)
    val ttsEngine: StateFlow<String?> = _ttsEngine.asStateFlow()

    private val _voiceTest = MutableStateFlow(VoiceTestState.IDLE)
    val voiceTest: StateFlow<VoiceTestState> = _voiceTest.asStateFlow()

    /** Speaks the sample cue through the feedback emitter, or says why it cannot. */
    fun testVoice() {
        _voiceTest.value = when {
            !feedbackEmitter.voiceAvailable.value -> VoiceTestState.VOICE_MISSING
            !_audioFeedbackEnabled.value -> VoiceTestState.AUDIO_OFF
            else -> {
                feedbackEmitter.emit(FeedbackEvent.VoiceTest)
                VoiceTestState.SPOKEN
            }
        }
    }

    val availableTtsEngines: List<TtsEngineInfo>
        get() = feedbackEmitter.getAvailableEngines()

    private val _restTimerEnabled = MutableStateFlow(true)
    val restTimerEnabled: StateFlow<Boolean> = _restTimerEnabled.asStateFlow()

    private val _restDurationDefault = MutableStateFlow(90)
    val restDurationDefault: StateFlow<Int> = _restDurationDefault.asStateFlow()

    private val _tempoModeEnabled = MutableStateFlow(false)
    val tempoModeEnabled: StateFlow<Boolean> = _tempoModeEnabled.asStateFlow()

    private val _autoStopOnTargetReps = MutableStateFlow(true)
    val autoStopOnTargetReps: StateFlow<Boolean> = _autoStopOnTargetReps.asStateFlow()

    // Post-exercise analysis (Feature 17)
    /** The real-time mode switch exists in development builds only. */
    val realTimeSwitchVisible: Boolean = realTimeModeGate.allowed

    /** The live rep counter switch exists in development builds only. */
    val repCounterSwitchVisible: Boolean = realTimeModeGate.repCounterAllowed

    private val _postExerciseAnalysisEnabled = MutableStateFlow(true)
    val postExerciseAnalysisEnabled: StateFlow<Boolean> = _postExerciseAnalysisEnabled.asStateFlow()

    private val _repCounterDuringRecording = MutableStateFlow(false)
    val repCounterDuringRecording: StateFlow<Boolean> = _repCounterDuringRecording.asStateFlow()

    // Feature 09: render a shareable annotated video after analysis
    private val _saveAnnotatedVideo = MutableStateFlow(false)
    val saveAnnotatedVideo: StateFlow<Boolean> = _saveAnnotatedVideo.asStateFlow()

    init {
        loadSquatDepthSettings()
        loadVbtSettings()
        loadPlateDiameter()
        loadFeedbackSettings()
        loadRestTimerSettings()
        loadTempoSettings()
        loadAutoStopSettings()
        loadAnalysisModeSettings()
    }

    private fun loadSquatDepthSettings() {
        viewModelScope.launch {
            settingsRepository.getStringSetting(
                SettingsKeys.SQUAT_DEPTH_BACK_SQUAT,
                SquatDepthType.DEFAULT.name
            ).collect { depthTypeName ->
                _backSquatDepthType.value = SquatDepthType.fromString(depthTypeName)
            }
        }

        viewModelScope.launch {
            settingsRepository.getStringSetting(
                SettingsKeys.SQUAT_DEPTH_FRONT_SQUAT,
                SquatDepthType.DEFAULT.name
            ).collect { depthTypeName ->
                _frontSquatDepthType.value = SquatDepthType.fromString(depthTypeName)
            }
        }

        viewModelScope.launch {
            settingsRepository.getStringSetting(
                SettingsKeys.SQUAT_DEPTH_AIR_SQUAT,
                SquatDepthType.DEFAULT.name
            ).collect { depthTypeName ->
                _airSquatDepthType.value = SquatDepthType.fromString(depthTypeName)
            }
        }
    }

    private fun loadPlateDiameter() {
        viewModelScope.launch {
            settingsRepository.getFloatSetting(
                SettingsKeys.PLATE_DIAMETER_M,
                SettingsKeys.DEFAULT_PLATE_DIAMETER_M
            ).collect { diameter ->
                _plateDiameterM.value = diameter
            }
        }
    }

    private fun loadVbtSettings() {
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.VBT_ZONES_ENABLED,
                true
            ).collect { enabled ->
                _vbtZonesEnabled.value = enabled
            }
        }
        viewModelScope.launch {
            settingsRepository.getFloatSetting(
                SettingsKeys.VELOCITY_LOSS_THRESHOLD,
                VelocityLossState.DEFAULT_THRESHOLD
            ).collect { threshold ->
                _velocityLossThreshold.value = threshold
            }
        }
    }

    fun updateBackSquatDepth(depthType: SquatDepthType) {
        viewModelScope.launch {
            settingsRepository.saveStringSetting(
                SettingsKeys.SQUAT_DEPTH_BACK_SQUAT,
                depthType.name
            ).onSuccess {
                _backSquatDepthType.value = depthType
            }
        }
    }

    fun updateFrontSquatDepth(depthType: SquatDepthType) {
        viewModelScope.launch {
            settingsRepository.saveStringSetting(
                SettingsKeys.SQUAT_DEPTH_FRONT_SQUAT,
                depthType.name
            ).onSuccess {
                _frontSquatDepthType.value = depthType
            }
        }
    }

    fun updateAirSquatDepth(depthType: SquatDepthType) {
        viewModelScope.launch {
            settingsRepository.saveStringSetting(
                SettingsKeys.SQUAT_DEPTH_AIR_SQUAT,
                depthType.name
            ).onSuccess {
                _airSquatDepthType.value = depthType
            }
        }
    }

    fun updateVbtZonesEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveBooleanSetting(
                SettingsKeys.VBT_ZONES_ENABLED,
                enabled
            ).onSuccess {
                _vbtZonesEnabled.value = enabled
            }
        }
    }

    fun updateVelocityLossThreshold(threshold: Float) {
        viewModelScope.launch {
            settingsRepository.saveFloatSetting(
                SettingsKeys.VELOCITY_LOSS_THRESHOLD,
                threshold
            ).onSuccess {
                _velocityLossThreshold.value = threshold
            }
        }
    }

    fun updatePlateDiameter(diameterM: Float) {
        viewModelScope.launch {
            settingsRepository.saveFloatSetting(
                SettingsKeys.PLATE_DIAMETER_M,
                diameterM
            ).onSuccess {
                _plateDiameterM.value = diameterM
            }
        }
    }

    private fun loadFeedbackSettings() {
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.AUDIO_FEEDBACK_ENABLED,
                true
            ).collect { enabled ->
                _audioFeedbackEnabled.value = enabled
            }
        }
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.HAPTIC_FEEDBACK_ENABLED,
                true
            ).collect { enabled ->
                _hapticFeedbackEnabled.value = enabled
            }
        }
        viewModelScope.launch {
            settingsRepository.getFloatSetting(
                SettingsKeys.GET_READY_COUNTDOWN_SECONDS,
                SettingsKeys.DEFAULT_GET_READY_COUNTDOWN_SECONDS.toFloat()
            ).collect { seconds -> _getReadyCountdown.value = countdownSecondsFrom(seconds) }
        }
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(SettingsKeys.VOLUME_KEY_START_STOP, false)
                .collect { enabled -> _volumeKeyStartStop.value = enabled }
        }
        viewModelScope.launch {
            settingsRepository.getStringSetting(
                SettingsKeys.FEEDBACK_LANGUAGE,
                FeedbackLanguage.DEFAULT.name
            ).collect { name ->
                _feedbackLanguage.value = FeedbackLanguage.fromString(name)
            }
        }
        viewModelScope.launch {
            settingsRepository.getStringSetting(
                SettingsKeys.FEEDBACK_VERBOSITY,
                FeedbackVerbosity.DEFAULT.name
            ).collect { name ->
                _feedbackVerbosity.value = FeedbackVerbosity.fromString(name)
            }
        }
        viewModelScope.launch {
            settingsRepository.getStringSetting(
                SettingsKeys.FEEDBACK_TTS_ENGINE,
                ""
            ).collect { pkg ->
                _ttsEngine.value = pkg.takeIf { it.isNotBlank() }
            }
        }
    }

    fun updateAudioFeedbackEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveBooleanSetting(
                SettingsKeys.AUDIO_FEEDBACK_ENABLED,
                enabled
            ).onSuccess {
                _audioFeedbackEnabled.value = enabled
            }
        }
    }

    fun updateGetReadyCountdown(seconds: Int) {
        viewModelScope.launch {
            settingsRepository.saveFloatSetting(SettingsKeys.GET_READY_COUNTDOWN_SECONDS, seconds.toFloat())
                .onSuccess { _getReadyCountdown.value = seconds }
        }
    }

    fun updateVolumeKeyStartStop(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveBooleanSetting(SettingsKeys.VOLUME_KEY_START_STOP, enabled)
                .onSuccess { _volumeKeyStartStop.value = enabled }
        }
    }

    fun updateHapticFeedbackEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveBooleanSetting(
                SettingsKeys.HAPTIC_FEEDBACK_ENABLED,
                enabled
            ).onSuccess {
                _hapticFeedbackEnabled.value = enabled
            }
        }
    }

    fun updateFeedbackLanguage(language: FeedbackLanguage) {
        viewModelScope.launch {
            settingsRepository.saveStringSetting(
                SettingsKeys.FEEDBACK_LANGUAGE,
                language.name
            ).onSuccess {
                _feedbackLanguage.value = language
            }
        }
    }

    fun updateFeedbackVerbosity(verbosity: FeedbackVerbosity) {
        viewModelScope.launch {
            settingsRepository.saveStringSetting(
                SettingsKeys.FEEDBACK_VERBOSITY,
                verbosity.name
            ).onSuccess {
                _feedbackVerbosity.value = verbosity
            }
        }
    }

    fun updateTtsEngine(packageName: String?) {
        viewModelScope.launch {
            settingsRepository.saveStringSetting(
                SettingsKeys.FEEDBACK_TTS_ENGINE,
                packageName.orEmpty()
            ).onSuccess {
                _ttsEngine.value = packageName
            }
        }
    }

    private fun loadRestTimerSettings() {
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.REST_TIMER_ENABLED,
                true
            ).collect { enabled ->
                _restTimerEnabled.value = enabled
            }
        }
        viewModelScope.launch {
            settingsRepository.getFloatSetting(
                SettingsKeys.REST_DURATION_DEFAULT,
                90f
            ).collect { duration ->
                _restDurationDefault.value = duration.toInt()
            }
        }
    }

    fun updateRestTimerEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveBooleanSetting(
                SettingsKeys.REST_TIMER_ENABLED,
                enabled
            ).onSuccess {
                _restTimerEnabled.value = enabled
            }
        }
    }

    fun updateRestDurationDefault(seconds: Int) {
        viewModelScope.launch {
            settingsRepository.saveFloatSetting(
                SettingsKeys.REST_DURATION_DEFAULT,
                seconds.toFloat()
            ).onSuccess {
                _restDurationDefault.value = seconds
            }
        }
    }

    private fun loadTempoSettings() {
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.TEMPO_MODE_ENABLED,
                false
            ).collect { enabled ->
                _tempoModeEnabled.value = enabled
            }
        }
    }

    fun updateTempoModeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveBooleanSetting(
                SettingsKeys.TEMPO_MODE_ENABLED,
                enabled
            ).onSuccess {
                _tempoModeEnabled.value = enabled
            }
        }
    }

    private fun loadAutoStopSettings() {
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.AUTO_STOP_ON_TARGET_REPS,
                true
            ).collect { enabled ->
                _autoStopOnTargetReps.value = enabled
            }
        }
    }

    fun updateAutoStopOnTargetReps(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveBooleanSetting(
                SettingsKeys.AUTO_STOP_ON_TARGET_REPS,
                enabled
            ).onSuccess {
                _autoStopOnTargetReps.value = enabled
            }
        }
    }

    private fun loadAnalysisModeSettings() {
        viewModelScope.launch {
            settingsRepository.getStringSetting(
                SettingsKeys.ANALYSIS_MODE,
                SettingsKeys.ANALYSIS_MODE_POST_EXERCISE
            ).collect { mode ->
                _postExerciseAnalysisEnabled.value =
                    mode != SettingsKeys.ANALYSIS_MODE_REAL_TIME || !realTimeSwitchVisible
            }
        }
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.LIGHTWEIGHT_REP_COUNTER,
                false
            ).collect { enabled ->
                _repCounterDuringRecording.value = enabled && repCounterSwitchVisible
            }
        }
        viewModelScope.launch {
            settingsRepository.getBooleanSetting(
                SettingsKeys.SAVE_ANNOTATED_VIDEO,
                false
            ).collect { enabled ->
                _saveAnnotatedVideo.value = enabled
            }
        }
    }

    fun updatePostExerciseAnalysisEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val value = if (enabled) {
                SettingsKeys.ANALYSIS_MODE_POST_EXERCISE
            } else {
                SettingsKeys.ANALYSIS_MODE_REAL_TIME
            }
            settingsRepository.saveStringSetting(SettingsKeys.ANALYSIS_MODE, value).onSuccess {
                _postExerciseAnalysisEnabled.value = enabled
            }
        }
    }

    fun updateRepCounterDuringRecording(enabled: Boolean) {
        if (!repCounterSwitchVisible) return
        viewModelScope.launch {
            settingsRepository.saveBooleanSetting(
                SettingsKeys.LIGHTWEIGHT_REP_COUNTER,
                enabled
            ).onSuccess {
                _repCounterDuringRecording.value = enabled
            }
        }
    }

    fun updateSaveAnnotatedVideo(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.saveBooleanSetting(
                SettingsKeys.SAVE_ANNOTATED_VIDEO,
                enabled
            ).onSuccess {
                _saveAnnotatedVideo.value = enabled
            }
        }
    }

    fun resetOnboardingFlag() {
        viewModelScope.launch {
            settingsRepository.saveBooleanSetting(SettingsKeys.ONBOARDING_COMPLETED, false)
        }
    }

    fun exportWorkoutData(config: ExportConfig, chooserTitle: String) {
        if (!_isExporting.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            // Generation and the file write run on IO inside the use case and the exporter;
            // the share sheet starts here, on Main. A write failure is a Failure event too.
            val outcome = runCatching {
                val result = generateExportUseCase(config)
                if (result.setCount == 0) {
                    ExportEvent.Empty
                } else {
                    fileExporter.exportAndShare(result, chooserTitle)
                    ExportEvent.Success(result.workoutCount, result.setCount)
                }
            }
            _isExporting.value = false
            // Cancellation is the scope ending, not an export failure.
            outcome.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            val event = outcome.getOrElse { ExportEvent.Failure(it.message ?: it::class.simpleName.orEmpty()) }
            _exportEvents.emit(event)
        }
    }
}

sealed class ExportEvent {
    data class Success(val workoutCount: Int, val setCount: Int) : ExportEvent()
    data object Empty : ExportEvent()
    data class Failure(val reason: String) : ExportEvent()
}
