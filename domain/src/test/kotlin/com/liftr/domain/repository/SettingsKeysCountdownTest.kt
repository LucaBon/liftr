package com.liftr.domain.repository

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsKeysCountdownTest {

    @Test
    fun `the allowed seconds map to themselves and anything else to the default`() {
        listOf(0f, 3f, 5f, 10f).forEach { assertEquals(it.toInt(), countdownSecondsFrom(it)) }
        assertEquals(5, countdownSecondsFrom(4.6f))
        assertEquals(10, countdownSecondsFrom(9.6f))
        assertEquals(5, countdownSecondsFrom(7f))
        assertEquals(5, countdownSecondsFrom(-1f))
        assertEquals(5, countdownSecondsFrom(1e9f))
    }

    @Test
    fun `NaN and infinities never throw and give the default`() {
        assertEquals(5, countdownSecondsFrom(Float.NaN))
        assertEquals(5, countdownSecondsFrom(Float.POSITIVE_INFINITY))
        assertEquals(5, countdownSecondsFrom(Float.NEGATIVE_INFINITY))
    }
}
