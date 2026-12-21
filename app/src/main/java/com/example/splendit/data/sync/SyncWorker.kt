package com.example.splendit.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.splendit.SplenditApplication

/**
 * Sends the outbox in the background. If something is still waiting it schedules its own next
 * run for when the backoff says it is due.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as SplenditApplication).container
        val nextInMillis = container.outboxSyncer.drain()
        if (nextInMillis != null) container.syncScheduler.syncLater(nextInMillis)
        return Result.success()
    }
}
