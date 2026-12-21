package com.example.splendit.data.sync

import org.junit.Assert.assertEquals
import org.junit.Test

class BackoffTest {
    @Test
    fun doublesFromFiveSeconds_andCapsAtFiveMinutes() {
        val seconds = (1..9).map { Backoff.delayAfter(it) / 1_000 }

        assertEquals(listOf(5L, 10L, 20L, 40L, 80L, 160L, 300L, 300L, 300L), seconds)
    }

    @Test
    fun stillCappedAfterManyFailures() {
        // A day of five-minute retries is about 300 failures; doubling that far would overflow.
        assertEquals(Backoff.MAX_MILLIS, Backoff.delayAfter(300))
        assertEquals(Backoff.MAX_MILLIS, Backoff.delayAfter(Int.MAX_VALUE))
    }

    @Test
    fun noWaitBeforeTheFirstAttempt() {
        assertEquals(0L, Backoff.delayAfter(0))
    }
}
