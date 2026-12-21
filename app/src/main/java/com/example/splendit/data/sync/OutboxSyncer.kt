package com.example.splendit.data.sync

import com.example.splendit.data.local.CachedRecord
import com.example.splendit.data.local.OutboxDao
import com.example.splendit.data.local.OutboxStatus
import com.example.splendit.data.remote.GroupRemote
import com.example.splendit.data.remote.HttpException
import com.example.splendit.data.remote.RecordJson
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Sends the outbox to the server, oldest first. [SyncWorker] runs it in the background; it
 * never runs on the UI's behalf, so a slow or failing network can't block the user.
 *
 * - Success: the write leaves the outbox and joins the cache. If it had failed before, the user
 *   is told through [notifier].
 * - Network error or 5xx: the attempt is counted and the write waits ([Backoff]). Later writes
 *   wait behind it, since they may depend on it. After 24 hours it is marked failed.
 * - 401 (the login has expired): the session is gone (`AuthInterceptor` clears it), so the run
 *   stops and the write is left exactly as it was. It goes out after the user logs in again.
 * - Any other refusal (e.g. an access rule): retrying won't help, so the write is marked failed
 *   at once and kept, so the user sees Failed instead of it silently disappearing. Later writes
 *   still go.
 */
class OutboxSyncer(
    private val outbox: OutboxDao,
    private val remote: () -> GroupRemote,
    /** The signed-in user's id; only their writes are sent. Null when logged out. */
    private val currentUser: suspend () -> String?,
    private val notifier: SyncNotifier,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val running = Mutex()

    /**
     * Sends whatever is due. Returns how long until the next write is due, or null when there
     * is nothing left to retry.
     */
    suspend fun drain(): Long? = running.withLock {
        val owner = currentUser() ?: return@withLock null
        outbox.expire(owner, clock() - Backoff.GIVE_UP_MILLIS)
        val recovered = mutableListOf<String>()
        try {
            for (entry in outbox.pending(owner)) {
                if (entry.nextAttemptAt > clock()) break
                val record = RecordJson.stored(entry.json)
                if (record == null) {
                    outbox.delete(entry.id)
                    continue
                }
                try {
                    remote().create(record)
                    outbox.confirm(entry.id, CachedRecord(owner, record.key, entry.json))
                    if (entry.attempts > 0) recovered += entry.label
                } catch (e: IOException) {
                    if (e is HttpException && e.code == HttpException.UNAUTHORIZED) {
                        // Not the write's fault: keep it untouched and stop until a new login.
                        return@withLock null
                    }
                    val attempts = entry.attempts + 1
                    val now = clock()
                    if (e is HttpException && !e.isTransient) {
                        outbox.recordFailure(
                            id = entry.id,
                            attempts = attempts,
                            nextAttemptAt = now,
                            status = OutboxStatus.FAILED,
                            error = e.message
                        )
                        continue
                    }
                    val expired = now - entry.firstAttemptAt >= Backoff.GIVE_UP_MILLIS
                    outbox.recordFailure(
                        id = entry.id,
                        attempts = attempts,
                        nextAttemptAt = now + Backoff.delayAfter(attempts),
                        status = if (expired) OutboxStatus.FAILED else OutboxStatus.PENDING,
                        error = e.message
                    )
                    break
                }
            }
        } finally {
            if (recovered.isNotEmpty()) notifier.syncedAfterRetry(recovered)
        }
        outbox.pending(owner).firstOrNull()?.let { (it.nextAttemptAt - clock()).coerceAtLeast(0) }
    }
}
