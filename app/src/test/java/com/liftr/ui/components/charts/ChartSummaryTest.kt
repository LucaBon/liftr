package com.liftr.ui.components.charts

import com.liftr.domain.model.ExerciseType
import com.liftr.domain.model.WeeklyVolume
import com.liftr.domain.value.Kilograms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChartSummaryTest {

    private val text = ChartSummaryText(
        series = "%1\$s: latest %2\$s, %3\$s, %4\$d measurements",
        single = "%1\$s: %2\$s, one measurement",
        up = "going up",
        down = "going down",
        flat = "steady"
    )

    private fun whole(value: Float) = "%.0f".format(value)

    @Test
    fun `trend is up, down or flat from first to last`() {
        assertEquals(ChartTrend.UP, trendOf(listOf(100f, 105f, 110f)))
        assertEquals(ChartTrend.DOWN, trendOf(listOf(110f, 105f, 100f)))
        assertEquals(ChartTrend.FLAT, trendOf(listOf(100f, 120f, 101f)))
        assertEquals(ChartTrend.FLAT, trendOf(listOf(0f, 0f)))
        assertEquals(ChartTrend.FLAT, trendOf(listOf(5f)))
    }

    @Test
    fun `estimated 1RM summary reads weight with formatKg and the trend`() {
        val summary = chartSummary(
            listOf("Estimated 1RM" to listOf(100f, 102.5f, 107.5f)), text, ::formatChartKg
        )

        assertEquals("Estimated 1RM: latest 107.5 kg, going up, 3 measurements", summary)
    }

    @Test
    fun `jump heights read through formatCm`() {
        val summary = chartSummary(listOf("Jump" to listOf(42.04f, 40f)), text, ::formatChartCm)

        assertEquals("Jump: latest 40 cm, going down, 2 measurements", summary)
    }

    @Test
    fun `a single measurement has no trend`() {
        val summary = chartSummary(listOf("Quality Score" to listOf(88f)), text, ::whole)

        assertEquals("Quality Score: 88, one measurement", summary)
    }

    @Test
    fun `unmeasured entries are skipped and an empty series has no phrase`() {
        assertEquals(
            "Power: latest 900, going up, 2 measurements",
            seriesPhrase("Power", listOf(null, 800f, null, 900f), text, ::whole)
        )
        assertNull(seriesPhrase("Power", listOf(null, null), text, ::whole))
    }

    @Test
    fun `several series are joined one phrase each`() {
        val summary = chartSummary(
            listOf("A" to listOf(1f, 2f), "B" to listOf(null, null), "C" to listOf(3f)),
            text,
            ::whole
        )

        assertEquals("A: latest 2, going up, 2 measurements. C: 3, one measurement", summary)
    }

    @Test
    fun `weekly totals add every exercise of a week and go oldest first`() {
        val totals = weeklyTotals(
            listOf(
                WeeklyVolume(2000L, null, Kilograms(300f)),
                WeeklyVolume(1000L, null, Kilograms(100f)),
                WeeklyVolume(1000L, null, Kilograms(150f))
            )
        )

        assertEquals(listOf(250f, 300f), totals)
    }

    @Test
    fun `weekly stacks make one bar per week with the same exercise order`() {
        val stacks = weeklyStacks(
            listOf(
                WeeklyVolume(2000L, ExerciseType.DEADLIFT, Kilograms(300f)),
                WeeklyVolume(1000L, ExerciseType.DEADLIFT, Kilograms(100f)),
                WeeklyVolume(1000L, ExerciseType.BACK_SQUAT, Kilograms(150f))
            )
        )

        assertEquals(listOf(1000L, 2000L), stacks.weekStarts)
        assertEquals(listOf(ExerciseType.BACK_SQUAT, ExerciseType.DEADLIFT), stacks.exercises)
        assertEquals(listOf(listOf(150f, 100f), listOf(0f, 300f)), stacks.tonnage.map { it.toList() })
    }
}
