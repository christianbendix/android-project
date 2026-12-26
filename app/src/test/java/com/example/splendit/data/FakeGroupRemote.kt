package com.example.splendit.data

import com.example.splendit.data.remote.ExpenseChangeRecord
import com.example.splendit.data.remote.ExpenseRecord
import com.example.splendit.data.remote.GroupChangeRecord
import com.example.splendit.data.remote.GroupRecord
import com.example.splendit.data.remote.GroupRemote
import com.example.splendit.data.remote.HttpException
import com.example.splendit.data.remote.MessageRecord
import com.example.splendit.data.remote.PaymentRecord
import com.example.splendit.data.remote.ProfileChangeRecord
import com.example.splendit.data.remote.ProfilePhotoRecord
import com.example.splendit.data.remote.ReminderRecord
import com.example.splendit.data.remote.RemoteChange
import com.example.splendit.data.remote.RemoteRecord
import com.example.splendit.data.remote.Snapshot
import com.example.splendit.data.remote.SpinRecord
import com.example.splendit.data.remote.SpinResponseRecord
import com.example.splendit.data.remote.UserRecord
import java.io.IOException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * An in-process server with switchable failures. Records are visible to everyone (the real
 * access rules are tested on the server side); [push] plays another member's change. Group and
 * profile changes are applied as `pb_hooks/changes.pb.js` does.
 */
class FakeGroupRemote(users: List<UserRecord>) : GroupRemote {
    var users: List<UserRecord> = users
        private set

    val records = linkedMapOf<String, RemoteRecord>()
    var createCalls = 0

    /** Fail every request with an IOException, as with no network. */
    var offline = false

    /** The next N creates fail; with [lostResponse] the server still keeps the record. */
    var failNextCreates = 0
    var lostResponse = false

    /** Every create is refused with this status, as an access rule would. */
    var rejectWith: Int? = null

    /** If set, only creates of records with these ids are refused with [rejectWith]. */
    var rejectOnly: Set<String>? = null

    private var live = Channel<RemoteChange>(Channel.UNLIMITED)

    override suspend fun fetchAll(): Snapshot {
        if (offline) throw IOException("offline")
        val all = records.values.toList()
        return Snapshot(
            groups = all.filterIsInstance<GroupRecord>(),
            expenses = all.filterIsInstance<ExpenseRecord>(),
            payments = all.filterIsInstance<PaymentRecord>(),
            messages = all.filterIsInstance<MessageRecord>(),
            users = users,
            groupChanges = all.filterIsInstance<GroupChangeRecord>(),
            reminders = all.filterIsInstance<ReminderRecord>(),
            profileChanges = all.filterIsInstance<ProfileChangeRecord>(),
            expenseChanges = all.filterIsInstance<ExpenseChangeRecord>(),
            profilePhotos = all.filterIsInstance<ProfilePhotoRecord>(),
            spins = all.filterIsInstance<SpinRecord>(),
            spinResponses = all.filterIsInstance<SpinResponseRecord>()
        )
    }

    override suspend fun fetchUsers(ids: Collection<String>): List<UserRecord> {
        if (offline) throw IOException("offline")
        return users.filter { it.id in ids }
    }

    override suspend fun findUser(phoneOrEmail: String): UserRecord? {
        if (offline) throw IOException("offline")
        return users.firstOrNull { it.phone == phoneOrEmail || it.email == phoneOrEmail }
    }

    override suspend fun create(record: RemoteRecord) {
        createCalls++
        if (offline) throw IOException("offline")
        val refused = rejectOnly?.contains(record.id) ?: true
        rejectWith?.takeIf { refused }?.let { throw HttpException(it) }
        // As the hook does: an expense someone paid, or that is gone, can't change.
        if (record is ExpenseChangeRecord) {
            val e = records[record.expense] as? ExpenseRecord
            val paid = records.values.any { it is PaymentRecord && it.expense == record.expense }
            if (e == null || e.deleted || paid || e.creator != record.by) throw HttpException(400)
        }
        if (failNextCreates > 0) {
            failNextCreates--
            if (lostResponse) store(record)
            throw IOException("timeout")
        }
        store(record)
    }

    /** Another member's change: stored, then pushed to the realtime stream. */
    fun push(record: RemoteRecord) = store(record)

