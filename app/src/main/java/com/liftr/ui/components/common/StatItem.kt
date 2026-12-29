package com.liftr.ui.components.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Longest line of a label before it wraps, in font sizes: room for one long word at any text size. */
private const val LABEL_MAX_EMS = 11f

/**
 * Shared stat display used across Workout, History, and Analytics screens.
 * Shows a bold performance number above an uppercase descriptive label,
 * center-aligned. The value uses the display typeface for an athletic,
 * data-forward feel. Long labels wrap instead of pushing their neighbours out.
 */
@Composable
fun StatItem(
    label: String,
    value: String,
    valueStyle: TextStyle = MaterialTheme.typography.titleLarge,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    labelColor: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    val labelStyle = MaterialTheme.typography.labelSmall
    val labelMaxWidth = with(LocalDensity.current) { labelStyle.fontSize.toDp() * LABEL_MAX_EMS }
    // The padding keeps two labels apart even when the row is full.
    Column(modifier = Modifier.padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = valueStyle,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            maxLines = 1
        )
        Text(
            text = label.uppercase(),
            style = labelStyle,
            color = labelColor,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = labelMaxWidth)
        )
    }
}

/** A row of [StatItem]s, evenly spread; the ones that do not fit go on another line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) { content() }
}
