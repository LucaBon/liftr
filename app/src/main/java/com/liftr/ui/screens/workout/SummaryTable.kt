package com.liftr.ui.screens.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Room around the text of a cell, both sides together. */
private val CELL_PADDING = 6.dp
private val ROW_PADDING = 8.dp

/**
 * The per-rep tables of the set summary. A column is never narrower than its longest word, in
 * any language and at any font size: headers wrap between words, never inside one. When the
 * columns fit they share the width; when they do not, the table scrolls sideways.
 */
@Composable
fun SummaryTable(headers: List<String>, rows: List<List<SummaryCell>>, modifier: Modifier = Modifier) {
    val cellStyle = MaterialTheme.typography.bodySmall
    val headerStyle = cellStyle.copy(fontWeight = FontWeight.Bold)
    val needed = headers.mapIndexed { column, header ->
        maxOf(
            header.split(' ').maxOf { textWidth(it, headerStyle) },
            rows.maxOfOrNull { row -> row.getOrNull(column)?.let { textWidth(it.text, cellStyle) } ?: 0.dp } ?: 0.dp
        ) + CELL_PADDING
    }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val spare = maxWidth - ROW_PADDING * 2 - needed.fold(0.dp) { sum, width -> sum + width }
        val widths = if (spare > 0.dp) needed.map { it + spare / needed.size } else needed
        Column(modifier = if (spare < 0.dp) Modifier.horizontalScroll(rememberScrollState()) else Modifier) {
            TableRow(
                cells = headers.map { SummaryCell(it) },
                widths = widths,
                style = headerStyle,
                modifier = Modifier
                    .background(
                        MaterialTheme.colorScheme.surfaceVariant,
                        RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)
                    )
                    .padding(horizontal = ROW_PADDING, vertical = 6.dp)
            )
            rows.forEachIndexed { index, row ->
                TableRow(
                    cells = row,
                    widths = widths,
                    style = cellStyle,
                    modifier = Modifier
                        .background(
                            if (index % 2 == 0) MaterialTheme.colorScheme.surface
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                        )
                        .padding(horizontal = ROW_PADDING, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun TableRow(cells: List<SummaryCell>, widths: List<Dp>, style: TextStyle, modifier: Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        cells.forEachIndexed { column, cell ->
            Text(
                text = cell.text,
                style = style,
                color = cell.color,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(widths[column])
            )
        }
    }
}

@Composable
private fun textWidth(text: String, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer()
    // One pixel more: a width rounded down in dp would wrap the word it was measured for.
    val pixels = measurer.measure(text, style, softWrap = false).size.width + 1
    return with(LocalDensity.current) { pixels.toDp() }
}
