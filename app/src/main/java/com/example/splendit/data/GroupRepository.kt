package com.example.splendit.data

import com.example.splendit.data.model.AppSettings
import com.example.splendit.data.model.Group
import com.example.splendit.data.model.Jackpot
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.PayMethod
import com.example.splendit.data.model.Person
import com.example.splendit.data.model.Profile
import com.example.splendit.data.model.SpinStatus
import com.example.splendit.data.model.jackpotSpin
import com.example.splendit.domain.ChatText
import com.example.splendit.domain.JackpotRules
import com.example.splendit.domain.Ledger
import com.example.splendit.domain.ReminderLimit
import com.example.splendit.domain.Wheel
import com.example.splendit.domain.formatMoney
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong
import kotlin.random.Random
import kotlin.random.asKotlinRandom
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update

/**
 * The Model in MVVM: the only place group data is changed. ViewModels observe [groups] and
 * call the functions below; they never mutate a Group themselves.
 */
interface GroupRepository {
    val groups: StateFlow<List<Group>>
    val settings: StateFlow<AppSettings>

    /** Id of the signed-in user, as stored in the groups' member lists. */
    val me: String

    /** Changes made by other members, for notifications. Never includes my own writes. */
    val events: Flow<GroupEvent> get() = emptyFlow()

    /** Whether the phone is online and when data was last loaded, for the offline banner. */
    val syncState: StateFlow<SyncState> get() = ALWAYS_ONLINE

    /** Sends a write that has [com.example.splendit.data.model.SyncStatus.FAILED] again. */
    fun retry(itemId: String) = Unit

    /** My name and phone, with a change I made that may not have reached the server yet. */
    val profile: StateFlow<Profile>

    fun person(id: String): Person
    fun group(id: String): Group?
    fun format(amount: Double): String

    /** Everyone I share a group with, for the "add members" list. */
    fun knownPeople(): List<Person>

    /** Finds a registered user by phone number (with country code) or email. */
    suspend fun findUser(phoneOrEmail: String): UserLookup

    fun markRead(groupId: String)

    /**
     * Creates the group with me as admin and returns its id straight away. FR-07: with a
     * [jackpotMax] above 0 the jackpot is on from the start (sent right after the group).
     */
    fun createGroup(
        name: String,
        description: String,
        photoUri: String?,
        memberIds: List<String>,
        jackpotMax: Double = 0.0
    ): String

    /**
     * Admin only: saves the group's new [name], [description] and [members]. Each difference
     * is sent as its own change; I always stay a member.
     */
    fun updateGroup(groupId: String, name: String, description: String, members: List<String>)

    /**
     * Admin only: deletes the group once everyone is settled up ([Ledger.deleteProblem]); the
     * server checks the same. Does nothing otherwise.
     */
    fun deleteGroup(groupId: String)

    /** Asks [personId] to pay what they owe me in the group. Does nothing if they owe me nothing. */
    fun remind(groupId: String, personId: String)

    /** Changes my name and phone (E.164) for everyone. */
    fun updateProfile(name: String, phone: String)

    /** FR-01-B: [source] is the picked image's URI. It is copied, then uploaded in the background. */
    fun setProfilePhoto(source: String)

    fun postExpense(
        groupId: String,
        title: String,
        total: Double,
        payer: String,
        method: PayMethod,
        participants: List<String>,
        shares: Map<String, Double>?,
        /** The day it happened, as [com.example.splendit.domain.ExpenseDate] stores it. */
        date: Long
    )

    /**
     * FR-05: the creator changes a split expense nobody has paid yet. Does nothing otherwise
     * (see [Message.Expense.editableBy]); the server checks the same.
     */
    fun editExpense(
        groupId: String,
        expenseId: String,
        title: String,
        total: Double,
        payer: String,
        participants: List<String>,
        shares: Map<String, Double>?,
        date: Long
    )

    /** FR-05: the creator deletes a split expense nobody has paid yet. */
    fun deleteExpense(groupId: String, expenseId: String)

    /** Marks [personId]'s share of expense [expenseId] as paid. */
    fun pay(groupId: String, expenseId: String, personId: String)

    /** A chat message to the group; blank or over [ChatText.MAX_LENGTH] does nothing. */
    fun sendText(groupId: String, text: String)

    /**
     * FR-07: asks everyone on the bill to let the wheel pick who pays it. Nobody draws here: once
     * all have agreed the server draws once, the same for everyone. A decline, or not everyone
     * agreeing within 24 hours, makes it a normal split paid by me. Until then it counts in no
     * balance.
     */
    fun requestSpin(
        groupId: String,
        title: String,
        total: Double,
        participants: List<String>,
        shares: Map<String, Double>?,
        date: Long
    )

