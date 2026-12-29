package com.liftr.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.liftr.R
import com.liftr.domain.model.TempoPrescription

/**
 * Widget for inputting tempo prescription in E-P1-C-P2 notation.
 * Shows 4 number inputs and preset buttons.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TempoInputWidget(
    prescription: TempoPrescription?,
    onPrescriptionChanged: (TempoPrescription) -> Unit,
    modifier: Modifier = Modifier
) {
    val current = prescription ?: TempoPrescription.HYPERTROPHY

    var eccText by remember(current.eccentricSeconds) {
        mutableStateOf(current.eccentricSeconds.toInt().toString())
    }
    var pauseBottomText by remember(current.pauseBottomSeconds) {
        mutableStateOf(current.pauseBottomSeconds.toInt().toString())
    }
    var concText by remember(current.concentricSeconds) {
        mutableStateOf(
            if (current.isExplosiveConcentric) "X" else current.concentricSeconds.toInt().toString()
        )
    }
    var pauseTopText by remember(current.pauseTopSeconds) {
        mutableStateOf(current.pauseTopSeconds.toInt().toString())
    }

    fun buildPrescription() {
        val ecc = eccText.toFloatOrNull() ?: return
        val p1 = pauseBottomText.toFloatOrNull() ?: return
        val con = if (concText == "X") 0f else concText.toFloatOrNull() ?: return
        val p2 = pauseTopText.toFloatOrNull() ?: return
        onPrescriptionChanged(TempoPrescription(ecc, p1, con, p2))
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.tempo_seconds_caption),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // 4 number inputs in a row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TempoField(
                value = eccText,
                label = stringResource(R.string.tempo_eccentric_label),
                description = stringResource(R.string.tempo_eccentric_description),
                onValueChange = { eccText = it; buildPrescription() },
                modifier = Modifier.weight(1f)
            )
            TempoField(
                value = pauseBottomText,
                label = stringResource(R.string.tempo_pause_bottom_label),
                description = stringResource(R.string.tempo_pause_bottom_description),
                onValueChange = { pauseBottomText = it; buildPrescription() },
                modifier = Modifier.weight(1f)
            )
            TempoField(
                value = concText,
                label = stringResource(R.string.tempo_concentric_label),
                description = stringResource(R.string.tempo_concentric_description),
                onValueChange = { concText = it; buildPrescription() },
                modifier = Modifier.weight(1f)
            )
            TempoField(
                value = pauseTopText,
                label = stringResource(R.string.tempo_pause_top_label),
                description = stringResource(R.string.tempo_pause_top_description),
                onValueChange = { pauseTopText = it; buildPrescription() },
                modifier = Modifier.weight(1f)
            )
        }

        // The number keyboard has no X, so the explosive way up has its own switch.
        FilterChip(
            selected = current.isExplosiveConcentric,
            onClick = {
                val seconds = if (current.isExplosiveConcentric) DEFAULT_CONCENTRIC_SECONDS else 0f
                onPrescriptionChanged(current.copy(concentricSeconds = seconds))
            },
            label = { Text(stringResource(R.string.tempo_explosive_up)) },
            leadingIcon = if (current.isExplosiveConcentric) {
                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
            } else null
        )

        Text(
            text = stringResource(R.string.tempo_presets_caption),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // Each chip is as wide as its name; the ones that do not fit go on another line.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PRESETS.forEach { (label, preset) ->
                FilterChip(
                    selected = current == preset,
                    onClick = { onPrescriptionChanged(preset) },
                    label = { Text(stringResource(label)) },
                    shape = RoundedCornerShape(8.dp)
                )
            }
        }
    }
}

/** What the way up goes back to when it stops being explosive. */
private const val DEFAULT_CONCENTRIC_SECONDS = 1f

private val PRESETS = listOf(
    R.string.tempo_preset_hypertrophy to TempoPrescription.HYPERTROPHY,
    R.string.tempo_preset_strength to TempoPrescription.STRENGTH,
    R.string.tempo_preset_slow to TempoPrescription.SLOW,
    R.string.tempo_preset_explosive to TempoPrescription.EXPLOSIVE,
    R.string.tempo_preset_isometric to TempoPrescription.ISOMETRIC
)

/** The label is above the field: inside its border a narrow field broke the word in two. */
@Composable
private fun TempoField(
    value: String,
    label: String,
    description: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.clearAndSetSemantics { }
        )
        OutlinedTextField(
            value = value,
            // Only digits can be typed: a number written over the X replaces it.
            onValueChange = { text -> onValueChange(text.filter { it.isDigit() }.take(2)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.Center),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = description },
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                unfocusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
            )
        )
    }
}
