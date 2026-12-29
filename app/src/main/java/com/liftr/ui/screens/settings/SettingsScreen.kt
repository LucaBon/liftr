package com.liftr.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.hilt.navigation.compose.hiltViewModel
import com.liftr.R
import com.liftr.ui.components.ExportDialog
import com.liftr.ui.components.common.ExpandableHeader
import com.liftr.ui.components.common.SettingsCard
import com.liftr.ui.components.common.SettingsLinkCard
import com.liftr.ui.components.common.SettingsSwitchCard
import com.liftr.ui.theme.Spacing
import kotlinx.coroutines.flow.collectLatest

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    onBodyMeasurements: () -> Unit = {},
    onReplayTutorial: () -> Unit = {},
    onAbout: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val isExporting by viewModel.isExporting.collectAsState()
    var showExportDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val exportChooserTitle = stringResource(R.string.export_chooser_title)
    val exportEmptyMessage = stringResource(R.string.export_empty_message)
    val exportFailureMessage = stringResource(R.string.export_failure_message)
    val resources = LocalContext.current.resources

    LaunchedEffect(viewModel) {
        viewModel.exportEvents.collectLatest { event ->
            val message = when (event) {
                is ExportEvent.Success -> resources.getString(
                    R.string.export_success_message,
                    resources.getQuantityString(R.plurals.workouts_count, event.workoutCount, event.workoutCount),
                    resources.getQuantityString(R.plurals.sets_count, event.setCount, event.setCount)
                )
                ExportEvent.Empty -> exportEmptyMessage
                is ExportEvent.Failure -> exportFailureMessage
            }
            snackbarHostState.showSnackbar(message)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.settings_back)
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.lg, vertical = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(CARD_GAP)
        ) {
            SectionHeader(stringResource(R.string.settings_section_calibration), first = true)
            SettingsLinkCard(
                icon = Icons.Default.Person,
                title = stringResource(R.string.body_title),
                description = stringResource(R.string.settings_body_desc),
                onClick = onBodyMeasurements
            )
            WorkoutSettings(viewModel)
            FeedbackSettings(viewModel)
            AdvancedSettings(viewModel)

            SectionHeader(stringResource(R.string.export_settings_title))
            SettingsLinkCard(
                icon = Icons.Default.FileDownload,
                title = stringResource(R.string.settings_export_data),
                description = stringResource(R.string.settings_export_data_desc),
                onClick = { showExportDialog = true },
                enabled = !isExporting
            )

            SectionHeader(stringResource(R.string.settings_section_help))
            SettingsLinkCard(
                icon = Icons.Default.School,
                title = stringResource(R.string.settings_replay_tutorial),
                description = stringResource(R.string.settings_replay_tutorial_desc),
                onClick = {
                    viewModel.resetOnboardingFlag()
                    onReplayTutorial()
                }
            )
            SettingsLinkCard(
                icon = Icons.Default.Info,
                title = stringResource(R.string.settings_about),
                description = stringResource(R.string.settings_about_desc),
                onClick = onAbout
            )
        }
    }

    if (showExportDialog) {
        ExportDialog(
            onDismiss = { showExportDialog = false },
            onExport = { config ->
                showExportDialog = false
                viewModel.exportWorkoutData(config, exportChooserTitle)
            }
        )
    }
}

