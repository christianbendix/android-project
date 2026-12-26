package com.example.splendit.domain

import java.security.SecureRandom
import kotlin.math.abs
import kotlin.random.asKotlinRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelTest {
    @Test
    fun segmentsCoverTheCircle() {
        val s = Wheel.segments(listOf("a", "b", "c"), listOf(1.0, 2.0, 1.0))
        assertEquals(0f, s[0].startAngle, 1e-3f)
        assertEquals(180f, s[1].sweep, 1e-3f)
        assertEquals(360f, s.last().startAngle + s.last().sweep, 1e-3f)
    }

    @Test
    fun pickIndexFollowsWeights() {
        val w = listOf(1.0, 2.0, 1.0)
        assertEquals(0, Wheel.pickIndex(w, 0.0))
        assertEquals(1, Wheel.pickIndex(w, 0.5))
        assertEquals(2, Wheel.pickIndex(w, 0.99))
    }

    @Test
    fun targetRotationPutsChosenSliceUnderPointer() {
        val w = listOf(1.0, 1.0, 1.0, 1.0)
        val rot = Wheel.targetRotation(base = 123f, weights = w, index = 2, jitter = 0.0)
        // Slice 2 is centred at 225°; after rotating, that point must sit at 0° (12 o'clock).
        assertEquals(0f, (225f + rot) % 360f, 1e-3f)
        assertEquals(true, rot >= 360f * 7)
    }

    @Test
    fun aShareOfZero_isNeverPicked_evenAtTheEdges() {
        assertEquals(1, Wheel.pickIndex(listOf(0.0, 1.0, 1.0), 0.0))
        assertEquals(2, Wheel.pickIndex(listOf(1.0, 0.0, 1.0), 0.5))
        assertEquals(1, Wheel.pickIndex(listOf(1.0, 1.0, 0.0), 0.999_999_9))
    }

    @Test
    fun theSameSpin_stopsAtTheSameSpot_onEveryPhone() {
        assertEquals(Wheel.jitterFor("k2b8q0xw1r5zt3a"), Wheel.jitterFor("k2b8q0xw1r5zt3a"), 0.0)
        assertTrue(Wheel.jitterFor("abc") in -0.5..0.5)
    }

    /** NFR-06: 10,000 secure draws; each person wins within 2 pp of their share of the bill. */
    private fun assertFair(weights: List<Double>) {
        val random = SecureRandom().asKotlinRandom()
        val draws = 10_000
        val wins = IntArray(weights.size)
        repeat(draws) { wins[Wheel.pickIndex(weights, random.nextDouble())]++ }
        val total = weights.sum()
        weights.forEachIndexed { i, w ->
            val off = abs(wins[i].toDouble() / draws - w / total)
            assertTrue("segment $i: ${wins[i]} wins, ${off * 100} pp off", off < 0.02)
        }
    }

    @Test
    fun tenThousandSecureDraws_matchEqualShares() = assertFair(listOf(1.0, 1.0, 1.0, 1.0))

    @Test
    fun tenThousandSecureDraws_matchUnevenShares() = assertFair(listOf(100.0, 200.0, 300.0, 400.0))
}
