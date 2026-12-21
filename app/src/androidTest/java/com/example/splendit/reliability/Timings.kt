package com.example.splendit.reliability

import android.util.Log
import org.junit.Assert.assertTrue

/**
 * Measured timings for the report. Each line goes to logcat under [TAG] as
 * `T2 | accepted -> user told | 41 ms | limit 10000 ms`; CI collects them into the job summary.
 */
object Timings {
    const val TAG = "ReliabilityTiming"

    fun report(test: String, step: String, millis: Long, limitMillis: Long? = null) {
        val limit = limitMillis?.let { " | limit $it ms" }.orEmpty()
        Log.i(TAG, "$test | $step | $millis ms$limit")
        if (limitMillis != null) {
            assertTrue("$test: $step took $millis ms, limit $limitMillis ms", millis <= limitMillis)
        }
    }
}

/** Polls [condition] until it holds; returns how long that took. Fails after [timeoutMillis]. */
fun waitFor(timeoutMillis: Long, what: String, condition: () -> Boolean): Long {
    val start = System.nanoTime()
    while (!condition()) {
        val elapsed = (System.nanoTime() - start) / 1_000_000
        if (elapsed > timeoutMillis) throw AssertionError("Timed out after $elapsed ms: $what")
        Thread.sleep(5)
    }
    return (System.nanoTime() - start) / 1_000_000
}