/** What changes from one workout to the next. */
@Composable
private fun WorkoutSettings(viewModel: SettingsViewModel) {
    val getReadyCountdown by viewModel.getReadyCountdown.collectAsState()
    val restTimerEnabled by viewModel.restTimerEnabled.collectAsState()
    val restDurationDefault by viewModel.restDurationDefault.collectAsState()
    val backSquatDepthType by viewModel.backSquatDepthType.collectAsState()
    val airSquatDepthType by viewModel.airSquatDepthType.collectAsState()
    val frontSquatDepthType by viewModel.frontSquatDepthType.collectAsState()
    val postExerciseAnalysisEnabled by viewModel.postExerciseAnalysisEnabled.collectAsState()
    val saveAnnotatedVideo by viewModel.saveAnnotatedVideo.collectAsState()

    SectionHeader(stringResource(R.string.settings_section_workout))
    CountdownSelector(getReadyCountdown, viewModel::updateGetReadyCountdown)
    SettingsSwitchCard(
        title = stringResource(R.string.rest_timer_enabled),
        description = stringResource(R.string.rest_timer_enabled_description),
        checked = restTimerEnabled,
        onCheckedChange = viewModel::updateRestTimerEnabled
    )
    AnimatedVisibility(visible = restTimerEnabled) {
        RestDurationSelector(restDurationDefault, viewModel::updateRestDurationDefault)
    }
    SquatDepthCard(
        backSquat = backSquatDepthType,
        frontSquat = frontSquatDepthType,
        airSquat = airSquatDepthType,
        onBackSquat = viewModel::updateBackSquatDepth,
        onFrontSquat = viewModel::updateFrontSquatDepth,
        onAirSquat = viewModel::updateAirSquatDepth
    )
    AnimatedVisibility(visible = postExerciseAnalysisEnabled) {
        SettingsSwitchCard(
            title = stringResource(R.string.settings_annotated_video_title),
            description = stringResource(R.string.settings_annotated_video_description),
            checked = saveAnnotatedVideo,
            onCheckedChange = viewModel::updateSaveAnnotatedVideo
        )
    }
}

@Composable
private fun FeedbackSettings(viewModel: SettingsViewModel) {
    val audioFeedbackEnabled by viewModel.audioFeedbackEnabled.collectAsState()
    val hapticFeedbackEnabled by viewModel.hapticFeedbackEnabled.collectAsState()

    SectionHeader(stringResource(R.string.feedback_settings_title))
    SettingsSwitchCard(
        title = stringResource(R.string.audio_feedback_enabled),
        description = stringResource(R.string.audio_feedback_description),
        checked = audioFeedbackEnabled,
        onCheckedChange = viewModel::updateAudioFeedbackEnabled
    )
    SettingsSwitchCard(
        title = stringResource(R.string.haptic_feedback_enabled),
        description = stringResource(R.string.haptic_feedback_description),
        checked = hapticFeedbackEnabled,
        onCheckedChange = viewModel::updateHapticFeedbackEnabled
    )
}

/** What is set once, or never: closed by default, and named on the closed card. */
@Composable
private fun AdvancedSettings(viewModel: SettingsViewModel) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val plateDiameterM by viewModel.plateDiameterM.collectAsState()
    val feedbackLanguage by viewModel.feedbackLanguage.collectAsState()
    val ttsEngine by viewModel.ttsEngine.collectAsState()
    val availableTtsEngines = remember { viewModel.availableTtsEngines }
    val voiceTest by viewModel.voiceTest.collectAsState()
    val tempoModeEnabled by viewModel.tempoModeEnabled.collectAsState()
    val volumeKeyStartStop by viewModel.volumeKeyStartStop.collectAsState()

    SettingsCard(modifier = Modifier.padding(top = Spacing.md)) {
        ExpandableHeader(
            title = stringResource(R.string.settings_advanced),
            detail = stringResource(R.string.settings_advanced_desc),
            expanded = expanded,
            onToggle = { expanded = !expanded },
            modifier = Modifier.padding(Spacing.md)
        )
    }
    if (!expanded) return
    PlateDiameterSelector(plateDiameterM, viewModel::updatePlateDiameter)
    SettingsSwitchCard(
        title = stringResource(R.string.volume_key_setting_title),
        description = stringResource(R.string.volume_key_setting_desc),
        checked = volumeKeyStartStop,
        onCheckedChange = viewModel::updateVolumeKeyStartStop
    )
    SettingsSwitchCard(
        title = stringResource(R.string.tempo_mode_enabled),
        description = stringResource(R.string.tempo_mode_enabled_description),
        checked = tempoModeEnabled,
        onCheckedChange = viewModel::updateTempoModeEnabled
    )
    FeedbackLanguageSelector(feedbackLanguage, viewModel::updateFeedbackLanguage)
    TtsEngineSelector(ttsEngine, availableTtsEngines, viewModel::updateTtsEngine)
    VoiceTestRow(state = voiceTest, onClick = viewModel::testVoice)
    DevelopmentSettings(viewModel)
}