    /**
     * The hook deciding spin [spinId] (spins.pb.js): its bill, with the spin's id, then the spin
     * updated. [winner] for a draw; null falls back to a split paid by the creator.
     */
    fun decideSpin(
        spinId: String,
        winner: String?,
        decliner: String = "",
        quietly: Boolean = false
    ) {
        val spin = records[spinId] as SpinRecord
        val bill = ExpenseRecord(
            id = spin.id,
            group = spin.group,
            creator = spin.creator,
            title = spin.title,
            amountOre = spin.amountOre,
            payer = winner ?: spin.creator,
            method = if (winner != null) "wheel" else "even",
            date = spin.date,
            participants = spin.participants,
            shares = spin.shares,
            created = spin.created + 1
        )
        val decided = spin.copy(
            status = if (winner != null) SpinRecord.STATUS_DRAWN else SpinRecord.STATUS_FALLBACK,
            winner = winner.orEmpty(),
            expense = spin.id,
            reason = if (winner != null) {
                ""
            } else if (decliner.isEmpty()) {
                "timeout"
            } else {
                "declined"
            },
            decliner = decliner
        )
        records[bill.id + "#bill"] = bill
        records[spin.id] = decided
        if (!quietly) {
            live.trySend(RemoteChange.Upsert(bill))
            live.trySend(RemoteChange.Upsert(decided))
        }
    }

    /** Stores without telling the realtime stream, as if it happened while disconnected. */
    fun storeQuietly(record: RemoteRecord) {
        records[record.id] = record
    }

    /** The photos uploaded, by record id, with the phone's file they were read from. */
    val uploadedFrom = mutableMapOf<String, String>()

    override fun photoUrl(photo: ProfilePhotoRecord): String? =
        photo.file.takeIf { it.isNotEmpty() }?.let { "https://pb.test/${photo.id}/$it" }

    private fun store(incoming: RemoteRecord) {
        // A repeated id is the same record: PocketBase rejects the duplicate.
        if (incoming.id in records) return
        // As PocketBase does, the server names the uploaded file; the phone's path isn't kept.
        val record = if (incoming is ProfilePhotoRecord && incoming.file.isEmpty()) {
            uploadedFrom[incoming.id] = incoming.localPath
            incoming.copy(file = "photo_${incoming.id}.jpg", localPath = "")
        } else {
            incoming
        }
        records[record.id] = record
        live.trySend(RemoteChange.Upsert(record))
        when (record) {
            is GroupChangeRecord -> apply(record)
            is ExpenseChangeRecord -> apply(record)
            is ProfileChangeRecord -> users = users.map {
                if (it.id == record.user) {
                    it.copy(name = record.name, phone = record.phone.ifEmpty { it.phone })
                } else {
                    it
                }
            }
            else -> Unit
        }
    }

    private fun apply(change: ExpenseChangeRecord) {
        val e = records[change.expense] as? ExpenseRecord ?: return
        val edited = if (change.kind == ExpenseChangeRecord.KIND_DELETE) {
            e.copy(deleted = true)
        } else {
            e.copy(
                title = change.title,
                amountOre = change.amountOre,
                date = change.date,
                payer = change.payer,
                participants = change.participants,
                shares = change.shares
            )
        }
        records[e.id] = edited
        live.trySend(RemoteChange.Upsert(edited))
    }

    private fun apply(change: GroupChangeRecord) {
        val g = records[change.group] as? GroupRecord ?: return
        val edited = when (change.kind) {
            GroupChangeRecord.KIND_NAME -> g.copy(name = change.text)
            GroupChangeRecord.KIND_DESCRIPTION -> g.copy(description = change.text)
            GroupChangeRecord.KIND_ADD -> g.copy(members = (g.members + change.member).distinct())
            GroupChangeRecord.KIND_REMOVE -> g.copy(members = g.members - change.member)
            else -> g
        }
        records[g.id] = edited
        live.trySend(RemoteChange.Upsert(edited))
    }

    /** Drops the realtime connection; the next [changes] call reconnects. */
    fun disconnect() {
        live.close(IOException("connection lost"))
        live = Channel(Channel.UNLIMITED)
    }

    override fun changes(): Flow<RemoteChange> = flow {
        if (offline) throw IOException("offline")
        val channel = live
        emit(RemoteChange.Connected)
        for (change in channel) emit(change)
        throw IOException("connection closed")
    }
}
