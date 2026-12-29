package com.liftr.ui.common

import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A date with the year, in the order and with the words of [locale]:
 * "Mar 5, 2026" in English, "5 mar 2026" in Italian.
 */
fun formatDate(date: Date, locale: Locale = Locale.getDefault()): String = localized("yMMMd", date, locale)

/** [formatDate] and the time of day, on the 24 hour clock. */
fun formatDateTime(date: Date, locale: Locale = Locale.getDefault()): String = localized("yMMMdHHmm", date, locale)

/** Day and month without the year, for chart axes: "Mar 5", "5 mar". */
fun formatDayMonth(date: Date, locale: Locale = Locale.getDefault()): String = localized("MMMd", date, locale)

private fun localized(skeleton: String, date: Date, locale: Locale): String =
    SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(date)