/** Development builds only: the live mode, and what nothing but the live mode reads. */
@Composable
private fun DevelopmentSettings(viewModel: SettingsViewModel) {
    val postExerciseAnalysisEnabled by viewModel.postExerciseAnalysisEnabled.collectAsState()
    val repCounterDuringRecording by viewModel.repCounterDuringRecording.collectAsState()

    if (postExerciseAnalysisEnabled && viewModel.repCounterSwitchVisible) {
        SettingsSwitchCard(
            title = stringResource(R.string.rep_counter_dev_title),
            description = stringResource(R.string.rep_counter_dev_description),
            checked = repCounterDuringRecording,
            onCheckedChange = viewModel::updateRepCounterDuringRecording
        )
    }
    if (viewModel.realTimeSwitchVisible) RealTimeSettings(viewModel, postExerciseAnalysisEnabled)
}

@Composable
private fun RealTimeSettings(viewModel: SettingsViewModel, postExerciseAnalysisEnabled: Boolean) {
    val vbtZonesEnabled by viewModel.vbtZonesEnabled.collectAsState()
    val velocityLossThreshold by viewModel.velocityLossThreshold.collectAsState()
    val feedbackVerbosity by viewModel.feedbackVerbosity.collectAsState()
    val autoStopOnTargetReps by viewModel.autoStopOnTargetReps.collectAsState()

    SettingsSwitchCard(
        title = stringResource(R.string.analysis_realtime_dev_title),
        description = stringResource(R.string.analysis_realtime_dev_description),
        checked = !postExerciseAnalysisEnabled,
        onCheckedChange = { viewModel.updatePostExerciseAnalysisEnabled(!it) }
    )
    SettingsSwitchCard(
        title = stringResource(R.string.vbt_zones_enabled),
        description = stringResource(R.string.vbt_zones_enabled_description),
        checked = vbtZonesEnabled,
        onCheckedChange = viewModel::updateVbtZonesEnabled
    )
    AnimatedVisibility(visible = vbtZonesEnabled) {
        VelocityLossThresholdSelector(velocityLossThreshold, viewModel::updateVelocityLossThreshold)
    }
    FeedbackVerbositySelector(feedbackVerbosity, viewModel::updateFeedbackVerbosity)
    SettingsSwitchCard(
        title = stringResource(R.string.auto_stop_on_target_reps),
        description = stringResource(R.string.auto_stop_on_target_reps_description),
        checked = autoStopOnTargetReps,
        onCheckedChange = viewModel::updateAutoStopOnTargetReps
    )
}

@Composable
private fun VoiceTestRow(state: VoiceTestState, onClick: () -> Unit) {
    val status = when (state) {
        VoiceTestState.IDLE -> null
        VoiceTestState.SPOKEN -> stringResource(R.string.settings_voice_test_spoken)
        VoiceTestState.AUDIO_OFF -> stringResource(R.string.settings_voice_test_audio_off)
        VoiceTestState.VOICE_MISSING -> stringResource(R.string.settings_voice_test_missing)
    }
    SettingsLinkCard(
        icon = Icons.Default.RecordVoiceOver,
        title = stringResource(R.string.settings_voice_test),
        description = stringResource(R.string.settings_voice_test_desc),
        onClick = onClick
    ) {
        if (status != null) {
            Text(
                text = status,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = if (state == VoiceTestState.SPOKEN) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.error
                }
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String, first: Boolean = false) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(top = if (first) Spacing.xs else Spacing.md)
            .semantics { heading() }
    )
}

private val CARD_GAP = Spacing.sm + Spacing.xs
