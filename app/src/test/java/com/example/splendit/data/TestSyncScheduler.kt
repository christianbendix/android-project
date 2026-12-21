package com.example.splendit.data

import com.example.splendit.data.sync.OutboxSyncer
import com.example.splendit.data.sync.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Does what WorkManager does for the real app, on the test's virtual clock: one queue, where a
 * new request replaces a scheduled wait, and the run schedules the next one itself.
 * [online] stands in for the network constraint.
 */
class TestSyncScheduler(private val scope: CoroutineScope) : SyncScheduler {
    lateinit var syncer: OutboxSyncer
    var online = true
    var runs = 0
    private var job: Job? = null

    override fun syncNow() = schedule(0)

    override fun syncLater(delayMillis: Long) = schedule(delayMillis)

    private fun schedule(delayMillis: Long) {
        job?.cancel()
        job = scope.launch {
            delay(delayMillis)
            if (!online) return@launch
            runs++
            val next = syncer.drain()
            if (next != null) syncLater(next)
        }
    }
}
