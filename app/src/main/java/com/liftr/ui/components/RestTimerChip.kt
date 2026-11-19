package com.liftr.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.liftr.R
import com.liftr.domain.model.CalibrationQuality
import com.liftr.domain.model.RestTimerState
import java.util.Locale

/** Remaining rest as m:ss, locale-independent digits. */
internal fun formatRestTime(remainingSeconds: Int): String {
    val seconds = remainingSeconds.coerceAtLeast(0)
    return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

/**
 * Compact rest timer for the top of the workout screen: remaining time, Skip and +30 s.
 * It dims nothing and covers only its own bounds, so Start, the preview and the set
 * summary stay reachable. When the width it is given is less than about 240 dp times the
 * font scale (its one-line width), the actions drop under the time.
 *
 * Accessibility: the time has a content description but no live region, so TalkBack reads
 * it only when focused, not every second (the end of the rest is spoken by the feedback cue).
 */
@Composable
fun RestTimerChip(
    timerState: RestTimerState,
    onSkip: () -> Unit,
    onExtend: () -> Unit,
    modifier: Modifier = Modifier
) {
    val timerColor by animateColorAsState(
        targetValue = when {
            timerState.progress < 0.50f -> RestTimerGreen
            timerState.progress < 0.75f -> RestTimerYellow
            else -> RestTimerRed
        },
        label = "timerColor"
    )
    val timeText = formatRestTime(timerState.remainingSeconds)
    val timeDescription = stringResource(R.string.rest_chip_description, timeText)
    val fontScale = LocalDensity.current.fontScale

    val time: @Composable () -> Unit = {
        Row(
            modifier = Modifier.clearAndSetSemantics { contentDescription = timeDescription },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.rest_timer_title),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.85f)
            )
            Text(
                text = timeText,
                style = MaterialTheme.typography.titleLarge,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = timerColor
            )
        }
    }
    val actions: @Composable () -> Unit = {
        val skipDescription = stringResource(R.string.rest_timer_skip)
        val extendDescription = stringResource(R.string.rest_chip_extend_description)
        TextButton(
            onClick = onSkip,
            modifier = Modifier.semantics { contentDescription = skipDescription },
            colors = ButtonDefaults.textButtonColors(contentColor = Color.White)
        ) {
            Text(stringResource(R.string.rest_chip_skip))
        }
        TextButton(
            onClick = onExtend,
            modifier = Modifier.semantics { contentDescription = extendDescription },
            colors = ButtonDefaults.textButtonColors(contentColor = Color.White)
        ) {
            Text(stringResource(R.string.rest_timer_extend))
        }
    }

    BoxWithConstraints(modifier = modifier) {
        val chipModifier = Modifier
            .background(Color.Black.copy(alpha = CHIP_ALPHA), RoundedCornerShape(24.dp))
            .padding(start = 16.dp, end = 4.dp)
        if (maxWidth < ONE_LINE_WIDTH_DP.dp * fontScale) {
            Column(modifier = chipModifier.padding(top = 8.dp)) {
                time()
                Row(verticalAlignment = Alignment.CenterVertically) { actions() }
            }
        } else {
            Row(
                modifier = chipModifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                time()
                actions()
            }
        }
    }
}

/**
 * First line of the workout top stack: the rest chip, then the calibration pill. They wrap, so
 * the pill drops to its own line when both do not fit (360 dp wide: 237 + 8 + 127 > 328).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RestAndCalibrationRow(
    restTimerState: RestTimerState?,
    calibrationQuality: CalibrationQuality?,
    onSkipRest: () -> Unit,
    onExtendRest: () -> Unit,
    modifier: Modifier = Modifier
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (restTimerState != null) {
            RestTimerChip(timerState = restTimerState, onSkip = onSkipRest, onExtend = onExtendRest)
        }
        if (calibrationQuality != null) {
            // Tapping the pill opens a dialog with the full explanation.
            CalibrationWarningOverlay(calibrationQuality = calibrationQuality)
        }
    }
}

/** Measured one-line width of the chip at font scale 1.0 (about 237 dp), rounded up. */
private const val ONE_LINE_WIDTH_DP = 240

/** Chip fill alpha. Worst case, over a white scene: green 5.4:1, yellow 9.3:1, red 4.1:1 (large text needs 3:1). */
private const val CHIP_ALPHA = 0.85f

private val RestTimerGreen = Color(0xFF4CAF50)
private val RestTimerYellow = Color(0xFFFFC107)
private val RestTimerRed = Color(0xFFF44336)
