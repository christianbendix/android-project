package com.example.splendit.data

import com.example.splendit.auth.Session
import com.example.splendit.data.local.CacheDao
import com.example.splendit.data.local.CachedRecord
import com.example.splendit.data.local.CachedUser
import com.example.splendit.data.local.OutboxDao
import com.example.splendit.data.local.OutboxEntry
import com.example.splendit.data.local.OutboxStatus
import com.example.splendit.data.model.AppSettings
import com.example.splendit.data.model.Group
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.PayMethod
import com.example.splendit.data.model.Person
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.data.remote.ExpenseRecord
import com.example.splendit.data.remote.GroupRecord
import com.example.splendit.data.remote.GroupRemote
import com.example.splendit.data.remote.MessageRecord
import com.example.splendit.data.remote.PaymentRecord
import com.example.splendit.data.remote.RecordJson
import com.example.splendit.data.remote.RemoteChange
import com.example.splendit.data.remote.RemoteRecord
import com.example.splendit.data.remote.UserRecord
import com.example.splendit.data.sync.Backoff
import com.example.splendit.data.sync.ConnectivityObserver
import com.example.splendit.data.sync.FixedConnectivity
import com.example.splendit.data.sync.SyncScheduler
import com.example.splendit.domain.Ledger
import com.example.splendit.domain.formatMoney
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Group data shared through PocketBase, kept on the phone so it works offline.
 *
 * - Reads come from the database ([cache] and [outbox]), so what was loaded once stays readable
 *   with no network and after a restart.
 * - While someone is signed in it loads everything they can see into the cache, then applies
 *   realtime changes as other members make them.
 * - A write is saved in the [outbox] and shown straight away as Pending; [scheduler] sends it
 *   in the background (see `OutboxSyncer`). The user never waits for the network.
 * - Logging out drops the cache and closes the connection, so the next account starts empty.
 *   Unsent writes stay in the outbox and go out when the same user signs in again.
 *
 * [scope] should be the application scope; the work is tied to the session, not to a screen.
 */
