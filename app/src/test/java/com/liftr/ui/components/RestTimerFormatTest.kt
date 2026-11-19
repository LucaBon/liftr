package com.liftr.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class RestTimerFormatTest {

    @Test
    fun `under a minute shows zero minutes and padded seconds`() {
        assertEquals("0:00", formatRestTime(0))
        assertEquals("0:09", formatRestTime(9))
        assertEquals("0:59", formatRestTime(59))
    }

    @Test
    fun `whole and partial minutes`() {
        assertEquals("1:00", formatRestTime(60))
        assertEquals("3:05", formatRestTime(185))
        assertEquals("10:00", formatRestTime(600))
    }

    @Test
    fun `negative remaining time shows zero`() {
        assertEquals("0:00", formatRestTime(-4))
    }
}
