package com.liftr.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.liftr.R
import com.liftr.domain.exercise.VelocityLossState
import com.liftr.domain.feedback.FeedbackLanguage
import com.liftr.domain.feedback.FeedbackVerbosity
import com.liftr.domain.feedback.TtsEngineInfo
import com.liftr.domain.model.SquatDepthType
import com.liftr.domain.repository.SettingsKeys
import com.liftr.ui.common.descriptionRes
import com.liftr.ui.common.labelRes
import com.liftr.ui.common.restDurationText
import com.liftr.ui.components.common.ChoiceField
import com.liftr.ui.components.common.SettingsCard
import com.liftr.ui.components.common.SettingsText
import com.liftr.ui.theme.Spacing

/** The depth asked of each kind of squat, in one card. */
@Composable
fun SquatDepthCard(
    backSquat: SquatDepthType,
    frontSquat: SquatDepthType,
    airSquat: SquatDepthType,
    onBackSquat: (SquatDepthType) -> Unit,
    onFrontSquat: (SquatDepthType) -> Unit,
    onAirSquat: (SquatDepthType) -> Unit
) {
    SettingsCard {
        Column(modifier = Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            SettingsText(
                title = stringResource(R.string.settings_squat_depth),
                description = stringResource(R.string.settings_squat_depth_desc)
            )
            SquatDepthField(stringResource(R.string.exercise_back_squat), backSquat, onBackSquat)
            SquatDepthField(stringResource(R.string.exercise_front_squat), frontSquat, onFrontSquat)
            SquatDepthField(stringResource(R.string.exercise_air_squat), airSquat, onAirSquat)
        }
    }
}

@Composable
private fun SquatDepthField(exercise: String, current: SquatDepthType, onSelected: (SquatDepthType) -> Unit) {
    ChoiceField(
        label = exercise,
        selected = stringResource(current.labelRes),
        options = SquatDepthType.entries,
        onSelected = onSelected
    ) { DepthOption(it) }
}

@Composable
private fun DepthOption(depth: SquatDepthType) {
    Column {
        Text(text = stringResource(depth.labelRes), style = MaterialTheme.typography.bodyLarge)
        Text(
            text = stringResource(depth.descriptionRes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** How long to get into position between the tap on Start and the recording. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CountdownSelector(current: Int, onSelected: (Int) -> Unit) {
    SettingsCard {
        Column(modifier = Modifier.padding(Spacing.md)) {
            SettingsText(
                title = stringResource(R.string.countdown_setting_title),
                description = stringResource(R.string.countdown_setting_desc)
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                SettingsKeys.GET_READY_COUNTDOWN_CHOICES.forEach { seconds ->
                    FilterChip(
                        selected = current == seconds,
                        onClick = { onSelected(seconds) },
                        label = {
                            Text(
                                if (seconds == 0) stringResource(R.string.countdown_option_off)
                                else stringResource(R.string.countdown_option_seconds, seconds)
                            )
                        }
                    )
                }
            }
        }
    }
}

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

    SettingsCard(modifier) {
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
fun PlateDiameterSelector(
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

    SettingsCard(modifier) {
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
fun FeedbackLanguageSelector(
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

    SettingsCard(modifier) {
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
fun FeedbackVerbositySelector(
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

    SettingsCard(modifier) {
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
fun TtsEngineSelector(
    current: String?,
    engines: List<TtsEngineInfo>,
    onSelected: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val systemLabel = stringResource(R.string.feedback_tts_engine_system)
    val currentLabel = current?.let { pkg -> engines.firstOrNull { it.packageName == pkg }?.label ?: pkg }
        ?: systemLabel

    SettingsCard(modifier) {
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

    SettingsCard(modifier) {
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
