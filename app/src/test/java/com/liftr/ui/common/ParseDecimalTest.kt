package com.liftr.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParseDecimalTest {

    @Test fun `accepts dot, comma and whole numbers`() {
        assertEquals(72.5f, parseDecimal("72.5")!!, 0f)
        assertEquals(72.5f, parseDecimal("72,5")!!, 0f)
        assertEquals(72f, parseDecimal("72")!!, 0f)
        assertEquals(72f, parseDecimal(" 72, ")!!, 0f)
    }

    @Test fun `rejects malformed text`() {
        for (bad in listOf("72,5,", "7e1", "-1", "+1", "", " ", "1.2.3", "1,2.3", "abc", "7 2", "1.234", "1,234")) {
            assertNull("'$bad'", parseDecimal(bad))
        }
    }

    @Test fun `decimals are capped by the argument`() {
        assertEquals(1.2f, parseDecimal("1.2", maxDecimals = 1)!!, 0f)
        assertNull(parseDecimal("1.25", maxDecimals = 1))
    }

    @Test fun `zero decimals is refused instead of building a broken pattern`() {
        val e = org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            parseDecimal("5", maxDecimals = 0)
        }
        org.junit.Assert.assertTrue(e.message, e.message!!.contains("maxDecimals"))
    }

    @Test fun `a number too large for a float is rejected`() {
        assertNull(parseDecimal("9".repeat(60)))
    }

    @Test fun `weight parsing still agrees`() {
        assertEquals(102.5f, parseWeightKg("102,5")!!, 0f)
        assertNull(parseWeightKg("1001"))
    }

    @Test fun `estimated kg is rounded to a tenth`() {
        assertEquals("142.4 kg", formatEstimatedKg(142.37f))
        assertEquals("142.5 kg", formatEstimatedKg(142.5f))
        assertEquals("140 kg", formatEstimatedKg(140.02f))
    }
}
