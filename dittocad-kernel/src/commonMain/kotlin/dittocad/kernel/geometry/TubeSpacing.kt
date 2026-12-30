package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Where two tubes cannot meet, told by their spines alone. A point of both lies within each tube's radius of its
 * nearest point on that tube's spine, so those two nearest points lie no further apart than the radii together: along
 * a stretch of either spine that keeps further than that from the other spine all along, no point of both has its
 * nearest point. Two tubes that touch from outside at a point, as a fillet's ball rolling past a round it only grazes,
 * part so slowly that a cell about the touch shows either surface's bend leaves them apart only once it is a hundred
 * times smaller than its distance from the touch, at every size down to the smallest. The spines' distance is one number
 * along a curve, proven clear over spans halved about the touch alone, and a cell is clear once the stretch the
 * nearest points of its points may lie on is.
 */
internal class TubeSpacing(first: TubePair.Tube, second: TubePair.Tube, region: Aabb, smallest: Double) {
    private val sides = listOfNotNull(Side.of(first, second, region, smallest), Side.of(second, first, region, smallest))

    /** Whether the ball of [radius] about [centre] holds no point of both tubes. */
    fun holdsNone(centre: Vec3, radius: Double): Boolean = sides.any { it.holdsNone(centre, radius) }

    /**
     * The stretches of [tube]'s spine found further than both radii together from [other]'s, [clear], sorted and
     * apart; the spine runs no slower than [slowest] by its parameter.
     */
    private class Side(
        private val tube: TubePair.Tube,
        private val slowest: Double,
        private val clear: List<ClosedFloatingPointRange<Double>>,
    ) {
        private val period = tube.spine.period

        /** Whether every point of the ball has its nearest point on the spine within the stretches found clear. */
        fun holdsNone(centre: Vec3, radius: Double): Boolean {
            val near = tube.nearest(centre, radius) ?: return false
            val reach = radius / near.least / slowest
            val from = near.t - reach
            val to = near.t + reach
            val turn = period ?: return within(from, to)
            if (to - from >= turn) return false
            val start = wrapped(from, 0.0, turn)
            val end = start + (to - from)
            return if (end <= turn) within(start, end) else within(start, turn) && within(0.0, end - turn)
        }

        /** Whether one stretch found clear holds all of [from] to [to]. */
        private fun within(from: Double, to: Double): Boolean {
            var low = 0
            var high = clear.size - 1
            var found = -1
            while (low <= high) {
                val middle = (low + high) ushr 1
                if (clear[middle].start <= from) {
                    found = middle
                    low = middle + 1
                } else {
                    high = middle - 1
                }
            }
            return found >= 0 && clear[found].endInclusive >= to
        }

        companion object {
            /**
             * The side of [tube] against [other] over the stretch of its spine near [region], where its spine's
             * speed by its parameter is bounded: a line, a circle or an ellipse.
             */
            fun of(tube: TubePair.Tube, other: TubePair.Tube, region: Aabb, smallest: Double): Side? {
                val (slowest, fastest) = speeds(tube.spine) ?: return null
                val stretch = tube.spine.period?.let { 0.0..it } ?: region.corners.map(tube.spine::parameter).let { ts ->
                    val past = region.size.length / slowest
                    ts.min() - past..ts.max() + past
                }
                val clear = Spans(tube, other, fastest, smallest).clearOver(stretch)
                return Side(tube, slowest, clear)
            }

            /** The least and most speed of [spine] by its parameter, where it is one of those whose speed is known in closed form. */
            private fun speeds(spine: Curve): Pair<Double, Double>? = when (spine) {
                is Line -> spine.direction.length.let { it to it }
                is Circle -> spine.radius to spine.radius
                is Ellipse -> min(spine.major, spine.minor) to max(spine.major, spine.minor)
                else -> null
            }
        }
    }

