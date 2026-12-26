package com.example.splendit.domain

import com.example.splendit.data.model.Currency
import com.example.splendit.data.model.Group
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.SpinStatus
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

    /**
     * [personId]'s balance in whole øre, the way the server works it out (`balanceOre` in
     * `backend/pb_hooks/rules.js`). FR-02-C: a member can leave only at exactly 0.
     */
    fun balanceOre(group: Group, personId: String): Long =
        (balance(group, personId) * 100).roundToLong()

    /**
     * FR-02-C: only at exactly 0 øre. FR-07: what they put in the jackpot is owed back at the
     * draw, so they stay until it is drawn too. The server checks both.
     */
    /** Why the admin can't delete [group] yet, or null; the server checks the same (rules.js). */
    enum class DeleteProblem { UNSETTLED, JACKPOT, SPIN }

    fun deleteProblem(group: Group): DeleteProblem? = when {
        group.members.any { balanceOre(group, it) != 0L } -> DeleteProblem.UNSETTLED
        (group.jackpot?.pot ?: 0.0) >= 0.005 -> DeleteProblem.JACKPOT
        group.messages.any { it is Message.Spin && it.status == SpinStatus.PENDING } ->
            DeleteProblem.SPIN
        else -> null
    }

    fun canRemove(group: Group, personId: String): Boolean = balanceOre(group, personId) == 0L &&
        (group.jackpot?.contributionOf(personId) ?: 0.0) < 0.005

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

    /**
     * Marks [personId]'s share of expense [messageId] paid. Returns the group with the share
     * paid and the amount, or null when there is nothing to pay (unknown bill or already paid).
     */
    fun pay(group: Group, messageId: String, personId: String): Pair<Group, Double>? {
        val expense = group.messages.filterIsInstance<Message.Expense>()
            .firstOrNull { it.id == messageId } ?: return null
        if (personId in expense.paid || personId !in expense.participants) return null
        val messages = group.messages.map {
            if (it.id == messageId) expense.copy(paid = expense.paid + personId) else it
        }
        return group.copy(messages = messages) to share(expense, personId)
    }

    fun initials(name: String): String = name.trim().split(Regex("\\s+"))
        .mapNotNull { it.firstOrNull() }
        .joinToString("")
        .take(2)
        .uppercase()
}
