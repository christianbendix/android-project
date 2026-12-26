package com.example.splendit.data.model

data class Person(
    val id: String,
    val fullName: String,
    val shortName: String,
    val initials: String,
    val phone: String,
    /** FR-01-B: their profile photo, or null for initials. */
    val photoUri: String? = null
)

/** How the payer of a bill is chosen. */
enum class PayMethod(val label: String, val description: String) {
    WHEEL("Spin the wheel", "If everyone agrees, the wheel picks one person to pay it all"),
    EVEN("Already paid — split it", "Pick who paid; the others send them their share"),

    /** FR-07: the jackpot draw's bill. Only the server makes one; it is never picked. */
    JACKPOT("Jackpot", "The winner gets the pot; each member sends what they put in");

    companion object {
        /** What the expense form offers. */
        val choices: List<PayMethod> = listOf(WHEEL, EVEN)
    }
}

enum class SplitMode { EQUAL, PERCENT, AMOUNT }

enum class SpinStatus { PENDING, DRAWN, FALLBACK }

enum class Currency(val code: String) { DKK("DKK"), EUR("EUR") }

/**
 * Where a write the user made has got to. Everything that came from the server is [SYNCED];
 * [PENDING] is saved on the phone and waiting to be sent; [FAILED] was refused by the server or
 * gave up after 24 hours, and waits for the user to retry it.
 */
enum class SyncStatus { PENDING, SYNCED, FAILED }

/**
 * Something in a group, as the repository assembles it from the server's records and my
 * unsent writes. The group screen lists the transactions ([Expense], [Payment]); the others are
 * the group's history.
 */
sealed interface Message {
    val id: String
    val sync: SyncStatus

    /** A line of history with no author, e.g. "Mads created the group". */
    data class System(
        override val id: String,
        val text: String,
        override val sync: SyncStatus = SyncStatus.SYNCED
    ) : Message

    /** An edit of the group by its admin, e.g. "You renamed the group to “Lisbon”". */
    data class Change(
        override val id: String,
        val by: String,
        val text: String,
        val timestamp: Long,
        override val sync: SyncStatus = SyncStatus.SYNCED
    ) : Message

    /** [from] asked [to] to pay what they owe them. */
    data class Reminder(
        override val id: String,
        val from: String,
        val to: String,
        val amount: Double,
        val timestamp: Long,
        override val sync: SyncStatus = SyncStatus.SYNCED
    ) : Message

    /** A settlement: [from] paid [to] their share of [expenseId]. */
    /** A chat message from a member. */
    data class Text(
        override val id: String,
        val from: String,
        val text: String,
        val timestamp: Long,
        override val sync: SyncStatus = SyncStatus.SYNCED
    ) : Message

    /**
     * FR-07: a request to let the wheel pick who pays. It counts in no balance until it is
     * decided: then the server's expense (with the same id) does.
     */
    data class Spin(
        override val id: String,
        val from: String,
        val title: String,
        val total: Double,
        val participants: List<String>,
        /** Fraction per participant under the chosen split; null for equal. */
        val shares: Map<String, Double>?,
        val status: SpinStatus,
        val winner: String? = null,
        /** For a fallback: who declined, or null when not everyone agreed within 24 hours. */
        val decliner: String? = null,
        /** The answers so far, the creator's included (they agreed by asking). */
        val answers: Map<String, Boolean> = emptyMap(),
        /** My answer that the server doesn't have yet: its status and id (for Retry). */
        val myAnswerSync: SyncStatus? = null,
        val myAnswerId: String? = null,
        val timestamp: Long,
        val date: Long,
        override val sync: SyncStatus = SyncStatus.SYNCED
    ) : Message {
        /** The wheel's segments: each participant's share (FR-07). */
        val weights: List<Double> get() = participants.map { shares?.get(it) ?: 1.0 }
        val waitingFor: List<String> get() = participants.filter { it !in answers }
    }

    data class Payment(
        override val id: String,
        val from: String,
        val to: String,
        val amount: Double,
        val expenseId: String,
        val timestamp: Long,
        override val sync: SyncStatus = SyncStatus.SYNCED
    ) : Message

