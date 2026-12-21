package com.example.splendit.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** The phone's copy of what the server has confirmed. */
@Dao
abstract class CacheDao {
    @Query("SELECT * FROM cached_records WHERE owner = :owner")
    abstract fun records(owner: String): Flow<List<CachedRecord>>

    @Query("SELECT * FROM cached_users WHERE owner = :owner")
    abstract fun users(owner: String): Flow<List<CachedUser>>

    @Query("SELECT lastSyncedAt FROM sync_meta WHERE owner = :owner")
    abstract fun lastSyncedAt(owner: String): Flow<Long?>

    @Query("SELECT key FROM cached_records WHERE owner = :owner")
    abstract suspend fun keys(owner: String): List<String>

    @Upsert
    abstract suspend fun upsertRecord(record: CachedRecord)

    @Upsert
    abstract suspend fun upsertUsers(users: List<CachedUser>)

    @Query("DELETE FROM cached_records WHERE owner = :owner AND key = :key")
    abstract suspend fun deleteRecord(owner: String, key: String)

    @Query("DELETE FROM cached_records WHERE owner = :owner")
    protected abstract suspend fun deleteRecords(owner: String)

    @Query("DELETE FROM cached_users WHERE owner = :owner")
    protected abstract suspend fun deleteUsers(owner: String)

    @Query("DELETE FROM sync_meta WHERE owner = :owner")
    protected abstract suspend fun deleteMeta(owner: String)

    @Upsert
    protected abstract suspend fun upsertRecords(records: List<CachedRecord>)

    @Upsert
    protected abstract suspend fun upsertMeta(meta: SyncMeta)

    /** A full load: what the server no longer has is dropped, in one step. */
    @Transaction
    open suspend fun replaceAll(
        owner: String,
        records: List<CachedRecord>,
        users: List<CachedUser>,
        syncedAt: Long
    ) {
        deleteRecords(owner)
        upsertRecords(records)
        upsertUsers(users)
        upsertMeta(SyncMeta(owner, syncedAt))
    }

    /** On logout: nothing of this account stays readable on the phone. */
    @Transaction
    open suspend fun clear(owner: String) {
        deleteRecords(owner)
        deleteUsers(owner)
        deleteMeta(owner)
    }
}

/** Writes waiting for the server, oldest first. */
@Dao
abstract class OutboxDao {
    @Query("SELECT * FROM outbox WHERE owner = :owner ORDER BY seq")
    abstract fun observe(owner: String): Flow<List<OutboxEntry>>

    @Query("SELECT * FROM outbox WHERE owner = :owner AND status = 'PENDING' ORDER BY seq")
    abstract suspend fun pending(owner: String): List<OutboxEntry>

    @Query("SELECT MAX(seq) FROM outbox")
    abstract suspend fun lastSeq(): Long?

    /** A repeated id is the same write, so it is ignored. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insert(entry: OutboxEntry)

    @Query(
        "UPDATE outbox SET attempts = :attempts, nextAttemptAt = :nextAttemptAt, " +
            "status = :status, lastError = :error WHERE id = :id"
    )
    abstract suspend fun recordFailure(
        id: String,
        attempts: Int,
        nextAttemptAt: Long,
        status: OutboxStatus,
        error: String?
    )

    /** Marks every pending write older than [cutoff] as failed. */
    @Query(
        "UPDATE outbox SET status = 'FAILED' " +
            "WHERE owner = :owner AND status = 'PENDING' AND firstAttemptAt <= :cutoff"
    )
    abstract suspend fun expire(owner: String, cutoff: Long): Int

    /** Back online: everything pending is due now instead of after its backoff wait. */
    @Query("UPDATE outbox SET nextAttemptAt = :now WHERE owner = :owner AND status = 'PENDING'")
    abstract suspend fun dueNow(owner: String, now: Long)

    /** Retry by hand: a fresh 24 hours, starting now. Attempts are kept for the notice. */
    @Query(
        "UPDATE outbox SET status = 'PENDING', firstAttemptAt = :now, nextAttemptAt = :now " +
            "WHERE owner = :owner AND id = :id AND status = 'FAILED'"
    )
    abstract suspend fun retry(owner: String, id: String, now: Long): Int

    @Query("DELETE FROM outbox WHERE id = :id")
    abstract suspend fun delete(id: String)

    @Upsert
    protected abstract suspend fun cache(record: CachedRecord)

    /** The server has it: it leaves the outbox and joins the cache in one step. */
    @Transaction
    open suspend fun confirm(id: String, record: CachedRecord) {
        cache(record)
        delete(id)
    }
}
