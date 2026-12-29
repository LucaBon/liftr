package com.liftr.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.navigation.compose.hiltViewModel
import com.liftr.R
import com.liftr.domain.exercise.VelocityLossState
import com.liftr.domain.feedback.FeedbackLanguage
import com.liftr.domain.feedback.FeedbackVerbosity
import com.liftr.domain.feedback.TtsEngineInfo
import com.liftr.domain.model.SquatDepthType
import com.liftr.ui.common.descriptionRes
import com.liftr.ui.common.labelRes
import com.liftr.ui.common.restDurationText
import com.liftr.ui.components.ExportDialog
import com.liftr.ui.theme.Spacing
import kotlinx.coroutines.flow.collectLatest

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    onRecalibrate: () -> Unit = {},
    onAnthropometricCalibration: () -> Unit = {},
    onAnthropometricDetails: () -> Unit = {},
    onReplayTutorial: () -> Unit = {},
    onAbout: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val backSquatDepthType by viewModel.backSquatDepthType.collectAsState()
    val airSquatDepthType by viewModel.airSquatDepthType.collectAsState()
    val frontSquatDepthType by viewModel.frontSquatDepthType.collectAsState()
    val vbtZonesEnabled by viewModel.vbtZonesEnabled.collectAsState()
    val velocityLossThreshold by viewModel.velocityLossThreshold.collectAsState()
    val plateDiameterM by viewModel.plateDiameterM.collectAsState()
    val audioFeedbackEnabled by viewModel.audioFeedbackEnabled.collectAsState()
    val hapticFeedbackEnabled by viewModel.hapticFeedbackEnabled.collectAsState()
    val getReadyCountdown by viewModel.getReadyCountdown.collectAsState()
    val volumeKeyStartStop by viewModel.volumeKeyStartStop.collectAsState()
    val feedbackLanguage by viewModel.feedbackLanguage.collectAsState()
    val feedbackVerbosity by viewModel.feedbackVerbosity.collectAsState()
    val ttsEngine by viewModel.ttsEngine.collectAsState()
    val availableTtsEngines = remember { viewModel.availableTtsEngines }
    val tempoModeEnabled by viewModel.tempoModeEnabled.collectAsState()
    val restTimerEnabled by viewModel.restTimerEnabled.collectAsState()
    val restDurationDefault by viewModel.restDurationDefault.collectAsState()
    val autoStopOnTargetReps by viewModel.autoStopOnTargetReps.collectAsState()
    val postExerciseAnalysisEnabled by viewModel.postExerciseAnalysisEnabled.collectAsState()
    val repCounterDuringRecording by viewModel.repCounterDuringRecording.collectAsState()
    val saveAnnotatedVideo by viewModel.saveAnnotatedVideo.collectAsState()
    val voiceTest by viewModel.voiceTest.collectAsState()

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
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.settings_back))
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
                .padding(horizontal = Spacing.lg, vertical = Spacing.md)
        ) {
            // ── Calibration Section ──
            SectionHeader(stringResource(R.string.settings_section_calibration))

            Spacer(modifier = Modifier.height(Spacing.sm))

            // Re-calibrate button
            Card(
                modifier = Modifier.fillMaxWidth(),
                onClick = onRecalibrate
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        modifier = Modifier.size(Spacing.xl)
                    )
                    Spacer(modifier = Modifier.width(Spacing.md))
                    Column {
                        Text(
                            text = stringResource(R.string.settings_recalibrate),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.settings_recalibrate_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))

            // Anthropometric Calibration button
            Card(
                modifier = Modifier.fillMaxWidth(),
                onClick = onAnthropometricCalibration
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.FitnessCenter,
                        contentDescription = null,
                        modifier = Modifier.size(Spacing.xl)
                    )
                    Spacer(modifier = Modifier.width(Spacing.md))
                    Column {
                        Text(
                            text = stringResource(R.string.settings_capture_body),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.settings_capture_body_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))

            // View/Edit Anthropometric Details button
            Card(
                modifier = Modifier.fillMaxWidth(),
                onClick = onAnthropometricDetails
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        modifier = Modifier.size(Spacing.xl)
                    )
                    Spacer(modifier = Modifier.width(Spacing.md))
                    Column {
                        Text(
                            text = stringResource(R.string.settings_view_measurements),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.settings_view_measurements_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(Spacing.lg))

            // ── Exercise Settings Section ──
            SectionHeader(stringResource(R.string.settings_section_exercise))

            Spacer(modifier = Modifier.height(Spacing.sm))

            // Back Squat Depth Selector
            SquatDepthSelector(
                title = stringResource(R.string.settings_back_squat_depth),
                currentDepth = backSquatDepthType,
                onDepthSelected = { viewModel.updateBackSquatDepth(it) }
            )

            Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))

            // Front Squat Depth Selector
            SquatDepthSelector(
                title = stringResource(R.string.settings_front_squat_depth),
                currentDepth = frontSquatDepthType,
                onDepthSelected = { viewModel.updateFrontSquatDepth(it) }
            )

            Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))

            // Air Squat Depth Selector
            SquatDepthSelector(
                title = stringResource(R.string.settings_air_squat_depth),
                currentDepth = airSquatDepthType,
                onDepthSelected = { viewModel.updateAirSquatDepth(it) }
            )

            Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))

            PlateDiameterSelector(
                currentDiameterM = plateDiameterM,
                onDiameterSelected = { viewModel.updatePlateDiameter(it) }
            )

            Spacer(modifier = Modifier.height(Spacing.lg))

            // ── Analysis Mode Section (Feature 17) ──
            SectionHeader(stringResource(R.string.analysis_settings_title))

            Spacer(modifier = Modifier.height(Spacing.sm))

            // Real-time mode switch: development builds only, to compare live and video results
            if (viewModel.realTimeSwitchVisible) Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = !postExerciseAnalysisEnabled,
                            role = Role.Switch,
                            onValueChange = { viewModel.updatePostExerciseAnalysisEnabled(!it) }
                        )
                        .padding(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.analysis_realtime_dev_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.analysis_realtime_dev_description),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = !postExerciseAnalysisEnabled,
                        onCheckedChange = null
                    )
                }
            }

            // Lightweight live rep counter — only relevant in post-exercise mode
            AnimatedVisibility(
                visible = postExerciseAnalysisEnabled && viewModel.repCounterSwitchVisible,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column {
                    Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(
                                    value = repCounterDuringRecording,
                                    role = Role.Switch,
                                    onValueChange = { viewModel.updateRepCounterDuringRecording(it) }
                                )
                                .padding(Spacing.md),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.rep_counter_dev_title),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = stringResource(R.string.rep_counter_dev_description),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = repCounterDuringRecording,
                                onCheckedChange = null
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = postExerciseAnalysisEnabled,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column {
                    Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))

                    // Annotated video (Feature 09): shareable clip with overlays
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(
                                    value = saveAnnotatedVideo,
                                    role = Role.Switch,
                                    onValueChange = { viewModel.updateSaveAnnotatedVideo(it) }
                                )
                                .padding(Spacing.md),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.settings_annotated_video_title),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = stringResource(R.string.settings_annotated_video_description),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = saveAnnotatedVideo,
                                onCheckedChange = null
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(Spacing.lg))

            // Only the real-time mode reads these: without it they would do nothing.
            if (viewModel.realTimeSwitchVisible) {
                // ── VBT Settings Section ──
                SectionHeader(stringResource(R.string.vbt_settings_title))

                Spacer(modifier = Modifier.height(Spacing.sm))

                // VBT Zones Toggle
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = vbtZonesEnabled,
                                role = Role.Switch,
                                onValueChange = { viewModel.updateVbtZonesEnabled(it) }
                            )
                            .padding(Spacing.md),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.vbt_zones_enabled),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = stringResource(R.string.vbt_zones_enabled_description),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = vbtZonesEnabled,
                            onCheckedChange = null
                        )
                    }
                }

                // Velocity Loss Threshold — collapse when VBT zones disabled
                AnimatedVisibility(
                    visible = vbtZonesEnabled,
                    enter = expandVertically(),
                    exit = shrinkVertically()
                ) {
                    Column {
                        Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))

                        VelocityLossThresholdSelector(
                            currentThreshold = velocityLossThreshold,
                            onThresholdSelected = { viewModel.updateVelocityLossThreshold(it) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(Spacing.lg))
            }

            // ── Feedback Settings Section ──
            SectionHeader(stringResource(R.string.feedback_settings_title))

            Spacer(modifier = Modifier.height(Spacing.sm))

            // Audio Feedback Toggle
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = audioFeedbackEnabled,
                            role = Role.Switch,
                            onValueChange = { viewModel.updateAudioFeedbackEnabled(it) }
                        )
                        .padding(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.audio_feedback_enabled),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.audio_feedback_description),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = audioFeedbackEnabled,
                        onCheckedChange = null
                    )
                }
            }

            Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))

            // Haptic Feedback Toggle
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = hapticFeedbackEnabled,
                            role = Role.Switch,
                            onValueChange = { viewModel.updateHapticFeedbackEnabled(it) }
                        )
                        .padding(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.haptic_feedback_enabled),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.haptic_feedback_description),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = hapticFeedbackEnabled,
                        onCheckedChange = null
                    )
                }
            }

            Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))

            FeedbackLanguageSelector(
                current = feedbackLanguage,
                onSelected = { viewModel.updateFeedbackLanguage(it) }
            )

            Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))

            // Only the live cues of the real-time mode come in more or less detail.
            if (viewModel.realTimeSwitchVisible) {
                FeedbackVerbositySelector(
                    current = feedbackVerbosity,
                    onSelected = { viewModel.updateFeedbackVerbosity(it) }
                )

                Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))
            }

            TtsEngineSelector(
                current = ttsEngine,
                engines = availableTtsEngines,
                onSelected = { viewModel.updateTtsEngine(it) }
            )

            Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))

            VoiceTestRow(state = voiceTest, onClick = { viewModel.testVoice() })

            Spacer(modifier = Modifier.height(Spacing.lg))

            // ── Tempo Training Settings Section ──
            SectionHeader(stringResource(R.string.tempo_settings_title))

            Spacer(modifier = Modifier.height(Spacing.sm))

            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = tempoModeEnabled,
                            role = Role.Switch,
                            onValueChange = { viewModel.updateTempoModeEnabled(it) }
                        )
                        .padding(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.tempo_mode_enabled),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.tempo_mode_enabled_description),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = tempoModeEnabled,
                        onCheckedChange = null
                    )
                }
            }

            Spacer(modifier = Modifier.height(Spacing.lg))

            // Only the real-time mode reads these: without it they would do nothing.
            if (viewModel.realTimeSwitchVisible) {
                // ── Set Control Settings Section ──
                SectionHeader(stringResource(R.string.set_control_settings_title))

                Spacer(modifier = Modifier.height(Spacing.sm))

                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = autoStopOnTargetReps,
                                role = Role.Switch,
                                onValueChange = { viewModel.updateAutoStopOnTargetReps(it) }
                            )
                            .padding(Spacing.md),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.auto_stop_on_target_reps),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = stringResource(R.string.auto_stop_on_target_reps_description),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = autoStopOnTargetReps,
                            onCheckedChange = null
                        )
                    }
                }

                Spacer(modifier = Modifier.height(Spacing.lg))
            }

            // ── Rest Timer Settings Section ──
            SectionHeader(stringResource(R.string.rest_timer_settings_title))

            Spacer(modifier = Modifier.height(Spacing.sm))

            // Rest Timer Toggle
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = restTimerEnabled,
                            role = Role.Switch,
                            onValueChange = { viewModel.updateRestTimerEnabled(it) }
                        )
                        .padding(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.rest_timer_enabled),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.rest_timer_enabled_description),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = restTimerEnabled,
                        onCheckedChange = null
                    )
                }
            }

            // Default rest duration — collapse when rest timer disabled
            AnimatedVisibility(
                visible = restTimerEnabled,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column {
                    Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))

                    RestDurationSelector(
                        currentDuration = restDurationDefault,
                        onDurationSelected = { viewModel.updateRestDurationDefault(it) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(Spacing.lg))

            // ── Data Export Section ──
            SectionHeader(stringResource(R.string.export_settings_title))

            Spacer(modifier = Modifier.height(Spacing.sm))

            Card(
                modifier = Modifier.fillMaxWidth(),
                onClick = { showExportDialog = true },
                enabled = !isExporting
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.FileDownload,
                        contentDescription = null,
                        modifier = Modifier.size(Spacing.xl)
                    )
                    Spacer(modifier = Modifier.width(Spacing.md))
                    Column {
                        Text(
                            text = stringResource(R.string.settings_export_data),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.settings_export_data_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(Spacing.lg))

            // ── Workout Section ──
            SectionHeader(stringResource(R.string.settings_section_workout))

            Spacer(modifier = Modifier.height(Spacing.sm))

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(Spacing.md)) {
                    Text(
                        text = stringResource(R.string.countdown_setting_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = stringResource(R.string.countdown_setting_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                    ) {
                        com.liftr.domain.repository.SettingsKeys.GET_READY_COUNTDOWN_CHOICES.forEach { seconds ->
                            FilterChip(
                                selected = getReadyCountdown == seconds,
                                onClick = { viewModel.updateGetReadyCountdown(seconds) },
                                label = {
                                    Text(
                                        if (seconds == 0) {
                                            stringResource(R.string.countdown_option_off)
                                        } else {
                                            stringResource(R.string.countdown_option_seconds, seconds)
                                        }
                                    )
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(Spacing.sm + Spacing.xs))

            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = volumeKeyStartStop,
                            role = Role.Switch,
                            onValueChange = { viewModel.updateVolumeKeyStartStop(it) }
                        )
                        .padding(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.volume_key_setting_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.volume_key_setting_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = volumeKeyStartStop,
                        onCheckedChange = null
                    )
                }
            }

            Spacer(modifier = Modifier.height(Spacing.lg))

            // ── Help & Tutorial Section ──
            SectionHeader(stringResource(R.string.settings_section_help))

            Spacer(modifier = Modifier.height(Spacing.sm))

            Card(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    viewModel.resetOnboardingFlag()
                    onReplayTutorial()
                }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.School,
                        contentDescription = null,
                        modifier = Modifier.size(Spacing.xl)
                    )
                    Spacer(modifier = Modifier.width(Spacing.md))
                    Column {
                        Text(
                            text = stringResource(R.string.settings_replay_tutorial),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.settings_replay_tutorial_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(Spacing.sm))

            Card(
                modifier = Modifier.fillMaxWidth(),
                onClick = onAbout
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        modifier = Modifier.size(Spacing.xl)
                    )
                    Spacer(modifier = Modifier.width(Spacing.md))
                    Column {
                        Text(
                            text = stringResource(R.string.settings_about),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.settings_about_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Bottom spacing for edge-to-edge
            Spacer(modifier = Modifier.height(Spacing.lg))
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

@Composable
private fun VoiceTestRow(state: VoiceTestState, onClick: () -> Unit) {
    val status = when (state) {
        VoiceTestState.IDLE -> null
        VoiceTestState.SPOKEN -> stringResource(R.string.settings_voice_test_spoken)
        VoiceTestState.AUDIO_OFF -> stringResource(R.string.settings_voice_test_audio_off)
        VoiceTestState.VOICE_MISSING -> stringResource(R.string.settings_voice_test_missing)
    }
    Card(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.RecordVoiceOver,
                contentDescription = null,
                modifier = Modifier.size(Spacing.xl)
            )
            Spacer(modifier = Modifier.width(Spacing.md))
            Column {
                Text(
                    text = stringResource(R.string.settings_voice_test),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = stringResource(R.string.settings_voice_test_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = Spacing.xs)
    )
}

/**
 * Composable for selecting squat depth type.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SquatDepthSelector(
    title: String,
    currentDepth: SquatDepthType,
    onDepthSelected: (SquatDepthType) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    Card(
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = Spacing.sm)
            )

            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = it }
            ) {
                OutlinedTextField(
                    value = stringResource(currentDepth.labelRes),
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.settings_depth_type_label)) },
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                    },
                    colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth()
                )

                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    SquatDepthType.entries.forEach { depthType ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = stringResource(depthType.labelRes),
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                    Text(
                                        text = stringResource(depthType.descriptionRes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                onDepthSelected(depthType)
                                expanded = false
                            },
                            contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                        )
                    }
                }
            }

            // Show description of current selection
            Text(
                text = stringResource(currentDepth.descriptionRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.sm)
            )
        }
    }
}

/**
 * Composable for selecting velocity loss threshold.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VelocityLossThresholdSelector(
    currentThreshold: Float,
    onThresholdSelected: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    val thresholdOptions = listOf(
        0.10f to "10%",
        0.15f to "15%",
        0.20f to "20%",
        0.25f to "25%",
        0.30f to "30%",
        VelocityLossState.DISABLED_THRESHOLD to stringResource(R.string.vbt_threshold_disabled)
    )

    val currentLabel = thresholdOptions
        .firstOrNull { it.first == currentThreshold }?.second
        ?: "${(currentThreshold * 100).toInt()}%"

    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md)
        ) {
            Text(
                text = stringResource(R.string.vbt_velocity_loss_threshold),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = Spacing.xs)
            )

            Text(
                text = stringResource(R.string.vbt_velocity_loss_threshold_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = Spacing.sm)
            )

            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = it }
            ) {
                OutlinedTextField(
                    value = currentLabel,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.settings_threshold_label)) },
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                    },
                    colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth()
                )

                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    thresholdOptions.forEach { (value, label) ->
                        DropdownMenuItem(
                            text = { Text(label, style = MaterialTheme.typography.bodyLarge) },
                            onClick = {
                                onThresholdSelected(value)
                                expanded = false
                            },
                            contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlateDiameterSelector(
    currentDiameterM: Float,
    onDiameterSelected: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    var customMode by remember { mutableStateOf(false) }
    val currentCm = PlateDiameter.metersToCm(currentDiameterM)
    var customText by remember { mutableStateOf(currentCm.toString()) }
    val showCustom = customMode || !PlateDiameter.isPreset(currentDiameterM)
    val customInvalid = showCustom && PlateDiameter.parseCmToMeters(customText) == null

    val currentLabel = if (showCustom) {
        stringResource(R.string.settings_plate_diameter_custom)
    } else {
        stringResource(R.string.settings_plate_diameter_cm, currentCm)
    }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(Spacing.md)) {
            Text(
                text = stringResource(R.string.settings_plate_diameter),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = Spacing.xs)
            )
            Text(
                text = stringResource(R.string.settings_plate_diameter_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = Spacing.sm)
            )

            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = it }
            ) {
                OutlinedTextField(
                    value = currentLabel,
                    onValueChange = {},
                    readOnly = true,
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                    },
                    colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                    modifier = Modifier.menuAnchor().fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    PlateDiameter.PRESETS_CM.forEach { cm ->
                        val label = if (cm == 45) {
                            stringResource(R.string.settings_plate_diameter_standard, cm)
                        } else {
                            stringResource(R.string.settings_plate_diameter_cm, cm)
                        }
                        DropdownMenuItem(
                            text = { Text(label, style = MaterialTheme.typography.bodyLarge) },
                            onClick = {
                                customMode = false
                                onDiameterSelected(PlateDiameter.cmToMeters(cm))
                                expanded = false
                            },
                            contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(R.string.settings_plate_diameter_custom),
                                style = MaterialTheme.typography.bodyLarge
                            )
                        },
                        onClick = {
                            customMode = true
                            customText = currentCm.toString()
                            expanded = false
                        },
                        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                    )
                }
            }

            if (showCustom) {
                OutlinedTextField(
                    value = customText,
                    onValueChange = { text ->
                        customText = text.filter { it.isDigit() }.take(3)
                        PlateDiameter.parseCmToMeters(customText)?.let { onDiameterSelected(it) }
                    },
                    label = { Text(stringResource(R.string.settings_plate_diameter_custom_label)) },
                    isError = customInvalid,
                    supportingText = if (customInvalid) {
                        {
                            Text(
                                stringResource(
                                    R.string.settings_plate_diameter_error,
                                    PlateDiameter.MIN_CM,
                                    PlateDiameter.MAX_CM
                                )
                            )
                        }
                    } else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedbackLanguageSelector(
    current: FeedbackLanguage,
    onSelected: (FeedbackLanguage) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val options = listOf(
        FeedbackLanguage.SYSTEM to stringResource(R.string.feedback_language_system),
        FeedbackLanguage.ENGLISH to stringResource(R.string.feedback_language_english),
        FeedbackLanguage.ITALIAN to stringResource(R.string.feedback_language_italian)
    )
    val currentLabel = options.firstOrNull { it.first == current }?.second.orEmpty()

    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(Spacing.md)) {
            Text(
                text = stringResource(R.string.feedback_language),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = Spacing.xs)
            )
            Text(
                text = stringResource(R.string.feedback_language_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = Spacing.sm)
            )
            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = it }
            ) {
                OutlinedTextField(
                    value = currentLabel,
                    onValueChange = {},
                    readOnly = true,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                    colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                    modifier = Modifier.menuAnchor().fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    options.forEach { (value, label) ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                onSelected(value)
                                expanded = false
                            },
                            contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedbackVerbositySelector(
    current: FeedbackVerbosity,
    onSelected: (FeedbackVerbosity) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val options = listOf(
        Triple(FeedbackVerbosity.MINIMAL,
            stringResource(R.string.feedback_verbosity_minimal),
            stringResource(R.string.feedback_verbosity_minimal_desc)),
        Triple(FeedbackVerbosity.NORMAL,
            stringResource(R.string.feedback_verbosity_normal),
            stringResource(R.string.feedback_verbosity_normal_desc)),
        Triple(FeedbackVerbosity.VERBOSE,
            stringResource(R.string.feedback_verbosity_verbose),
            stringResource(R.string.feedback_verbosity_verbose_desc))
    )
    val currentOption = options.firstOrNull { it.first == current }
    val currentLabel = currentOption?.second.orEmpty()

    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(Spacing.md)) {
            Text(
                text = stringResource(R.string.feedback_verbosity),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = Spacing.xs)
            )
            Text(
                text = stringResource(R.string.feedback_verbosity_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = Spacing.sm)
            )
            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = it }
            ) {
                OutlinedTextField(
                    value = currentLabel,
                    onValueChange = {},
                    readOnly = true,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                    colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                    modifier = Modifier.menuAnchor().fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    options.forEach { (value, label, desc) ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(label, style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        desc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                onSelected(value)
                                expanded = false
                            },
                            contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                        )
                    }
                }
            }
            currentOption?.let {
                Text(
                    text = it.third,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Spacing.sm)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TtsEngineSelector(
    current: String?,
    engines: List<TtsEngineInfo>,
    onSelected: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val systemLabel = stringResource(R.string.feedback_tts_engine_system)
    val currentLabel = current?.let { pkg -> engines.firstOrNull { it.packageName == pkg }?.label ?: pkg }
        ?: systemLabel

    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(Spacing.md)) {
            Text(
                text = stringResource(R.string.feedback_tts_engine),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = Spacing.xs)
            )
            Text(
                text = stringResource(R.string.feedback_tts_engine_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = Spacing.sm)
            )
            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = it }
            ) {
                OutlinedTextField(
                    value = currentLabel,
                    onValueChange = {},
                    readOnly = true,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                    colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                    modifier = Modifier.menuAnchor().fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(systemLabel) },
                        onClick = {
                            onSelected(null)
                            expanded = false
                        },
                        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                    )
                    engines.forEach { engine ->
                        DropdownMenuItem(
                            text = { Text(engine.label) },
                            onClick = {
                                onSelected(engine.packageName)
                                expanded = false
                            },
                            contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestDurationSelector(
    currentDuration: Int,
    onDurationSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    val durationOptions = listOf(30, 60, 90, 120, 150, 180, 240, 300).map { it to restDurationText(it) }
    val currentLabel = restDurationText(currentDuration)

    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.md)
        ) {
            Text(
                text = stringResource(R.string.rest_timer_default_duration),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = Spacing.xs)
            )

            Text(
                text = stringResource(R.string.rest_timer_default_duration_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = Spacing.sm)
            )

            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = it }
            ) {
                OutlinedTextField(
                    value = currentLabel,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.rest_timer_duration_label)) },
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                    },
                    colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth()
                )

                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    durationOptions.forEach { (value, label) ->
                        DropdownMenuItem(
                            text = { Text(label, style = MaterialTheme.typography.bodyLarge) },
                            onClick = {
                                onDurationSelected(value)
                                expanded = false
                            },
                            contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding
                        )
                    }
                }
            }
        }
    }
}