class OfflineGroupRepository(
    private val remote: GroupRemote,
    session: Flow<Session?>,
    scope: CoroutineScope,
    private val cache: CacheDao,
    private val outbox: OutboxDao,
    private val scheduler: SyncScheduler,
    private val connectivity: ConnectivityObserver = FixedConnectivity(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val retry: RetryPolicy = RetryPolicy()
) : GroupRepository {

    /** Backoff for reconnecting the realtime stream, doubling up to [maxMillis]. */
    data class RetryPolicy(val minMillis: Long = 1_000, val maxMillis: Long = 30_000) {
        fun next(current: Long) = (current * 2).coerceAtMost(maxMillis)
    }

    private data class State(
        val userId: String = "",
        /** Confirmed by the server, from the cache. */
        val records: Map<String, RemoteRecord> = emptyMap(),
        val users: Map<String, UserRecord> = emptyMap(),
        /** Saved writes the server hasn't confirmed, from the outbox. */
        val outbox: List<OutboxEntry> = emptyList(),
        val unread: Map<String, Int> = emptyMap(),
        val lastSyncedAt: Long? = null
    )

    private val lock = Any()
    private var state = State()
    private var lastSeq = 0L

    private val _groups = MutableStateFlow<List<Group>>(emptyList())
    override val groups: StateFlow<List<Group>> = _groups.asStateFlow()

    private val _settings = MutableStateFlow(AppSettings())
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _syncState = MutableStateFlow(SyncState(online = connectivity.online.value))
    override val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    private val _events = MutableSharedFlow<GroupEvent>(extraBufferCapacity = 64)
    override val events: Flow<GroupEvent> = _events.asSharedFlow()

    override val supportsPhotos: Boolean = false

    override val me: String get() = synchronized(lock) { state.userId }

    /** Lives as long as the current session; logout cancels what runs here. */
    private var sessionScope: CoroutineScope? = null

    init {
        scope.launch {
            connectivity.online.collect { online ->
                _syncState.value = _syncState.value.copy(online = online)
            }
        }
        scope.launch {
            var previous: String? = null
            session.map { it?.userId }.distinctUntilChanged().collectLatest { userId ->
                mutate { State(userId = userId.orEmpty()) }
                if (userId == null) {
                    previous?.let { cache.clear(it) }
                    previous = null
                    return@collectLatest
                }
                previous = userId
                coroutineScope {
                    sessionScope = this
                    try {
                        launch { observeLocal(userId) }
                        lastSeq = maxOf(lastSeq, outbox.lastSeq() ?: 0)
                        outbox.expire(userId, clock() - Backoff.GIVE_UP_MILLIS)
                        // Back online: send what waited, without waiting for the backoff.
                        launch {
                            connectivity.online.drop(1).filter { it }.collect {
                                outbox.dueNow(userId, clock())
                                scheduler.syncNow()
                            }
                        }
                        // Anything left over from the last run of the app.
                        scheduler.syncNow()
                        sync(userId)
                    } finally {
                        sessionScope = null
                    }
                }
            }
        }
    }

    /** Mirrors the database into [state]; every screen reads from here. */
    private suspend fun observeLocal(owner: String) {
        combine(
            cache.records(owner),
            cache.users(owner),
            outbox.observe(owner),
            cache.lastSyncedAt(owner)
        ) { records, users, queued, syncedAt ->
            Local(
                records.mapNotNull { RecordJson.stored(it.json) }.associateBy { it.key },
                users.map { UserRecord(it.id, it.name, it.phone, it.email) },
                queued,
                syncedAt
            )
        }.collect { local ->
            mutate { s ->
                s.copy(
                    records = local.records,
                    users = s.users + local.users.associateBy { it.id },
                    outbox = local.outbox,
                    lastSyncedAt = local.syncedAt
                )
            }
        }
    }

    private class Local(
        val records: Map<String, RemoteRecord>,
        val users: List<UserRecord>,
        val outbox: List<OutboxEntry>,
        val syncedAt: Long?
    )

    // Sync

    private suspend fun sync(owner: String) {
        // Load straight away so the app works even if realtime can't connect.
        tryReload(owner)
        var backoff = retry.minMillis
        while (true) {
            try {
                remote.changes().collect { change ->
                    when (change) {
                        RemoteChange.Connected -> {
                            reload(owner)
                            backoff = retry.minMillis
                        }

                        is RemoteChange.Upsert -> receive(owner, change.record)

                        is RemoteChange.Deleted ->
                            cache.deleteRecord(owner, "${change.collection}/${change.id}")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Dropped connection or a bad record: fall back to polling until reconnected.
            }
            // Wait for the backoff, or less if the phone comes back online meanwhile.
            withTimeoutOrNull(backoff) { connectivity.online.drop(1).first { it } }
            backoff = retry.next(backoff)
            tryReload(owner)
        }
    }

    private suspend fun tryReload(owner: String) {
        try {
            reload(owner)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Offline: keep showing what the cache has.
        }
    }

    private suspend fun reload(owner: String) {
        val snapshot = remote.fetchAll()
        val before = cache.keys(owner).toSet()
        val loadedBefore = cache.lastSyncedAt(owner).first() != null
        cache.replaceAll(
            owner,
            snapshot.records.map { CachedRecord(owner, it.key, RecordJson.stored(it)) },
            snapshot.users.map { it.cached(owner) },
            clock()
        )
        mutate { s -> s.copy(users = s.users + snapshot.users.associateBy { it.id }) }
        // Changes made while we were disconnected (or closed) still deserve a notification.
        if (loadedBefore) {
            val names = snapshot.groups.associate { it.id to it.name }
            snapshot.records.filter { it.key !in before }.forEach { announce(it, names) }
        }
    }

    private suspend fun receive(owner: String, record: RemoteRecord) {
        val missing = peopleIn(record) - synchronized(lock) { state.users.keys }
        if (missing.isNotEmpty()) {
            try {
                val found = remote.fetchUsers(missing)
                cache.upsertUsers(found.map { it.cached(owner) })
                mutate { s -> s.copy(users = s.users + found.associateBy { it.id }) }
            } catch (e: IOException) {
                // Names show as "Someone" until the next reload.
            }
        }
        val isNew = record.key !in cache.keys(owner)
        cache.upsertRecord(CachedRecord(owner, record.key, RecordJson.stored(record)))
        if (isNew) {
            val name = (record as? GroupRecord)?.let { mapOf(it.id to it.name) }.orEmpty()
            announce(record, name)
        }
    }

    private fun UserRecord.cached(owner: String) = CachedUser(owner, id, name, phone, email)

    private fun peopleIn(record: RemoteRecord): Set<String> = when (record) {
        is GroupRecord -> record.members.toSet() + record.admin
        is ExpenseRecord -> record.participants.toSet() + record.payer + record.creator
        is PaymentRecord -> setOf(record.from, record.to)
        is MessageRecord -> setOf(record.from)
    }

    /**
     * Counts unread and raises a [GroupEvent] for a record someone else created. [names] has
     * group names that may not have reached [groups] yet.
     */
    private fun announce(record: RemoteRecord, names: Map<String, String>) {
        val me = me
        val author = when (record) {
            is GroupRecord -> record.admin
            is ExpenseRecord -> record.creator
            is PaymentRecord -> record.from
            is MessageRecord -> record.from
        }
        if (author == me) return
        val groupId = groupOf(record)
        mutate { s -> s.copy(unread = s.unread + (groupId to (s.unread[groupId] ?: 0) + 1)) }
        val groupName = names[groupId] ?: group(groupId)?.name ?: return
        val event = when (record) {
            is GroupRecord -> GroupEvent.AddedToGroup(groupId, groupName, person(author).shortName)

            is ExpenseRecord -> if (me in record.participants && record.payer != me) {
                val share = record.shares?.get(me)?.let { it / 100.0 }
                    ?: (record.amountOre / 100.0 / record.participants.size)
                GroupEvent.NewExpense(
                    groupId,
                    groupName,
                    person(author).shortName,
                    record.title,
                    format(share)
                )
            } else {
                null
            }

            is PaymentRecord -> if (record.to == me) {
                GroupEvent.PaymentReceived(
                    groupId,
                    groupName,
                    person(author).shortName,
                    format(record.amountOre / 100.0)
                )
            } else {
                null
            }

            is MessageRecord -> null
        }
        event?.let(_events::tryEmit)
    }

    private fun groupOf(record: RemoteRecord): String = when (record) {
        is GroupRecord -> record.id
        is ExpenseRecord -> record.group
        is PaymentRecord -> record.group
        is MessageRecord -> record.group
    }

    // Writes

    /**
     * Saves [record] in the outbox and asks for it to be sent; the worker sends it. It shows as
     * Pending once it is in the database (a few milliseconds), so Pending always means it would
     * survive the app being killed. Nothing here waits for the network.
     */
    private fun write(record: RemoteRecord, label: String) {
        val scope = sessionScope ?: return
        val now = clock()
        val entry = OutboxEntry(
            id = record.id,
            owner = me,
            seq = nextSeq(now),
            json = RecordJson.stored(record),
            label = label,
            firstAttemptAt = now,
            nextAttemptAt = now
        )
        scope.launch {
            outbox.insert(entry)
            scheduler.syncNow()
        }
    }

    /** Send order, kept across restarts: later than anything already in the outbox. */
    private fun nextSeq(now: Long): Long = synchronized(lock) {
        lastSeq = maxOf(lastSeq + 1, now * 1_000)
        lastSeq
    }

    override fun retry(itemId: String) {
        val scope = sessionScope ?: return
        val owner = me
        scope.launch {
            if (outbox.retry(owner, itemId, clock()) > 0) scheduler.syncNow()
        }
    }

    override fun createGroup(
        name: String,
        description: String,
        photoUri: String?,
        memberIds: List<String>,
        jackpotGoal: Double?
    ): String {
        // Photos and the jackpot aren't on the server yet, so they are not shared.
        val me = me
        val record = GroupRecord(
            id = RecordJson.newId(),
            name = name.trim(),
            description = description.trim(),
            admin = me,
            members = listOf(me) + memberIds.filter { it != me }.distinct(),
            created = clock()
        )
        write(record, record.name)
        return record.id
    }

    override fun sendText(groupId: String, text: String) {
        val record = MessageRecord(RecordJson.newId(), groupId, me, text.trim(), clock())
        write(record, "“${record.text.take(40)}”")
    }

    override fun sendImage(groupId: String, uri: String) = Unit

    override fun postExpense(
        groupId: String,
        title: String,
        total: Double,
        payer: String,
        method: PayMethod,
        participants: List<String>,
        shares: Map<String, Double>?
    ) {
        val amountOre = (total * 100).roundToLong()
        val now = clock()
        val record = ExpenseRecord(
            id = RecordJson.newId(),
            group = groupId,
            creator = me,
            title = title.trim(),
            amountOre = amountOre,
            payer = payer,
            method = method.name.lowercase(),
            date = now,
            participants = participants,
            shares = shares?.let { toOre(it, participants, amountOre, payer) },
            created = now
        )
        write(record, "${record.title} · ${format(total)}")
    }

    override fun pay(groupId: String, expenseId: String, personId: String) {
        // Members can only record their own payments; the server enforces the same rule.
        if (personId != me) return
        val g = group(groupId) ?: return
        val expense = g.messages.filterIsInstance<Message.Expense>()
            .firstOrNull { it.id == expenseId } ?: return
        if (personId in expense.paid || personId !in expense.participants) return
        val amount = Ledger.share(expense, personId)
        val record = PaymentRecord(
            id = RecordJson.newId(),
            group = groupId,
            expense = expenseId,
            from = personId,
            to = expense.payer,
            amountOre = (amount * 100).roundToLong(),
            created = clock()
        )
        write(record, "Payment for ${expense.title} · ${format(amount)}")
    }

    // The jackpot isn't stored on the server yet.
    override fun topUpJackpot(groupId: String, amount: Double) = Unit
    override fun fillJackpot(groupId: String) = Unit
    override fun payOutJackpot(groupId: String, winner: String, prize: Double) = Unit

    // Reads

    override fun person(id: String): Person {
        val user = synchronized(lock) { state.users[id] }
        val name = user?.name?.trim().orEmpty().ifEmpty { user?.phone ?: "Someone" }
        return Person(
            id = id,
            fullName = name,
            shortName = name.substringBefore(' '),
            initials = Ledger.initials(name),
            phone = user?.phone.orEmpty()
        )
    }

    override fun group(id: String): Group? = _groups.value.firstOrNull { it.id == id }

    override fun format(amount: Double): String = formatMoney(amount, _settings.value.currency)

    override fun knownPeople(): List<Person> {
        val me = me
        val ids = _groups.value.flatMap { it.members }.toSet() - me
        return ids.map(::person).sortedBy { it.fullName }
    }

    override suspend fun findUser(phoneOrEmail: String): UserLookup = try {
        val user = remote.findUser(phoneOrEmail.trim())
        if (user == null) {
            UserLookup.NotFound
        } else {
            mutate { s -> s.copy(users = s.users + (user.id to user)) }
            UserLookup.Found(person(user.id))
        }
    } catch (e: IOException) {
        UserLookup.Failed
    }

    override fun markRead(groupId: String) = mutate { s -> s.copy(unread = s.unread - groupId) }

    // State

    private fun mutate(transform: (State) -> State) = synchronized(lock) {
        state = transform(state)
        _groups.value = assemble(state)
        _syncState.value = _syncState.value.copy(lastSyncedAt = state.lastSyncedAt)
    }

    /** Turns the flat records (confirmed and queued) into the [Group]s the screens show. */
    private fun assemble(s: State): List<Group> {
        val me = s.userId
        val queued = s.outbox
            .mapNotNull { entry -> RecordJson.stored(entry.json)?.let { it to entry.status } }
            // Once the server has it (e.g. the realtime echo), the cache's copy wins.
            .filter { (record, _) -> record.key !in s.records }
        val status = queued.associate { (record, outboxStatus) ->
            record.key to when (outboxStatus) {
                OutboxStatus.PENDING -> SyncStatus.PENDING
                OutboxStatus.FAILED -> SyncStatus.FAILED
            }
        }
        fun statusOf(r: RemoteRecord) = status[r.key] ?: SyncStatus.SYNCED

        val all = s.records.values + queued.map { it.first }
        val items = all.filter { it !is GroupRecord }.groupBy(::groupOf)
        val paymentsByExpense = all.filterIsInstance<PaymentRecord>().groupBy { it.expense }

        fun name(id: String) = s.users[id]?.name?.trim().orEmpty().ifEmpty { "Someone" }
        fun who(id: String) = if (id == me) "You" else name(id).substringBefore(' ')
        fun whom(id: String) = if (id == me) "you" else name(id).substringBefore(' ')

        return all.filterIsInstance<GroupRecord>().map { g ->
            val timeline = items[g.id].orEmpty().sortedBy { it.created }
            val messages = buildList {
                add(Message.System("${g.id}-created", "${who(g.admin)} created the group"))
                if (g.description.isNotBlank()) {
                    add(Message.System("${g.id}-about", g.description))
                }
                timeline.forEach { r ->
                    when (r) {
                        is ExpenseRecord -> add(
                            r.toMessage(paymentsByExpense[r.id].orEmpty(), statusOf(r))
                        )

                        is PaymentRecord -> add(
                            Message.System(
                                r.id,
                                "${who(r.from)} paid ${whom(r.to)} ${format(r.amountOre / 100.0)}",
                                statusOf(r)
                            )
                        )

                        is MessageRecord -> add(Message.Text(r.id, r.from, r.text, statusOf(r)))
                        is GroupRecord -> Unit
                    }
                }
            }
            val updated = maxOf(g.created, timeline.lastOrNull()?.created ?: 0)
            Group(
                id = g.id,
                name = g.name,
                initials = Ledger.initials(g.name),
                description = g.description,
                members = g.members,
                createdBy = g.admin,
                updated = updated,
                whenLabel = whenLabel(updated),
                unread = s.unread[g.id] ?: 0,
                messages = messages,
                sync = statusOf(g)
            )
        }.sortedByDescending { it.updated }
    }

    private fun ExpenseRecord.toMessage(
        payments: List<PaymentRecord>,
        sync: SyncStatus
    ): Message.Expense {
        val fractions = shares?.let { s ->
            participants.associateWith { (s[it] ?: 0L).toDouble() / amountOre.coerceAtLeast(1) }
        }
        // Someone whose share is zero (covered by another member) has nothing to pay.
        val covered = participants.filter {
            it != payer &&
                fractions != null &&
                (fractions[it] ?: 0.0) < 1e-9
        }
        return Message.Expense(
            id = id,
            from = creator,
            title = title,
            total = amountOre / 100.0,
            payer = payer,
            method = PayMethod.entries.firstOrNull { it.name.equals(method, true) }
                ?: PayMethod.EVEN,
            participants = participants,
            shares = fractions,
            paid = payments.map { it.from }.toSet() + covered,
            timestamp = created,
            sync = sync
        )
    }

    private fun whenLabel(millis: Long): String {
        if (millis <= 0) return ""
        val then = Calendar.getInstance().apply { timeInMillis = millis }
        val today = Calendar.getInstance().apply { timeInMillis = clock() }
        fun Calendar.day() = get(Calendar.YEAR) * 1000 + get(Calendar.DAY_OF_YEAR)
        val pattern = when (today.day() - then.day()) {
            0 -> "HH:mm"
            1 -> return "Yesterday"
            else -> "d MMM"
        }
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(millis))
    }

    private companion object {
        /** Øre per participant, summing exactly to [total]; rounding goes to the payer. */
        fun toOre(
            fractions: Map<String, Double>,
            participants: List<String>,
            total: Long,
            payer: String
        ): Map<String, Long> {
            val ore = participants.associateWith { ((fractions[it] ?: 0.0) * total).roundToLong() }
                .toMutableMap()
            val diff = total - ore.values.sum()
            val absorb = if (payer in ore) payer else participants.first()
            ore[absorb] = (ore[absorb] ?: 0L) + diff
            return ore
        }
    }
}
