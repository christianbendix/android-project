package com.example.splendit.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The same cases as backend/scripts/test_rules.mjs: the app and the server agree. */
class JackpotRulesTest {
    @Test
    fun aPaidShareAddsTenPercent_rounded_neverPastTheMax() {
        assertEquals(10, JackpotRules.RATE_PERCENT)
        assertEquals(1_500L, JackpotRules.contributionOre(15_000, 0, 50_000))
        assertEquals(
            "half an øre rounds up",
            1_501L,
            JackpotRules.contributionOre(15_005, 0, 50_000)
        )
        assertEquals(1_500L, JackpotRules.contributionOre(15_004, 0, 50_000))
        assertEquals(
            "only up to the max",
            1_000L,
            JackpotRules.contributionOre(15_000, 49_000, 50_000)
        )
        assertEquals(
            "a full pot takes nothing",
            0L,
            JackpotRules.contributionOre(15_000, 50_000, 50_000)
        )
        assertEquals("no jackpot", 0L, JackpotRules.contributionOre(15_000, 0, 0))
        assertEquals(0L, JackpotRules.contributionOre(0, 0, 50_000))
    }

    @Test
    fun theMax_isZeroOrMore_atMost100000Kr_andNeverBelowThePot() {
        assertNull(JackpotRules.problem(50_000, 0))
        assertNull("turned off while empty", JackpotRules.problem(0, 0))
        assertNull("fills the pot at once", JackpotRules.problem(30_000, 30_000))
        assertNull(JackpotRules.problem(JackpotRules.MAX_ORE, 0))
        assertEquals(
            JackpotRules.Problem.TOO_HIGH,
            JackpotRules.problem(JackpotRules.MAX_ORE + 1, 0)
        )
        assertEquals(JackpotRules.Problem.NEGATIVE, JackpotRules.problem(-1, 0))
        assertEquals(JackpotRules.Problem.HOLDS_MONEY, JackpotRules.problem(0, 100))
        assertEquals(JackpotRules.Problem.BELOW_POT, JackpotRules.problem(5_000, 6_000))
    }
}
