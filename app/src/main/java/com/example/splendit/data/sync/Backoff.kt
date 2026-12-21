package com.example.splendit.data.sync

/**
 * When to try a failed write again: 5 s, 10 s, 20 s and so on, at most 5 minutes apart, and
 * give up (mark it failed) 24 hours after the first attempt.
 *
 * WorkManager's own backoff can't do this: it starts at 10 s at the earliest. So the worker
 * works out the delay here and schedules the next run itself.
 */
object Backoff {
    const val FIRST_MILLIS = 5_000L
    const val MAX_MILLIS = 5 * 60_000L
    const val GIVE_UP_MILLIS = 24 * 60 * 60_000L

    /** The wait after the [failures]th failed attempt in a row (1 is the first). */
    fun delayAfter(failures: Int): Long {
        if (failures <= 0) return 0
        // 5 s · 2^6 = 320 s is already past the cap, so stop doubling there.
        val doublings = (failures - 1).coerceAtMost(6)
        return (FIRST_MILLIS shl doublings).coerceAtMost(MAX_MILLIS)
    }
}
