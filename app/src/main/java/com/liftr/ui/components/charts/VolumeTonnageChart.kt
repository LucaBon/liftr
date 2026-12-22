package com.liftr.ui.components.charts

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.liftr.R
import androidx.compose.ui.viewinterop.AndroidView
import com.github.mikephil.charting.charts.BarChart
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.data.BarData
import com.github.mikephil.charting.data.BarDataSet
import com.github.mikephil.charting.data.BarEntry
import com.github.mikephil.charting.formatter.ValueFormatter
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.WeeklyVolume
import com.liftr.ui.common.label
import com.liftr.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun VolumeTonnageChart(
    weeklyVolumes: List<WeeklyVolume>,
    modifier: Modifier = Modifier
) {
    if (weeklyVolumes.isEmpty()) return

    val summary = chartSummary(
        listOf(stringResource(R.string.analytics_volume) to weeklyTotals(weeklyVolumes)),
        chartSummaryText(),
        ::formatChartKg
    )

    val stacks = weeklyStacks(weeklyVolumes)
    val exerciseNames = stacks.exercises.map { it?.label().orEmpty() }

    AndroidView(
        modifier = modifier
            .fillMaxWidth()
            .height(220.dp)
            .clearAndSetSemantics { contentDescription = summary },
        factory = { context ->
            BarChart(context).apply {
                description.isEnabled = false
                setTouchEnabled(true)
                setDrawGridBackground(false)
                legend.textColor = AndroidColor.GRAY
                legend.isWordWrapEnabled = true
                setNoDataText("")

                xAxis.apply {
                    position = XAxis.XAxisPosition.BOTTOM
                    setDrawGridLines(false)
                    granularity = 1f
                    textColor = AndroidColor.GRAY
                }

                axisLeft.apply {
                    setDrawGridLines(true)
                    gridColor = AndroidColor.parseColor("#20000000")
                    textColor = AndroidColor.GRAY
                    axisMinimum = 0f
                }

                axisRight.isEnabled = false
                setExtraOffsets(8f, 8f, 8f, 8f)
            }
        },
        update = { chart ->
            val entries = stacks.tonnage.mapIndexed { index, parts -> BarEntry(index.toFloat(), parts) }

            val dataSet = BarDataSet(entries, "").apply {
                colors = stacks.exercises.map { it?.let(::getExerciseColor) ?: ChartPrimary.toArgb() }
                stackLabels = exerciseNames.toTypedArray()
                setDrawValues(false)
            }
            // One exercise needs no key: the filter chip already names it.
            chart.legend.isEnabled = stacks.exercises.size > 1

            chart.xAxis.valueFormatter = object : ValueFormatter() {
                private val dateFormat = SimpleDateFormat("MMM dd", Locale.getDefault())
                override fun getFormattedValue(value: Float): String {
                    val index = value.toInt()
                    if (index < 0 || index >= stacks.weekStarts.size) return ""
                    return dateFormat.format(Date(stacks.weekStarts[index]))
                }
            }

            chart.data = BarData(dataSet).apply {
                barWidth = 0.7f
            }
            chart.invalidate()
        }
    )
}

private fun getExerciseColor(exerciseType: ExerciseType): Int = when (exerciseType) {
    ExerciseType.BACK_SQUAT -> ChartBackSquat.toArgb()
    ExerciseType.FRONT_SQUAT -> ChartFrontSquat.toArgb()
    ExerciseType.BENCH_PRESS -> ChartBenchPress.toArgb()
    ExerciseType.DEADLIFT -> ChartDeadlift.toArgb()
    ExerciseType.CLEAN -> ChartClean.toArgb()
    ExerciseType.SNATCH -> ChartSnatch.toArgb()
    else -> ChartPrimary.toArgb()
}
