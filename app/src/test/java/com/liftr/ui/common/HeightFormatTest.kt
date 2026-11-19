package com.liftr.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class HeightFormatTest {

    @Test
    fun `whole centimetres show without a decimal`() {
        assertEquals("180", formatCm(1.80f))
        assertEquals("170", formatCm(1.70f))
    }

    @Test
    fun `half centimetres keep their decimal`() {
        assertEquals("185.5", formatCm(1.855f))
        assertEquals("175.5", formatCm(1.755f))
    }

    @Test
    fun `rounds to a tenth of a centimetre`() {
        assertEquals("180", formatCm(1.7996f))
        assertEquals("180", formatCm(1.8004f))
        assertEquals("179.9", formatCm(1.7994f))
    }

    @Test
    fun `float32 heights that sit just under a whole centimetre are not one short`() {
        for (cm in listOf(105, 106, 117, 118, 209, 210, 211, 212, 234, 235, 236, 237)) {
            assertEquals(cm.toString(), formatCm(cm / 100f))
        }
    }

    @Test
    fun `a non finite height is an empty field`() {
        assertEquals("", formatCm(Float.NaN))
        assertEquals("", formatCm(Float.POSITIVE_INFINITY))
        assertEquals("", formatCm(Float.NEGATIVE_INFINITY))
    }
}
