package com.example.splendit.domain

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * FR-03: the day an expense happened, kept apart from when it was created. A day is stored as
 * midnight UTC of that calendar day (what Material's date picker returns), so it reads as the
 * same day on every phone, whatever its time zone.
 */
object ExpenseDate {
    const val DAY_MILLIS = 24 * 60 * 60 * 1_000L

    private val UTC: TimeZone = TimeZone.getTimeZone("UTC")

    /** The calendar day it is in [zone] at [now], as stored. */
    fun today(now: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        val local = now + zone.getOffset(now)
        return Math.floorDiv(local, DAY_MILLIS) * DAY_MILLIS
    }

    /**
     * The stored day of an expense. Expenses saved before FR-03 have the moment they were
     * created instead of a day; those count as the day it was in [zone] at that moment.
     */
    fun day(stored: Long, zone: TimeZone = TimeZone.getDefault()): Long =
        if (Math.floorMod(stored, DAY_MILLIS) == 0L) stored else today(stored, zone)

    /** A picked day can't be later than today. */
    fun isAllowed(day: Long, now: Long, zone: TimeZone = TimeZone.getDefault()): Boolean =
        day <= today(now, zone)

    /** "Today", "Yesterday", "3 Dec", or "3 Dec 2025" for another year. */
    fun label(
        day: Long,
        now: Long,
        zone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.getDefault()
    ): String {
        val today = today(now, zone)
        return when (day) {
            today -> "Today"
            today - DAY_MILLIS -> "Yesterday"
            else -> {
                val year = { millis: Long ->
                    Calendar.getInstance(UTC).apply { timeInMillis = millis }.get(Calendar.YEAR)
                }
                val pattern = if (year(day) == year(today)) "d MMM" else "d MMM yyyy"
                SimpleDateFormat(pattern, locale).apply { timeZone = UTC }.format(Date(day))
            }
        }
    }
}
