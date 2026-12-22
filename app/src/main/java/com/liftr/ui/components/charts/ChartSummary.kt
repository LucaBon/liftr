package com.liftr.ui.components.charts

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.liftr.R
import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.WeeklyVolume
import com.liftr.ui.common.formatCm
import com.liftr.ui.common.formatKg
import java.util.Locale
import kotlin.math.abs

/** The summary sentence pieces in the current language. */
@Composable
fun chartSummaryText() = ChartSummaryText(
    series = stringResource(R.string.chart_summary_series),
    single = stringResource(R.string.chart_summary_single),
    up = stringResource(R.string.chart_trend_up),
    down = stringResource(R.string.chart_trend_down),
    flat = stringResource(R.string.chart_trend_flat)
)

/** Direction of a series from its first to its latest value. */
enum class ChartTrend { UP, DOWN, FLAT }

/**
 * The sentence pieces of a chart summary, all from string resources so the words are
 * not hardcoded. [series] takes name, latest value, trend word and number of
 * measurements; [single] takes name and value.
 */
class ChartSummaryText(
    val series: String,
    val single: String,
    val up: String,
    val down: String,
    val flat: String
)

/** A change smaller than this share of the larger value counts as flat. */
private const val FLAT_SHARE = 0.02f

private const val CM_PER_M = 100f

/** Up, down or flat from the first to the last value; flat when the change is under 2%. */
fun trendOf(values: List<Float>): ChartTrend {
    if (values.size < 2) return ChartTrend.FLAT
    val first = values.first()
    val last = values.last()
    val scale = maxOf(abs(first), abs(last))
    return when {
        scale == 0f || abs(last - first) <= scale * FLAT_SHARE -> ChartTrend.FLAT
        last > first -> ChartTrend.UP
        else -> ChartTrend.DOWN
    }
}

/**
 * One series as a phrase: "Velocity Trend: latest 0.52 m/s, going down, 6 measurements".
 * Null entries (not measured) are skipped; an all-null series has no phrase.
 */
fun seriesPhrase(
    name: String,
    values: List<Float?>,
    text: ChartSummaryText,
    formatValue: (Float) -> String
): String? {
    val measured = values.filterNotNull().filter { it.isFinite() }
    val locale = Locale.getDefault()
    return when {
        measured.isEmpty() -> null
        measured.size == 1 -> String.format(locale, text.single, name, formatValue(measured.last()))
        else -> {
            val word = when (trendOf(measured)) {
                ChartTrend.UP -> text.up
                ChartTrend.DOWN -> text.down
                ChartTrend.FLAT -> text.flat
            }
            String.format(locale, text.series, name, formatValue(measured.last()), word, measured.size)
        }
    }
}

/** All series of one chart, one phrase each, in one description for TalkBack. */
fun chartSummary(
    series: List<Pair<String, List<Float?>>>,
    text: ChartSummaryText,
    formatValue: (Float) -> String
): String = series.mapNotNull { (name, values) -> seriesPhrase(name, values, text, formatValue) }
    .joinToString(". ")

/** Weights in kg, through [formatKg]. */
fun formatChartKg(kg: Float): String = formatKg(kg)

/** Heights in cm, through [formatCm] (which takes metres). */
fun formatChartCm(cm: Float): String = "${formatCm(cm / CM_PER_M)} cm"

/**
 * Weekly tonnage as stacked bars: one bar per entry of [weekStarts], oldest first, whose
 * parts in [tonnage] follow the order of [exercises] (0 for an exercise not done that week).
 */
class WeeklyStacks(
    val weekStarts: List<Long>,
    val exercises: List<ExerciseType?>,
    val tonnage: List<FloatArray>
)

/** Groups [volumes] by week, then by exercise, with the same exercise order in every week. */
fun weeklyStacks(volumes: List<WeeklyVolume>): WeeklyStacks {
    val exercises = volumes.map { it.exerciseType }.distinct().sortedBy { it?.ordinal ?: -1 }
    val weeks = volumes.groupBy { it.weekStartTimestamp }.toSortedMap()
    return WeeklyStacks(
        weekStarts = weeks.keys.toList(),
        exercises = exercises,
        tonnage = weeks.values.map { week ->
            FloatArray(exercises.size) { i ->
                week.filter { it.exerciseType == exercises[i] }.sumOf { it.tonnage.value.toDouble() }.toFloat()
            }
        }
    )
}

/** Tonnage per week, all exercises together, oldest week first. */
fun weeklyTotals(volumes: List<WeeklyVolume>): List<Float> =
    volumes.groupBy { it.weekStartTimestamp }
        .toSortedMap()
        .map { (_, week) -> week.sumOf { it.tonnage.value.toDouble() }.toFloat() }
