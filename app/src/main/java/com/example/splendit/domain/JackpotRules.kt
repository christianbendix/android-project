package com.example.splendit.domain

/**
 * FR-07 jackpot rules the app shares with the server (`backend/pb_hooks/rules.js`). Amounts are
 * whole øre, as on the server.
 */
object JackpotRules {
    /** FR-07-A: each paid share adds this much of itself to the pot. */
    const val RATE_PERCENT = 10

    /** The highest max the admin can set (100,000 kr). */
    const val MAX_ORE = 10_000_000L

    /**
     * What a paid share of [paidOre] adds to a pot holding [potOre] of [maxOre]: 10% of it,
     * rounded to whole øre (half up), never past the max. 0 when the jackpot is off.
     */
    fun contributionOre(paidOre: Long, potOre: Long, maxOre: Long): Long {
        if (maxOre <= 0 || paidOre <= 0) return 0
        val tenth = (paidOre * RATE_PERCENT + 50) / 100
        return tenth.coerceAtMost(maxOre - potOre).coerceAtLeast(0)
    }

    enum class Problem { NEGATIVE, TOO_HIGH, HOLDS_MONEY, BELOW_POT }

    /** Why the admin can't set the max to [maxOre] (0: off) with [potOre] in the pot, or null. */
    fun problem(maxOre: Long, potOre: Long): Problem? = when {
        maxOre < 0 -> Problem.NEGATIVE
        maxOre > MAX_ORE -> Problem.TOO_HIGH
        maxOre < potOre && maxOre == 0L -> Problem.HOLDS_MONEY
        maxOre < potOre -> Problem.BELOW_POT
        else -> null
    }
}
