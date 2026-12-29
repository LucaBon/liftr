package com.liftr.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class DateFormatsTest {

    private val date: Date = GregorianCalendar(2026, 2, 5, 18, 7).time

    @Test
    fun `English dates start with the month`() {
        assertEquals("Mar 5, 2026", formatDate(date, Locale.US))
        assertEquals("Mar 5", formatDayMonth(date, Locale.US))
        assertEquals("Mar 5, 2026, 18:07", formatDateTime(date, Locale.US))
    }

    @Test
    fun `Italian dates start with the day`() {
        assertEquals("5 mar 2026", formatDate(date, Locale.ITALY))
        assertEquals("5 mar", formatDayMonth(date, Locale.ITALY))
        assertEquals("5 mar 2026, 18:07", formatDateTime(date, Locale.ITALY))
    }
}
