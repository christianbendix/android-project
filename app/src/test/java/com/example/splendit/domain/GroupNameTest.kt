package com.example.splendit.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GroupNameTest {
    @Test
    fun aNameIsRequired() {
        assertEquals(GroupName.Problem.MISSING, GroupName.problem(""))
        assertEquals(GroupName.Problem.MISSING, GroupName.problem("   "))
    }

    @Test
    fun fortyCharactersIsTheLimit_afterTrimming() {
        val forty = "x".repeat(40)
        assertNull(GroupName.problem(forty))
        assertNull(GroupName.problem("  $forty  "))
        assertEquals(GroupName.Problem.TOO_LONG, GroupName.problem(forty + "y"))
    }

    @Test
    fun theCounterCountsTheTrimmedName() {
        assertEquals("8/40", GroupName.counter(" Roskilde "))
    }
}
