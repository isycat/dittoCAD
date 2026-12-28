package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Side
import dittocad.kernel.geometry.piecesAt
import dittocad.kernel.geometry.piecesNear
import dittocad.kernel.math.Vec3
import kotlin.math.ulp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CarriedPiecesTest {
    private class Reads(private val knots: List<Double>) : AbstractList<Double>() {
        var count = 0
            private set
        override val size get() = knots.size

        override fun get(index: Int): Double {
            count++
            return knots[index]
        }
    }

    private val across = listOf(0.0, 0.0, 1.0, 1.0)

    private fun strip(knots: List<Double>, degree: Int): BSplineSurface {
        val rows = List(knots.size - degree - 1) { i -> listOf(Vec3.X * i.toDouble(), Vec3.X * i.toDouble() + Vec3.Y) }
        return BSplineSurface(degree, 1, knots, across, rows)
    }

    @Test
    fun onlyTheKnotSearchGrowsWithTheLengthOfTheSide() {
        for (pieces in listOf(10, 1000)) {
            val knots = Reads(listOf(0.0) + (0..pieces).map(Int::toDouble) + pieces.toDouble())
            val patch = strip(knots, 1)
            val t = pieces / 2.0
            val before = knots.count
            val found = patch.piecesAt(Side.END_V, t)
            assertEquals(listOf(t - 1 to t, t to t + 1), found)
            val halvings = Int.SIZE_BITS - knots.size.countLeadingZeroBits()
            // The ends, one search, then one pass to locate the local run and one to drop duplicates.
            val bound = 2 + halvings + 2 * (found.size + 1)
            assertTrue(knots.count - before <= bound, "${knots.count - before} knot reads for $pieces pieces, bound $bound")
        }
    }

    @Test
    fun moreMissedPointsInsideOneSpanReadNoMoreKnots() {
        fun reads(count: Int): Int {
            val knots = Reads(across)
            val patch = strip(knots, 1)
            val points = (1..count).map { it.toDouble() / (count + 1) }
            val before = knots.count
            assertEquals(listOf(0.0 to 1.0), patch.piecesNear(Side.END_V, points, points))
            return knots.count - before
        }
        assertEquals(reads(10), reads(1000))
    }

    @Test
    fun allSpansAtRepeatedAndCloseKnotsAreKeptInOrder() {
        val knots = listOf(-2.0, -1.0, 0.0, 0.25, 0.25, 0.25 + 1e-13, 1.0, 2.0, 3.0)
        val strip = strip(knots, 2)
        val turned = BSplineSurface(1, 2, across, knots, strip.net.first().indices.map { j -> strip.net.map { it[j] } })
        val near = (knots.last() - knots.first()) * 1e-12
        val spans = knots.distinct().zipWithNext()
        fun all(t: Double) = spans.filter { (a, b) -> t >= a - near && t <= b + near }
        val points = knots.flatMap { k ->
            listOf(k - near, k, k + near).flatMap { t -> listOf(t - t.ulp, t, t + t.ulp) }
        }.distinct().sorted()
        val missed = points.filterIndexed { i, _ -> i % 2 == 0 }.reversed() + points
        val reference = missed.flatMap { t ->
            val i = points.indexOf(t)
            listOfNotNull(points.getOrNull(i - 1), t, points.getOrNull(i + 1)).flatMap(::all)
        }.distinct()
        assertEquals(reference, strip.piecesNear(Side.END_V, points, missed))
        points.forEachIndexed { i, t ->
            val adjacent = listOfNotNull(points.getOrNull(i - 1), t, points.getOrNull(i + 1))
            val expected = adjacent.flatMap(::all).distinct()
            for (side in Side.entries) {
                val patch = if (side == Side.START_U || side == Side.END_U) turned else strip
                assertEquals(all(t), patch.piecesAt(side, t), "at $t on $side")
                assertEquals(expected, patch.piecesNear(side, points, t), "near $t on $side")
            }
        }
    }
}
