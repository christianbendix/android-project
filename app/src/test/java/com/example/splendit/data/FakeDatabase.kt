package com.example.splendit.data

import com.example.splendit.data.local.CacheDao
import com.example.splendit.data.local.CachedRecord
import com.example.splendit.data.local.CachedUser
import com.example.splendit.data.local.OutboxDao
import com.example.splendit.data.local.OutboxEntry
import com.example.splendit.data.local.OutboxStatus
import com.example.splendit.data.local.SyncMeta
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * The database's tables in memory, for JVM tests. A new repository over the same instance is
 * an app restart: what was written is still there. The Room versions are tested on a device.
 */
class FakeDatabase {
    val records = MutableStateFlow<Map<Pair<String, String>, CachedRecord>>(emptyMap())
    val users = MutableStateFlow<Map<Pair<String, String>, CachedUser>>(emptyMap())
    val meta = MutableStateFlow<Map<String, SyncMeta>>(emptyMap())
    val outbox = MutableStateFlow<Map<String, OutboxEntry>>(emptyMap())

    val cache = object : CacheDao() {
        override fun records(owner: String): Flow<List<CachedRecord>> =
            records.map { all -> all.values.filter { it.owner == owner } }

        override fun users(owner: String): Flow<List<CachedUser>> =
            users.map { all -> all.values.filter { it.owner == owner } }

        override fun lastSyncedAt(owner: String): Flow<Long?> = meta.map { it[owner]?.lastSyncedAt }

        override suspend fun keys(owner: String) =
            records.value.values.filter { it.owner == owner }.map { it.key }

        override suspend fun upsertRecord(record: CachedRecord) {
            records.value += (record.owner to record.key) to record
        }

        override suspend fun upsertUsers(users: List<CachedUser>) {
            this@FakeDatabase.users.value += users.associateBy { it.owner to it.id }
        }

        override suspend fun deleteRecord(owner: String, key: String) {
            records.value -= owner to key
        }

        override suspend fun deleteRecords(owner: String) {
            records.value = records.value.filterKeys { it.first != owner }
        }

        override suspend fun deleteUsers(owner: String) {
            users.value = users.value.filterKeys { it.first != owner }
        }

        override suspend fun deleteMeta(owner: String) {
            meta.value -= owner
        }

        override suspend fun upsertRecords(records: List<CachedRecord>) {
            this@FakeDatabase.records.value += records.associateBy { it.owner to it.key }
        }

        override suspend fun upsertMeta(meta: SyncMeta) {
            this@FakeDatabase.meta.value += meta.owner to meta
        }
    }

    val outboxDao = object : OutboxDao() {
        private fun sorted(owner: String) =
            outbox.value.values.filter { it.owner == owner }.sortedBy { it.seq }

        override fun observe(owner: String): Flow<List<OutboxEntry>> = outbox.map { sorted(owner) }

        override suspend fun pending(owner: String) =
            sorted(owner).filter { it.status == OutboxStatus.PENDING }

        override suspend fun lastSeq(): Long? = outbox.value.values.maxOfOrNull { it.seq }

        override suspend fun insert(entry: OutboxEntry) {
            if (entry.id !in outbox.value) outbox.value += entry.id to entry
        }

        override suspend fun recordFailure(
            id: String,
            attempts: Int,
            nextAttemptAt: Long,
            status: OutboxStatus,
            error: String?
        ) = change(id) {
            it.copy(
                attempts = attempts,
                nextAttemptAt = nextAttemptAt,
                status = status,
                lastError = error
            )
        }

        override suspend fun expire(owner: String, cutoff: Long): Int {
            val due = outbox.value.values.filter {
                it.owner == owner &&
                    it.status == OutboxStatus.PENDING &&
                    it.firstAttemptAt <= cutoff
            }
            due.forEach { e -> change(e.id) { it.copy(status = OutboxStatus.FAILED) } }
            return due.size
        }

        override suspend fun dueNow(owner: String, now: Long) {
            outbox.value.values.filter { it.owner == owner && it.status == OutboxStatus.PENDING }
                .forEach { e -> change(e.id) { it.copy(nextAttemptAt = now) } }
        }

        override suspend fun retry(owner: String, id: String, now: Long): Int {
            val e = outbox.value[id]
            if (e == null || e.owner != owner || e.status != OutboxStatus.FAILED) return 0
            change(id) {
                it.copy(status = OutboxStatus.PENDING, firstAttemptAt = now, nextAttemptAt = now)
            }
            return 1
        }

        override suspend fun delete(id: String) {
            outbox.value -= id
        }

        override suspend fun cache(record: CachedRecord) = cache.upsertRecord(record)

        private fun change(id: String, transform: (OutboxEntry) -> OutboxEntry) {
            val e = outbox.value[id] ?: return
            outbox.value += id to transform(e)
        }
    }

    fun outboxEntries(): List<OutboxEntry> = outbox.value.values.sortedBy { it.seq }
}