    /**
     * Spans of [tube]'s spine, running no faster than [fastest] by its parameter, halved until each is proven clear of
     * [other]'s spine by more than both radii, or shown not to be: f, the distance from the other spine less the radii,
     * bends along the spine's arc by no more than M, the other spine's distance function's Hessian and this spine's
     * curvature together, so over a span of arc s it lies above the least of its ends' values by no less than M s²/8.
     * Nor does f change faster than the point along the spine moves, whatever the other spine's shape.
     */
    private class Spans(
        private val tube: TubePair.Tube,
        private val other: TubePair.Tube,
        private val fastest: Double,
        private val smallest: Double,
    ) {
        private val apart = tube.radius + other.radius
        private val values = LinkedHashMap<Double, Double>()
        private var halvings = 0

        /** f at [t], found once: the ends of a span halved are its halves'. */
        private fun excess(t: Double): Double = values.getOrPut(t) {
            val p = tube.spine.point(t)
            p.distanceTo(other.spine.point(other.spine.parameter(p))) - apart
        }

        /**
         * A bound on how f bends over the stretch of the spine within [reach] of [middle]: the other spine's distance
         * bends by no more than one over the least distance across it, nor along its own tangent by more than σ strays
         * from one over σ; null where its nearest point may jump there.
         */
        private fun bend(middle: Vec3, reach: Double): Double? {
            val near = other.nearest(middle, reach) ?: return null
            val least = sqrt(near.squared) - reach
            if (least <= 0.0) return null
            return max(1.0, near.spread / (1.0 - near.spread)) / least + tube.spine.curvatureNear(middle, reach)
        }

        /** The stretches of [stretch] found clear, in order, those side by side joined. */
        fun clearOver(stretch: ClosedFloatingPointRange<Double>): List<ClosedFloatingPointRange<Double>> {
            val found = ArrayList<ClosedFloatingPointRange<Double>>()
            val width = (stretch.endInclusive - stretch.start) / FIRST_SPANS
            var stackFrom = DoubleArray(FIRST_SPANS * 2)
            var stackTo = DoubleArray(FIRST_SPANS * 2)
            var top = 0
            for (i in FIRST_SPANS - 1 downTo 0) {
                stackFrom[top] = stretch.start + width * i
                stackTo[top] = stretch.start + width * (i + 1)
                top++
            }
            while (top > 0) {
                top--
                val from = stackFrom[top]
                val to = stackTo[top]
                when (shown(from, to)) {
                    Told.CLEAR -> if (found.lastOrNull()?.endInclusive == from) {
                        found[found.size - 1] = found.last().start..to
                    } else {
                        found += from..to
                    }
                    Told.HALVED -> {
                        halvings++
                        val middle = (from + to) / 2
                        if (top + 2 > stackFrom.size) {
                            stackFrom = stackFrom.copyOf(stackFrom.size * 2)
                            stackTo = stackTo.copyOf(stackTo.size * 2)
                        }
                        stackFrom[top] = middle
                        stackTo[top] = to
                        top++
                        stackFrom[top] = from
                        stackTo[top] = middle
                        top++
                    }
                    Told.NOT -> Unit
                }
            }
            return found
        }

        /** What the span from [from] to [to] shows. */
        private fun shown(from: Double, to: Double): Told {
            TracingWork.spacingSpans += 1
            val f0 = excess(from)
            val f1 = excess(to)
            if (f0 <= 0.0 && f1 <= 0.0) return Told.NOT
            val arc = fastest * (to - from)
            val low = min(f0, f1)
            // A point's distance from a curve changes no faster than the point moves: f falls from either end by no
            // more than the arc run from it, so it stays above (f₀ + f₁ − s) / 2 all over the span without reading bends.
            if (low > 0.0 && f0 + f1 > arc) return Told.CLEAR
            val p = tube.spine.point(from)
            val q = tube.spine.point(to)
            TubeSpacingWork.bendsEvaluated += 1
            val bend = bend((p + q) * HALF, arc * HALF)
            return when {
                bend != null && low > bend * arc * arc * EIGHTH -> Told.CLEAR
                arc <= smallest || halvings >= SPANS_MOST -> Told.NOT
                // No span as short as the smallest would prove so little a distance clear.
                bend != null && low > 0.0 && low <= bend * smallest * smallest * EIGHTH -> Told.NOT
                else -> Told.HALVED
            }
        }
    }

    private enum class Told { CLEAR, HALVED, NOT }

    private companion object {
        const val HALF = 0.5
        const val EIGHTH = 0.125

        /** How many spans a spine's stretch is first cut into, and how many times spans are halved at most. */
        const val FIRST_SPANS = 8
        const val SPANS_MOST = 1 shl 14
    }
}

/** Counted bend evaluations inside [TubeSpacing]. */
internal object TubeSpacingWork {
    var bendsEvaluated: Long = 0L
}
