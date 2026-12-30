package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * A search of a contact's pieces for the extremes along an axis that may reach past the highest and lowest points found
 * yet ([Curve.outermost]), each point read of [point] and each unit tangent of [tangent], the turn over any stretch
 * bounded again by [turn]. A stretch whose tangent turns by θ under a quarter turn keeps each tangent within θ of its
 * chord, so its arc is no longer than its chord over cos θ; its points keep within its ends' levels and as far again as
 * it may bulge from its chord, a quarter of its arc times its turn, and no further than its arc's half, nor than its arc
 * times its least end's rate and its turn. A fillet's edge round a cone's rim, tilted from square to an axis by 6e-8,
 * had its tangent measured a million times on each of its 64 pieces to find where it turns along the axis, a minute for
 * one edge's box, though no point of it reached past its ends.
 */
internal class ContactReach(
    private val point: (Double) -> Vec3,
    private val tangent: (Double) -> Vec3,
    private val speed: Double?,
    private val turn: (Double, Double) -> Double,
) {
    private val points = LinkedHashMap<Double, Vec3>()

    private fun at(t: Double): Vec3 = points.getOrPut(t) { point(t) }

    /** The extremes along [axis] of [pieces], each a stretch with its turn's bound, that may reach past the points found. */
    fun along(axis: Vec3, pieces: List<Triple<Double, Double, Double>>): List<Double> {
        val search = Search(axis)
        pieces.forEach { (from, to, _) -> search.read(from, to) }
        val found = pieces.flatMap { (from, to, bend) -> search.within(from, to, bend) }
        // A search passes over an extreme where two pieces meet, which it read first: the highest and lowest ends stand for it.
        val ends = pieces.flatMap { (from, to, _) -> listOf(from, to) }
        return found + listOf(ends.maxBy { at(it) dot axis }, ends.minBy { at(it) dot axis })
    }

    private inner class Search(private val axis: Vec3) {
        private var most = Double.NEGATIVE_INFINITY
        private var least = Double.POSITIVE_INFINITY

        private fun level(t: Double): Double = (at(t) dot axis).also {
            most = max(most, it)
            least = min(least, it)
        }

        private val speedAlong = speed?.times(axis.length)

        private val rate = OfNumber { t -> (tangent(t) dot axis).also { level(t) } }

        fun read(from: Double, to: Double) {
            level(from)
            level(to)
        }

        /** Whether the stretch from [low] to [high], turning by at most [bend], may reach past the points found. */
        private fun reaches(low: Double, high: Double, bend: Double, slope: Double): Boolean {
            // To pass either extreme the curve must reach it and return to the other end.
            if (speedAlong != null) {
                val a = level(low)
                val b = level(high)
                val arc = (high - low) * speedAlong
                if (arc < (most - a) + (most - b) && arc < (a - least) + (b - least)) return false
            }
            if (bend >= PI / 2) return true
            val arc = at(low).distanceTo(at(high)) / cos(bend)
            val bulge = minOf(arc * bend / 4, arc / 2, arc * (slope + bend))
            val (a, b) = level(low) to level(high)
            return max(a, b) + bulge > most || min(a, b) - bulge < least
        }

        fun within(from: Double, to: Double, bend: Double): List<Double> = rootsOfRate(
            from to rate(from),
            to to rate(to),
            bend,
            turn = turn,
            matters = { low, high, turned, _, slope -> reaches(low, high, turned, slope) },
            rate = rate,
        )
    }
}