    /** FR-07: my yes or no to spin [spinId]. Only the others on it answer; once each. */
    fun answerSpin(groupId: String, spinId: String, accept: Boolean)

    /**
     * FR-07, admin only: turns the jackpot on with a max of [max], changes the max, or turns it
     * off with 0. Not below what the pot holds ([JackpotRules.problem]); the server checks it.
     */
    fun setJackpot(groupId: String, max: Double)

    /**
     * FR-07-E: I'm ready for the draw of the group's full jackpot; once per pot. When everyone is
     * ready the server draws the winner, the same for everyone.
     */
    fun readyForJackpot(groupId: String)
}

/** [lastSyncedAt] is null until the first full load from the server. */
data class SyncState(val online: Boolean = true, val lastSyncedAt: Long? = null)

private val ALWAYS_ONLINE: StateFlow<SyncState> = MutableStateFlow(SyncState())

sealed interface UserLookup {
    data class Found(val person: Person) : UserLookup
    data object NotFound : UserLookup
    data object Failed : UserLookup
}

/**
 * In-memory implementation seeded with the prototype's demo groups. The signed-in app uses
 * [OfflineGroupRepository]; this one backs unit tests, UI tests and previews.
 */
class InMemoryGroupRepository(
    initial: List<Group> = SeedData.groups,
    override val me: String = SeedData.ME,
    private val clock: () -> Long = System::currentTimeMillis,
    /** My name and phone; the seeded person by default. UI tests pass the signed-in user's. */
    profile: Profile? = null,
    /** Stands in for the server's draw (FR-07, NFR-06): secure unless a test fixes it. */
    private val random: Random = SecureRandom().asKotlinRandom()
) : GroupRepository {
    private val _groups = MutableStateFlow(initial)
    override val groups: StateFlow<List<Group>> = _groups.asStateFlow()

    private val _settings = MutableStateFlow(AppSettings())
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val ids = AtomicLong(clock())

    private fun nextId(): String = ids.incrementAndGet().toString()

    private val _profile = MutableStateFlow(
        profile ?: SeedData.people[me]?.let { Profile(it.fullName, it.phone) } ?: Profile()
    )
    override val profile: StateFlow<Profile> = _profile.asStateFlow()

    override fun person(id: String): Person {
        val seeded = SeedData.people[id] ?: Person(id, id, id, "?", "")
        if (id != me) return seeded
        val p = _profile.value
        return seeded.copy(
            fullName = p.name,
            initials = Ledger.initials(p.name),
            phone = p.phone,
            photoUri = p.photoUri
        )
    }

    override fun group(id: String): Group? = _groups.value.firstOrNull { it.id == id }

    override fun format(amount: Double): String = formatMoney(amount, _settings.value.currency)

    override fun knownPeople(): List<Person> = SeedData.friends.map(::person)

    override suspend fun findUser(phoneOrEmail: String): UserLookup {
        val needle = phoneOrEmail.filter { it.isDigit() || it == '+' }
        val match = SeedData.people.values.firstOrNull {
            it.id != me && it.phone.filter { c -> c.isDigit() || c == '+' } == needle
        }
        return match?.let { UserLookup.Found(it) } ?: UserLookup.NotFound
    }

    private fun update(groupId: String, transform: (Group) -> Group) {
        _groups.update { list -> list.map { if (it.id == groupId) transform(it) else it } }
    }

    private fun Group.touched(): Group = copy(updated = clock(), whenLabel = "Now")

    private fun Group.plus(message: Message): Group = copy(messages = messages + message).touched()

    override fun markRead(groupId: String) = update(groupId) { it.copy(unread = 0) }

    override fun createGroup(
        name: String,
        description: String,
        photoUri: String?,
        memberIds: List<String>,
        jackpotMax: Double
    ): String {
        val id = "g${nextId()}"
        val members = listOf(me) + memberIds.filter { it != me }
        val group = Group(
            id = id,
            name = name.trim(),
            initials = Ledger.initials(name),
            description = description.trim(),
            photoUri = photoUri,
            members = members,
            createdBy = me,
            updated = clock(),
            whenLabel = "Now",
            messages = listOf(Message.System(nextId(), "You created the group"))
        )
        _groups.update { listOf(group) + it }
        if (jackpotMax > 0) setJackpot(id, jackpotMax)
        return id
    }

    override fun updateGroup(
        groupId: String,
        name: String,
        description: String,
        members: List<String>
    ) = update(groupId) { g ->
        if (g.createdBy != me) return@update g
        // FR-02-C: someone who owes or is owed anything stays.
        val kept = (members.distinct() + g.members.filter { !Ledger.canRemove(g, it) })
            .distinct()
            .let { if (me in it) it else listOf(me) + it }
        val now = clock()
        val notes = buildList {
            if (name.isNotBlank() && name.trim() != g.name) {
                add("You renamed the group to “${name.trim()}”")
            }
            if (description.trim() != g.description) add("You changed the description")
            kept.filter { it !in g.members }.forEach { add("You added ${person(it).shortName}") }
            g.members.filter { it !in kept }.forEach { add("You removed ${person(it).shortName}") }
        }
        val newName = name.trim().ifEmpty { g.name }
        notes.fold(
            g.copy(
                name = newName,
                initials = Ledger.initials(newName),
                description = description.trim(),
                members = kept
            )
        ) { acc, note -> acc.plus(Message.Change(nextId(), me, note, now)) }
    }

    override fun remind(groupId: String, personId: String) = update(groupId) { g ->
        val owed = Ledger.debts(g).filter { it.from == personId && it.to == me }
            .sumOf { it.amount }
        if (personId == me || owed < 0.005) return@update g
        val now = clock()
        if (!ReminderLimit.allows(g.reminded[personId], now)) return@update g
        g.copy(reminded = g.reminded + (personId to now))
            .plus(Message.Reminder(nextId(), me, personId, owed, now))
    }

    override fun setProfilePhoto(source: String) {
        _profile.value = _profile.value.copy(photoUri = source)
    }

    override fun updateProfile(name: String, phone: String) {
        if (name.isBlank()) return
        _profile.value = _profile.value.copy(
            name = name.trim(),
            phone = phone.trim().ifEmpty { _profile.value.phone }
        )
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
        // People whose share is zero (covered by someone else) have nothing to pay.
        val alreadySettled = participants
            .filter { it != payer && (shares?.get(it) ?: 1.0) < 1e-6 }
            .toSet()
        val expense = Message.Expense(
            id = nextId(),
            from = me,
            title = title.trim(),
            total = total,
            payer = payer,
            method = method,
            participants = participants,
            shares = shares,
            paid = alreadySettled,
            timestamp = clock(),
            date = date
        )
        update(groupId) { it.plus(expense) }
    }

    override fun editExpense(
        groupId: String,
        expenseId: String,
        title: String,
        total: Double,
        payer: String,
        participants: List<String>,
        shares: Map<String, Double>?,
        date: Long
    ) = update(groupId) { g ->
        g.copy(
            messages = g.messages.map { m ->
                if (m !is Message.Expense || m.id != expenseId || !m.editableBy(me)) return@map m
                m.copy(
                    title = title.trim(),
                    total = total,
                    payer = payer,
                    participants = participants,
                    shares = shares,
                    date = date,
                    paid = participants
                        .filter { it != payer && (shares?.get(it) ?: 1.0) < 1e-6 }
                        .toSet()
                )
            }
        ).touched()
    }

    override fun deleteExpense(groupId: String, expenseId: String) = update(groupId) { g ->
        g.copy(
            messages = g.messages.filterNot {
                it is Message.Expense && it.id == expenseId && it.editableBy(me)
            }
        ).touched()
    }

    override fun pay(groupId: String, expenseId: String, personId: String) = update(groupId) { g ->
        val expense = g.messages.filterIsInstance<Message.Expense>()
            .firstOrNull { it.id == expenseId }
        val (paid, share) = Ledger.pay(g, expenseId, personId) ?: return@update g
        if (expense == null) return@update g
        // FR-07-A, as the server does it: 10% of the share into the pot, but not for a win.
        val jackpot = g.jackpot?.takeIf { expense.method != PayMethod.JACKPOT }?.let { j ->
            val add = JackpotRules.contributionOre(
                (share * 100).roundToLong(),
                (j.pot * 100).roundToLong(),
                (j.max * 100).roundToLong()
            ) / 100.0
            j.copy(
                pot = j.pot + add,
                contributions = j.contributions + (personId to j.contributionOf(personId) + add)
            )
        }
        paid.copy(jackpot = jackpot ?: g.jackpot)
            .plus(Message.Payment(nextId(), personId, expense.payer, share, expenseId, clock()))
    }

    override fun setJackpot(groupId: String, max: Double) = update(groupId) { g ->
        val maxOre = (max * 100).roundToLong()
        val potOre = ((g.jackpot?.pot ?: 0.0) * 100).roundToLong()
        if (g.createdBy != me || JackpotRules.problem(maxOre, potOre) != null) return@update g
        if ((g.jackpot?.max ?: 0.0) == maxOre / 100.0) return@update g
        val jackpot = when {
            maxOre == 0L -> null
            else -> g.jackpot?.copy(max = maxOre / 100.0)
                ?: Jackpot(max = maxOre / 100.0, pot = 0.0)
        }
        val text = if (jackpot == null) {
            "You turned off the jackpot"
        } else {
            "You set the jackpot to ${format(jackpot.max)}"
        }
        g.copy(jackpot = jackpot).plus(Message.Change(nextId(), me, text, clock()))
    }

    override fun readyForJackpot(groupId: String) = readyAs(groupId, me)

    override fun deleteGroup(groupId: String) {
        val g = group(groupId) ?: return
        if (g.createdBy != me || Ledger.deleteProblem(g) != null) return
        _groups.update { list -> list.filterNot { it.id == groupId } }
    }

    /**
     * [personId] is ready, as the server takes it (jackpot.pb.js): only for a full pot, once; the
     * last one draws the winner with an equal chance. Tests get ready for the others.
     */
    fun readyAs(groupId: String, personId: String) = update(groupId) { g ->
        val j = g.jackpot?.takeIf { it.full && personId in g.members && personId !in it.ready }
            ?: return@update g
        val ready = j.copy(ready = j.ready + personId)
        if (!g.members.all { it in ready.ready }) return@update g.copy(jackpot = ready)
        val winner = g.members[Wheel.pickIndex(g.members.map { 1.0 }, random.nextDouble())]
        val participants = (g.members + j.contributions.keys).distinct()
        val shares = participants.associateWith { j.contributionOf(it) / j.pot }
        val bill = Message.Expense(
            id = nextId(),
            from = winner,
            title = "Jackpot",
            total = j.pot,
            payer = winner,
            method = PayMethod.JACKPOT,
            participants = participants,
            shares = shares,
            paid = participants.filter { it != winner && (shares[it] ?: 0.0) < 1e-9 }.toSet(),
            timestamp = clock()
        )
        g.copy(jackpot = Jackpot(max = j.max, pot = 0.0, round = j.round + 1))
            .plus(bill.copy(spin = jackpotSpin(bill)))
    }

    override fun sendText(groupId: String, text: String) {
        val clean = ChatText.clean(text) ?: return
        update(groupId) { it.plus(Message.Text(nextId(), me, clean, clock())) }
    }

    override fun requestSpin(
        groupId: String,
        title: String,
        total: Double,
        participants: List<String>,
        shares: Map<String, Double>?,
        date: Long
    ) {
        if (me !in participants || participants.size < 2 || total <= 0) return
        val spin = Message.Spin(
            id = nextId(),
            from = me,
            title = title.trim(),
            total = total,
            participants = participants,
            shares = shares,
            status = SpinStatus.PENDING,
            answers = mapOf(me to true),
            timestamp = clock(),
            date = date
        )
        update(groupId) { it.plus(spin) }
    }

    override fun answerSpin(groupId: String, spinId: String, accept: Boolean) =
        answerSpinAs(groupId, spinId, me, accept)

    /**
     * [personId]'s answer, as the server would take it (spins.pb.js): a decline falls back to the
     * normal split paid by the creator; the last yes draws, once. Tests answer for the others.
     */
    fun answerSpinAs(groupId: String, spinId: String, personId: String, accept: Boolean) =
        update(groupId) { g ->
            val spin = g.messages.filterIsInstance<Message.Spin>()
                .firstOrNull { it.id == spinId && it.status == SpinStatus.PENDING }
                ?.takeIf { personId in it.participants && personId !in it.answers }
                ?: return@update g
            val answered = spin.copy(answers = spin.answers + (personId to accept))
            val decided = when {
                !accept -> answered.copy(status = SpinStatus.FALLBACK, decliner = personId)
                answered.waitingFor.isEmpty() -> answered.copy(
                    status = SpinStatus.DRAWN,
                    winner = spin.participants[Wheel.pickIndex(spin.weights, random.nextDouble())]
                )
                else -> answered
            }
            g.copy(messages = g.messages.map { if (it.id == spinId) decided.settled() else it })
                .touched()
        }

    /** Not everyone agreed within 24 hours: a normal split, as the server's sweep makes it. */
    fun expireSpin(groupId: String, spinId: String) = update(groupId) { g ->
        g.copy(
            messages = g.messages.map { m ->
                if (m is Message.Spin && m.id == spinId && m.status == SpinStatus.PENDING) {
                    m.copy(status = SpinStatus.FALLBACK).settled()
                } else {
                    m
                }
            }
        )
    }

    /** A decided spin becomes its bill, with the same id; a pending one stays as it is. */
    private fun Message.Spin.settled(): Message = if (status == SpinStatus.PENDING) {
        this
    } else {
        val payer = winner ?: from
        Message.Expense(
            id = id,
            from = from,
            title = title,
            total = total,
            payer = payer,
            method = if (status == SpinStatus.DRAWN) PayMethod.WHEEL else PayMethod.EVEN,
            participants = participants,
            shares = shares,
            paid = participants.filter { it != payer && (shares?.get(it) ?: 1.0) < 1e-6 }
                .toSet(),
            timestamp = timestamp,
            date = date,
            spin = this
        )
    }
}
