package com.liftr.ui.screens.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoreTableWidthsTest {

    private val weights = listOf(0.8f, 1f, 1f, 1f, 1f, 0.8f, 1f, 0.6f)
    private val weightsWithCatch = weights + 1f

    /** A 360 dp phone minus 48 dp of sheet and row padding. */
    private val room = 360f - 48f

    private fun total(w: List<Float>, fontScale: Float) = w.sumOf { scoreCellWidthDp(it, fontScale).toDouble() }

    @Test
    fun `scale 1_0 and below keep the weighted layout`() {
        assertNull(scoreTableFixedFontScale(1f))
        assertNull(scoreTableFixedFontScale(0.85f))
    }

    @Test
    fun `above 1_0 the fixed widths are used and the table is wider than the room, so it scrolls`() {
        for (scale in listOf(1.05f, 1.15f, 1.3f, 2f)) {
            assertEquals(scale, scoreTableFixedFontScale(scale))
            assertTrue("$scale", total(weights, scale) > room)
            assertTrue("$scale with catch", total(weightsWithCatch, scale) > room)
        }
    }

    @Test
    fun `cell widths grow in proportion to the font scale`() {
        assertEquals(total(weights, 1f) * 2, total(weights, 2f), 0.01)
    }

    @Test
    fun `a font scale below 1 does not shrink the cells`() {
        assertEquals(scoreCellWidthDp(1f, 1f), scoreCellWidthDp(1f, 0.85f), 0.001f)
    }
}
