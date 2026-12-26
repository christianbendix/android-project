package com.example.splendit.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderLimitTest {
    private val hour = 60 * 60 * 1_000L
    private val sent = 1_798_243_200_000L

    @Test
    fun onceEvery24Hours() {
        assertTrue("never reminded", ReminderLimit.allows(null, sent))
        assertFalse(ReminderLimit.allows(sent, sent))
        assertFalse(ReminderLimit.allows(sent, sent + 23 * hour + 59 * 60_000))
        assertTrue(ReminderLimit.allows(sent, sent + 24 * hour))
    }

    @Test
    fun nextAllowedAt_isADayAfterTheLastOne_whileItIsNotAllowed() {
        assertEquals(sent + 24 * hour, ReminderLimit.nextAllowedAt(sent, sent + hour))
        assertNull(ReminderLimit.nextAllowedAt(sent, sent + 24 * hour))
        assertNull(ReminderLimit.nextAllowedAt(null, sent))
    }
}
