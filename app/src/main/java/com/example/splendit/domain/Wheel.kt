package com.example.splendit.domain

/** Wheel maths. Angles are degrees clockwise from 12 o'clock, where the pointer sits. */
object Wheel {
    /**
     * FR-07: a spin not everyone agreed to within this long is split as usual. The server
     * decides it (`SPIN_CONSENT_MS` in `backend/pb_hooks/rules.js`); the app shows the deadline.
     */
    const val CONSENT_MILLIS = 24 * 60 * 60 * 1000L

    data class Segment(val id: String, val startAngle: Float, val sweep: Float)

    fun segments(ids: List<String>, weights: List<Double>): List<Segment> {
        val total = weights.sum()
        var acc = 0f
        return ids.mapIndexed { i, id ->
            val sweep = (weights[i] / total * 360).toFloat()
            Segment(id, acc, sweep).also { acc += sweep }
        }
    }

    /**
     * Weighted draw, the same as `pickIndex` in `backend/pb_hooks/rules.js`, which makes the real
     * draw. [roll] is uniform in [0, 1). The first index whose running total is above
     * `roll * total` wins, so a share of 0 (covered by someone) can never be picked.
     */
    fun pickIndex(weights: List<Double>, roll: Double): Int {
        val r = roll * weights.sum()
        var acc = 0.0
        weights.forEachIndexed { i, w ->
            acc += w
            if (r < acc) return i
        }
        return weights.indexOfLast { it > 0 }.coerceAtLeast(0)
    }

    /**
     * Where in its slice the wheel stops for spin [spinId], in [-0.5, 0.5]: the same on every
     * phone, so everyone watches the same spin.
     */
    fun jitterFor(spinId: String): Double = (spinId.hashCode().toLong() and 0xFFFF) / 65_535.0 - 0.5

    /**
     * Rotation that lands segment [index] under the pointer after seven full turns from [base].
     * [jitter] in [-0.5, 0.5] keeps the stop off the exact centre of the slice.
     */
    fun targetRotation(base: Float, weights: List<Double>, index: Int, jitter: Double): Float {
        val segment = segments(weights.indices.map { it.toString() }, weights)[index]
        val centre =
            segment.startAngle + segment.sweep / 2 + (jitter * segment.sweep * 0.7).toFloat()
        return base - (base % 360) + 360 * 7 + (360 - centre)
    }
}
