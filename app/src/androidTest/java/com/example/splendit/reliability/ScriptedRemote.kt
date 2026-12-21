package com.example.splendit.reliability

import com.example.splendit.data.remote.ExpenseRecord
import com.example.splendit.data.remote.GroupRecord
import com.example.splendit.data.remote.GroupRemote
import com.example.splendit.data.remote.MessageRecord
import com.example.splendit.data.remote.PaymentRecord
import com.example.splendit.data.remote.RemoteChange
import com.example.splendit.data.remote.RemoteRecord
import com.example.splendit.data.remote.Snapshot
import com.example.splendit.data.remote.UserRecord
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * A server for the reliability scenarios, safe to call from WorkManager's threads. It can be
 * offline, fail the next N creates, and records when each create arrived and was stored.
 */
class ScriptedRemote(private val users: List<UserRecord>) : GroupRemote {
    val records = ConcurrentHashMap<String, RemoteRecord>()

    /** Wall-clock time of every create call, and of the one that stored each record. */
    val attempts = CopyOnWriteArrayList<Long>()
    val storedAt = ConcurrentHashMap<String, Long>()

    @Volatile var offline = false
    val failNext = AtomicInteger(0)

    override suspend fun fetchAll(): Snapshot {
        if (offline) throw IOException("offline")
        val all = records.values.toList()
        return Snapshot(
            groups = all.filterIsInstance<GroupRecord>(),
            expenses = all.filterIsInstance<ExpenseRecord>(),
            payments = all.filterIsInstance<PaymentRecord>(),
            messages = all.filterIsInstance<MessageRecord>(),
            users = users
        )
    }

    override suspend fun fetchUsers(ids: Collection<String>) = users.filter { it.id in ids }

    override suspend fun findUser(phoneOrEmail: String): UserRecord? = null

    override suspend fun create(record: RemoteRecord) {
        attempts += System.currentTimeMillis()
        if (offline) throw IOException("offline")
        if (failNext.getAndUpdate { (it - 1).coerceAtLeast(0) } > 0) {
            throw IOException("server unavailable")
        }
        // The id is chosen by the client: a repeat is the same record, not a copy.
        if (records.putIfAbsent(record.id, record) == null) {
            storedAt[record.id] = System.currentTimeMillis()
        }
    }

    override fun changes(): Flow<RemoteChange> = flow {
        if (offline) throw IOException("offline")
        emit(RemoteChange.Connected)
        awaitCancellation()
    }
}
