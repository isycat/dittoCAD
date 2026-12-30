package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Where the bevel along [line], wider on side [inner] than the round it runs in, crosses itself: its side there comes back
 * through the same point at [before] and [after], and the crossing runs in from there to a [tip]. In a round alike on both
 * sides it lies in the plane halfway between those two places; in any other the two halves trimmed there do not meet.
 */
internal class SelfCrossing private constructor(private val line: BevelLine, val inner: Int, val before: Double, val after: Double) {
    private val halfway = (line.at(before).first + line.at(after).first) / 2.0
    private val across = (line.at(after).first - line.at(before).first).normalized()

    /** Where along the line the bevel begins to cross itself. */
    val tip: Double = monotoneRoot({ (line.at(it).first - halfway) dot across }, before, after)

    /** The crossing, from its tip at 0 to the bevel's side at 1: by the square of the way along the line, as it turns back at the tip. */
    val crease: BSplineCurve by lazy {
        val stations = line.joints.filter { it > before && it < tip }.map { ((tip - it) / (tip - before)).let { share -> share * share } }
        val at = { share: Double -> trimmed(inner, tip - (tip - before) * sqrt(share)) }
        smoothBetween(listOf(at), stations + listOf(0.0, 1.0), line.step / (tip - before), line.ctx.fit.linear).single()
    }

    /** Whether the crossing begins inside the bevel. */
    private val beginsInside: Boolean get() = shareAt(tip).let { it > 0.0 && it < 1.0 }

    /** The bevel's side on side [i] at [u], or where the crossing trims it there. */
    fun trimmed(i: Int, u: Double): Vec3 {
        val foot = line.foot(i, u)
        return if (i != inner || u <= before || u >= after) foot else line.foot(1 - inner, u).let { it + (foot - it) * shareAt(u) }
    }

    /** How far over from its outer side the bevel meets the crossing at [u]; beside the tip, where it runs along it, as a step off. */
    private fun shareAt(u: Double): Double {
        val at = tip + max(abs(u - tip), line.step) * (if (u < tip) -1.0 else 1.0)
        val outer = line.foot(1 - inner, at)
        return ((halfway - outer) dot across) / ((line.foot(inner, at) - outer) dot across)
    }

    companion object {
        /** The crossing of the bevel along [line] with itself; null where neither side of it runs back. */
        fun of(line: BevelLine): SelfCrossing? = listOf(0, 1).firstNotNullOfOrNull { inner ->
            crossed(line, inner)?.let { (before, after) -> SelfCrossing(line, inner, before, after) }?.takeIf { it.beginsInside }
        }

        private fun crossed(line: BevelLine, inner: Int): Pair<Double, Double>? {
            if (!line.canTurnBack(inner)) return null
            SelfCrossingWork.fits++
            val side = line.curves(listOf { line.foot(inner, it) }, line.from, line.to).single()
            val stations = side.knots.distinct()
            val back = stations.filter { (side.derivative(it) dot line.at(it).second) <= 0.0 }.ifEmpty { return null }
            val beforePts = stations.filter { it < back.first() }.map { it to side.point(it) }
            val afterPts = stations.filter { it > back.last() }.map { it to side.point(it) }
            val nearest = nearestPair(beforePts, afterPts)
            return nearest?.let { met(side, it) }
        }

        private fun nearestPair(before: List<Pair<Double, Vec3>>, after: List<Pair<Double, Vec3>>): Pair<Double, Double>? {
            var best: Pair<Double, Double>? = null
            var bestDist = Double.POSITIVE_INFINITY
            before.forEach { (a, pA) ->
                after.forEach { (b, pB) ->
                    val d = pA.distanceTo(pB)
                    if (d < bestDist) {
                        bestDist = d
                        best = a to b
                    }
                }
            }
            return best
        }

        /** Where [side] comes back through one point, from [near]: Newton's steps for as long as each halves the gap. */
        private fun met(side: BSplineCurve, near: Pair<Double, Double>): Pair<Double, Double> {
            var (a, b) = near
            var missed = Double.POSITIVE_INFINITY
            while (true) {
                val gap = side.point(a) - side.point(b)
                if (!(gap.length < missed / 2)) return a to b
                missed = gap.length
                val (atA, atB) = side.derivative(a) to side.derivative(b)
                val normal = atA cross atB
                a -= ((gap cross atB) dot normal) / (normal dot normal)
                b -= ((gap cross atA) dot normal) / (normal dot normal)
            }
        }
    }
}

/** Counted Hermite curve fits in [SelfCrossing], deterministic on every machine. */
internal object SelfCrossingWork {
    @Volatile
    var fits = 0L
}
