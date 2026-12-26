package com.example.splendit.data.model

data class Person(
    val id: String,
    val fullName: String,
    val shortName: String,
    val initials: String,
    val phone: String
)

/** How the payer of a bill is chosen. */
enum class PayMethod(val label: String, val description: String) {
    WHEEL("Spin the wheel", "The wheel picks one person to pay it all"),
    CARD("High card", "Everyone draws a card — lowest pays"),
    EVEN("Already paid — split it", "Pick who paid; the others send them their share")
}

enum class SplitMode { EQUAL, PERCENT, AMOUNT }

enum class Currency(val code: String) { DKK("DKK"), EUR("EUR") }

/**
 * A shared pot. Every settled share pays [rate] of itself into [pool]; when the pool reaches
 * [goal] the group spins a wheel weighted by each member's pay [ratings].
 */
data class Jackpot(
    val goal: Double,
    val pool: Double,
    val rate: Double = 0.1,
    val ratings: Map<String, Double>
) {
    val isFull: Boolean get() = pool >= goal
    fun ratingOf(personId: String): Double = ratings[personId] ?: 3.0
}

/**
 * Where a write the user made has got to. Everything that came from the server is [SYNCED];
 * [PENDING] is saved on the phone and waiting to be sent; [FAILED] was refused by the server or
 * gave up after 24 hours, and waits for the user to retry it.
 */
enum class SyncStatus { PENDING, SYNCED, FAILED }

sealed interface Message {
    val id: String
    val sync: SyncStatus

    data class System(
        override val id: String,
        val text: String,
        override val sync: SyncStatus = SyncStatus.SYNCED
    ) : Message

    data class Text(
        override val id: String,
        val from: String,
        val text: String,
        override val sync: SyncStatus = SyncStatus.SYNCED
    ) : Message

    /** [uri] is null for the bundled demo photo. */
    data class Image(
        override val id: String,
        val from: String,
        val uri: String?,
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
        val timestamp: Long,
        override val sync: SyncStatus = SyncStatus.SYNCED
    ) : Message
}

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
    val jackpot: Jackpot? = null,
    val messages: List<Message>,
    val sync: SyncStatus = SyncStatus.SYNCED,
    /** When I last reminded each member to pay me, in epoch millis. */
    val reminded: Map<String, Long> = emptyMap()
)

/**
 * My name and phone as the other members see them, including a change that hasn't reached the
 * server yet. [sync] and [changeId] describe that change; [changeId] is what Retry sends again.
 */
data class Profile(
    val name: String = "",
    val phone: String = "",
    val sync: SyncStatus = SyncStatus.SYNCED,
    val changeId: String? = null
)

data class AppSettings(
    val currency: Currency = Currency.DKK,
    val defaultGame: PayMethod = PayMethod.WHEEL
)
