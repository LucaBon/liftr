package com.liftr.ui.screens.workout

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.liftr.R
import com.liftr.domain.model.JumpMechanics
import com.liftr.domain.value.Meters
import com.liftr.domain.value.MetersPerSecond
import com.liftr.domain.value.Watts
import com.liftr.ui.theme.Spacing

/**
 * One row per jump: height, takeoff velocity and, with a body mass, peak power.
 * Jumps that failed the free-fall check stay listed, so the lifter sees every
 * jump, but are dimmed and marked: their numbers don't count toward best and
 * average, and [excludedCount] says how many were left out.
 */
@Composable
fun JumpHeightList(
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
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                Text(
                    text = stringResource(R.string.set_summary_jump_number, index + 1) +
                        (if (isSuspect) "  \u26A0" else ""),
                    style = MaterialTheme.typography.bodyMedium,
                    color = color
                )
                Text(
                    text = jumpHeights(height, apexHeights.getOrNull(index)) +
                        (velocities.getOrNull(index)?.let { " \u00B7 %.2f\u00A0m/s".format(it.value) } ?: "") +
                        (powers.getOrNull(index)?.let { " \u00B7 %.0f\u00A0W".format(it.value) } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isSuspect) FontWeight.Normal else FontWeight.SemiBold,
                    color = color,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f)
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
}

/** Flight-time height, then the takeoff-to-apex one when measured: "42 / 40 cm". */
@Composable
internal fun jumpHeights(flight: Meters, apex: Meters?): String =
    if (apex != null) stringResource(R.string.jump_heights_cm, flight.value * 100, apex.value * 100)
    else stringResource(R.string.jump_height_cm, flight.value * 100)