    data class Expense(
        override val id: String,
        val from: String,
        val title: String,
        val total: Double,
        val payer: String,
        val method: PayMethod,
        val participants: List<String>,
        /** Fraction of [total] per participant. Null means an equal split. */
        val shares: Map<String, Double>? = null,
        val paid: Set<String> = emptySet(),
        /** When it was created, in epoch millis. */
        val timestamp: Long,
        override val sync: SyncStatus = SyncStatus.SYNCED,
        /** The day it happened (FR-03), as [com.example.splendit.domain.ExpenseDate] stores it. */
        val date: Long = com.example.splendit.domain.ExpenseDate.day(timestamp),
        /** FR-07: the spin this bill came from, decided; for replaying the wheel. */
        val spin: Spin? = null
    ) : Message {
        /** Nobody has paid a share yet (a share covered by me doesn't count). */
        val unpaid: Boolean
            get() = paid.none { it != payer && (shares?.get(it) ?: 1.0) > 1e-9 }

        /** FR-05: its creator can edit or delete a split expense nobody has paid yet. */
        // Only a split: a spin's result and a jackpot win can't be changed.
        fun editableBy(me: String): Boolean =
            from == me && method == PayMethod.EVEN && unpaid && sync != SyncStatus.FAILED
    }
}

/**
 * FR-07: a group's jackpot, as the server keeps it (pb_hooks/jackpot.pb.js). Each paid share adds
 * 10% to [pot] until it reaches [max]; [contributions] is what each member put in. Once it is
 * full and everyone in [ready] (for this [round]) is ready, the server draws the winner.
 */
data class Jackpot(
    val max: Double,
    val pot: Double,
    val contributions: Map<String, Double> = emptyMap(),
    val round: Int = 0,
    val ready: Set<String> = emptySet(),
    /** My "ready" the server doesn't have yet: its status and id (for Retry). */
    val myReadySync: SyncStatus? = null,
    val myReadyId: String? = null,
    val myReadyAt: Long? = null
) {
    val full: Boolean get() = pot >= max - 0.005

    fun contributionOf(personId: String): Double = contributions[personId] ?: 0.0
}

/**
 * FR-07-E: the jackpot draw behind a jackpot bill, so the group screen can play it like a spin:
 * everyone on the bill had the same chance, and its payer won.
 */
fun jackpotSpin(bill: Message.Expense): Message.Spin = Message.Spin(
    id = bill.id,
    from = bill.payer,
    title = bill.title,
    total = bill.total,
    participants = bill.participants,
    shares = null,
    status = SpinStatus.DRAWN,
    winner = bill.payer,
    timestamp = bill.timestamp,
    date = bill.date
)

data class Group(
    val id: String,
    val name: String,
    val initials: String,
    val description: String = "",
    val photoUri: String? = null,
    val members: List<String>,
    /** The admin: the only member who can edit the group. */
    val createdBy: String,
    val updated: Long,
    val whenLabel: String,
    val unread: Int = 0,
    val messages: List<Message>,
    val sync: SyncStatus = SyncStatus.SYNCED,
    /** When I last reminded each member to pay me, in epoch millis. */
    val reminded: Map<String, Long> = emptyMap(),
    /** FR-07: null when the admin hasn't turned the jackpot on. */
    val jackpot: Jackpot? = null,
    /**
     * Pending while my delete of the group hasn't reached the server: the group is hidden from
     * Home, but the delete still shows its status in the group and on Activity.
     */
    val deleting: SyncStatus? = null
)

/**
 * My name and phone as the other members see them, including a change that hasn't reached the
 * server yet. [sync] and [changeId] describe that change; [changeId] is what Retry sends again.
 */
data class Profile(
    val name: String = "",
    val phone: String = "",
    val sync: SyncStatus = SyncStatus.SYNCED,
    val changeId: String? = null,
    /** FR-01-B: my photo; a new one shows at once, from the phone, while it uploads. */
    val photoUri: String? = null,
    val photoSync: SyncStatus = SyncStatus.SYNCED,
    /** The unsent photo's id, for Retry. */
    val photoChangeId: String? = null
)

data class AppSettings(
    val currency: Currency = Currency.DKK,
    val defaultGame: PayMethod = PayMethod.WHEEL
)
