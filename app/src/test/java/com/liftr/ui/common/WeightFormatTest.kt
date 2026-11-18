package com.liftr.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class WeightFormatTest {

    @Test fun `whole weight has no decimals`() = assertEquals("100 kg", formatKg(100.0f))

    @Test fun `half kilo is kept`() = assertEquals("102.5 kg", formatKg(102.5f))

    @Test fun `quarter kilo is kept`() = assertEquals("52.25 kg", formatKg(52.25f))

    @Test fun `small weight`() = assertEquals("0.5 kg", formatKg(0.5f))

    @Test fun `float noise rounds away`() = assertEquals("100 kg", formatKg(99.99999f))

    @Test fun `scientific notation floats print plain`() {
        assertEquals("10000000000 kg", formatKg(1.0E10f))
        assertEquals("0 kg", formatKg(1.0E-5f))
    }

    @Test fun `zero and non finite`() {
        assertEquals("0 kg", formatKg(0f))
        assertEquals("0 kg", formatKg(Float.NaN))
        assertEquals("0 kg", formatKg(Float.POSITIVE_INFINITY))
    }

    @Test fun `output ignores the default locale`() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ITALY)
            assertEquals("102.5 kg", formatKg(102.5f))
            assertEquals("102.5", formatWeightInput(102.5f))
        } finally {
            Locale.setDefault(saved)
        }
    }

    @Test fun `input text has no unit and is empty for zero`() {
        assertEquals("100", formatWeightInput(100f))
        assertEquals("52.25", formatWeightInput(52.25f))
        assertEquals("", formatWeightInput(0f))
    }

    @Test fun `parse accepts dot and comma`() {
        assertEquals(102.5f, parseWeightKg("102.5")!!, 0f)
        assertEquals(102.5f, parseWeightKg("102,5")!!, 0f)
    }

    @Test fun `parse trims and accepts a trailing separator`() {
        assertEquals(102.5f, parseWeightKg("  102,5 ")!!, 0f)
        assertEquals(102f, parseWeightKg("102.")!!, 0f)
        assertEquals(102f, parseWeightKg("102,")!!, 0f)
    }

    @Test fun `field error is raised for blank only after an edit`() {
        assertEquals(false, weightFieldHasError("", edited = false))
        assertEquals(false, weightFieldHasError("  ", edited = false))
        assertEquals(true, weightFieldHasError("", edited = true))
        assertEquals(true, weightFieldHasError(" ", edited = true))
    }

    @Test fun `field error for valid and invalid text does not depend on edited`() {
        for (edited in listOf(false, true)) {
            assertEquals(false, weightFieldHasError("102,5", edited))
            assertEquals(true, weightFieldHasError("abc", edited))
            assertEquals(true, weightFieldHasError("1e3", edited))
        }
    }

    @Test fun `parse rejects java float syntax`() {
        for (text in listOf("1e3", "100f", "100d", "0x1p3", "1e30", "+5", "-0", "1 0")) {
            assertNull("'$text' must be rejected", parseWeightKg(text))
        }
    }

    @Test fun `parse allows at most two decimals`() {
        assertNull(parseWeightKg("1,000"))
        assertNull(parseWeightKg("52.255"))
        assertEquals(52.25f, parseWeightKg("52.25")!!, 0f)
        assertEquals(52.5f, parseWeightKg("52,5")!!, 0f)
    }

    @Test fun `parse caps at 1000 kg`() {
        assertEquals(1000f, parseWeightKg("1000")!!, 0f)
        assertNull(parseWeightKg("1000.5"))
        assertNull(parseWeightKg("1000,01"))
    }

    @Test fun `parse accepts a leading or trailing separator`() {
        assertEquals(0.5f, parseWeightKg(".5")!!, 0f)
        assertEquals(0.5f, parseWeightKg(",5")!!, 0f)
        assertEquals(5f, parseWeightKg("5.")!!, 0f)
        assertNull(parseWeightKg("."))
        assertNull(parseWeightKg(","))
    }

    @Test fun `parse rejects empty invalid negative and non finite`() {
        assertNull(parseWeightKg(""))
        assertNull(parseWeightKg("   "))
        assertNull(parseWeightKg("abc"))
        assertNull(parseWeightKg("1,2,3"))
        assertNull(parseWeightKg("-5"))
        assertNull(parseWeightKg("NaN"))
        assertNull(parseWeightKg("Infinity"))
    }
}
