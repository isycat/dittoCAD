package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3

/**
 * How sharply each open side of a B-spline surface bends along itself, as a curve in space: read at a spread of its
 * points, each standing for the side as far about it as its neighbours lie. A nearest that a search for a point past
 * the side finds on it is alone ([BSplineSurface.alone]) only where the side bends gently as well as the surface: a side
 * that curls outward brings the surface beside it nearer the point. A side the surface closes on, its seam, is no side.
 */
internal class SideBends private constructor(private val sides: List<Side>) {
    /**
     * A side: where u ([alongV] false: the side runs along v) or v is [at]; its spread's [points] and the bend of
     * each, no number where the side all but stops; no two neighbours further apart than [spread].
     */
    private class Side(val alongV: Boolean, val at: Double, val points: List<Vec3>, val bends: DoubleArray, val spread: Double)

    /**
     * Whether [uv] lies on an open side of the surface, and if so the bound taken for the bend along the side of its
     * points within [reach] of [p]: the most among the spread that lie that near or near enough to stand for one that
     * does, and half as much again; without bound where the side all but stops. Where [uv] is at a corner the sharper
     * side's. Null where it lies on no side. Measured, not proven, as [SurfaceBends.bound] is.
     */
    fun bendNear(uv: Vec2, p: Vec3, reach: Double): Double? {
        var most: Double? = null
        for (side in sides) {
            if ((if (side.alongV) uv.x else uv.y) != side.at) continue
            val near = reach + side.spread
            // Asked of most points a search finds past a side: read in place, nothing made.
            var bend = 0.0
            for (k in side.points.indices) {
                val stands = side.points[k].distanceTo(p) <= near
                if (stands) bend = maxOf(bend, side.bends[k].takeUnless(Double::isNaN) ?: Double.POSITIVE_INFINITY)
            }
            most = maxOf(most ?: 0.0, bend * BEND_MARGIN)
        }
        return most
    }

    /** Whether the surface has an open side where u (if [u], else v) is [t]. */
    fun open(u: Boolean, t: Double): Boolean = sides.any { it.alongV == u && it.at == t }

    companion object {
        /**
         * The open sides of [surface], read at [us] and [vs], its spread, each step cut in [STEPS]; [closedU] where it
         * closes on itself in u.
         */
        fun read(surface: BSplineSurface, us: List<Double>, vs: List<Double>, closedU: Boolean): SideBends {
            val closedV = surface.net.all { row -> row.first().distanceTo(row.last()) <= Tolerance.DEFAULT.linear } &&
                surface.weights?.all { it.first() == it.last() } != false
            val alongV = { u: Double -> side(true, u, finer(vs)) { surface.curved(Vec2(u, it)).let { c -> c.point to (c.dv to c.dvv) } } }
            val alongU = { v: Double -> side(false, v, finer(us)) { surface.curved(Vec2(it, v)).let { c -> c.point to (c.du to c.duu) } } }
            val sides = (if (closedU) emptyList() else listOf(surface.spanU.start, surface.spanU.endInclusive).map(alongV)) +
                (if (closedV) emptyList() else listOf(surface.spanV.start, surface.spanV.endInclusive).map(alongU))
            return SideBends(sides)
        }

        /** A side at [at] read at [along], each point and the side's first and second derivative there by [read]. */
        private fun side(alongV: Boolean, at: Double, along: List<Double>, read: (Double) -> Pair<Vec3, Pair<Vec3, Vec3>>): Side {
            val values = along.map(read)
            val bends = DoubleArray(values.size) { k ->
                val (slope, turn) = values[k].second
                val speed = slope.length
                if (speed <= STOPPED) Double.NaN else (slope cross turn).length / (speed * speed * speed)
            }
            val points = values.map { it.first }
            val spread = points.zipWithNext().maxOfOrNull { (a, b) -> a.distanceTo(b) } ?: 0.0
            return Side(alongV, at, points, bends, spread)
        }

        private fun finer(samples: List<Double>): List<Double> =
            samples.zipWithNext().flatMap { (from, to) -> (0 until STEPS).map { from + (to - from) * it / STEPS } } + samples.last()

        /** How many steps each step of the spread is read in along a side. */
        private const val STEPS = 4
        private const val BEND_MARGIN = 1.5

        /** A side's speed below which it all but stops, and its bend has no bound. */
        private const val STOPPED = 1e-12
    }
}
