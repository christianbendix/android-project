package com.example.splendit.data.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Asks for the outbox to be sent. Unit tests use one that runs [OutboxSyncer] directly. */
interface SyncScheduler {
    /** As soon as there is a network: after a new write, a manual retry or reconnecting. */
    fun syncNow()

    /** After [delayMillis], for the next backoff step. */
    fun syncLater(delayMillis: Long)
}

/**
 * Runs [SyncWorker] through WorkManager, so the outbox is sent even if the app is closed and
 * only once there is a network. There is one queue ("outbox-sync"), so two runs never send the
 * same write at the same time.
 */
class WorkManagerSyncScheduler(private val context: Context) : SyncScheduler {
    private val workManager get() = WorkManager.getInstance(context)

    // REPLACE: a write made while a backoff wait is scheduled goes out now, not after the wait.
    override fun syncNow() = enqueue(0, ExistingWorkPolicy.REPLACE)

    // Called from inside the running worker: append, so it doesn't cancel itself.
    override fun syncLater(delayMillis: Long) =
        enqueue(delayMillis, ExistingWorkPolicy.APPEND_OR_REPLACE)

    private fun enqueue(delayMillis: Long, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .build()
        workManager.enqueueUniqueWork(WORK_NAME, policy, request)
    }

    companion object {
        const val WORK_NAME = "outbox-sync"
    }
}
