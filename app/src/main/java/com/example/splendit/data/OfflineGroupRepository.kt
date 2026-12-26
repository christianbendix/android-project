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
import com.example.splendit.data.model.Jackpot
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.PayMethod
import com.example.splendit.data.model.Person
import com.example.splendit.data.model.Profile
import com.example.splendit.data.model.SpinStatus
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.data.model.jackpotSpin
import com.example.splendit.data.remote.EXPENSES
import com.example.splendit.data.remote.ExpenseChangeRecord
import com.example.splendit.data.remote.ExpenseRecord
import com.example.splendit.data.remote.GROUPS
import com.example.splendit.data.remote.GroupChangeRecord
import com.example.splendit.data.remote.GroupRecord
import com.example.splendit.data.remote.GroupRemote
import com.example.splendit.data.remote.JackpotReadyRecord
import com.example.splendit.data.remote.MessageRecord
import com.example.splendit.data.remote.PaymentRecord
import com.example.splendit.data.remote.ProfileChangeRecord
import com.example.splendit.data.remote.ProfilePhotoRecord
import com.example.splendit.data.remote.RecordJson
import com.example.splendit.data.remote.ReminderRecord
import com.example.splendit.data.remote.RemoteChange
import com.example.splendit.data.remote.RemoteRecord
import com.example.splendit.data.remote.SPINS
import com.example.splendit.data.remote.SpinRecord
import com.example.splendit.data.remote.SpinResponseRecord
import com.example.splendit.data.remote.UserRecord
import com.example.splendit.data.sync.Backoff
import com.example.splendit.data.sync.ConnectivityObserver
import com.example.splendit.data.sync.FixedConnectivity
import com.example.splendit.data.sync.SyncScheduler
import com.example.splendit.domain.ChatText
import com.example.splendit.domain.ExpenseDate
import com.example.splendit.domain.JackpotRules
import com.example.splendit.domain.Ledger
import com.example.splendit.domain.ReminderLimit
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
    private val retry: RetryPolicy = RetryPolicy(),
    /** Copies a picked photo into the app's storage; tests use the source path as is. */
    private val photoStore: PhotoStore = PhotoStore { source, _ -> source }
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

    private val _profile = MutableStateFlow(Profile())
    override val profile: StateFlow<Profile> = _profile.asStateFlow()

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
        // My writes still queued before the fetch: one sent while it runs isn't in the snapshot.
        val queued = outbox.observe(owner).first()
        val snapshot = remote.fetchAll()
        val before = cache.keys(owner).toSet()
        // From the database, not [state]: that may not have caught up with the last reload.
        val spinsBefore = cachedSpins(owner)
        val loadedBefore = cache.lastSyncedAt(owner).first() != null
        // A group deleted while we were away isn't in the snapshot; its name is still news. From
        // the database: at start-up [state] may not have it yet.
        val namesBefore = cache.records(owner).first()
            .filter { it.key.startsWith("$GROUPS/") }
            .mapNotNull { RecordJson.stored(it.json) as? GroupRecord }
            .associate { it.id to it.name }
        cache.replaceAll(
            owner,
            snapshot.records.map { CachedRecord(owner, it.key, RecordJson.stored(it)) },
            snapshot.users.map { it.cached(owner) },
            clock()
        )
        // A write confirmed meanwhile was dropped from the cache by replaceAll, and left the
        // outbox: put it back, or it vanishes until the next reload (if its echo is missed).
        val stillQueued = outbox.observe(owner).first().map { it.id }.toSet()
        val loaded = snapshot.records.map { it.key }.toSet()
        queued.filter { it.id !in stillQueued }
            .mapNotNull { entry -> RecordJson.stored(entry.json)?.let { it.key to entry.json } }
            .filter { (key, _) -> key !in loaded }
            .forEach { (key, json) -> cache.upsertRecord(CachedRecord(owner, key, json)) }
        mutate { s -> s.copy(users = s.users + snapshot.users.associateBy { it.id }) }
        // Changes made while we were disconnected (or closed) still deserve a notification.
        if (loadedBefore) {
            val names = namesBefore + snapshot.groups.associate { it.id to it.name }
            val spins = snapshot.spins.map { it.id }.toSet()
            snapshot.records.filter { it.key !in before }.forEach { announce(it, names, spins) }
            snapshot.spins.forEach { announceSpinOutcome(spinsBefore[it.id], it, names) }
        }
    }

    private suspend fun cachedSpins(owner: String): Map<String, SpinRecord> =
        cache.records(owner).first()
            .filter { it.key.startsWith("$SPINS/") }
            .mapNotNull { RecordJson.stored(it.json) as? SpinRecord }
            .associateBy { it.id }

    private suspend fun receive(owner: String, record: RemoteRecord) {
        // A group that no longer lists me: I was removed, so it is not mine to keep.
        if (record is GroupRecord && owner !in record.members) {
            cache.deleteRecord(owner, record.key)
            return
        }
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
        val before = if (record is SpinRecord) cachedSpins(owner)[record.id] else null
        cache.upsertRecord(CachedRecord(owner, record.key, RecordJson.stored(record)))
        if (isNew) {
            val name = (record as? GroupRecord)?.let { mapOf(it.id to it.name) }.orEmpty()
            announce(record, name)
        }
        if (record is SpinRecord) announceSpinOutcome(before, record, emptyMap())
        // Removed from a group: the server no longer sends it, so drop it now, not at the
        // next reload.
        if (record is GroupChangeRecord &&
            (
                record.kind == GroupChangeRecord.KIND_REMOVE &&
                    record.member == owner ||
                    record.kind == GroupChangeRecord.KIND_DELETE
                )
        ) {
            cache.deleteRecord(owner, "$GROUPS/${record.group}")
        }
    }

    private fun UserRecord.cached(owner: String) = CachedUser(owner, id, name, phone, email)

    private fun peopleIn(record: RemoteRecord): Set<String> = when (record) {
        is GroupRecord -> record.members.toSet() + record.admin
        is ExpenseRecord -> record.participants.toSet() + record.payer + record.creator
        is ExpenseChangeRecord -> record.participants.toSet() + record.by +
            record.payer.ifEmpty { record.by }
        is PaymentRecord -> setOf(record.from, record.to)
        is MessageRecord -> setOf(record.from)
        is GroupChangeRecord -> setOf(record.by) + record.member.ifEmpty { record.by }
        is ReminderRecord -> setOf(record.from, record.to)
        is ProfileChangeRecord -> emptySet()
        is ProfilePhotoRecord -> emptySet()
        is SpinRecord -> record.participants.toSet() + record.creator
        is SpinResponseRecord -> setOf(record.user)
        is JackpotReadyRecord -> setOf(record.user)
    }

    /**
     * Counts unread and raises a [GroupEvent] for a record someone else created. [names] has
     * group names that may not have reached [groups] yet.
     */
    private fun announce(
        record: RemoteRecord,
        names: Map<String, String>,
        spins: Set<String> = emptySet()
    ) {
        val me = me
        if (record is ExpenseRecord && record.method == ExpenseRecord.METHOD_JACKPOT) {
            announceJackpot(record, names)
            return
        }
        val author = when (record) {
            is GroupRecord -> record.admin
            is ExpenseRecord -> record.creator
            is ExpenseChangeRecord -> record.by
            is PaymentRecord -> record.from
            is MessageRecord -> record.from
            is GroupChangeRecord -> record.by
            is ReminderRecord -> record.from
            is ProfileChangeRecord -> record.user
            is ProfilePhotoRecord -> record.user
            is SpinRecord -> record.creator
            is SpinResponseRecord -> record.user
            is JackpotReadyRecord -> record.user
        }
        if (author == me) return
        val groupId = groupOf(record) ?: return
        mutate { s -> s.copy(unread = s.unread + (groupId to (s.unread[groupId] ?: 0) + 1)) }
        val groupName = names[groupId] ?: group(groupId)?.name ?: return
        val event = when (record) {
            is GroupRecord -> GroupEvent.AddedToGroup(groupId, groupName, person(author).shortName)

            // A spin's bill: the spin's outcome is the news (announceSpinOutcome).
            is ExpenseRecord -> if (record.id in spins ||
                synchronized(lock) { "$SPINS/${record.id}" in state.records }
            ) {
                null
            } else if (me in record.participants && record.payer != me) {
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

            is ExpenseChangeRecord -> {
                // Before and after the change: someone taken off an expense hears of it too.
                val before = synchronized(lock) { state.records["$EXPENSES/${record.expense}"] }
                    as? ExpenseRecord
                val involved = record.participants + before?.participants.orEmpty()
                if (me in involved) {
                    GroupEvent.ExpenseChanged(
                        groupId,
                        groupName,
                        person(author).shortName,
                        record.title.ifBlank { before?.title ?: "an expense" },
                        deleted = record.kind == ExpenseChangeRecord.KIND_DELETE
                    )
                } else {
                    null
                }
            }

            // Not news (FR-05): the payment shows in the group and on Activity.
            is PaymentRecord -> null

            // Counted as unread; not a notification (FR-05 lists what is).
            is MessageRecord -> null

            is GroupChangeRecord -> when {
                // Being added is announced by the group itself arriving.
                record.kind == GroupChangeRecord.KIND_ADD && record.member == me -> null

                record.kind == GroupChangeRecord.KIND_REMOVE && record.member == me ->
                    GroupEvent.RemovedFromGroup(groupId, groupName, person(author).shortName)

                record.kind == GroupChangeRecord.KIND_DELETE ->
                    GroupEvent.GroupDeleted(groupId, groupName, person(author).shortName)

                // FR-05-A: any other change to the group, in the words of its note.
                else -> GroupEvent.GroupChanged(groupId, groupName, changeText(record, me))
            }

            is ReminderRecord -> if (record.to == me) {
                GroupEvent.Reminder(
                    groupId,
                    groupName,
                    person(author).shortName,
                    format(record.amountOre / 100.0)
                )
            } else {
                null
            }

            is SpinRecord -> if (me in record.participants &&
                record.status == SpinRecord.STATUS_PENDING
            ) {
                GroupEvent.SpinRequested(
                    groupId,
                    groupName,
                    person(author).shortName,
                    record.title,
                    format(record.amountOre / 100.0)
                )
            } else {
                null
            }

            // An answer is not news; what it leads to is.
            is SpinResponseRecord -> null

            // Nor is someone getting ready; the draw is.
            is JackpotReadyRecord -> null

            is ProfileChangeRecord, is ProfilePhotoRecord -> null
        }
        event?.let(_events::tryEmit)
    }

    /**
     * FR-07: tells everyone on [spin] how it ended, once, when the server decides it ([before] is
     * what we had). The one who declined already knows.
     */
    private fun announceSpinOutcome(
        before: SpinRecord?,
        spin: SpinRecord,
        names: Map<String, String>
    ) {
        val me = me
        if (before?.status == spin.status || spin.status == SpinRecord.STATUS_PENDING) return
        if (me !in spin.participants) return
        val groupName = names[spin.group] ?: group(spin.group)?.name ?: return
        fun who(id: String) = if (id == me) "You" else person(id).shortName
        val amount = format(spin.amountOre / 100.0)
        val event = when (spin.status) {
            SpinRecord.STATUS_DRAWN -> GroupEvent.WheelResult(
                spin.group,
                groupName,
                who(spin.winner),
                spin.title,
                amount
            )
            else -> if (spin.decliner == me) {
                null
            } else {
                GroupEvent.SpinFellBack(
                    spin.group,
                    groupName,
                    spin.title,
                    decliner = spin.decliner.takeIf { it.isNotEmpty() }?.let(::who),
                    payer = who(spin.creator)
                )
            }
        }
        event?.let(_events::tryEmit)
    }

    /**
     * FR-07-E: the server drew the jackpot ([bill] is the win). News for everyone on it, the
     * winner too, though the server made the bill in the winner's name.
     */
    private fun announceJackpot(bill: ExpenseRecord, names: Map<String, String>) {
        val me = me
        mutate { s -> s.copy(unread = s.unread + (bill.group to (s.unread[bill.group] ?: 0) + 1)) }
        if (me !in bill.participants) return
        val groupName = names[bill.group] ?: group(bill.group)?.name ?: return
        val winner = if (bill.payer == me) "You" else person(bill.payer).shortName
        _events.tryEmit(
            GroupEvent.JackpotWon(bill.group, groupName, winner, format(bill.amountOre / 100.0))
        )
    }

    /** The group a record belongs to; null for a profile change, which belongs to none. */
    private fun groupOf(record: RemoteRecord): String? = when (record) {
        is GroupRecord -> record.id
        is ExpenseRecord -> record.group
        is ExpenseChangeRecord -> record.group
        is PaymentRecord -> record.group
        is MessageRecord -> record.group
        is GroupChangeRecord -> record.group
        is ReminderRecord -> record.group
        is SpinRecord -> record.group
        is SpinResponseRecord -> record.group
        is JackpotReadyRecord -> record.group
        is ProfileChangeRecord, is ProfilePhotoRecord -> null
    }

    /** "You renamed the group to “Lisbon”", "Sofie added Mads", … */
    private fun changeText(c: GroupChangeRecord, me: String): String {
        fun name(id: String) = person(id).fullName.takeIf { it != "Someone" }
        val by = if (c.by == me) "You" else person(c.by).shortName
        // The member's name is in the change, for when they are no longer in a shared group.
        val member = when (c.member) {
            me -> "you"
            else -> name(c.member)?.substringBefore(' ') ?: c.text.ifBlank { "someone" }
        }
        return when (c.kind) {
            GroupChangeRecord.KIND_NAME -> "$by renamed the group to “${c.text}”"
            GroupChangeRecord.KIND_DESCRIPTION -> if (c.text.isBlank()) {
                "$by removed the group description"
            } else {
                "$by changed the description: ${c.text}"
            }
            GroupChangeRecord.KIND_ADD -> "$by added $member"
            GroupChangeRecord.KIND_REMOVE -> "$by removed $member"
            GroupChangeRecord.KIND_JACKPOT -> if (c.amountOre == 0L) {
                "$by turned off the jackpot"
            } else {
                "$by set the jackpot to ${format(c.amountOre / 100.0)}"
            }
            GroupChangeRecord.KIND_DELETE -> "$by deleted the group"
            else -> "$by changed the group"
        }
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
        jackpotMax: Double
    ): String {
        // Group photos aren't on the server yet, so they are not shared.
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
        // FR-07: the jackpot as the group's first edit, queued behind the group itself.
        val maxOre = (jackpotMax * 100).roundToLong()
        if (maxOre > 0 && JackpotRules.problem(maxOre, 0) == null) {
            val change = GroupChangeRecord(
                id = RecordJson.newId(),
                group = record.id,
                by = me,
                kind = GroupChangeRecord.KIND_JACKPOT,
                created = clock(),
                amountOre = maxOre
            )
            write(change, "${record.name} · ${changeText(change, me)}")
        }
        return record.id
    }

    override fun updateGroup(
        groupId: String,
        name: String,
        description: String,
        members: List<String>
    ) {
        val me = me
        val g = group(groupId) ?: return
        // Only the admin can edit; the server enforces the same rule.
        if (g.createdBy != me) return
        val now = clock()
        // Kind, text, member. An added or removed member's name goes in the text.
        val changes = buildList {
            val newName = name.trim()
            if (newName.isNotEmpty() && newName != g.name) {
                add(Triple(GroupChangeRecord.KIND_NAME, newName, ""))
            }
            val newDescription = description.trim()
            if (newDescription != g.description) {
                add(Triple(GroupChangeRecord.KIND_DESCRIPTION, newDescription, ""))
            }
            members.distinct().filter { it !in g.members }.forEach {
                add(Triple(GroupChangeRecord.KIND_ADD, person(it).fullName, it))
            }
            // FR-02-C: only someone at exactly 0 øre; the server checks the same.
            g.members.filter { it !in members && it != me && Ledger.canRemove(g, it) }.forEach {
                add(Triple(GroupChangeRecord.KIND_REMOVE, person(it).fullName, it))
            }
        }
        changes.forEachIndexed { i, (kind, text, member) ->
            val record = GroupChangeRecord(
                id = RecordJson.newId(),
                group = groupId,
                by = me,
                kind = kind,
                text = text,
                member = member,
                // Distinct times keep the edits in order in the group's history.
                created = now + i
            )
            write(record, "${g.name} · ${changeText(record, me)}")
        }
    }

    override fun remind(groupId: String, personId: String) {
        val me = me
        val g = group(groupId) ?: return
        if (personId == me) return
        val owed = Ledger.debts(g).filter { it.from == personId && it.to == me }.sumOf { it.amount }
        val amountOre = (owed * 100).roundToLong()
        if (amountOre <= 0) return
        // FR-05-B: also counts a reminder still waiting in the outbox.
        if (!ReminderLimit.allows(g.reminded[personId], clock())) return
        val record = ReminderRecord(RecordJson.newId(), groupId, me, personId, amountOre, clock())
        write(record, "Reminder to ${person(personId).shortName} · ${format(owed)}")
    }

    override fun setProfilePhoto(source: String) {
        val scope = sessionScope ?: return
        val user = me
        scope.launch {
            val id = RecordJson.newId()
            // Copied first, so the upload doesn't depend on the picker's permission lasting.
            val path = photoStore.save(source, id) ?: return@launch
            write(
                ProfilePhotoRecord(id, user, localPath = path, created = clock()),
                "Profile photo"
            )
        }
    }

    override fun updateProfile(name: String, phone: String) {
        val record = ProfileChangeRecord(
            id = RecordJson.newId(),
            user = me,
            name = name.trim(),
            phone = phone.trim(),
            created = clock()
        )
        if (record.name.isEmpty()) return
        write(record, "Your profile")
    }

    override fun postExpense(
        groupId: String,
        title: String,
        total: Double,
        payer: String,
        method: PayMethod,
        participants: List<String>,
        shares: Map<String, Double>?,
        date: Long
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
            date = date,
            participants = participants,
            shares = shares?.let { toOre(it, participants, amountOre, payer) },
            created = now
        )
        write(record, "${record.title} · ${format(total)}")
    }

    override fun sendText(groupId: String, text: String) {
        val clean = ChatText.clean(text) ?: return
        val record = MessageRecord(RecordJson.newId(), groupId, me, clean, clock())
        write(record, "Message: ${clean.take(40)}")
    }

    override fun requestSpin(
        groupId: String,
        title: String,
        total: Double,
        participants: List<String>,
        shares: Map<String, Double>?,
        date: Long
    ) {
        val amountOre = (total * 100).roundToLong()
        if (me !in participants || participants.distinct().size < 2 || amountOre <= 0) return
        val record = SpinRecord(
            id = RecordJson.newId(),
            group = groupId,
            creator = me,
            title = title.trim(),
            amountOre = amountOre,
            date = date,
            participants = participants.distinct(),
            shares = shares?.let { toOre(it, participants, amountOre, me) },
            created = clock()
        )
        write(record, "Spin: ${record.title} · ${format(total)}")
    }

    override fun answerSpin(groupId: String, spinId: String, accept: Boolean) {
        val spin = group(groupId)?.messages?.filterIsInstance<Message.Spin>()
            ?.firstOrNull { it.id == spinId && it.status == SpinStatus.PENDING }
            ?: return
        // Once each, and the creator agreed by asking.
        if (me !in spin.participants || me in spin.answers) return
        val record = SpinResponseRecord(
            id = RecordJson.newId(),
            group = groupId,
            spin = spinId,
            user = me,
            accept = accept,
            created = clock()
        )
        write(record, "${if (accept) "Yes" else "No"} to spinning for “${spin.title}”")
    }

    override fun setJackpot(groupId: String, max: Double) {
        val me = me
        val g = group(groupId) ?: return
        // Only the admin, and not below what the pot holds; the server checks the same.
        if (g.createdBy != me) return
        val maxOre = (max * 100).roundToLong()
        val j = g.jackpot
        if (maxOre == ((j?.max ?: 0.0) * 100).roundToLong()) return
        if (JackpotRules.problem(maxOre, ((j?.pot ?: 0.0) * 100).roundToLong()) != null) return
        val record = GroupChangeRecord(
            id = RecordJson.newId(),
            group = groupId,
            by = me,
            kind = GroupChangeRecord.KIND_JACKPOT,
            created = clock(),
            amountOre = maxOre
        )
        write(record, "${g.name} · ${changeText(record, me)}")
    }

    override fun deleteGroup(groupId: String) {
        val me = me
        val g = group(groupId) ?: return
        // Only the admin, once everyone is settled up; the server checks the same.
        if (g.createdBy != me || g.deleting != null || Ledger.deleteProblem(g) != null) return
        val record = GroupChangeRecord(
            id = RecordJson.newId(),
            group = groupId,
            by = me,
            kind = GroupChangeRecord.KIND_DELETE,
            created = clock()
        )
        write(record, "${g.name} · ${changeText(record, me)}")
    }

    override fun readyForJackpot(groupId: String) {
        val me = me
        val g = group(groupId) ?: return
        val j = g.jackpot?.takeIf { it.full } ?: return
        if (me !in g.members || me in j.ready) return
        val record = JackpotReadyRecord(RecordJson.newId(), groupId, me, j.round, clock())
        write(record, "Ready for the ${g.name} jackpot")
    }

    /** My expense in [groupId] that I may still change, as the screen shows it now. */
    private fun editable(groupId: String, expenseId: String): Message.Expense? =
        group(groupId)?.messages?.filterIsInstance<Message.Expense>()
            ?.firstOrNull { it.id == expenseId }
            ?.takeIf { it.editableBy(me) }

    override fun editExpense(
        groupId: String,
        expenseId: String,
        title: String,
        total: Double,
        payer: String,
        participants: List<String>,
        shares: Map<String, Double>?,
        date: Long
    ) {
        val before = editable(groupId, expenseId) ?: return
        if (total <= 0 || title.isBlank()) return
        val amountOre = (total * 100).roundToLong()
        val record = ExpenseChangeRecord(
            id = RecordJson.newId(),
            group = groupId,
            expense = expenseId,
            by = me,
            kind = ExpenseChangeRecord.KIND_EDIT,
            title = title.trim(),
            amountOre = amountOre,
            date = date,
            payer = payer,
            participants = participants,
            shares = shares?.let { toOre(it, participants, amountOre, payer) },
            created = clock()
        )
        write(record, "Change to ${before.title} · ${format(total)}")
    }

    override fun deleteExpense(groupId: String, expenseId: String) {
        val before = editable(groupId, expenseId) ?: return
        val record = ExpenseChangeRecord(
            id = RecordJson.newId(),
            group = groupId,
            expense = expenseId,
            by = me,
            kind = ExpenseChangeRecord.KIND_DELETE,
            created = clock()
        )
        write(record, "Delete ${before.title}")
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

    // Reads

    override fun person(id: String): Person {
        val user = synchronized(lock) { profiled(state)[id] }
        val name = user?.name?.trim().orEmpty().ifEmpty { user?.phone ?: "Someone" }
        return Person(
            id = id,
            fullName = name,
            shortName = name.substringBefore(' '),
            initials = Ledger.initials(name),
            phone = user?.phone.orEmpty(),
            photoUri = photos[id]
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
        photos = photoUris(state)
        _groups.value = assemble(state)
        _profile.value = profileOf(state)
        _syncState.value = _syncState.value.copy(lastSyncedAt = state.lastSyncedAt)
    }

    /** My writes the server hasn't confirmed yet, oldest first, with their status. */
    private fun queuedRecords(s: State): List<Pair<RemoteRecord, SyncStatus>> = s.outbox
        .mapNotNull { entry -> RecordJson.stored(entry.json)?.let { it to entry.status } }
        // Once the server has it (e.g. the realtime echo), the cache's copy wins.
        .filter { (record, _) -> record.key !in s.records }
        .map { (record, outboxStatus) ->
            record to when (outboxStatus) {
                OutboxStatus.PENDING -> SyncStatus.PENDING
                OutboxStatus.FAILED -> SyncStatus.FAILED
            }
        }

    /** Each user's photo, to show: their latest, or my newest one still uploading. */
    @Volatile
    private var photos: Map<String, String> = emptyMap()

    private fun photoUris(s: State): Map<String, String> {
        val confirmed = s.records.values.filterIsInstance<ProfilePhotoRecord>()
            .groupBy { it.user }
            .mapValues { (_, list) -> list.maxBy { it.created } }
            .mapNotNull { (user, photo) -> remote.photoUrl(photo)?.let { user to it } }
            .toMap()
        // Mine shows from the phone while pending; a refused one isn't shown, as for any edit.
        val pending = latestPhoto(s)?.takeIf { it.second == SyncStatus.PENDING }?.first
        val mine = pending?.localPath?.let { "file://$it" }
        return if (mine != null) confirmed + (s.userId to mine) else confirmed
    }

    /** My newest photo not yet on the server, with its status. */
    private fun latestPhoto(s: State): Pair<ProfilePhotoRecord, SyncStatus>? = queuedRecords(s)
        .lastOrNull { (r, _) -> r is ProfilePhotoRecord && r.user == s.userId }
        ?.let { (r, status) -> r as ProfilePhotoRecord to status }

    /** My latest profile change, confirmed or queued, with its status. */
    private fun latestProfileChange(s: State): Pair<ProfileChangeRecord, SyncStatus>? {
        val confirmed = s.records.values.filterIsInstance<ProfileChangeRecord>()
            .filter { it.user == s.userId }
            .maxByOrNull { it.created }
            ?.let { it to SyncStatus.SYNCED }
        val queued = queuedRecords(s)
            .lastOrNull { (r, _) -> r is ProfileChangeRecord && r.user == s.userId }
            ?.let { (r, status) -> r as ProfileChangeRecord to status }
        // A queued change is always newer than what the server has.
        return queued ?: confirmed
    }

    /** [State.users] with my own record showing my latest name and phone. */
    private fun profiled(s: State): Map<String, UserRecord> {
        val (change, _) = latestProfileChange(s) ?: return s.users
        val mine = s.users[s.userId] ?: UserRecord(s.userId, "", "")
        val edited = mine.copy(name = change.name, phone = change.phone.ifEmpty { mine.phone })
        return s.users + (s.userId to edited)
    }

    private fun profileOf(s: State): Profile {
        val user = profiled(s)[s.userId]
        val change = latestProfileChange(s)
        val photo = latestPhoto(s)
        return Profile(
            name = user?.name.orEmpty(),
            phone = user?.phone.orEmpty(),
            sync = change?.second ?: SyncStatus.SYNCED,
            changeId = change?.takeIf { it.second != SyncStatus.SYNCED }?.first?.id,
            photoUri = photos[s.userId],
            photoSync = photo?.second ?: SyncStatus.SYNCED,
            photoChangeId = photo?.first?.id
        )
    }

    /** Turns the flat records (confirmed and queued) into the [Group]s the screens show. */
    private fun assemble(s: State): List<Group> {
        val me = s.userId
        val queued = queuedRecords(s)
        val status = queued.associate { (record, sync) -> record.key to sync }
        fun statusOf(r: RemoteRecord) = status[r.key] ?: SyncStatus.SYNCED

        val all = s.records.values + queued.map { it.first }
        val items = all.filter { it !is GroupRecord }
            .mapNotNull { r -> groupOf(r)?.let { it to r } }
            .groupBy({ it.first }, { it.second })
        val paymentsByExpense = all.filterIsInstance<PaymentRecord>().groupBy { it.expense }
        // The server applies an edit to the group itself; until then, apply it here. A refused
        // edit is not: the group shows what the server has, the history shows the edit failed.
        val pendingEdits = queued
            .filter { (_, sync) -> sync == SyncStatus.PENDING }
            .map { it.first }
            .filterIsInstance<GroupChangeRecord>()
            .groupBy { it.group }
        // The same for my expense edits and deletes, oldest first.
        val pendingExpenseChanges = queued
            .filter { (_, sync) -> sync == SyncStatus.PENDING }
            .map { it.first }
            .filterIsInstance<ExpenseChangeRecord>()
            .groupBy { it.expense }
        val expenseTitles = all.filterIsInstance<ExpenseRecord>().associate { it.id to it.title }
        val expenseIds = expenseTitles.keys
        // My answer the server refused doesn't count; a pending one does, as mine.
        val answersBySpin = all.filterIsInstance<SpinResponseRecord>()
            .filter { statusOf(it) != SyncStatus.FAILED }
            .groupBy { it.spin }
        val myAnswers = queued.map { it.first }.filterIsInstance<SpinResponseRecord>()
            .filter { it.user == me }
            .associateBy { it.spin }
        fun spinOf(r: SpinRecord): Message.Spin {
            val mine = myAnswers[r.id]
            return Message.Spin(
                id = r.id,
                from = r.creator,
                title = r.title,
                total = r.amountOre / 100.0,
                participants = r.participants,
                shares = r.shares?.takeIf { it.isNotEmpty() }?.let { s ->
                    r.participants.associateWith {
                        (s[it] ?: 0L).toDouble() / r.amountOre.coerceAtLeast(1)
                    }
                },
                status = when (r.status) {
                    SpinRecord.STATUS_DRAWN -> SpinStatus.DRAWN
                    SpinRecord.STATUS_FALLBACK -> SpinStatus.FALLBACK
                    else -> SpinStatus.PENDING
                },
                winner = r.winner.takeIf { it.isNotEmpty() },
                decliner = r.decliner.takeIf { it.isNotEmpty() },
                answers = answersBySpin[r.id].orEmpty()
                    .filter { it.user != r.creator }
                    .associate { it.user to it.accept } + (r.creator to true),
                myAnswerSync = mine?.let { statusOf(it) },
                myAnswerId = mine?.id,
                timestamp = r.created,
                date = ExpenseDate.day(r.date.takeIf { it > 0 } ?: r.created),
                sync = statusOf(r)
            )
        }
        val spins = all.filterIsInstance<SpinRecord>().associateBy { it.id }
        // FR-07-E: who is ready for each group's pot. A refused "ready" doesn't count.
        val readyByGroup = all.filterIsInstance<JackpotReadyRecord>()
            .filter { statusOf(it) != SyncStatus.FAILED }
            .groupBy { it.group }
        val myReady = queued.map { it.first }.filterIsInstance<JackpotReadyRecord>()
            .filter { it.user == me }
            .groupBy { it.group }

        val users = profiled(s)
        fun name(id: String) = users[id]?.name?.trim().orEmpty().ifEmpty { "Someone" }
        fun who(id: String) = if (id == me) "You" else name(id).substringBefore(' ')

        // A delete the server has is gone; mine while it's on its way is hidden from Home only,
        // so its status still shows. A refused one leaves the group as it was.
        val deletes = all.filterIsInstance<GroupChangeRecord>()
            .filter { it.kind == GroupChangeRecord.KIND_DELETE }
            .groupBy({ it.group }, { statusOf(it) })
        val groups = all.filterIsInstance<GroupRecord>()
            .map { pendingEdits[it.id].orEmpty().fold(it, ::edited) }
            // A copy that no longer lists me (I was just removed) is not mine to show.
            .filter { me in it.members }
            .filter { SyncStatus.SYNCED !in deletes[it.id].orEmpty() }
        return groups.map { g ->
            // Oldest first: the group screen reads it as a chat.
            val timeline = items[g.id].orEmpty()
                .sortedBy { it.created }
            val messages = buildList {
                add(Message.System("${g.id}-created", "${who(g.admin)} created the group"))
                if (g.description.isNotBlank()) {
                    add(Message.System("${g.id}-about", g.description))
                }
                timeline.forEach { r ->
                    when (r) {
                        is ExpenseRecord -> pendingExpenseChanges[r.id].orEmpty()
                            .fold<ExpenseChangeRecord, ExpenseRecord?>(r) { e, c -> e?.edited(c) }
                            // A deleted expense is history only: not shown, not in any balance.
                            ?.takeIf { !it.deleted }
                            ?.let {
                                val bill = it.toMessage(
                                    paymentsByExpense[r.id].orEmpty(),
                                    statusOf(r)
                                )
                                val drawn = spins[r.id]?.let(::spinOf)
                                    ?: bill.takeIf { it.method == PayMethod.JACKPOT }
                                        ?.let(::jackpotSpin)
                                add(bill.copy(spin = drawn))
                            }

                        // Once decided, the server's bill (same id) carries it instead.
                        is SpinRecord -> if (r.id !in expenseIds) add(spinOf(r))

                        is ExpenseChangeRecord -> add(
                            Message.Change(
                                r.id,
                                r.by,
                                expenseChangeText(r, expenseTitles[r.expense], me),
                                r.created,
                                statusOf(r)
                            )
                        )

                        is PaymentRecord -> add(
                            Message.Payment(
                                id = r.id,
                                from = r.from,
                                to = r.to,
                                amount = r.amountOre / 100.0,
                                expenseId = r.expense,
                                timestamp = r.created,
                                sync = statusOf(r)
                            )
                        )

                        is GroupChangeRecord -> add(
                            Message.Change(r.id, r.by, changeText(r, me), r.created, statusOf(r))
                        )

                        is ReminderRecord -> add(
                            Message.Reminder(
                                r.id,
                                r.from,
                                r.to,
                                r.amountOre / 100.0,
                                r.created,
                                statusOf(r)
                            )
                        )

                        is MessageRecord -> add(
                            Message.Text(r.id, r.from, r.text, r.created, statusOf(r))
                        )

                        is GroupRecord,
                        is ProfileChangeRecord,
                        is ProfilePhotoRecord,
                        is SpinResponseRecord,
                        is JackpotReadyRecord -> Unit
                    }
                }
            }
            // A reminder the server refused doesn't count towards the limit; a pending one does.
            val reminded = timeline.filterIsInstance<ReminderRecord>()
                .filter { it.from == me && statusOf(it) != SyncStatus.FAILED }
                .groupBy { it.to }
                .mapValues { (_, list) -> list.maxOf { it.created } }
            val updated = maxOf(g.created, timeline.lastOrNull()?.created ?: 0)
            val jackpot = g.takeIf { it.jackpotMaxOre > 0 }?.let {
                val mine = myReady[g.id].orEmpty().lastOrNull { it.round == g.jackpotRound }
                Jackpot(
                    max = g.jackpotMaxOre / 100.0,
                    pot = g.jackpotPotOre / 100.0,
                    contributions = g.jackpotShares.mapValues { (_, ore) -> ore / 100.0 },
                    round = g.jackpotRound,
                    ready = readyByGroup[g.id].orEmpty()
                        .filter { it.round == g.jackpotRound }
                        .map { it.user }
                        .toSet(),
                    myReadySync = mine?.let { statusOf(it) },
                    myReadyId = mine?.id,
                    myReadyAt = mine?.created
                )
            }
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
                sync = statusOf(g),
                reminded = reminded,
                jackpot = jackpot,
                deleting = SyncStatus.PENDING.takeIf { it in deletes[g.id].orEmpty() }
            )
        }.sortedByDescending { it.updated }
    }

    /** This expense as it will be once the server has applied [change]. */
    private fun ExpenseRecord.edited(change: ExpenseChangeRecord): ExpenseRecord =
        when (change.kind) {
            ExpenseChangeRecord.KIND_DELETE -> copy(deleted = true)
            ExpenseChangeRecord.KIND_EDIT -> copy(
                title = change.title,
                amountOre = change.amountOre,
                date = change.date,
                payer = change.payer,
                participants = change.participants,
                shares = change.shares
            )
            else -> this
        }

    /** "You changed “Pizza” · 360 kr", "Sofie deleted “Pizza”". */
    private fun expenseChangeText(c: ExpenseChangeRecord, title: String?, me: String): String {
        val by = if (c.by == me) "You" else person(c.by).shortName
        return when (c.kind) {
            ExpenseChangeRecord.KIND_DELETE -> "$by deleted “${title ?: "an expense"}”"
            else -> "$by changed “${c.title}” · ${format(c.amountOre / 100.0)}"
        }
    }

    /** [group] as it will be once the server has applied [change]. */
    private fun edited(group: GroupRecord, change: GroupChangeRecord): GroupRecord =
        when (change.kind) {
            GroupChangeRecord.KIND_NAME -> group.copy(name = change.text)
            GroupChangeRecord.KIND_DESCRIPTION -> group.copy(description = change.text)
            GroupChangeRecord.KIND_ADD ->
                group.copy(members = (group.members + change.member).distinct())
            GroupChangeRecord.KIND_REMOVE -> group.copy(members = group.members - change.member)
            GroupChangeRecord.KIND_JACKPOT -> group.copy(jackpotMaxOre = change.amountOre)
            else -> group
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
            sync = sync,
            date = ExpenseDate.day(date.takeIf { it > 0 } ?: created)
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
