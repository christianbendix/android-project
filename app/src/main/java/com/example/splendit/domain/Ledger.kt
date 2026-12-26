package com.example.splendit.domain

import com.example.splendit.data.model.Currency
import com.example.splendit.data.model.Group
import com.example.splendit.data.model.Jackpot
import com.example.splendit.data.model.Message
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** Formats amounts the way the prototype does: rounded, Danish grouping, no sign. */
fun formatMoney(amount: Double, currency: Currency): String {
    val value = NumberFormat.getIntegerInstance(Locale.forLanguageTag("da-DK"))
        .format(abs(amount).roundToLong())
    return if (currency == Currency.EUR) "€$value" else "$value kr"
}

/** Debt calculation: who owes what inside a group. Pure functions, no Android types. */
object Ledger {
    fun share(expense: Message.Expense, personId: String): Double = expense.shares
        ?.let { expense.total * (it[personId] ?: 0.0) }
        ?: (expense.total / expense.participants.size)

    /** Positive: the group owes [me]. Negative: [me] owes the group. */
    fun balance(group: Group, me: String): Double = group.messages
        .filterIsInstance<Message.Expense>()
        .sumOf { e ->
            when {
                e.payer == me ->
                    e.participants
                        .filter { it != me && it !in e.paid }
                        .sumOf { share(e, it) }

                me in e.participants && me !in e.paid -> -share(e, me)

                else -> 0.0
            }
        }

    /** [from] owes [to] [amount] in a group. */
    data class Debt(val from: String, val to: String, val amount: Double)

    /**
     * Who owes whom, from every unpaid share. Debts between the same two people are netted, so
     * each pair has at most one line. Largest first.
     */
    fun debts(group: Group): List<Debt> {
        val owed = mutableMapOf<Pair<String, String>, Double>()
        group.messages.filterIsInstance<Message.Expense>().forEach { e ->
            e.participants
                .filter { it != e.payer && it !in e.paid }
                .forEach { p ->
                    val key = p to e.payer
                    owed[key] = (owed[key] ?: 0.0) + share(e, p)
                }
        }
        return owed.keys
            .map { (a, b) -> if (a < b) a to b else b to a }
            .distinct()
            .mapNotNull { (a, b) ->
                val net = (owed[a to b] ?: 0.0) - (owed[b to a] ?: 0.0)
                when {
                    net > 0.005 -> Debt(a, b, net)
                    net < -0.005 -> Debt(b, a, -net)
                    else -> null
                }
            }
            .sortedByDescending { it.amount }
    }

    /**
     * Each person's net position: positive is owed to them, negative they owe. Every member is
     * listed, also when settled, and so is anyone on a bill who has left the group.
     */
    fun balances(group: Group): Map<String, Double> {
        val net = group.members.associateWith { 0.0 }.toMutableMap()
        debts(group).forEach { d ->
            net[d.from] = (net[d.from] ?: 0.0) - d.amount
            net[d.to] = (net[d.to] ?: 0.0) + d.amount
        }
        return net
    }

    fun unpaidByMe(group: Group, me: String): List<Message.Expense> = group.messages
        .filterIsInstance<Message.Expense>()
        .filter { it.payer != me && me in it.participants && me !in it.paid }

    /** Rating bonus by pay order: first payer +0.4, second +0.15, third 0, later -0.2. */
    private val ratingDelta = listOf(0.4, 0.15, 0.0, -0.2)

    data class PaymentResult(
        val group: Group,
        val share: Double,
        val cashback: Double,
        val first: Boolean
    )

    /**
     * Marks [personId]'s share of expense [messageId] paid. Returns null when there is nothing
     * to pay (unknown bill or already paid). With a jackpot on, the cashback goes into the pool
     * and the payer's rating moves according to how quickly they paid.
     */
    fun pay(group: Group, messageId: String, personId: String): PaymentResult? {
        val expense = group.messages.filterIsInstance<Message.Expense>()
            .firstOrNull { it.id == messageId } ?: return null
        if (personId in expense.paid || personId !in expense.participants) return null
        val share = share(expense, personId)
        val position = expense.participants.count { it != expense.payer && it in expense.paid }
        val jackpot = group.jackpot
        var cashback = 0.0
        val newJackpot: Jackpot? = jackpot?.let {
            val delta = ratingDelta[position.coerceAtMost(ratingDelta.lastIndex)]
            val rating = (it.ratingOf(personId) + delta).coerceIn(1.0, 5.0)
            cashback = share * it.rate
            it.copy(pool = it.pool + cashback, ratings = it.ratings + (personId to rating))
        }
        val messages = group.messages.map {
            if (it.id == messageId) expense.copy(paid = expense.paid + personId) else it
        }
        return PaymentResult(
            group = group.copy(messages = messages, jackpot = newJackpot),
            share = share,
            cashback = cashback,
            first = position == 0
        )
    }

    fun initials(name: String): String = name.trim().split(Regex("\\s+"))
        .mapNotNull { it.firstOrNull() }
        .joinToString("")
        .take(2)
        .uppercase()
}
