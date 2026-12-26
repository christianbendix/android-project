package com.example.splendit.domain

import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpenseDateTest {
    private val copenhagen = TimeZone.getTimeZone("Europe/Copenhagen")
    private val day = ExpenseDate.DAY_MILLIS

    // 2026-12-26 00:00 UTC.
    private val dec26 = 1_798_243_200_000L

    @Test
    fun todayIsTheLocalCalendarDay_storedAsUtcMidnight() {
        // 23:30 UTC on the 25th is already 00:30 on the 26th in Copenhagen.
        val lateEvening = dec26 - 30 * 60 * 1_000L
        assertEquals(dec26, ExpenseDate.today(lateEvening, copenhagen))
        assertEquals(dec26 - day, ExpenseDate.today(lateEvening, TimeZone.getTimeZone("UTC")))
    }

    @Test
    fun aStoredDayIsKept_andAnOldCreatedTimeBecomesItsLocalDay() {
        assertEquals(dec26, ExpenseDate.day(dec26, copenhagen))
        val createdAt0030Local = dec26 - 30 * 60 * 1_000L
        assertEquals(dec26, ExpenseDate.day(createdAt0030Local, copenhagen))
    }

    @Test
    fun aFutureDayIsNotAllowed() {
        val noon = dec26 + day / 2
        assertTrue(ExpenseDate.isAllowed(dec26, noon, copenhagen))
        assertTrue(ExpenseDate.isAllowed(dec26 - 10 * day, noon, copenhagen))
        assertFalse(ExpenseDate.isAllowed(dec26 + day, noon, copenhagen))
    }

    @Test
    fun labels() {
        val noon = dec26 + day / 2
        fun label(d: Long) = ExpenseDate.label(d, noon, copenhagen, Locale.UK)
        assertEquals("Today", label(dec26))
        assertEquals("Yesterday", label(dec26 - day))
        assertEquals("3 Dec", label(dec26 - 23 * day))
        assertEquals("26 Dec 2025", label(dec26 - 365 * day))
    }
}
